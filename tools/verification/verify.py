#!/usr/bin/env python3
"""Full verification gate. Creates and cleans up only its own disposable services."""
import datetime
import os
from pathlib import Path
import secrets
import shutil
import signal
import socket
import subprocess
import sys
import tempfile
import time
import urllib.request
import uuid
import xml.etree.ElementTree as ET
from source_evidence import freeze, compare, static_files, write_json

ROOT = Path(__file__).resolve().parents[2]
REQUIRED_DATABASE_SUITES = {'AuthenticationIntegrationTest', 'ReadingExportIntegrationTest',
                            'IntegrationHealthIntegrationTest', 'AttachmentFilterIntegrationTest', 'SavedViewIntegrationTest', 'PilotIntegrationTest', 'PilotExportIntegrationTest', 'ArtifactReadinessIntegrationTest', 'HistoryIntegrationTest', 'JobEventsIntegrationTest', 'InventorySearchIntegrationTest', 'UserAdministrationIntegrationTest'}


def check_database_suites(source, reports):
    required = {p.stem for p in source.rglob('*Test.java') if 'TEST_POSTGRES_URL' in p.read_text()}
    if not REQUIRED_DATABASE_SUITES <= required:
        raise RuntimeError('Required database regression sources are missing: ' + ', '.join(sorted(REQUIRED_DATABASE_SUITES - required)))
    suites = {}
    for p in reports.glob('TEST-*.xml'):
        suite = ET.parse(p).getroot()
        suites[suite.attrib['name'].rsplit('.', 1)[-1]] = suite
    for name in required:
        suite = suites.get(name)
        if suite is None or int(suite.attrib.get('tests', '0')) == 0:
            raise RuntimeError('Required database suite absent or empty: ' + name)
        if any(int(suite.attrib.get(k, '0')) for k in ('skipped', 'errors', 'failures')):
            raise RuntimeError('Required database suite skipped or failed: ' + name)
    if any(int(s.attrib.get('skipped', '0')) for s in suites.values()):
        raise RuntimeError('Full backend verification contains skipped tests')
    return sum(int(s.attrib.get('tests', '0')) for s in suites.values())


def terminate(process):
    if process is not None and process.poll() is None:
        os.killpg(process.pid, signal.SIGTERM)
        try:
            process.wait(timeout=15)
        except subprocess.TimeoutExpired:
            os.killpg(process.pid, signal.SIGKILL)
            process.wait(timeout=10)


def main():
    if os.name != 'posix':
        raise RuntimeError('Run this gate on macOS, Linux or WSL with Docker available')
    for binary in ('docker', 'java', 'mvn', 'node', 'npm', 'git'):
        if not shutil.which(binary):
            raise RuntimeError('Missing prerequisite: ' + binary)
    name = 'bigwork-verify-' + uuid.uuid4().hex[:12]
    directory = ROOT / 'artifacts/verification' / (datetime.datetime.now(datetime.timezone.utc).strftime('%Y%m%dT%H%M%SZ-') + name)
    directory.mkdir(parents=True, mode=0o700)
    print('Verification evidence: ' + str(directory), flush=True)
    tested_source = freeze(ROOT, directory)
    # Do not inherit application overrides that might redirect verification to a real database.
    env = {key: value for key, value in os.environ.items()
           if not key.startswith(('SPRING_', 'APP_', 'SERVER_', 'MANAGEMENT_'))}
    password = secrets.token_urlsafe(30)
    browser_password = secrets.token_urlsafe(30)
    env.update(TEST_POSTGRES_USER='vzljot_verify', TEST_POSTGRES_PASSWORD=password,
               POSTGRES_USER='vzljot_verify', POSTGRES_PASSWORD=password,
               SPRING_PROFILES_ACTIVE='verification', VZLJOT_READ_ENABLED='false', VZLJOT_SQL_ENABLED='false', VZLJOT_PILOT_ENABLED='false', GOOGLE_SHEETS_ENABLED='false',
               SHEET_SHADOW_ENABLED='false', SHEET_SHADOW_RESOLUTION_ENABLED='false', TGK01_COMPARISON_ENABLED='false',
               VZLJOT_REASSIGN_WRITE_ENABLED='false', VZLJOT_REASSIGN_CONFIRMATION_ENABLED='false',
               BOOTSTRAP_ADMIN_ENABLED='false', E2E_USERNAME='verification_admin', E2E_PASSWORD=browser_password,
               E2E_OUTPUT_DIRECTORY=str(directory / 'browser-results'))
    app = None
    container_started = False
    app_log = None

    def run(label, command, cwd=ROOT, timeout=600):
        print(label, flush=True)
        with (directory / (label + '.log')).open('w') as log:
            process = subprocess.Popen(command, cwd=cwd, env=env, stdout=log, stderr=subprocess.STDOUT, start_new_session=True)
            try:
                code = process.wait(timeout=timeout)
                if code:
                    raise RuntimeError(label + ' failed; see ' + str(directory / (label + '.log')))
            finally:
                terminate(process)

    try:
        subprocess.run(['docker', 'run', '--detach', '--rm', '--name', name,
                        '-e', 'POSTGRES_DB=verification', '-e', 'POSTGRES_USER=vzljot_verify',
                        '-e', 'POSTGRES_PASSWORD', '-p', '127.0.0.1::5432', 'postgres:18.6-alpine3.23'],
                       env=env, check=True, stdout=subprocess.DEVNULL)
        container_started = True
        deadline = time.monotonic() + 60
        while subprocess.run(['docker', 'exec', name, 'pg_isready', '-U', 'vzljot_verify', '-d', 'verification'],
                             stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL).returncode:
            if time.monotonic() > deadline: raise RuntimeError('Disposable PostgreSQL did not become ready')
            time.sleep(.3)
        port = subprocess.check_output(['docker', 'port', name, '5432'], text=True).strip().rsplit(':', 1)[1]
        env['TEST_POSTGRES_URL'] = env['POSTGRES_URL'] = 'jdbc:postgresql://127.0.0.1:' + port + '/verification'
        # Bound cached Spring contexts, each with its own pool, rather than
        # exhausting disposable PostgreSQL as integration suites are added.
        run('backend', ['mvn', '-B', '-Dspring.test.context.cache.maxSize=4', 'clean', 'verify'], ROOT / 'backend')
        count = check_database_suites(ROOT / 'backend/src/test/java', ROOT / 'backend/target/surefire-reports')
        print(f'Backend: {count} tests, no skipped database suites', flush=True)
        run('postgres-role-boundary', [sys.executable, 'tools/verification/check_postgres_roles.py', name])
        run('discovery', [sys.executable, '-m', 'unittest', 'discover', '-s', 'tools/discovery', '-p', 'test_*.py'])
        run('operations-tests', [sys.executable, '-m', 'unittest', 'discover', '-s', 'tools/operations', '-p', 'test_*.py'])
        run('security-tools-tests', [sys.executable, '-m', 'unittest', 'discover', '-s', 'tools/security', '-p', 'test_*.py'])
        run('verification-tests', [sys.executable, '-m', 'unittest', 'discover', '-s', 'tools/verification', '-p', 'test_*.py'])
        run('sheet-capture-tests', ['node', '--test', 'tools/sheets/test_capture.mjs'])
        run('sheet-event-reader-tests', [sys.executable, '-m', 'unittest', 'discover', '-s', 'tools/sheets', '-p', 'test_*.py'])
        frontend = ROOT / 'frontend'
        run('npm-ci', ['npm', 'ci'], frontend)
        with tempfile.TemporaryDirectory(prefix='bigwork-contract-') as temporary:
            generated = Path(temporary) / 'generated.ts'
            run('api-contract', ['npm', 'exec', '--no', '--', 'openapi-typescript', '../openapi/v1.yaml', '-o', str(generated)], frontend)
            if generated.read_bytes() != (frontend / 'src/api/generated.ts').read_bytes():
                raise RuntimeError('OpenAPI generated types are stale; run npm run generate:api and review changes')
        run('frontend-lint', ['npm', 'run', 'lint'], frontend)
        run('frontend-tests', ['npm', 'test'], frontend)
        run('frontend-build', ['npm', 'run', 'build'], frontend)
        write_json(directory / 'expected-static.json', static_files(frontend / 'dist'))
        run('chromium-install', ['npm', 'exec', '--no', '--', 'playwright', 'install', '--with-deps', 'chromium'], frontend, timeout=1200)
        with socket.socket() as reservation:
            reservation.bind(('127.0.0.1', 0)); app_port = reservation.getsockname()[1]
        env.update(BOOTSTRAP_ADMIN_ENABLED='true', BOOTSTRAP_ADMIN_USERNAME=env['E2E_USERNAME'],
                   BOOTSTRAP_ADMIN_DISPLAY_NAME='Verification Admin', BOOTSTRAP_ADMIN_PASSWORD=browser_password,
                   SECURE_COOKIE='false', ARTIFACT_DIRECTORY=str(directory / 'app-artifacts'),
                   E2E_BASE_URL=f'http://127.0.0.1:{app_port}')
        jars = list((ROOT / 'backend/target').glob('operations-platform-*.jar'))
        if len(jars) != 1: raise RuntimeError('Expected exactly one freshly built application jar')
        run('packaged-runtime-contract', [sys.executable, 'tools/verification/check_package.py',
            '--jar',str(jars[0]),'--source-evidence',str(directory/'tested-source-hashes.json')])
        app_log = (directory / 'application.log').open('w')
        app = subprocess.Popen(['java', '-jar', str(jars[0]), '--server.address=127.0.0.1', f'--server.port={app_port}',
                                '--app.exports.worker-enabled=false', '--spring.flyway.locations=classpath:db/migration,classpath:db/devmigration',
                                '--app.sheet-shadow.enabled=true', '--app.sheet-shadow.workbook-id=browser-verification-workbook',
                                '--app.sheet-shadow.event-tab-id=123', '--app.sheet-shadow.uute-tab-id=0',
                                '--app.sheet-shadow.resolution-enabled=true',
                                '--spring.web.resources.static-locations=' + (frontend / 'dist').as_uri() + '/'],
                               cwd=ROOT, env=env, stdout=app_log, stderr=subprocess.STDOUT, start_new_session=True)
        deadline = time.monotonic() + 60
        while True:
            if app.poll() is not None: raise RuntimeError('Browser-test application stopped; see application.log')
            try:
                with urllib.request.urlopen(env['E2E_BASE_URL'] + '/actuator/health', timeout=2) as response:
                    if response.status == 200: break
            except OSError:
                pass
            if time.monotonic() > deadline: raise RuntimeError('Browser-test application did not become ready')
            time.sleep(.3)
        run('browser-tests', ['npm', 'run', 'test:e2e'], frontend)
        compare(ROOT, directory, tested_source)
        (directory / 'SUCCESS.txt').write_text(f'Backend: {count} tests, zero skips. All verification stages passed.\n')
        print('Full verification passed. Evidence: ' + str(directory), flush=True)
    finally:
        try:
            terminate(app)
            if app_log: app_log.close()
            reports = ROOT / 'backend/target/surefire-reports'
            if reports.exists(): shutil.copytree(reports, directory / 'backend-reports', dirs_exist_ok=True)
        finally:
            if container_started:
                subprocess.run(['docker', 'rm', '--force', '--volumes', name], stdout=subprocess.DEVNULL, check=True)


if __name__ == '__main__':
    def interrupted(signum, frame):
        raise KeyboardInterrupt('Verification interrupted')
    signal.signal(signal.SIGTERM, interrupted)
    try:
        main()
    except (RuntimeError, subprocess.SubprocessError, OSError) as error:
        raise SystemExit(str(error))
