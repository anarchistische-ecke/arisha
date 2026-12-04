#!/usr/bin/env python3
"""Prepare and apply a private, source-disabled recovery on an unused Linux Compose project."""
import argparse
from datetime import datetime, timezone
import fcntl
import hashlib
import ipaddress
import json
import os
from pathlib import Path
import platform
import re
import shlex
import shutil
import subprocess
import sys
import tempfile
from time import monotonic

from backup import wait_for_application_health
from recovery_bootstrap import extract_source, private_path, sha
from recovery_bundle import (ARCHITECTURES, copy_private, host_tools, identity_file, linux,
                             load_image, local_engine, regular, validate as validate_bundle)
from recovery_preflight import extract_backup, environment_values
from restore_image import archive_config
from owned_process import install_termination_handler, run_owned
from compose_runtime import compose, RELEASE_OVERLAY

PROJECT = 'vzljot-operations'
DISABLED = ('VZLJOT_SQL_ENABLED', 'VZLJOT_INVENTORY_ENABLED', 'VZLJOT_INVENTORY_SCHEDULE_ENABLED',
            'VZLJOT_PILOT_ENABLED', 'VZLJOT_PILOT_AUTO_REFRESH_ENABLED', 'OUTBOX_DISPATCH_ENABLED',
            'BOOTSTRAP_ADMIN_ENABLED', 'VZLJOT_REASSIGN_WRITE_ENABLED', 'VZLJOT_REASSIGN_CONFIRMATION_ENABLED')
TAG_PREFIX = 'vzljot-recovery-job-'
SCHEDULES = {'backup': '30 3 * * *', 'collect': '* * * * *',
             'monitor': '* * * * *', 'hash': '3 5 * * *', 'status': '* * * * *'}
PLAN = 'artifacts/recovery-install/plan.json'


def write_private(path, value):
    path.parent.mkdir(parents=True, exist_ok=True, mode=0o700)
    path.write_text(value);path.chmod(0o600)


def configured_graph(root):
    return json.loads(subprocess.check_output([*compose(root), '--profile', 'maintenance', 'config', '--format', 'json'],
                      text=True, stderr=subprocess.DEVNULL, timeout=30))


def current_cron():
    result = subprocess.run(['crontab', '-l'], stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True, timeout=15)
    if result.returncode == 0:
        return result.stdout
    if result.returncode == 1 and 'no crontab' in result.stderr.lower():
        return ''
    raise ValueError('Cannot read the target user crontab')


def new_cron(root, previous):
    # Existing project jobs indicate that this is not a clean recovery target.
    markers = (TAG_PREFIX, 'vzljot-operations-monitor', 'vzljot-metrics-collector', 'vzljot-public-status', 'encrypted_backup.py')
    if any(marker in line for line in previous.splitlines() if not line.lstrip().startswith('#') for marker in markers):
        raise ValueError('Existing application schedules require separate operator review')
    if any(ch in str(root) for ch in ('\n', '\r', '\x00')):
        raise ValueError('Invalid recovery root for scheduler')
    prefix = previous if not previous or previous.endswith('\n') else previous + '\n'
    quote = lambda value: shlex.quote(str(value)).replace('%', r'\%')
    prefix += 'SHELL=/bin/sh\nCRON_TZ=Europe/Moscow\n'
    for job, cadence in SCHEDULES.items():
        command = ('umask 077; cd ' + quote(root) + ' && env PATH=' + quote(os.environ.get('PATH', os.defpath)) + ' ' + quote(sys.executable) + ' ' +
                   quote(root / 'tools/operations/recovery_jobs.py') + ' ' + job + ' > ' +
                   quote(root / 'artifacts/operations' / ('recovery-' + job + '.log')) + ' 2>&1')
        prefix += cadence + ' ' + command + ' # ' + TAG_PREFIX + job + '\n'
    return prefix


def host_services():
    for command in ('crontab', 'systemctl', 'timedatectl'):
        if shutil.which(command) is None:
            raise ValueError('Missing recovery service prerequisite: ' + command)
    checks = (['systemctl', 'is-enabled', 'docker'], ['timedatectl', 'show', '--property=Timezone', '--value'])
    values = [subprocess.check_output(command, text=True, stderr=subprocess.DEVNULL, timeout=15).strip() for command in checks]
    if values != ['enabled', 'Europe/Moscow']:
        raise ValueError('Recovery requires Docker enabled at boot and scheduler timezone Europe/Moscow')
    if not any(subprocess.run(['systemctl', 'is-active', service], stdout=subprocess.DEVNULL,
                             stderr=subprocess.DEVNULL, timeout=15).returncode == 0 for service in ('cron', 'crond')):
        raise ValueError('Recovery requires an active cron service')


def unused_project():
    for command in (['docker', 'ps', '-aq'], ['docker', 'volume', 'ls', '-q'], ['docker', 'network', 'ls', '-q']):
        value = subprocess.check_output([*command, '--filter', 'label=com.docker.compose.project=' + PROJECT],
                                        text=True, stderr=subprocess.DEVNULL, timeout=15).strip()
        if value:
            raise ValueError('Recovery target Compose project already has resources')
    names = {'container': [PROJECT + '-' + service + '-1' for service in ('postgres', 'app', 'proxy', 'migrate')],
             'volume': [PROJECT + '_' + name for name in ('postgres-data', 'artifacts', 'caddy-data', 'caddy-config')],
             'network': [PROJECT + '_default']}
    for kind, values in names.items():
        for name in values:
            if subprocess.run(['docker', kind, 'inspect', name], stdout=subprocess.DEVNULL,
                              stderr=subprocess.DEVNULL, timeout=15).returncode == 0:
                raise ValueError('Recovery target has a preexisting resource name')


def disabled_environment(raw, bind_ip):
    address = ipaddress.ip_address(bind_ip)
    if address.version != 4 or address.is_unspecified or address.is_multicast or not (address.is_private or address.is_loopback):
        raise ValueError('Choose an explicit LAN/VPN or loopback IPv4 bind address')
    values = {key: 'false' for key in DISABLED}
    values.update(APP_BIND_IP=str(address), OPERATIONS_ALERT_DESTINATION='DISABLED', OPERATIONS_SAMPLING_ENABLED='true')
    lines = []
    for line in raw.splitlines():
        key = line.partition('=')[0].strip()
        lines.append(key + '=' + values.pop(key) if key in values else line)
    lines += [key + '=' + value for key, value in values.items()]
    return '\n'.join(lines) + '\n'


def graph_guard(graph, root, images, bind_ip):
    if graph.get('name') != PROJECT or set(graph.get('services', {})) != {'postgres', 'migrate', 'app', 'proxy'}:
        raise ValueError('Unexpected recovery Compose project/service graph')
    services = graph['services']
    expected = {'postgres': images['postgres'], 'migrate': images['application'],
                'app': images['application'], 'proxy': images['proxy']}
    for name, image in expected.items():
        service = services[name]
        if (service.get('image') != image or service.get('pull_policy') != 'never' or service.get('privileged')
                or any(service.get(key) for key in ('network_mode', 'pid', 'ipc', 'devices', 'cap_add', 'external_links'))):
            raise ValueError('Recovery service image/pull/privilege contract differs')
        if name != 'proxy' and service.get('ports'):
            raise ValueError('Recovery publishes an internal application/database port')
        if name != 'migrate' and service.get('restart') != 'unless-stopped':
            raise ValueError('Recovery service restart policy differs')
    env = services['app']['environment']
    if any(str(env.get(key, '')).lower() != 'false' for key in DISABLED) or env.get('OPERATIONS_ALERT_DESTINATION') != 'DISABLED':
        raise ValueError('Recovery would enable source registration or external delivery')
    if (services['app'].get('user') not in (None, '10001') or env.get('POSTGRES_USER') != 'vzljot_runtime'
            or env.get('POSTGRES_URL') != 'jdbc:postgresql://postgres:5432/vzljot_operations'
            or str(env.get('SECURE_COOKIE')).lower() != 'true'):
        raise ValueError('Recovery application runtime database/user/cookie contract differs')
    ports = services['proxy'].get('ports', [])
    if (len(ports) != 2 or {(int(port['target']), int(port['published'])) for port in ports} != {(80, 80), (443, 443)}
            or any(port.get('host_ip') != bind_ip or port.get('protocol', 'tcp') != 'tcp' for port in ports)):
        raise ValueError('Recovery proxy binding differs from reviewed target')
    if set(graph.get('volumes', {})) != {'postgres-data', 'artifacts', 'caddy-data', 'caddy-config'}:
        raise ValueError('Recovery volume set differs')
    for name, value in graph['volumes'].items():
        if value.get('external') or value.get('name') != PROJECT + '_' + name:
            raise ValueError('Recovery would reuse an external or differently named volume')
    for value in graph.get('networks', {}).values():
        if value.get('external') or value.get('name') != PROJECT + '_default':
            raise ValueError('Recovery would use a foreign network')
    for service in services.values():
        for mount in service.get('volumes', []):
            if mount['type'] == 'bind':
                path = private_path(mount['source'])
                if not path.is_relative_to(root / 'deploy') or not mount.get('read_only'):
                    raise ValueError('Recovery bind mount escapes private deployment configuration')
            elif mount['type'] != 'volume' or mount.get('source') not in graph['volumes']:
                raise ValueError('Recovery uses an unreviewed volume mount')
    return True


def inventory_files(root):
    excluded = {PLAN, 'artifacts/recovery-install/result.json'}
    result = {}
    for path in root.rglob('*'):
        relative = path.relative_to(root).as_posix()
        if relative.startswith('.git/') or '__pycache__' in path.parts or relative in excluded:
            continue
        if path.is_symlink():
            raise ValueError('Prepared recovery contains a link')
        if path.is_file():
            result[relative] = sha(path)
    return result


def critical_path(name):
    return not ('__pycache__' in Path(name).parts or name.startswith(('.git/', 'artifacts/'))
                or name.startswith('backups/') and not name.startswith('backups/recovery-tools/'))


def critical_files(root):
    result = {}
    for path in root.rglob('*'):
        name = path.relative_to(root).as_posix()
        if not critical_path(name):
            continue
        if path.is_symlink():
            raise ValueError('Recovery runtime configuration contains a link')
        if path.is_file(): result[name] = sha(path)
    return result


def role_boundary(root):
    sql = """SELECT CASE WHEN
        (SELECT count(*) FROM pg_roles WHERE rolname IN ('vzljot_runtime','vzljot_migrator')
            AND NOT rolsuper AND NOT rolcreatedb AND NOT rolcreaterole AND NOT rolreplication AND NOT rolbypassrls)=2
        AND NOT pg_has_role('vzljot_runtime','vzljot_migrator','MEMBER')
        AND NOT has_database_privilege('vzljot_runtime','vzljot_operations','CREATE,TEMP')
        AND NOT has_schema_privilege('vzljot_runtime','public','CREATE')
        AND has_table_privilege('vzljot_runtime','public.change_event','SELECT')
        AND has_table_privilege('vzljot_runtime','public.change_event','INSERT')
        AND NOT has_table_privilege('vzljot_runtime','public.change_event','UPDATE,DELETE,TRUNCATE')
        AND NOT EXISTS(SELECT 1 FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace
            WHERE n.nspname='public' AND c.relname IN ('uute_baseline_import','uute_baseline_import_row',
                'uute_operational_command','issue_comment','issue_transition','issue_command',
                'sheet_shadow_observation','sheet_shadow_resolution')
            AND (NOT has_table_privilege('vzljot_runtime',c.oid,'SELECT')
                OR NOT has_table_privilege('vzljot_runtime',c.oid,'INSERT')
                OR has_table_privilege('vzljot_runtime',c.oid,'UPDATE,DELETE,TRUNCATE')))
        AND NOT EXISTS(SELECT 1 FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace
            WHERE n.nspname='public' AND c.relname IN ('issue','sheet_shadow_checkpoint')
            AND (NOT has_table_privilege('vzljot_runtime',c.oid,'SELECT')
                 OR NOT has_table_privilege('vzljot_runtime',c.oid,'INSERT')
                 OR NOT has_table_privilege('vzljot_runtime',c.oid,'UPDATE')
                 OR has_table_privilege('vzljot_runtime',c.oid,'DELETE,TRUNCATE')))
        AND NOT has_table_privilege('vzljot_runtime','public.flyway_schema_history','SELECT,INSERT,UPDATE,DELETE,TRUNCATE')
        THEN 'PASS' ELSE 'FAIL' END;"""
    value = subprocess.check_output([*compose(root), 'exec', '-T', 'postgres', 'psql', '-X', '-At',
                    '-v', 'ON_ERROR_STOP=1', '-U', 'vzljot_app', '-d', 'vzljot_operations'],
                    input=sql, text=True, stderr=subprocess.DEVNULL, timeout=15).strip()
    if value != 'PASS':
        raise ValueError('Recovered database role boundaries failed')


def application_user(bundle):
    config, _ = archive_config(bundle / 'images/application.tar')
    if config.get('config', {}).get('User') != '10001':
        raise ValueError('Recovery installation requires the application image UID 10001')


def prepare(bundle, identity, recipient, target, bind_ip):
    linux();host_tools();local_engine();host_services();unused_project()
    bundle = private_path(bundle);target = private_path(target)
    if target.exists() or target.is_relative_to(bundle):
        raise ValueError('Choose a fresh Linux installation directory outside the bundle')
    manifest = validate_bundle(bundle);application_user(bundle)
    identity = identity_file(identity);recipient = regular(recipient, 64 * 1024)
    if platform.machine() != ARCHITECTURES[manifest['images']['application']['architecture']][0]:
        raise ValueError('Recovery installation architecture differs from host')
    previous = current_cron();new_cron(target, previous)
    target.parent.mkdir(parents=True, exist_ok=True, mode=0o700)
    with tempfile.TemporaryDirectory(prefix='.recovery-install-prepare-', dir=target.parent) as temporary:
        private = Path(temporary);decrypted = private / 'backup.tar.gz'
        run_owned([str(bundle / 'bin/age'), '--decrypt', '--identity', str(identity), '--output', str(decrypted),
                   str(bundle / 'backup' / manifest['recoveryPoint'])], timeout=120,
                  stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        contents = private / 'contents';contents.mkdir(mode=0o700)
        restored, preflight = extract_backup(decrypted, contents, require_https=True)
        if preflight['image'] != manifest['backupImageId']:
            raise ValueError('Recovery installation backup image differs')
        sample = private / 'pair-check';sample.write_bytes(b'SYNTHETIC RECOVERY KEY PAIR PREFLIGHT')
        encrypted = private / 'pair-check.age';plain = private / 'pair-check.dec'
        run_owned([str(bundle / 'bin/age'), '--encrypt', '--recipients-file', str(recipient), '--output', str(encrypted), str(sample)],
                  timeout=15, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        run_owned([str(bundle / 'bin/age'), '--decrypt', '--identity', str(identity), '--output', str(plain), str(encrypted)],
                  timeout=15, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        if plain.read_bytes() != sample.read_bytes():
            raise ValueError('Recovery recipient/identity pair differs')
        # Reserve the exact final root before Compose resolves bind paths into the plan.
        target.mkdir(mode=0o700)
        try:
            extract_source(bundle / 'source/source.tar.gz', target)
            config = restored / 'configuration'
            write_private(target / '.env.production', disabled_environment((config / '.env.production').read_text(), bind_ip))
            tested_roles = (target / 'deploy/sql/postgres-roles.sql').read_bytes()
            shutil.copytree(config, target / 'backups/recovered-configuration')
            shutil.copytree(config / 'deploy', target / 'deploy', dirs_exist_ok=True)
            # Preserve the recovered file in recovered-configuration, but never
            # let a prior release overlay supersede this source-disabled recovery.
            (target / RELEASE_OVERLAY).unlink(missing_ok=True)
            (target / 'deploy/sql/postgres-roles.sql').write_bytes(tested_roles)
            for path in (target / 'backups/recovered-configuration').rglob('*'):
                path.chmod(0o700 if path.is_dir() else 0o600)
            # Source TLS material is retained privately; source activation/access review is separate.
            certs = target / 'deploy/certs'
            if certs.exists():
                certs.chmod(0o700)
                for path in certs.rglob('*'):
                    path.chmod(0o700 if path.is_dir() else 0o600)
            copy_private(bundle / 'bin/age', target / 'backups/recovery-tools/age', executable=True)
            copy_private(recipient, target / 'backups/recovery-tools/recipients.txt')
            copy_private(restored / 'caddy-data/caddy/pki/authorities/local/root.crt',
                         target / 'backups/recovery-tools/root.crt')
            for path in (bundle / 'backup').iterdir(): copy_private(path, target / 'backups/encrypted' / path.name)
            write_private(target / 'backups/recovery-tools/settings.json', json.dumps({'version': 'recovery-jobs-v1',
                'identityFile': str(identity)}) + '\n')
            ids = {name: value['configImageId'] for name, value in manifest['images'].items()}
            override = {'name': PROJECT, 'services': {name: {'image': ids['application'] if name in ('app', 'migrate') else ids[name],
                        'pull_policy': 'never'} for name in ('postgres', 'migrate', 'app', 'proxy')}}
            override['services']['app']['environment'] = {key: 'false' for key in DISABLED}
            override['services']['app']['environment']['OPERATIONS_ALERT_DESTINATION'] = 'DISABLED'
            write_private(target / 'deploy/compose.homeserver.yml', json.dumps(override, indent=2) + '\n')
            graph = configured_graph(target)
            graph_guard(graph, target, ids, bind_ip)
            (target / 'artifacts/operations').mkdir(parents=True, exist_ok=True, mode=0o700)
            write_private(target / 'artifacts/recovery-install/managed-cron.txt', new_cron(target, previous))
            plan = {'version': 'recovery-install-v1', 'status': 'PREPARED_NOT_STARTED', 'project': PROJECT,
                    'target': str(target), 'bundle': str(bundle), 'bundleManifestSha256': sha(bundle / 'bundle.json'),
                    'toolsSourceCommit': manifest['toolsSourceCommit'], 'recoveryPoint': manifest['recoveryPoint'],
                    'identityFile': str(identity), 'bindIp': bind_ip, 'images': ids, 'nativeActivationAllowed': False,
                    'webCaRootSha256': sha(target / 'backups/recovery-tools/root.crt'),
                    'originalCrontabSha256': hashlib.sha256(previous.encode()).hexdigest(),
                    'createdAtUtc': datetime.now(timezone.utc).isoformat(), 'files': inventory_files(target)}
            write_private(target / PLAN, json.dumps(plan, indent=2) + '\n')
        except BaseException:
            shutil.rmtree(target);raise
    return {'status': plan['status'], 'toolsSourceCommit': plan['toolsSourceCommit'], 'sourceAccessEnabled': False}


def prepared_plan(target):
    target = private_path(target);path = regular(target / PLAN, 16 * 1024 * 1024)
    plan = json.loads(path.read_bytes())
    if (plan.get('version') != 'recovery-install-v1' or plan.get('status') != 'PREPARED_NOT_STARTED'
            or plan.get('target') != str(target) or plan.get('project') != PROJECT or plan.get('nativeActivationAllowed') is not False
            or plan.get('files') != inventory_files(target)):
        raise ValueError('Prepared recovery plan/files differ')
    bundle = private_path(plan['bundle']);manifest = validate_bundle(bundle)
    if sha(bundle / 'bundle.json') != plan['bundleManifestSha256'] or manifest['toolsSourceCommit'] != plan['toolsSourceCommit']:
        raise ValueError('Prepared recovery bundle changed')
    identity_file(plan['identityFile'])
    return plan, manifest


def apply(target):
    linux();host_tools();local_engine();host_services()
    target = private_path(target);plan, manifest = prepared_plan(target)
    application_user(Path(plan['bundle']))
    if (target / 'artifacts/recovery-install/result.json').exists():
        raise ValueError('Recovery installation attempt already retained')
    unused_project()
    previous = current_cron()
    if hashlib.sha256(previous.encode()).hexdigest() != plan['originalCrontabSha256']:
        raise ValueError('Target user schedules changed after preparation')
    generated = (target / 'artifacts/recovery-install/managed-cron.txt').read_text()
    if generated != new_cron(target, previous):
        raise ValueError('Managed recovery schedules differ')
    graph = configured_graph(target)
    graph_guard(graph, target, plan['images'], plan['bindIp'])
    frozen_runtime = {name: value for name, value in plan['files'].items() if critical_path(name)}
    if critical_files(target) != frozen_runtime:
        raise ValueError('Recovered runtime configuration changed after plan validation')
    result = {'scope': 'NEW_HOST_RECOVERY_INSTALLATION', 'result': 'FAIL', 'stage': 'PREFLIGHT',
              'toolsSourceCommit': plan['toolsSourceCommit'], 'sourceAccessEnabled': False, 'schedulesInstalled': False}
    started = monotonic();bundle = Path(plan['bundle']);resources_started = False
    with (target / 'artifacts/recovery-install/.apply.lock').open('a') as lock:
        fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        try:
            loaded = {name: load_image(bundle / ('images/' + name + '.tar'), record) for name, record in manifest['images'].items()}
            # IDs can differ across Docker storage backends; resolve the reviewed image bodies to actual loaded IDs.
            if loaded != plan['images']:
                override = json.loads((target / 'deploy/compose.homeserver.yml').read_text())
                for name, service in override['services'].items():
                    service['image'] = loaded['application'] if name in ('app', 'migrate') else loaded[name]
                write_private(target / 'deploy/compose.homeserver.yml', json.dumps(override, indent=2) + '\n')
                frozen_runtime['deploy/compose.homeserver.yml'] = sha(target / 'deploy/compose.homeserver.yml')
            graph = configured_graph(target)
            graph_guard(graph, target, loaded, plan['bindIp']);unused_project()
            def unchanged_runtime():
                if critical_files(target) != frozen_runtime:
                    raise ValueError('Recovered runtime configuration changed during installation')
            with tempfile.TemporaryDirectory(prefix='recovery-install-data-', dir=target / 'backups') as temporary:
                private = Path(temporary);decrypted = private / 'backup.tar.gz'
                run_owned([str(target / 'backups/recovery-tools/age'), '--decrypt', '--identity', plan['identityFile'],
                           '--output', str(decrypted), str(bundle / 'backup' / manifest['recoveryPoint'])], timeout=120,
                          stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
                contents = private / 'contents';contents.mkdir(mode=0o700)
                restored, preflight = extract_backup(decrypted, contents, require_https=True)
                if preflight['image'] != manifest['backupImageId']:
                    raise ValueError('Recovery application differs from decrypted backup')
                unchanged_runtime()
                resources_started = True
                run_owned([*compose(target), 'up', '-d', '--no-build', '--pull', 'never', '--wait', '--wait-timeout', '180', 'postgres'],
                          timeout=210, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
                result['stage'] = 'POSTGRES_STARTED'
                with (restored / 'postgres.dump').open('rb') as dump:
                    run_owned([*compose(target), 'exec', '-T', 'postgres', 'pg_restore', '-U', 'vzljot_app', '-d',
                               'vzljot_operations', '--no-owner', '--no-acl', '--exit-on-error', '--single-transaction'], stdin=dump,
                              stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, timeout=300)
                run_owned([sys.executable, str(target / 'tools/operations/provision_roles.py')], timeout=60,
                          stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
                role_boundary(target)
                result['stage'] = 'DATABASE_ROLES_RESTORED'
                run_owned([*compose(target), 'create', '--no-build', 'app', 'proxy'], timeout=60,
                          stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
                run_owned([*compose(target), 'cp', str(restored / 'artifacts') + '/.', 'app:/app/artifacts'], timeout=120,
                          stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
                run_owned([*compose(target), 'cp', str(restored / 'caddy-data') + '/.', 'proxy:/data'], timeout=120,
                          stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
                run_owned(['docker', 'run', '--pull=never', '--rm', '--network', 'none', '--user', '0',
                           '-v', PROJECT + '_artifacts:/data', '--entrypoint', 'sh', loaded['application'],
                           '-c', 'chown -R 10001 /data'], timeout=60, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
            unchanged_runtime()
            app_id = subprocess.check_output([*compose(target), 'ps', '--all', '-q', 'app'],
                                             text=True, stderr=subprocess.DEVNULL, timeout=15).strip()
            if not re.fullmatch(r'[0-9a-f]{64}', app_id):
                raise ValueError('Recovered application container was not created')
            run_owned([*compose(target), 'start', 'app'], timeout=60,
                      stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
            wait_for_application_health(app_id)
            run_owned([*compose(target), 'start', 'proxy'], timeout=60,
                      stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
            result['stage'] = 'SERVICES_STARTED'
            health = subprocess.check_output([*compose(target), 'ps', '--format', 'json'], text=True,
                                              stderr=subprocess.DEVNULL, timeout=15)
            rows = json.loads(health) if health.strip().startswith('[') else [json.loads(line) for line in health.splitlines() if line.strip()]
            states = {row['Service']: row for row in rows}
            if any(states.get(name, {}).get('State') != 'running' for name in ('postgres', 'app', 'proxy')) or any(
                    states[name].get('Health') != 'healthy' for name in ('postgres', 'app')):
                raise ValueError('Recovered service health did not pass')
            ca = target / 'backups/recovery-install-root.crt'
            run_owned([*compose(target), 'cp', 'proxy:/data/caddy/pki/authorities/local/root.crt', str(ca)],
                      timeout=15, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
            if sha(ca) != plan['webCaRootSha256']:
                raise ValueError('Recovered HTTPS root differs from retained client trust')
            hostname = environment_values(target / '.env.production')['APP_HOSTNAME']
            raw = subprocess.check_output(['curl', '--silent', '--show-error', '--noproxy', '*', '--max-time', '15',
                '--cacert', str(ca), '--resolve', hostname + ':443:' + plan['bindIp'],
                'https://' + hostname + '/api/v1/session'], stderr=subprocess.DEVNULL, timeout=20)
            if json.loads(raw).get('authenticated') is not False:
                raise ValueError('Recovered trusted HTTPS session probe failed')
            result['stage'] = 'HTTPS_VERIFIED'
            # New host receives a consistent verified backup before its scheduled jobs are activated.
            run_owned([sys.executable, str(target / 'tools/operations/recovery_jobs.py'), 'backup'], timeout=1200,
                      stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
            run_owned([sys.executable, str(target / 'tools/operations/recovery_jobs.py'), 'collect'], timeout=60,
                      stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
            run_owned([sys.executable, str(target / 'tools/operations/recovery_jobs.py'), 'status'], timeout=60,
                      stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
            run_owned([sys.executable, str(target / 'tools/operations/recovery_jobs.py'), 'hash'], timeout=60,
                      stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
            unchanged_runtime()
            if validate_bundle(bundle) != manifest:
                raise ValueError('Recovery bundle changed during installation')
            host_services()
            if current_cron() != previous:
                raise ValueError('Target schedules changed during installation')
            result['schedulesInstallationAttempted'] = True
            subprocess.run(['crontab', '-'], input=generated, text=True, check=True,
                           stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, timeout=15)
            result['schedulesInstalled'] = True
            if current_cron() != generated:
                raise ValueError('Installed recovery schedules differ')
            result.update(result='PASS', stage='COMPLETE', loadedImages=loaded,
                          schedulerTimezone='Europe/Moscow', dockerBootEnabled=True)
        except BaseException as error:
            result['failureType'] = type(error).__name__
            if result.get('schedulesInstallationAttempted'):
                try:
                    if current_cron() == generated:
                        subprocess.run(['crontab', '-'], input=previous, text=True, check=True, timeout=15,
                                       stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
                        result['schedulesRolledBack'] = current_cron() == previous
                    else:
                        result['schedulesRollbackRefused'] = True
                except BaseException:
                    result['scheduleCleanupFailed'] = True
            if resources_started:
                # Keep recovered data volumes for diagnosis. This project was proven absent before start.
                try:
                    result['servicesStopped'] = subprocess.run([*compose(target), 'stop', '--timeout', '10'],
                        stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, timeout=30).returncode == 0
                except BaseException:
                    result['servicesStopped'] = False
            raise
        finally:
            result['elapsedSeconds'] = round(monotonic() - started, 2)
            write_private(target / 'artifacts/recovery-install/result.json', json.dumps(result, indent=2) + '\n')
    return result


def main():
    linux();os.umask(0o077);install_termination_handler()
    parser = argparse.ArgumentParser(description=__doc__);commands = parser.add_subparsers(dest='command', required=True)
    prep = commands.add_parser('prepare')
    for name in ('bundle', 'identity-file', 'recipient-file', 'target'):
        prep.add_argument('--' + name, type=Path, required=True)
    prep.add_argument('--bind-ip', required=True)
    install = commands.add_parser('apply');install.add_argument('--target', type=Path, required=True)
    args = parser.parse_args()
    if args.command == 'prepare':
        result = prepare(args.bundle, args.identity_file, args.recipient_file, args.target, args.bind_ip)
    else: result = apply(args.target)
    print(json.dumps(result))


if __name__ == '__main__': main()
