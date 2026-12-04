import copy
import json
from pathlib import Path
import shutil
import subprocess
import sys
import unittest
import io
import tarfile
from unittest.mock import patch

import backup
import recovery_install as install
import recovery_jobs as jobs
import recovery_bootstrap as bootstrap
import test_recovery_bundle as bundle_fixtures


class RecoveryInstallTest(unittest.TestCase):
    app_container = '0123456789abcdef' * 4

    def setUp(self):
        self.fixture = bundle_fixtures.RecoveryBundleTest();self.fixture.setUp()
        self.addCleanup(self.fixture.doCleanups);self.addCleanup(patch.stopall)
        self.fixture.pack();self.root = self.fixture.root
        self.bundle = self.fixture.output;self.identity = self.fixture.identity
        self.recipient = self.root / 'recipients.txt';self.recipient.write_text('SYNTHETIC RECIPIENT STUB')
        self.target = self.root / 'restored-application';self.commands = [];self.cron = '# Keep unrelated work\n0 2 * * * /synthetic/unrelated-job\n'
        self.inspect_statuses = iter(['healthy'])
        self.initial_cron = self.cron;self.bad_ca = False;self.fail_command = None;self.graph_change = None;self.graph_commands = []
        patch.object(install, 'host_tools').start();patch.object(install, 'local_engine').start()
        patch.object(install, 'host_services').start();patch.object(install, 'unused_project').start()
        patch.object(install, 'current_cron', side_effect=lambda: self.cron).start()
        patch.object(install.platform, 'machine', return_value='x86_64').start()
        patch.object(install, 'run_owned', side_effect=self.run_owned).start()
        patch.object(install.subprocess, 'check_output', side_effect=self.check_output).start()
        patch.object(install.subprocess, 'run', side_effect=self.subprocess_run).start()

    def graph(self, root):
        ids = json.loads((root / 'deploy/compose.homeserver.yml').read_text())['services']
        env = {key: 'false' for key in install.DISABLED}
        env.update(OPERATIONS_ALERT_DESTINATION='DISABLED', POSTGRES_USER='vzljot_runtime',
                   POSTGRES_URL='jdbc:postgresql://postgres:5432/vzljot_operations', SECURE_COOKIE='true')
        services = {name: {'image': ids[name]['image'], 'pull_policy': 'never',
                          'restart': 'no' if name == 'migrate' else 'unless-stopped', 'environment': {}}
                    for name in ('postgres', 'migrate', 'app', 'proxy')}
        services['app']['environment'] = env
        services['app']['volumes'] = [{'type': 'volume', 'source': 'artifacts', 'target': '/app/artifacts'},
            {'type': 'bind', 'source': str(root / 'deploy/certs'), 'read_only': True, 'target': '/app/certs'}]
        services['proxy']['ports'] = [{'host_ip': '127.0.0.1', 'target': port, 'published': str(port), 'protocol': 'tcp'}
                                      for port in (80, 443)]
        result = {'name': install.PROJECT, 'services': services,
                  'volumes': {name: {'name': install.PROJECT + '_' + name} for name in
                              ('postgres-data', 'artifacts', 'caddy-data', 'caddy-config')},
                  'networks': {'default': {'name': install.PROJECT + '_default'}}}
        if self.graph_change: self.graph_change(result)
        return result

    def check_output(self, command, **kwargs):
        if command[:2] == ['docker', 'compose']:
            root = Path(command[command.index('--env-file') + 1]).parent
            if 'config' in command:
                self.graph_commands.append(command);return json.dumps(self.graph(root))
            if command[-4:] == ['ps', '--all', '-q', 'app']:
                return self.app_container + '\n'
            if 'ps' in command:
                return json.dumps([{'Service': name, 'State': 'running', 'Health': 'healthy' if name != 'proxy' else ''}
                                   for name in ('postgres', 'app', 'proxy')])
            if 'psql' in command: return 'PASS\n'
        if command[:2] == ['docker', 'inspect'] and command[-1] == self.app_container:
            status = next(self.inspect_statuses)
            self.commands.append(['health', command[-1], status])
            return status + '\n'
        if command[0] == 'curl': return b'{"authenticated":false}'
        return self.fixture.check_output(command, **kwargs)

    def subprocess_run(self, command, **kwargs):
        if command == ['crontab', '-']:
            self.cron = kwargs['input'];return subprocess.CompletedProcess(command, 0)
        if command[:2] == ['docker', 'compose'] and 'stop' in command:
            self.commands.append(command);return subprocess.CompletedProcess(command, 0)
        return self.fixture.subprocess_run(command, **kwargs)

    def run_owned(self, command, **kwargs):
        self.commands.append(command)
        if self.fail_command and self.fail_command(command):
            raise RuntimeError('SYNTHETIC INSTALLATION FAILURE')
        if '--encrypt' in command:
            shutil.copyfile(command[-1], command[command.index('--output') + 1]);return
        if '--decrypt' in command:
            output = command[command.index('--output') + 1]
            shutil.copyfile(command[-1] if command[-1].endswith('pair-check.age') else self.fixture.plaintext, output);return
        if command[:2] == ['docker', 'compose']:
            if 'cp' in command and command[-2] == 'proxy:/data/caddy/pki/authorities/local/root.crt':
                if self.bad_ca: Path(command[-1]).write_bytes(b'SYNTHETIC DIFFERENT CA')
                else: shutil.copyfile(self.target / 'backups/recovery-tools/root.crt', command[-1])
            return
        if command[0] == sys.executable: return
        if command[:2] == ['docker', 'run']: return
        raise AssertionError('Unexpected synthetic install command')

    def prepare(self):
        return install.prepare(self.bundle, self.identity, self.recipient, self.target, '127.0.0.1')

    def test_preparation_is_reviewable_private_source_disabled_and_has_no_runtime_start(self):
        result = self.prepare();plan, _ = install.prepared_plan(self.target)
        self.assertEqual('PREPARED_NOT_STARTED', result['status'])
        self.assertFalse(result['sourceAccessEnabled']);self.assertFalse(plan['nativeActivationAllowed'])
        env = install.environment_values(self.target / '.env.production')
        self.assertTrue(all(env[key] == 'false' for key in install.DISABLED))
        self.assertEqual('DISABLED', env['OPERATIONS_ALERT_DESTINATION'])
        self.assertEqual(0o600, (self.target / '.env.production').stat().st_mode & 0o777)
        self.assertEqual(0o700, self.target.stat().st_mode & 0o777)
        self.assertEqual((self.root / 'deploy/sql/postgres-roles.sql').read_bytes(),
                         (self.target / 'deploy/sql/postgres-roles.sql').read_bytes())
        self.assertFalse(any(command[:2] == ['docker', 'compose'] for command in self.commands))
        self.assertTrue(self.graph_commands)

    def test_previous_release_override_is_retained_for_reference_but_cannot_override_disabled_recovery(self):
        with tarfile.open(self.fixture.plaintext, 'r:gz') as archive:
            members = {item.name:archive.extractfile(item).read() for item in archive.getmembers() if item.isfile()}
        relative = install.RELEASE_OVERLAY
        value = b'{"services":{"app":{"image":"UNREVIEWED_PRIOR_IMAGE","environment":{"VZLJOT_SQL_ENABLED":"true"}}}}'
        members['backup/configuration/'+relative] = value
        manifest = json.loads(members['backup/manifest.json'])
        manifest['files']['configuration/'+relative] = install.hashlib.sha256(value).hexdigest()
        members['backup/manifest.json'] = json.dumps(manifest).encode()
        with tarfile.open(self.fixture.plaintext,'w:gz') as archive:
            for name,content in members.items():
                item = tarfile.TarInfo(name);item.size=len(content);archive.addfile(item,io.BytesIO(content))
        self.prepare()
        self.assertFalse((self.target/relative).exists())
        self.assertEqual(value,(self.target/'backups/recovered-configuration'/relative).read_bytes())
        self.assertTrue(all(self.graph(self.target)['services']['app']['environment'][key]=='false' for key in install.DISABLED))
        self.assertTrue(all(command[command.index('--profile') + 1] == 'maintenance' for command in self.graph_commands))
        self.assertFalse(list(self.target.parent.glob('.recovery-install-prepare-*')))
        self.assertFalse(list(self.target.rglob('postgres.dump')))
        self.assertFalse(any('SYNTHETIC_PRIVATE_IDENTITY_SENTINEL' in path.read_text(errors='ignore')
                             for path in self.target.rglob('*') if path.is_file()))

    def test_successful_stubbed_install_provisions_restores_then_installs_schedules(self):
        self.prepare();result = install.apply(self.target)
        self.assertEqual('PASS', result['result']);self.assertEqual('COMPLETE', result['stage'])
        self.assertTrue(result['schedulesInstalled']);self.assertFalse(result['sourceAccessEnabled'])
        self.assertIn(self.initial_cron, self.cron)
        self.assertEqual(5, self.cron.count(install.TAG_PREFIX))
        self.assertIn("vzljot-recovery-job-status", self.cron)
        self.assertTrue(any('--single-transaction' in command for command in self.commands))
        self.assertTrue(any(command[0] == sys.executable and command[1].endswith('/provision_roles.py') for command in self.commands))
        self.assertTrue(any(command[-1] == 'backup' for command in self.commands))
        for command in self.commands:
            if command[:2] == ['docker', 'compose']: self.assertIn('--project-name', command)
        self.assertFalse(list((self.target / 'backups').glob('recovery-install-data-*')))
        self.assertEqual(0o600, (self.target / 'artifacts/recovery-install/result.json').stat().st_mode & 0o777)

    def test_startup_waits_through_transient_unhealthy_state_before_starting_proxy(self):
        self.prepare()
        self.inspect_statuses = iter(['unhealthy', 'pending', 'starting', 'healthy'])
        with patch.object(backup.time, 'sleep'):
            result = install.apply(self.target)
        events = [command for command in self.commands
                  if command[0] == 'health' or command[-2:] in (['start', 'app'], ['start', 'proxy'])]
        self.assertEqual('PASS', result['result'])
        self.assertEqual([
            ['start', 'app'],
            *[[self.app_container, status] for status in ('unhealthy', 'pending', 'starting', 'healthy')],
            ['start', 'proxy'],
        ], [event[-2:] for event in events])

    def test_health_timeout_stops_project_without_starting_proxy_or_schedules(self):
        self.prepare()
        self.inspect_statuses = iter(['pending'])
        with patch.object(backup.time, 'monotonic', side_effect=[0, 0, 181]), \
             patch.object(backup.time, 'sleep'):
            with self.assertRaisesRegex(RuntimeError, 'did not recover to healthy'):
                install.apply(self.target)
        report = json.loads((self.target / 'artifacts/recovery-install/result.json').read_text())
        self.assertEqual('FAIL', report['result'])
        self.assertEqual('DATABASE_ROLES_RESTORED', report['stage'])
        self.assertTrue(report['servicesStopped'])
        self.assertFalse(any(command[-2:] == ['start', 'proxy'] for command in self.commands))
        self.assertEqual(self.initial_cron, self.cron)

    def test_changed_files_plan_or_bundle_prevent_activation(self):
        self.prepare();path = self.target / '.env.production';original = path.read_bytes();path.write_bytes(original + b'CHANGED=true\n')
        with self.assertRaisesRegex(ValueError, 'plan/files'): install.apply(self.target)
        self.assertEqual([], self.fixture.load_calls)
        path.write_bytes(original)
        metadata = self.target / install.PLAN;plan = json.loads(metadata.read_bytes());plan['nativeActivationAllowed'] = True
        metadata.write_text(json.dumps(plan))
        with self.assertRaisesRegex(ValueError, 'plan/files'): install.apply(self.target)

    def test_python_cache_does_not_invalidate_a_prepared_runtime(self):
        self.prepare();cache = self.target / 'tools/operations/__pycache__';cache.mkdir()
        (cache / 'synthetic.pyc').write_bytes(b'SYNTHETIC CACHE')
        install.prepared_plan(self.target)

    def test_changed_cron_blocks_before_image_loading(self):
        self.prepare();self.cron += '1 1 * * * /synthetic/new-job\n'
        with self.assertRaisesRegex(ValueError, 'schedules changed'): install.apply(self.target)
        self.assertEqual([], self.fixture.load_calls)

    def test_existing_root_and_project_are_refused_without_overwrite(self):
        self.target.mkdir();(self.target / 'keep').write_text('retained')
        with self.assertRaisesRegex(ValueError, 'fresh'): self.prepare()
        self.assertEqual('retained', (self.target / 'keep').read_text())
        shutil.rmtree(self.target)
        with patch.object(install, 'unused_project', side_effect=ValueError('existing project')):
            with self.assertRaisesRegex(ValueError, 'existing project'): self.prepare()
        self.assertFalse(self.target.exists())

    def test_recipient_mismatch_leaves_no_prepared_directory_or_plaintext(self):
        original = self.run_owned
        def mismatch(command, **kwargs):
            original(command, **kwargs)
            if command[-1].endswith('pair-check.age'):
                Path(command[command.index('--output') + 1]).write_bytes(b'SYNTHETIC WRONG IDENTITY')
        with patch.object(install, 'run_owned', side_effect=mismatch):
            with self.assertRaisesRegex(ValueError, 'pair differs'): self.prepare()
        self.assertFalse(self.target.exists());self.assertFalse(list(self.target.parent.glob('.recovery-install-prepare-*')))

    def test_unsafe_graph_refuses_preparation_and_removes_private_stage(self):
        self.graph_change = lambda graph: graph['services']['app']['environment'].update(VZLJOT_SQL_ENABLED='true')
        with self.assertRaisesRegex(ValueError, 'enable source'): self.prepare()
        self.assertFalse(self.target.exists())

    def test_database_failure_stops_only_new_project_and_keeps_report_without_dump(self):
        self.prepare();self.fail_command = lambda command: 'pg_restore' in command
        with self.assertRaises(RuntimeError): install.apply(self.target)
        report = json.loads((self.target / 'artifacts/recovery-install/result.json').read_text())
        self.assertEqual('FAIL', report['result']);self.assertEqual('POSTGRES_STARTED', report['stage'])
        self.assertTrue(report['servicesStopped']);self.assertFalse(report['schedulesInstalled'])
        self.assertEqual(self.initial_cron, self.cron)
        self.assertFalse(list((self.target / 'backups').glob('recovery-install-data-*')))
        self.assertFalse(any('down' in command or '-v' in command and 'down' in command for command in self.commands))

    def test_replaced_ca_refuses_https_and_scheduling(self):
        self.prepare();self.bad_ca = True
        with self.assertRaisesRegex(ValueError, 'retained client trust'): install.apply(self.target)
        self.assertEqual(self.initial_cron, self.cron)
        report = json.loads((self.target / 'artifacts/recovery-install/result.json').read_text())
        self.assertFalse(report['schedulesInstalled']);self.assertEqual('FAIL', report['result'])

    def test_failed_role_boundaries_stop_before_application_start(self):
        self.prepare();original = self.check_output
        def failed(command, **kwargs):
            return 'FAIL\n' if 'psql' in command else original(command, **kwargs)
        with patch.object(install.subprocess, 'check_output', side_effect=failed):
            with self.assertRaisesRegex(ValueError, 'role boundaries'): install.apply(self.target)
        self.assertFalse(any('up' in command and command[-1] == 'proxy' for command in self.commands))

    def test_runtime_change_during_role_provision_refuses_application_start(self):
        self.prepare();original = self.run_owned
        def mutate(command, **kwargs):
            original(command, **kwargs)
            if command[0] == sys.executable and command[1].endswith('provision_roles.py'):
                with (self.target / '.env.production').open('a') as stream: stream.write('CHANGED=true\n')
        with patch.object(install, 'run_owned', side_effect=mutate):
            with self.assertRaisesRegex(ValueError, 'configuration changed'): install.apply(self.target)
        self.assertEqual(self.initial_cron, self.cron)

    def test_scheduler_failure_after_write_restores_unrelated_cron_and_stops_services(self):
        self.prepare();original = self.subprocess_run
        def interrupted(command, **kwargs):
            result = original(command, **kwargs)
            if command == ['crontab', '-'] and install.TAG_PREFIX in kwargs['input']:
                raise subprocess.TimeoutExpired(command, 15)
            return result
        with patch.object(install.subprocess, 'run', side_effect=interrupted):
            with self.assertRaises(subprocess.TimeoutExpired): install.apply(self.target)
        report = json.loads((self.target / 'artifacts/recovery-install/result.json').read_text())
        self.assertTrue(report['schedulesRolledBack']);self.assertTrue(report['servicesStopped'])
        self.assertEqual(self.initial_cron, self.cron)

    def test_scheduler_failure_preserves_intervening_operator_changes(self):
        self.prepare();original = self.subprocess_run
        def intervening(command, **kwargs):
            result = original(command, **kwargs)
            if command == ['crontab', '-'] and install.TAG_PREFIX in kwargs['input']:
                self.cron += '# SYNTHETIC INTERVENING OPERATOR CHANGE\n'
                raise RuntimeError('SYNTHETIC SCHEDULER FAILURE')
            return result
        with patch.object(install.subprocess, 'run', side_effect=intervening):
            with self.assertRaises(RuntimeError): install.apply(self.target)
        report = json.loads((self.target / 'artifacts/recovery-install/result.json').read_text())
        self.assertTrue(report['schedulesRollbackRefused']);self.assertTrue(report['servicesStopped'])
        self.assertIn('INTERVENING OPERATOR CHANGE', self.cron)

    def test_cron_renderer_preserves_unrelated_lines_handles_percent_and_refuses_existing_jobs(self):
        root = Path('/synthetic/path with % and space')
        rendered = install.new_cron(root, self.initial_cron)
        self.assertTrue(rendered.startswith(self.initial_cron));self.assertIn(r'\%', rendered)
        self.assertIn('SHELL=/bin/sh', rendered);self.assertIn('CRON_TZ=Europe/Moscow', rendered)
        self.assertEqual(1, rendered.count('30 3 * * *'))
        for marker in ('encrypted_backup.py', 'vzljot-operations-monitor', 'vzljot-metrics-collector', 'vzljot-public-status', install.TAG_PREFIX):
            with self.assertRaisesRegex(ValueError, 'Existing application'):
                install.new_cron(root, '* * * * * /synthetic/' + marker + '\n')

    def test_bind_addresses_and_graph_privileges_mounts_ports_images_are_guarded(self):
        for address in ('0.0.0.0', '8.8.8.8', '224.0.0.1', '::1'):
            with self.assertRaises(ValueError): install.disabled_environment('APP_HOSTNAME=synthetic.invalid\n', address)
        self.prepare();base = self.graph(self.target);ids = {name: value[1] for name, value in self.fixture.images.items()}
        cases = [lambda g: g['services']['app'].update(privileged=True),
                 lambda g: g['services']['app'].update(user='0'),
                 lambda g: g['services']['postgres'].update(image='postgres:latest'),
                 lambda g: g['services']['proxy']['ports'][0].update(host_ip='0.0.0.0'),
                 lambda g: g['volumes']['artifacts'].update(external=True),
                 lambda g: g['services']['app']['volumes'][1].update(source='/synthetic/outside')]
        for mutate in cases:
            graph = copy.deepcopy(base);mutate(graph)
            with self.assertRaises(ValueError): install.graph_guard(graph, self.target, ids, '127.0.0.1')

    def test_managed_jobs_use_private_settings_fixed_bounds_and_refuse_unknown_job(self):
        self.prepare();command = jobs.command('backup', root=self.target)
        self.assertIn('--keep', command);self.assertIn('7', command);self.assertIn('15000000000', command)
        self.assertIn(str(self.identity), command);self.assertEqual('--check-backup-hash', jobs.command('hash', root=self.target)[-1])
        with self.assertRaises(ValueError): jobs.command('unknown', root=self.target)
        (self.target / 'backups/recovery-tools/settings.json').chmod(0o644)
        with self.assertRaisesRegex(ValueError, 'private'): jobs.command('backup', root=self.target)

    def test_macos_install_and_scheduler_refuse_before_material(self):
        with patch.object(install.sys, 'platform', 'darwin'):
            with self.assertRaisesRegex(ValueError, 'remain on Linux'): self.prepare()
            with self.assertRaisesRegex(ValueError, 'remain on Linux'): install.apply(self.target)
            with self.assertRaisesRegex(ValueError, 'remain on Linux'): jobs.main()

    def test_standalone_prepare_and_apply_dispatch_use_archived_installer(self):
        calls = []
        for operation in ('prepare-install', 'apply-install'):
            args = ['bootstrap.py', '--bundle', str(self.bundle), '--operation', operation, '--target', str(self.target)]
            if operation == 'prepare-install':
                args += ['--identity-file', str(self.identity), '--recipient-file', str(self.recipient), '--bind-ip', '127.0.0.1']
            with patch.object(sys, 'argv', args), patch('owned_process.install_termination_handler'), \
                    patch('owned_process.run_owned', side_effect=lambda command, **kw: calls.append(command)):
                bootstrap.main()
        self.assertEqual(2, len(calls));self.assertTrue(all(command[1].endswith('/recovery_install.py') for command in calls))
        self.assertEqual('prepare', calls[0][2]);self.assertEqual('apply', calls[1][2])


class RecoveryHostGuardTest(unittest.TestCase):
    def test_application_archive_must_explicitly_select_uid_10001(self):
        for user in (None, '', 'root', '0', '10000'):
            with patch.object(install, 'archive_config', return_value=({'config': {'User': user}}, 'synthetic')):
                with self.assertRaisesRegex(ValueError, 'UID 10001'): install.application_user(Path('/synthetic/bundle'))
        with patch.object(install, 'archive_config', return_value=({'config': {'User': '10001'}}, 'synthetic')) as read:
            install.application_user(Path('/synthetic/bundle'))
            read.assert_called_once_with(Path('/synthetic/bundle/images/application.tar'))

    def test_host_requires_tools_docker_at_boot_moscow_timezone_and_active_cron(self):
        with patch.object(install.shutil, 'which', return_value='/synthetic/tool'), \
                patch.object(install.subprocess, 'check_output', side_effect=['enabled\n', 'Europe/Moscow\n']), \
                patch.object(install.subprocess, 'run', side_effect=[subprocess.CompletedProcess([], 1), subprocess.CompletedProcess([], 0)]):
            install.host_services()
        for values in (['disabled\n', 'Europe/Moscow\n'], ['enabled\n', 'UTC\n']):
            with patch.object(install.shutil, 'which', return_value='/synthetic/tool'), \
                    patch.object(install.subprocess, 'check_output', side_effect=values):
                with self.assertRaisesRegex(ValueError, 'enabled at boot'): install.host_services()
        with patch.object(install.shutil, 'which', return_value=None):
            with self.assertRaisesRegex(ValueError, 'prerequisite'): install.host_services()
        with patch.object(install.shutil, 'which', return_value='/synthetic/tool'), \
                patch.object(install.subprocess, 'check_output', side_effect=['enabled', 'Europe/Moscow']), \
                patch.object(install.subprocess, 'run', return_value=subprocess.CompletedProcess([], 1)):
            with self.assertRaisesRegex(ValueError, 'active cron'): install.host_services()

    def test_existing_stopped_containers_volumes_networks_and_unlabelled_names_are_refused(self):
        for index in range(3):
            values = [''] * 3;values[index] = 'SYNTHETIC EXISTING RESOURCE'
            with patch.object(install.subprocess, 'check_output', side_effect=values) as query:
                with self.assertRaisesRegex(ValueError, 'already has resources'): install.unused_project()
                self.assertTrue(all('label=com.docker.compose.project=' + install.PROJECT in call.args[0] for call in query.call_args_list))
        for index in range(9):
            values = [subprocess.CompletedProcess([], 1) for _ in range(9)];values[index] = subprocess.CompletedProcess([], 0)
            with patch.object(install.subprocess, 'check_output', return_value=''), \
                    patch.object(install.subprocess, 'run', side_effect=values):
                with self.assertRaisesRegex(ValueError, 'preexisting resource name'): install.unused_project()
        with patch.object(install.subprocess, 'check_output', return_value=''), \
                patch.object(install.subprocess, 'run', return_value=subprocess.CompletedProcess([], 1)):
            install.unused_project()

    def test_unreadable_cron_is_refused_and_only_explicit_absence_is_empty(self):
        for code, error in ((1, 'permission denied'), (2, 'no crontab for user')):
            with patch.object(install.subprocess, 'run', return_value=subprocess.CompletedProcess([], code, '', error)):
                with self.assertRaisesRegex(ValueError, 'Cannot read'): install.current_cron()
        with patch.object(install.subprocess, 'run', return_value=subprocess.CompletedProcess([], 1, '', 'no crontab for synthetic')):
            self.assertEqual('', install.current_cron())


if __name__ == '__main__': unittest.main()
