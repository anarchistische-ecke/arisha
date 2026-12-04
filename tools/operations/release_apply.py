#!/usr/bin/env python3
"""Apply an unexpired verified Linux release; retain verified fallback or stopped failure."""
import argparse
from datetime import datetime, timezone
import fcntl
import hashlib
import ipaddress
import json
import os
from pathlib import Path
import re
import subprocess
import tarfile
import tempfile
from time import monotonic
import uuid

from backup import ROOT
from compose_runtime import compose, PROJECT, RELEASE_OVERLAY
from owned_process import install_termination_handler, run_owned
from recovery_bundle import linux, local_engine, regular
from recovery_install import role_boundary
from release_source import confined, hash_map, sha
from run_encrypted_restore import write_report
import public_status
import release_preflight as preflight
import release_prepare as preparation


def inspect_container(name, absent=False):
    try:
        raw = subprocess.check_output(['docker', 'container', 'inspect', name],
            text=True, stderr=subprocess.DEVNULL, timeout=15)
    except subprocess.CalledProcessError:
        if not absent: raise
        # Failure to reach Docker is not evidence that a container is absent.
        found = subprocess.check_output(['docker', 'ps', '-aq', '--filter', 'name=^/' + name + '$'],
            text=True, stderr=subprocess.DEVNULL, timeout=15).strip()
        if found: raise ValueError('Owned migration container could not be inspected')
        return None
    values = json.loads(raw)
    preparation.require(isinstance(values, list) and len(values) == 1, 'Invalid container inspection')
    return values[0]


def mounts(runtime):
    return {name: sorted((item['Type'], item.get('Name', ''), item['Source'], item['Destination'], item['RW'])
                        for item in inspect_container(record['containerId']).get('Mounts', []))
            for name, record in runtime.items()}


def web_target(graph):
    proxy = graph['services']['proxy'];name = proxy['environment']['APP_HOSTNAME']
    preparation.require(isinstance(name, str) and re.fullmatch(r'[A-Za-z0-9][A-Za-z0-9.-]{0,252}', name),
                        'Invalid trusted HTTPS hostname')
    ports = [port for port in proxy.get('ports', []) if int(port['target']) == 443]
    preparation.require(len(ports) == 1 and str(ports[0]['published']) == '443'
                        and ports[0].get('protocol', 'tcp') == 'tcp', 'Unexpected trusted HTTPS binding')
    address = ipaddress.ip_address(ports[0]['host_ip'])
    preparation.require(address.version == 4 and (address.is_private or address.is_loopback)
                        and not address.is_unspecified and not address.is_multicast, 'HTTPS binding is not an explicit LAN address')
    return name, str(address)


def request(name, address, ca, path, directory, port=443):
    preparation.require(type(port) is int and 0 < port < 65536, 'Invalid trusted HTTPS port')
    target = directory / 'response'
    raw = subprocess.check_output(['curl', '--silent', '--show-error', '--noproxy', '*', '--max-time', '20',
        '--max-filesize', '16777216', '--cacert', str(ca), '--resolve', name + ':' + str(port) + ':' + address,
        '--output', str(target), '--write-out', '%{http_code}', 'https://' + name + ':' + str(port) + path],
        text=True, stderr=subprocess.DEVNULL, timeout=25)
    preparation.require(raw == '200', 'Trusted HTTPS probe did not return HTTP 200')
    return regular(target, 16 * 1024 * 1024).read_bytes()


def release_status_assets(root, releases):
    names = public_status.STATUS_ASSET_NAMES
    expected = {}
    for label, release in releases.items():
        manifest = hash_map(root / release['directory'] / 'expected-static.json')
        expected[label] = {name: manifest['status/' + name] for name in names if 'status/' + name in manifest}
        preparation.require(len(expected[label]) in (0, len(names)), 'Incomplete public status asset manifest')
    if not all(expected.values()) or expected['candidate'] == expected['fallback']:
        return {}

    assets = {}
    for label, release in releases.items():
        directory = root / release['directory']
        with tarfile.open(regular(directory / 'source.tar.gz'), 'r:gz') as archive:
            members = {}
            for name in names:
                member = archive.getmember('frontend/public/status/' + name)
                preparation.require(member.isfile() and member.size <= 1024 * 1024,
                                    'Invalid archived public status asset')
                with archive.extractfile(member) as stream:
                    data = stream.read()
                preparation.require(hashlib.sha256(data).hexdigest() == expected[label][name],
                                    'Archived public status asset differs from the verified release')
                members[name] = data
            assets[label] = members
    return assets


def sync_status_assets(root, assets):
    command = compose(root)
    installed = subprocess.check_output([*command, 'exec', '-T', 'proxy', 'sh', '-ec',
        'if test -d "$1"; then printf present; else printf absent; fi', 'status-assets', public_status.DESTINATION],
        timeout=10)
    preparation.require(installed in (b'present', b'absent'), 'Invalid public status asset destination probe')
    if installed == b'present':
        public_status.install_assets(assets, command)


def verify_web(root, graph, release, ca, request_fn=request):
    name, address = web_target(graph)
    expected = hash_map(root / release['directory'] / 'expected-static.json')
    preparation.require(len(expected) <= 512, 'Static release member bound exceeded')
    with tempfile.TemporaryDirectory(prefix='.release-web-', dir=ca.parent) as temporary:
        directory = Path(temporary)
        for path, checksum in expected.items():
            preparation.require(re.fullmatch(r'[A-Za-z0-9_./-]+', path) and all(part not in ('', '.', '..')
                                for part in path.split('/')), 'Unsafe static request path')
            content = request_fn(name, address, ca, '/' + path, directory)
            preparation.require(hashlib.sha256(content).hexdigest() == checksum, 'Served static asset differs from verified release')
        content = request_fn(name, address, ca, '/', directory)
        preparation.require(hashlib.sha256(content).hexdigest() == expected['index.html'], 'Served entrypoint differs from verified release')
        health = json.loads(request_fn(name, address, ca, '/actuator/health/readiness', directory))
        session = json.loads(request_fn(name, address, ca, '/api/v1/session', directory))
        preparation.require(health.get('status') == 'UP' and session.get('authenticated') is False,
                            'Trusted HTTPS readiness/session probe failed')
    return {'result': 'PASS', 'trustedCaSha256': sha(ca), 'verifiedStaticFiles': len(expected),
            'entrypoint': 'PASS', 'readiness': 'UP', 'anonymousSession': 'PASS', 'redirectsAccepted': False}


def migration_guard(record, name, image, environment):
    preparation.require(record is not None and record.get('Name') == '/' + name
        and re.fullmatch(r'[a-f0-9]{64}', record.get('Id', '')) and record.get('Image') == image
        and record.get('Config', {}).get('Labels', {}).get('com.docker.compose.project') == PROJECT
        and record['Config']['Labels'].get('com.docker.compose.service') == 'migrate', 'Migration container ownership/image differs')
    values = {}
    for value in record['Config'].get('Env', []):
        key, separator, content = value.partition('=')
        preparation.require(separator and key not in values, 'Invalid migration container environment')
        values[key] = content
    preparation.require(all(values.get(key) == str(value) for key, value in environment.items())
        and record['Config'].get('User') == '10001'
        and record['Config'].get('Entrypoint') == ['java', '-jar', '/app/app.jar']
        and record['Config'].get('Cmd') in (None, [])
        and not record.get('HostConfig', {}).get('Privileged'), 'Migration runtime role/user/arguments differ')
    return record['Id']


def apply(root, prepared, output, execute=run_owned, collect_schema=preparation.current_schema,
          check_web=verify_web, now=lambda: datetime.now(timezone.utc)):
    linux();local_engine();root = Path(root).resolve();prepared = confined(root, prepared);output = confined(root, output)
    preparation.require(output.is_relative_to(root / 'artifacts/releases') and not output.exists()
        and not output.is_relative_to(prepared), 'Choose a fresh, separate retained release execution directory')
    output.parent.mkdir(parents=True, exist_ok=True)
    with confined(root, root / 'artifacts/releases/.release.lock').open('a') as lock:
        fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        preparation_path = regular(prepared / 'preparation.json')
        preparation_sha = sha(preparation_path)
        plan = preparation.validate_prepared(root, prepared, collect_schema=collect_schema, now=now)
        graph = preflight.render(root);initial = plan['preflight'];releases = initial['releases']
        status_assets = release_status_assets(root, releases)
        images = {name: initial['runtime'][name]['imageId'] for name in ('postgres', 'proxy')}
        native = initial['nativeRegistrationEnabled']
        candidate_graph = preflight.target_graph(graph, images | {'app': releases['candidate']['imageId']}, native)
        fallback_graph = preflight.target_graph(graph, images | {'app': releases['fallback']['imageId']}, native)
        preparation.require(preflight.digest(candidate_graph) == initial['candidateGraphSha256']
            and preflight.digest(fallback_graph) == initial['fallbackGraphSha256'], 'Prepared target graph binding differs')
        web_target(graph)
        migration_environment = candidate_graph['services']['migrate']['environment']
        preparation.require(migration_environment.get('POSTGRES_USER') == 'vzljot_migrator'
            and migration_environment.get('MIGRATION_ONLY') == 'true'
            and migration_environment.get('POSTGRES_URL') == 'jdbc:postgresql://postgres:5432/vzljot_operations'
            and migration_environment.get('POSTGRES_PASSWORD')
            and candidate_graph['services']['migrate'].get('user') in (None, '10001')
            and not any(candidate_graph['services']['migrate'].get(key) for key in
                        ('entrypoint', 'command', 'volumes', 'ports', 'privileged', 'network_mode', 'container_name',
                         'pid', 'ipc', 'devices', 'cap_add', 'external_links', 'extra_hosts')),
            'Prepared migration service role/mode/isolation differs')
        before_mounts = mounts(initial['runtime'])
        overlay = confined(root, root / RELEASE_OVERLAY)
        expected_overlay_sha = initial['configurationFiles'].get(RELEASE_OVERLAY)
        output.mkdir(mode=0o700)
        journal = {'version': 'release-apply-v1', 'status': 'APPLYING', 'stage': 'PRE_SWITCH_HTTPS',
            'project': PROJECT, 'root': str(root), 'prepared': str(prepared.relative_to(root)),
            'preparationSha256': preparation_sha, 'startedAtUtc': now().isoformat(),
            'candidate': releases['candidate'], 'fallback': releases['fallback'], 'proofs': plan['proofs'],
            'productionSchemaBefore': plan['productionSchema'], 'expectedCandidateSchema': plan['candidateSchema'],
            'storageContractSha256': preflight.digest(before_mounts),
            'productionModified': False, 'sourceAccessChanged': False, 'ownershipChanged': False,
            'databaseRestorePerformed': False, 'migrationContainerRemoved': False, 'migrationLogsRetained': False,
            'migrationAttempted': False, 'migrationContractVerified': False}
        started = monotonic();stop_attempted = False;owned_migration = None
        migration_name = 'vzljot-release-migrate-' + uuid.uuid4().hex
        journal['migrationContainerName'] = migration_name
        target = output / 'execution.json'
        def save(): write_report(target, journal)
        def command(arguments, stage, timeout=60, **kwargs):
            journal['stage'] = stage;save()
            with (output / (stage.lower() + '.log')).open('ab') as log:
                os.chmod(log.name, 0o600)
                execute(arguments, timeout=timeout, cleanup_timeout=120, stdout=log, stderr=subprocess.STDOUT, **kwargs)
        def unchanged(expected_graph=None, target_label=None):
            preparation.require(sha(preparation_path) == preparation_sha, 'Release preparation record changed during execution')
            preparation.recheck_files(root, plan)
            files = preflight.configuration_files(root);baseline = initial['configurationFiles']
            preparation.require(files.get(RELEASE_OVERLAY) == expected_overlay_sha, 'Persistent release override changed outside execution')
            preparation.require({key: value for key, value in files.items() if key != RELEASE_OVERLAY} ==
                {key: value for key, value in baseline.items() if key != RELEASE_OVERLAY}, 'Unreviewed production configuration changed')
            preparation.require(preflight.digest(sorted(preflight.full_controls(), key=lambda item: item['installationId'])) ==
                initial['nativeControlSha256'], 'Native ownership/control changed during execution')
            for name, checksum in initial['nativeDecisionFiles'].items():
                preparation.require(sha(regular(confined(root, name))) == checksum, 'Native decisions changed during execution')
            for label, record in releases.items():
                preparation.require(preflight.release(root, record['directory'], candidate=label == 'candidate') == record,
                                    'Retained release changed during execution')
            for name in ('postgres', 'proxy'):
                identity = subprocess.check_output([*compose(root), 'ps', '-aq', name], text=True,
                    stderr=subprocess.DEVNULL, timeout=15).strip()
                preparation.require(re.fullmatch(r'[a-f0-9]{12,64}', identity), 'Dependency container identity is missing')
                record = inspect_container(identity)
                preparation.require(record.get('Id') == initial['runtime'][name]['containerId']
                    and record.get('Image') == initial['runtime'][name]['imageId'], 'Dependency container identities changed')
                current_mounts = sorted((item['Type'], item.get('Name', ''), item['Source'], item['Destination'], item['RW'])
                                       for item in record.get('Mounts', []))
                preparation.require(current_mounts == before_mounts[name], 'Dependency volume identities changed')
                if name == 'postgres':
                    preparation.require(record['State'].get('Running') is True and record['State'].get('Health', {}).get('Status') == 'healthy',
                                        'Production database is no longer healthy')
            if expected_graph == candidate_graph:
                preparation.require(now() <= preparation.timestamp(plan['validUntilUtc']), 'Prepared recovery expired during candidate switch')
            if expected_graph is not None:
                preparation.require(preflight.render(root) == expected_graph, 'Persisted target graph differs from verified configuration')
            if target_label is not None:
                runtime = preflight.running(root, expected_graph['services']['app']['environment'])
                preparation.require(runtime['app']['imageId'] == releases[target_label]['imageId']
                    and all(runtime[name] == initial['runtime'][name] for name in ('postgres', 'proxy')),
                    'Application target or dependency container identities changed')
                actual_mounts = mounts(runtime)
                preparation.require(actual_mounts == before_mounts, 'Production volume/bind identities changed')
                journal[target_label + 'StorageSha256'] = preflight.digest(actual_mounts)
                journal['runtime'] = runtime
        def persist(label):
            nonlocal expected_overlay_sha
            current = sha(regular(overlay)) if overlay.exists() else None
            preparation.require(current == expected_overlay_sha, 'Persistent release override changed before switch')
            override = preflight.override_values(images | {'app': releases[label]['imageId']}, native)
            write_report(overlay, override)
            expected_overlay_sha = sha(overlay)
            preparation.require(preflight.render(root) == (candidate_graph if label == 'candidate' else fallback_graph),
                                'Persistent release override changes unreviewed configuration')
            journal['releaseOverlaySha256'] = sha(overlay);save()
        def ca_copy(label):
            ca = output / (label + '-root.crt')
            command([*compose(root), 'cp', 'proxy:/data/caddy/pki/authorities/local/root.crt', str(ca)], label.upper() + '_CA', 30)
            regular(ca, 64 * 1024);ca.chmod(0o600)
            return ca
        def start_and_verify(label):
            expected = candidate_graph if label == 'candidate' else fallback_graph
            journal['stage'] = label.upper() + '_SWITCH';save();unchanged()
            if label == 'candidate':
                preparation.require(now() <= preparation.timestamp(plan['validUntilUtc']), 'Prepared recovery expired before candidate switch')
            persist(label);unchanged(expected)
            command([*compose(root), 'up', '-d', '--no-deps', '--no-build', '--pull', 'never', '--force-recreate',
                '--wait', '--wait-timeout', '180', 'app'], label.upper() + '_START', 210)
            command([*compose(root), 'start', 'proxy'], label.upper() + '_PROXY_START', 60)
            unchanged(expected, label)
            if status_assets:
                journal['stage'] = label.upper() + '_STATUS_ASSETS';save()
                sync_status_assets(root, status_assets[label])
            ca = ca_copy(label)
            preparation.require(sha(ca) == journal['initialCaSha256'], 'Production HTTPS root changed')
            journal['stage'] = label.upper() + '_HTTPS';save()
            journal[label + 'Https'] = check_web(root, expected, releases[label], ca)
            preparation.require(journal[label + 'Https'].get('result') == 'PASS', 'Production HTTPS verification failed')
            preparation.require(collect_schema(root) == journal['schemaAfterMigration'], 'Production migration contract changed after startup')
            unchanged(expected, label);role_boundary(root)
            journal[label + 'RoleBoundaryChecks'] = 'PASS';save()
        def stopped():
            preparation.require(all(inspect_container(initial['runtime'][name]['containerId'])['State'].get('Running') is False
                                    for name in ('app', 'proxy')), 'Production application/proxy did not stop')
        def actual_services_stopped():
            for name in ('app', 'proxy'):
                identity = subprocess.check_output([*compose(root), 'ps', '-aq', name], text=True,
                    stderr=subprocess.DEVNULL, timeout=15).strip()
                preparation.require(re.fullmatch(r'[a-f0-9]{12,64}', identity), 'Failed service identity is missing')
                record = inspect_container(identity)
                labels = record.get('Config', {}).get('Labels', {})
                preparation.require(labels.get('com.docker.compose.project') == PROJECT
                    and labels.get('com.docker.compose.service') == name and record['State'].get('Running') is False,
                    'Failed target did not stop')
        def remove_migration():
            nonlocal owned_migration
            record = inspect_container(migration_name, absent=True)
            if record is not None:
                identity = migration_guard(record, migration_name, releases['candidate']['imageId'], migration_environment)
                preparation.require(owned_migration in (None, identity), 'Owned migration identity was replaced')
                owned_migration = identity
                journal['migrationContainerId'] = identity;save()
                interrupted = None
                try:
                    command(['docker', 'logs', '--tail', '1000', identity], 'MIGRATION_LOGS', 30)
                    journal['migrationLogsRetained'] = True
                except BaseException as error:
                    journal['migrationLogsRetained'] = False
                    if isinstance(error, (SystemExit, KeyboardInterrupt)): interrupted = error
                finally:
                    command(['docker', 'rm', '-f', identity], 'MIGRATION_CLEANUP', 30)
                    preparation.require(inspect_container(migration_name, absent=True) is None, 'Owned migration container remains')
                if interrupted is not None:
                    journal['migrationContainerRemoved'] = True;save();raise interrupted
            journal['migrationContainerRemoved'] = True;save()
        try:
            save()
            if overlay.exists():
                prior = output / 'previous-compose.release.json';prior.write_bytes(regular(overlay, 64 * 1024).read_bytes());prior.chmod(0o600)
                journal['previousReleaseOverlaySha256'] = sha(prior)
            initial_ca = ca_copy('initial');journal['initialCaSha256'] = sha(initial_ca)
            preparation.require(journal['initialCaSha256'] == plan['webCaRootSha256'],
                                'Current HTTPS trust root differs from verified recovery points')
            journal['initialHttps'] = check_web(root, graph, releases['fallback'], initial_ca)
            preparation.require(journal['initialHttps'].get('result') == 'PASS', 'Pre-switch trusted HTTPS failed')
            # Repeat the complete gate after slower asset probes and immediately before stopping services.
            preparation.require(preparation.validate_prepared(root, prepared, collect_schema=collect_schema, now=now) == plan,
                                'Prepared release changed before stopping production')
            unchanged(graph)
            stop_attempted = True;journal['productionModified'] = True
            command([*compose(root), 'stop', 'proxy', 'app'], 'STOP_FOR_MIGRATION', 90)
            stopped()
            preparation.require(collect_schema(root) == plan['productionSchema'], 'Production schema changed before migration')
            unchanged(graph)
            # The temporary override selects the candidate migrator without persisting a production image switch.
            migration_overlay = output / 'migration-compose.json'
            write_report(migration_overlay, preflight.override_values(images | {'app': releases['candidate']['imageId']}, native))
            preparation.require(preflight.render(root, migration_overlay) == candidate_graph, 'Migration target rendering differs')
            preparation.require(inspect_container(migration_name, absent=True) is None, 'Migration name is already owned')
            journal['migrationAttempted'] = True;save()
            try:
                # The verified override sets pull_policy=never. Compose 2.26 does not accept run --pull.
                command([*compose(root), '-f', str(migration_overlay), '--profile', 'maintenance', 'run', '-d', '--no-deps',
                    '--name', migration_name, 'migrate'], 'MIGRATION_CREATE', 60)
                owned_migration = migration_guard(inspect_container(migration_name), migration_name,
                    releases['candidate']['imageId'], migration_environment)
                journal['migrationContainerId'] = owned_migration;save()
                command(['docker', 'wait', owned_migration], 'MIGRATION_WAIT', 300)
                state = inspect_container(owned_migration)['State']
                preparation.require(state.get('Running') is False and type(state.get('ExitCode')) is int and state['ExitCode'] == 0,
                                    'Production migration process failed')
            except BaseException:
                journal['migrationFailedStage'] = journal['stage'];raise
            finally:
                remove_migration()
                if 'migrationFailedStage' in journal:
                    journal['stage'] = journal['migrationFailedStage'];save()
            journal['stage'] = 'MIGRATION_CONTRACT';save()
            journal['schemaAfterMigration'] = collect_schema(root)
            preparation.require(journal['schemaAfterMigration'] == plan['candidateSchema'], 'Production migration contract differs from tested upgrade')
            journal['migrationContractVerified'] = True
            journal['migration'] = {'result': 'PASS', 'imageId': releases['candidate']['imageId'],
                'role': 'vzljot_migrator', 'containerId': owned_migration, 'containerRemoved': True,
                'schemaSha256': journal['schemaAfterMigration']['sha256']};save()
            with regular(root / 'deploy/sql/postgres-roles.sql').open('rb') as role_sql:
                command([*compose(root), 'exec', '-T', 'postgres', 'psql', '-X', '-q', '-v', 'ON_ERROR_STOP=1',
                    '-U', 'vzljot_app', '-d', 'vzljot_operations'], 'ROLE_BOUNDARIES', 30, stdin=role_sql)
            role_boundary(root);unchanged(graph)
            start_and_verify('candidate')
            journal.update(status='DEPLOYED_VERIFIED', stage='COMPLETE', finalImageId=releases['candidate']['imageId'],
                completedAtUtc=now().isoformat(), elapsedSeconds=round(monotonic()-started, 2))
            save();return journal
        except BaseException:
            journal['failedStage'] = journal['stage'];journal['status'] = 'FAILED_NOT_DEPLOYED' if not stop_attempted else 'FAILED_RECOVERY_REQUIRED'
            journal['failedAtUtc'] = now().isoformat();save()
            if stop_attempted:
                try:
                    command([*compose(root), 'stop', 'proxy', 'app'], 'FAILURE_STOP', 90)
                    # The app may have been recreated by a failed switch. Inspect
                    # the actual service containers rather than its old identity.
                    actual_services_stopped()
                    remove_migration()
                    current = collect_schema(root)
                    preparation.require((journal['migrationAttempted'] is False and current == plan['productionSchema'])
                        or (journal['migrationContractVerified'] is True and current == plan['candidateSchema']),
                        'Migration completion or the resulting database contract is unverified')
                    journal['schemaAfterMigration'] = current
                    unchanged()
                    with regular(root / 'deploy/sql/postgres-roles.sql').open('rb') as role_sql:
                        command([*compose(root), 'exec', '-T', 'postgres', 'psql', '-X', '-q', '-v', 'ON_ERROR_STOP=1',
                            '-U', 'vzljot_app', '-d', 'vzljot_operations'], 'FALLBACK_ROLE_BOUNDARIES', 30, stdin=role_sql)
                    role_boundary(root);start_and_verify('fallback')
                    journal.update(status='FAILED_ROLLED_BACK_VERIFIED', finalImageId=releases['fallback']['imageId'],
                                   fallbackCompletedAtUtc=now().isoformat())
                except BaseException:
                    journal['fallbackFailedStage'] = journal['stage'];journal['status'] = 'FAILED_RECOVERY_REQUIRED'
                    try:
                        command([*compose(root), 'stop', 'proxy', 'app'], 'RECOVERY_REQUIRED_STOP', 90)
                        actual_services_stopped()
                        journal['applicationAndProxyStopped'] = True
                    except BaseException:
                        journal['applicationAndProxyStopped'] = False
            journal['elapsedSeconds'] = round(monotonic()-started, 2);save();raise


def main():
    linux();os.umask(0o077);install_termination_handler()
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--prepared', type=Path, required=True);parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    result = apply(ROOT, args.prepared, args.output)
    print(json.dumps({'status': result['status'], 'finalImageId': result['finalImageId'],
                      'sourceAccessChanged': False, 'ownershipChanged': False}))


if __name__ == '__main__': main()
