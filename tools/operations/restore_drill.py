#!/usr/bin/env python3
"""Verify a private backup directory in a disposable, network-isolated PostgreSQL."""
import argparse
import hashlib
import tarfile
from backup import file_sha256
import json
from pathlib import Path
import secrets
import subprocess
import time


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('backup', type=Path, help='Extracted directory containing manifest.json')
    parser.add_argument('--app-image', help='Also boot this saved release image on an internal Docker network')
    parser.add_argument('--image-archive', type=Path, help='Saved image for config-digest verification across Docker storage backends')
    args = parser.parse_args()
    directory = args.backup.resolve()
    manifest = json.loads((directory / 'manifest.json').read_text())
    for relative, expected in manifest['files'].items():
        path = (directory / relative).resolve()
        if not path.is_relative_to(directory) or not path.is_file():
            raise RuntimeError('Invalid or missing backup member')
        if file_sha256(path) != expected:
            raise RuntimeError('Backup checksum mismatch: ' + relative)
    name = 'vzljot-restore-' + secrets.token_hex(6)
    app_name = name + '-app'
    network = name + '-net'
    volume = name + '-artifacts'
    app_created = network_created = volume_created = False
    def sql(statement, user='postgres', success=True):
        result = subprocess.run(['docker', 'exec', '-i', name, 'psql', '-X', '-v', 'ON_ERROR_STOP=1',
                                 '-U', user, '-d', 'vzljot_operations', '-At'], input=statement, text=True,
                                stdout=subprocess.PIPE, stderr=subprocess.PIPE)
        if (result.returncode == 0) != success:
            raise RuntimeError('Restore/permission SQL check failed: ' + result.stderr)
        return result.stdout.strip()
    try:
        if args.app_image:
            subprocess.run(['docker', 'network', 'create', '--internal', network], check=True, stdout=subprocess.DEVNULL)
            network_created = True
        subprocess.run(['docker', 'run', '-d', '--name', name, '--network', network if args.app_image else 'none',
                        '-e', 'POSTGRES_HOST_AUTH_METHOD=trust', '-e', 'POSTGRES_DB=vzljot_operations',
                        'postgres:18.6-alpine3.23'], check=True, stdout=subprocess.DEVNULL)
        for _ in range(120):
            if subprocess.run(['docker', 'exec', name, 'pg_isready', '-h', '127.0.0.1', '-U', 'postgres'],
                              stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL).returncode == 0:
                break
            time.sleep(.5)
        else:
            raise RuntimeError('Restore database did not become ready')
        with (directory / 'postgres.dump').open('rb') as dump:
            subprocess.run(['docker', 'exec', '-i', name, 'pg_restore', '-U', 'postgres', '-d',
                            'vzljot_operations', '--no-owner', '--no-acl', '--exit-on-error'], stdin=dump, check=True)
        root = Path(__file__).resolve().parents[2]
        sql((root / 'deploy/sql/postgres-roles.sql').read_text())
        counts = {}
        for table in sql("SELECT tablename FROM pg_tables WHERE schemaname='public' ORDER BY tablename").splitlines():
            quoted = '"' + table.replace('"', '""') + '"'
            counts[table] = int(sql('SELECT count(*) FROM public.' + quoted))
        # Check all non-expired artifacts against the database, not just the archive manifest.
        artifacts = sql("SELECT relative_path || '|' || sha256 || '|' || size_bytes FROM artifact WHERE expired_at IS NULL")
        verified = 0
        for row in artifacts.splitlines():
            relative, expected, size = row.split('|')
            path = (directory / 'artifacts' / relative).resolve()
            if not path.is_relative_to(directory / 'artifacts'):
                raise RuntimeError('Artifact escapes backup')
            actual = file_sha256(path)
            if actual != expected or path.stat().st_size != int(size):
                raise RuntimeError('Restored artifact differs from database metadata')
            verified += 1
        # Prove effective privileges, including default grants for future migrations.
        sql('CREATE TABLE public.permission_probe (id integer);', 'vzljot_migrator')
        sql('INSERT INTO public.permission_probe VALUES (1); UPDATE public.permission_probe SET id=2; '
            'SELECT * FROM public.permission_probe; DELETE FROM public.permission_probe;', 'vzljot_runtime')
        for forbidden in ('CREATE TABLE public.forbidden(id integer)', 'DROP TABLE public.permission_probe',
                          'TRUNCATE public.permission_probe', 'DELETE FROM public.flyway_schema_history',
                          'UPDATE public.change_event SET event_type=event_type WHERE false',
                          'DELETE FROM public.change_event WHERE false', 'TRUNCATE public.change_event',
                          'ALTER TABLE public.change_event DISABLE TRIGGER ALL',
                          'CREATE ROLE forbidden', 'SET ROLE vzljot_migrator',
                          'CREATE TEMP TABLE forbidden(id integer)'):
            sql(forbidden, 'vzljot_runtime', success=False)
        sql('DROP TABLE public.permission_probe', 'vzljot_migrator')
        app_health = 'NOT_REQUESTED'
        if args.app_image:
            inspected = json.loads(subprocess.check_output(['docker', 'image', 'inspect', args.app_image]))[0]
            if inspected['Id'] != manifest['image']:
                if not args.image_archive:
                    raise RuntimeError('Image ID differs; supply its saved archive to verify the config digest')
                # Docker's classic store reports config IDs; containerd may report manifest IDs.
                with tarfile.open(args.image_archive) as archive:
                    entries = json.load(archive.extractfile('manifest.json'))
                    if len(entries) != 1:
                        raise RuntimeError('Expected one saved release image')
                    config_bytes = archive.extractfile(entries[0]['Config']).read()
                archived = json.loads(config_bytes)
                if ('sha256:' + hashlib.sha256(config_bytes).hexdigest() != manifest['image']
                        or archived['config'] != inspected['Config']
                        or archived['rootfs']['diff_ids'] != inspected['RootFS']['Layers']
                        or archived['architecture'] != inspected['Architecture']
                        or archived['os'] != inspected['Os']):
                    raise RuntimeError('Saved/loaded release content differs from backup image identity')
            subprocess.run(['docker', 'volume', 'create', volume], check=True, stdout=subprocess.DEVNULL)
            volume_created = True
            subprocess.run(['docker', 'create', '--name', app_name, '--network', network,
                            '-v', volume + ':/app/artifacts',
                            '-e', 'SPRING_PROFILES_ACTIVE=production',
                            '-e', 'POSTGRES_URL=jdbc:postgresql://' + name + ':5432/vzljot_operations',
                            '-e', 'POSTGRES_USER=vzljot_runtime', '-e', 'POSTGRES_PASSWORD=isolated-trust-only',
                            '-e', 'BOOTSTRAP_ADMIN_ENABLED=false', '-e', 'VZLJOT_SQL_ENABLED=false',
                            '-e', 'VZLJOT_PILOT_ENABLED=false', '-e', 'ARTIFACT_DIRECTORY=/app/artifacts',
                            args.app_image], check=True, stdout=subprocess.DEVNULL)
            app_created = True
            subprocess.run(['docker', 'cp', str(directory / 'artifacts') + '/.', app_name + ':/app/artifacts'], check=True)
            subprocess.run(['docker', 'run', '--rm', '--network', 'none', '--user', '0',
                            '-v', volume + ':/data', '--entrypoint', 'sh', args.app_image,
                            '-c', 'chown -R 10001 /data'], check=True)
            subprocess.run(['docker', 'start', app_name], check=True, stdout=subprocess.DEVNULL)
            for _ in range(180):
                ready = subprocess.run(['docker', 'exec', app_name, 'wget', '-qO-',
                                        'http://127.0.0.1:8080/actuator/health/readiness'], capture_output=True, text=True)
                if ready.returncode == 0 and json.loads(ready.stdout).get('status') == 'UP':
                    break
                time.sleep(1)
            else:
                raise RuntimeError('Restored application failed readiness check')
            session = subprocess.check_output(['docker', 'exec', app_name, 'wget', '-qO-',
                                               'http://127.0.0.1:8080/api/v1/session'], text=True)
            if json.loads(session).get('authenticated') is not False:
                raise RuntimeError('Unexpected restored session response')
            app_health = 'UP; anonymous session endpoint passed; external connections disabled'
        report = {'result': 'PASS', 'tables': counts, 'verified_artifacts': verified,
                  'role_boundary_checks': 'PASS', 'application': app_health, 'production_modified': False}
        (directory / 'restore-verification.json').write_text(json.dumps(report, indent=2) + '\n')
        print(json.dumps(report, indent=2))
    finally:
        cleanup = []
        if app_created:
            cleanup.append(['docker', 'rm', '-f', app_name])
        cleanup.append(['docker', 'rm', '-f', '-v', name])
        if volume_created:
            cleanup.append(['docker', 'volume', 'rm', volume])
        if network_created:
            cleanup.append(['docker', 'network', 'rm', network])
        failures = [command[-1] for command in cleanup
                    if subprocess.run(command, stdout=subprocess.DEVNULL).returncode]
        if failures:
            raise RuntimeError('Could not clean disposable resources: ' + ', '.join(failures))



if __name__ == '__main__':
    main()
