import copy
from collections import Counter
import json
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import patch

import release_rollback as rollback
from restore_drill import selected_probe_device
from runtime_images import POSTGRES_IMAGE


class RollbackFingerprintTest(unittest.TestCase):
    accounts = ('restore_probe_' + 'a' * 16, 'restore_metrics_' + 'b' * 16)

    def test_source_change_cannot_move_the_next_phase_to_a_different_device(self):
        identity = '11111111-1111-1111-1111-111111111111'
        first = {'id': identity, 'name': 'SYNTHETIC BEFORE'};fixture = {}
        self.assertEqual(first, selected_probe_device(lambda _: self.fail('Unexpected detail'), first, fixture))
        later_first = {'id': '22222222-2222-2222-2222-222222222222', 'name': 'ANOTHER DEVICE'}
        changed = {'id': identity, 'name': 'RESTORE-ONLY LIVE CHANGE'}
        def request(path):
            self.assertEqual('/api/v1/devices/'+identity, path);return 200, json.dumps(changed)
        self.assertEqual(changed, selected_probe_device(request, later_first, fixture))
        with self.assertRaisesRegex(RuntimeError, 'no longer available'):
            selected_probe_device(lambda _: (404, '{}'), later_first, fixture)

    def test_hashes_are_database_side_transactional_and_login_normalization_is_scoped(self):
        calls = []
        def sql(statement):
            calls.append(statement)
            if statement.startswith('SELECT tablename'): return 'app_user\ninventory_export_job\nlogin_audit\nreading_export_job'
            return '\n'.join(json.dumps({'table': table, 'rows': ['a' * 64, 'a' * 64]})
                             for table in ('app_user', 'inventory_export_job', 'reading_export_job'))
        state = rollback.database(sql, self.accounts, True)
        self.assertEqual(Counter({'a' * 64: 2}), state['app_user'])
        self.assertIn('REPEATABLE READ READ ONLY', calls[-1]);self.assertIn('sha256(convert_to(', calls[-1])
        self.assertIn("username IN ('" + self.accounts[0], calls[-1])
        self.assertIn('t.source_snapshot,t.source_metadata,t.snapshot_sha256', calls[-1])
        self.assertNotIn('public."login_audit"', calls[-1])
        self.assertNotIn('t.state', calls[-1])
        self.assertEqual(6, rollback.metadata_summary(state)['rows'])

    def test_complete_quiescent_columns_and_duplicate_row_retention(self):
        calls = []
        def sql(statement):
            calls.append(statement)
            return 'inventory_export_job' if len(calls) == 1 else json.dumps({'table': 'inventory_export_job', 'rows': ['a'*64]})
        rollback.database(sql, self.accounts)
        self.assertIn('to_jsonb(t)', calls[-1])
        before = {'table': Counter({'a'*64: 2})}
        rollback.retained(before, {'table': Counter({'a'*64: 2, 'b'*64: 1})})
        with self.assertRaisesRegex(ValueError, 'disappeared'): rollback.retained(before, {'table': Counter({'a'*64: 1})})
        with self.assertRaisesRegex(ValueError, 'table set'): rollback.retained(before, {})

    def test_active_operations_fingerprints_annotate_age_and_alert_lifecycle_inside_the_snapshot(self):
        calls = []
        hashes = {
            'operational_telemetry': ['5:' + 'a' * 64],
            'operational_alert': ['2:pending:00000000-0000-0000-0000-000000000001:' + 'b' * 64],
        }
        def sql(statement):
            calls.append(statement)
            if statement.startswith('SELECT tablename'):
                return '\n'.join(hashes)
            return '\n'.join(json.dumps({'table': table, 'rows': rows}) for table, rows in hashes.items())
        result = rollback.database(sql, self.accounts, True)
        self.assertEqual({table: Counter(rows) for table, rows in hashes.items()}, result)
        self.assertIn('extract(epoch FROM t.sampled_at)', calls[-1])
        self.assertIn('extract(epoch FROM coalesce(t.delivered_at,t.superseded_at))', calls[-1])
        self.assertIn('jsonb_build_array(t.id,t.code,t.generation,t.transition,t.created_at)', calls[-1])
        with self.assertRaisesRegex(ValueError, 'Invalid database row fingerprint'):
            rollback.database(sql, self.accounts, False)
        self.assertNotIn('extract(epoch FROM', calls[-1])

    def test_telemetry_retention_requires_a_new_sample_and_preserves_window_boundary(self):
        name = 'operational_telemetry'
        def sample(at, byte='a'):
            return f'{at}:' + byte * 64
        horizon = rollback.OPERATIONS_RETENTION_US + 2
        before = {name: Counter([sample(1), sample(2)])}
        after = {name: Counter([sample(2), sample(horizon)])}
        self.assertEqual(1, rollback.retained(before, after, horizon)['expiredTelemetryRows'])
        with self.assertRaisesRegex(ValueError, 'without a new telemetry sample'):
            rollback.retained(before, {name: Counter([sample(2)])}, horizon)
        with self.assertRaisesRegex(ValueError, 'without a new telemetry sample'):
            rollback.retained(before, after, horizon - 1)
        with self.assertRaisesRegex(ValueError, 'within its retention window'):
            rollback.retained(before, {name: Counter([sample(horizon)])}, horizon)
        with self.assertRaisesRegex(ValueError, 'telemetry changed'):
            rollback.retained(before, {name: Counter([sample(1, 'b'), sample(2), sample(horizon)])}, horizon)

    def test_operations_caps_explain_only_rows_ranked_below_retained_newer_rows(self):
        telemetry, alert = 'operational_telemetry', 'operational_alert'
        def sample(at):
            return f'{at}:' + 'a' * 64
        def closed(created, suffix):
            return f'{created}:4:00000000-0000-0000-0000-{suffix:012d}:' + 'b' * 64
        before = {telemetry: Counter([sample(1), sample(2)]), alert: Counter([closed(2, 1), closed(2, 2)])}
        after = {telemetry: Counter([sample(2), sample(5)]), alert: Counter([closed(2, 2), closed(4, 3)])}
        with patch.object(rollback, 'TELEMETRY_LIMIT', 2), patch.object(rollback, 'CLOSED_ALERT_LIMIT', 2):
            self.assertEqual({'expiredTelemetryRows':1, 'expiredClosedAlerts':1}, rollback.retained(before, after, 6))
            with self.assertRaisesRegex(ValueError, 'within its retention window'):
                rollback.retained(before, {**after, telemetry: Counter([sample(5)])}, 6)
            with self.assertRaisesRegex(ValueError, 'retained closed operational alerts disappeared'):
                rollback.retained(before, {**after, alert: Counter([closed(2, 1), closed(4, 3)])}, 6)

    def test_only_old_closed_alerts_may_expire_by_age_and_shared_alerts_preserve_inputs(self):
        telemetry, alert = 'operational_telemetry', 'operational_alert'
        horizon = rollback.OPERATIONS_RETENTION_US + 2
        sample = 'a' * 64
        expired = '1:1:00000000-0000-0000-0000-000000000001:' + 'b' * 64
        pending = '1:pending:00000000-0000-0000-0000-000000000002:' + 'c' * 64
        completed = pending.replace('pending', str(horizon))
        before = {telemetry: Counter([f'3:{sample}']), alert: Counter([expired, pending])}
        after = {telemetry: Counter([f'3:{sample}', f'{horizon}:{sample}']), alert: Counter([completed])}
        self.assertEqual(1, rollback.retained(before, after, horizon)['expiredClosedAlerts'])
        with self.assertRaisesRegex(ValueError, 'Pending or retained closed'):
            rollback.retained(before, {**after, alert: Counter()}, horizon)
        with self.assertRaisesRegex(ValueError, 'alert identity or inputs changed'):
            rollback.retained(before, {**after, alert: Counter([completed[:-1] + 'd'])}, horizon)

    def test_table_injection_incomplete_or_invalid_hashes_and_nonprobe_accounts_are_refused(self):
        with self.assertRaises(ValueError): rollback.database(lambda _: 'table";DROP', self.accounts)
        for raw in ('', json.dumps({'table': 'table', 'rows': ['secret']}),
                    json.dumps({'table': 'table', 'rows': []}) + '\n' + json.dumps({'table': 'table', 'rows': []})):
            with self.subTest(raw=raw), self.assertRaises(ValueError):
                rollback.database(lambda query: 'table' if query.startswith('SELECT tablename') else raw, self.accounts)
        with self.assertRaises(ValueError): rollback.database(lambda _: self.fail('Unexpected SQL'), ('real_owner', self.accounts[1]))

    def test_artifact_fingerprints_preserve_names_and_ignore_only_the_owned_property_fixture(self):
        raw = b'inventory/a file\n.xlsx\x003\n' + b'a'*64 + b'  -\n'
        raw += b'restore-worker.properties\x002\n' + b'b'*64 + b'  -\n'
        result = rollback.artifact_metadata(raw)
        self.assertEqual({'inventory/a file\n.xlsx': {'size': 3, 'sha256': 'a'*64}}, result)
        self.assertEqual({}, rollback.artifact_metadata(b''))

    def test_path_traversal_duplicate_invalid_size_or_digest_and_truncation_are_refused(self):
        def item(name=b'x', size=b'1', checksum=b'a'*64): return name+b'\0'+size+b'\n'+checksum+b'  -\n'
        for raw in (item(b'../secret'), item(b'/secret'), item(b'a//b'), item()+item(),
                    item(size=b'-1'), item(checksum=b'private'), item()[:-1]):
            with self.subTest(raw=raw), self.assertRaises(ValueError): rollback.artifact_metadata(raw)

    def test_missing_or_changed_database_referenced_artifacts_are_refused(self):
        expected = [{'path': 'inventory/a.xlsx', 'size': 3, 'sha256': 'a'*64}]
        sql = lambda _: json.dumps(expected)
        rollback.referenced_artifacts(sql, {'inventory/a.xlsx': {'size': 3, 'sha256': 'a'*64}})
        for files in ({}, {'inventory/a.xlsx': {'size': 3, 'sha256': 'b'*64}}):
            with self.assertRaisesRegex(ValueError, 'different bytes'): rollback.referenced_artifacts(sql, files)


class RollbackRoundTripTest(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory();self.addCleanup(self.temporary.cleanup)
        self.root = Path(self.temporary.name);self.directory = self.root / 'private-restore';self.directory.mkdir()
        self.name = 'vzljot-restore-0123456789ab';self.network = self.name + '-net'
        self.candidate = 'sha256:' + 'a'*64;self.fallback = 'sha256:' + 'b'*64
        self.accounts = RollbackFingerprintTest.accounts
        self.env = {'SPRING_PROFILES_ACTIVE': 'production', 'POSTGRES_USER': 'vzljot_runtime',
            'POSTGRES_URL': 'jdbc:postgresql://' + self.name + ':5432/vzljot_operations',
            'POSTGRES_PASSWORD': 'isolated-trust-only', 'BOOTSTRAP_ADMIN_ENABLED': 'false',
            'VZLJOT_SQL_ENABLED': 'false', 'VZLJOT_INVENTORY_ENABLED': 'false',
            'ARTIFACT_DIRECTORY': '/app/artifacts', 'SPRING_CONFIG_ADDITIONAL_LOCATION':
            'file:/app/artifacts/restore-worker.properties'}
        self.app = {'Name': '/' + self.name + '-app', 'Image': self.candidate,
            'Config': {'User': '10001', 'Entrypoint': ['java', '-jar', '/app/app.jar'],
                       'Env': [key+'='+value for key, value in self.env.items()]},
            'State': {'Running': True}, 'HostConfig': {'Binds': [self.name+'-artifacts:/app/artifacts']},
            'NetworkSettings': {'Networks': {self.network: {}}},
            'Mounts': [{'Type': 'volume', 'Name': self.name+'-artifacts', 'Destination': '/app/artifacts'}]}
        self.evidence = {}
        for label, image in (('candidate', self.candidate), ('fallback', self.fallback)):
            path = self.root / ('artifacts/releases/' + label);path.mkdir(parents=True)
            (path / 'source.txt').write_text('SYNTHETIC CODE ONLY ' + label)
            self.evidence[label] = {'directory': str(path.relative_to(self.root)), 'image': 'vzljot-operations:' + label,
                'imageId': image, 'architecture': 'amd64', 'files': {'source.txt': rollback.sha(path / 'source.txt')}}
        self.calls = [];self.workflows = [];self.state = {'table': Counter({'c'*64: 2})}
        self.files = {'inventory/retained.xlsx': {'size': 7, 'sha256': 'd'*64}}
        self.durable = {'result': 'PASS', 'verifiedWorkbooks': 2, **{key: True for key in (
            'queuedRestart', 'immutableRetry', 'databaseArtifactRecovery', 'restoredPendingGeneration', 'operationalReceiptDeduplication',
            'liveChangeExcludedFromFrozenWorkbook', 'sourceFixtureRestored')}}
        self.quiet_mutation = self.active_mutation = self.artifact_mutation = False
        self.addCleanup(patch.stopall)
        patch.object(rollback.sys, 'platform', 'linux').start()

    def read(self, kind, name):
        if kind == 'image': return {'Id': self.candidate if name.endswith(':candidate') else self.fallback}
        if kind == 'network': return {'Name': self.network, 'Internal': True, 'Containers': {}}
        if name == self.name: return {'Name': '/'+name, 'Config': {'Image': POSTGRES_IMAGE}, 'NetworkSettings': {'Networks': {self.network: {}}}}
        return copy.deepcopy(self.app)

    def command(self, command, **kwargs):
        self.calls.append(command)
        action = command[1]
        if action == 'stop': self.app['State']['Running'] = False
        if action == 'start': self.app['State']['Running'] = True
        if action == 'create':
            self.app['Image'] = command[-1]
            self.app['Config']['Env'] = [command[i+1] for i, value in enumerate(command) if value == '-e']
        return subprocess.CompletedProcess(command, 0, '{"status":"UP"}')

    def workflow(self, image, active):
        self.assertTrue(self.app['State']['Running']);self.assertEqual(image, self.app['Image'])
        self.workflows.append((image, active))
        if not active and self.quiet_mutation: self.state['table'].clear()
        if active:
            if self.active_mutation: self.state['table'].clear()
            else: self.state['table']['e'*64] += 1
            if self.artifact_mutation: self.files.clear()
            return self.durable

    def exercise(self):
        return rollback.run_round_trip(self.root, self.directory, 'candidate', 'fallback', self.name, self.network,
            lambda _: '[]', self.accounts, self.workflow, POSTGRES_IMAGE, self.fallback,
            read=self.read, run=self.command, validate_release=lambda root, path, candidate: copy.deepcopy(self.evidence[path]),
            capture=lambda *args: copy.deepcopy(self.state), file_capture=lambda *args: copy.deepcopy(self.files),
            validate_backup=lambda *args: {'scope': 'EXACT_BACKUP_IMAGE'})

    def test_distinct_pinned_restart_fallback_return_each_prove_quiet_and_active_work(self):
        result = self.exercise()
        self.assertEqual('PASS', result['result']);self.assertEqual(self.candidate, result['finalImageId'])
        self.assertEqual(['candidate-restart', 'fallback', 'candidate-return'], [p['phase'] for p in result['phases']])
        self.assertEqual([(image, active) for image in (self.candidate, self.fallback, self.candidate)
                          for active in (False, True)], self.workflows)
        self.assertFalse(self.app['State']['Running'])
        self.assertTrue(all(p['activeRetention'] == 'PASS' for p in result['phases']))
        commands = [c for c in self.calls if c[1] == 'create']
        self.assertEqual([self.candidate, self.fallback, self.candidate], [c[-1] for c in commands])
        self.assertTrue(all('--pull=never' in c for c in commands))
        raw = (self.directory / 'release-rollback-verification.json').read_text()
        self.assertNotIn('isolated-trust-only', raw);self.assertNotIn('retained.xlsx', raw)

    def test_quiescent_data_loss_active_data_loss_and_artifact_loss_fail_with_retained_evidence(self):
        for mutation in ('quiet_mutation', 'active_mutation', 'artifact_mutation'):
            with self.subTest(mutation=mutation):
                self.state = {'table': Counter({'c'*64: 2})};self.files = {'x': {'size': 7, 'sha256': 'd'*64}}
                setattr(self, mutation, True)
                with self.assertRaisesRegex(ValueError, 'changed|disappeared'): self.exercise()
                report = self.directory / 'release-rollback-verification.json'
                self.assertEqual('FAIL', json.loads(report.read_text())['result']);report.unlink()
                setattr(self, mutation, False)

    def test_incomplete_active_proof_failure_preserves_phase_without_success(self):
        self.durable['databaseArtifactRecovery'] = False
        with self.assertRaisesRegex(ValueError, 'complete evidence'): self.exercise()
        report = json.loads((self.directory / 'release-rollback-verification.json').read_text())
        self.assertEqual('FAIL', report['result']);self.assertNotIn('activeRetention', report['phases'][0])

    def test_changed_saved_inputs_abort_before_switch_or_workflow(self):
        (self.root / self.evidence['fallback']['directory'] / 'source.txt').write_text('CHANGED SYNTHETIC')
        with self.assertRaisesRegex(ValueError, 'inputs changed'): self.exercise()
        self.assertFalse(self.calls);self.assertFalse(self.workflows)

    def test_production_resources_external_workers_duplicate_environment_and_extra_mounts_refused(self):
        for mutation in ('production', 'outbox', 'sql', 'duplicate', 'mount', 'root', 'reassign_write', 'reassign_confirmation'):
            original = copy.deepcopy(self.app);original_name = self.name
            with self.subTest(mutation=mutation):
                if mutation == 'production': self.name = 'production-app'
                if mutation == 'outbox': self.app['Config']['Env'].append('OUTBOX_DISPATCH_ENABLED=true')
                if mutation == 'sql': self.app['Config']['Env'] = [v.replace('VZLJOT_SQL_ENABLED=false', 'VZLJOT_SQL_ENABLED=true') for v in self.app['Config']['Env']]
                if mutation == 'reassign_write': self.app['Config']['Env'].append('VZLJOT_REASSIGN_WRITE_ENABLED=true')
                if mutation == 'reassign_confirmation': self.app['Config']['Env'].append('VZLJOT_REASSIGN_CONFIRMATION_ENABLED=true')
                if mutation == 'duplicate': self.app['Config']['Env'].append('POSTGRES_USER=owner')
                if mutation == 'mount': self.app['Mounts'].append({'Type': 'bind', 'Source': '/private'})
                if mutation == 'root': self.app['Config']['User'] = '0'
                with self.assertRaises(ValueError): self.exercise()
                self.assertFalse(self.calls)
            self.app = original;self.name = original_name

    def test_nonlinux_identical_images_wrong_architecture_and_existing_evidence_refused(self):
        with patch.object(rollback.sys, 'platform', 'darwin'), self.assertRaisesRegex(ValueError, 'Linux'): self.exercise()
        self.evidence['fallback']['imageId'] = self.candidate
        with self.assertRaisesRegex(ValueError, 'distinct'): self.exercise()
        self.evidence['fallback']['imageId'] = self.fallback;self.evidence['fallback']['architecture'] = 'arm64'
        with self.assertRaisesRegex(ValueError, 'architecture'): self.exercise()
        self.evidence['fallback']['architecture'] = 'amd64'
        (self.directory / 'release-rollback-verification.json').write_text('EXISTING')
        with self.assertRaisesRegex(ValueError, 'already exists'): self.exercise()
        self.assertFalse(self.calls)


class ArtifactReaderTest(unittest.TestCase):
    def setUp(self):
        self.name = 'vzljot-restore-0123456789ab';self.network = self.name+'-net';self.image = 'sha256:'+'a'*64
        self.calls = [];self.created = False;self.failed = False;self.create_timeout = False
        self.reader = {'Name': '/'+self.name+'-files', 'Image': self.image,
            'Config': {'Labels': {'org.vzljot.restore': self.name}},
            'HostConfig': {'NetworkMode': 'none', 'Privileged': False},
            'Mounts': [{'Type': 'volume', 'Name': self.name+'-artifacts', 'Destination': '/data', 'RW': False}],
            'State': {'Running': False, 'ExitCode': 0}}

    def read(self, kind, name):
        if name.endswith('-files'): return copy.deepcopy(self.reader)
        if kind == 'network': return {'Name': self.network, 'Internal': True, 'Containers': {}}
        if name == self.name: return {'Name': '/'+name, 'Config': {'Image': POSTGRES_IMAGE}, 'NetworkSettings': {'Networks': {self.network: {}}}}
        return {'Name': '/'+name, 'Image': self.image, 'NetworkSettings': {'Networks': {self.network: {}}},
            'Mounts': [{'Type': 'volume', 'Name': self.name+'-artifacts', 'Destination': '/app/artifacts'}], 'State': {'Running': False}}

    def command(self, command, **kwargs):
        self.calls.append(command)
        if command[1:3] == ['container', 'inspect']:
            return subprocess.CompletedProcess(command, 0 if self.created else 1,
                json.dumps([self.reader]).encode(), b'No such container' if not self.created else b'')
        if command[1] == 'create':
            self.created = True
            if self.create_timeout: raise subprocess.TimeoutExpired(command, 30)
        if command[1] == 'rm': self.created = False
        return subprocess.CompletedProcess(command, 0, b'x\x001\n'+b'a'*64+b'  -\n', b'')

    def exercise(self): return rollback.artifacts(self.name, self.network, self.image, POSTGRES_IMAGE, self.read, self.command)

    def test_readonly_pinned_network_none_reader_removed_without_touching_volume(self):
        self.assertEqual({'x': {'size': 1, 'sha256': 'a'*64}}, self.exercise())
        self.assertFalse(self.created)
        create = next(c for c in self.calls if c[1] == 'create')
        self.assertIn('--pull=never', create);self.assertIn('none', create);self.assertIn('readonly', ' '.join(create))
        self.assertEqual(['docker', 'rm', '-f', '-v', self.name+'-files'], self.calls[-1])

    def test_failed_child_or_create_timeout_after_daemon_success_still_cleans_reader(self):
        self.reader['State']['ExitCode'] = 3
        with self.assertRaisesRegex(ValueError, 'Docker returned success'): self.exercise()
        self.assertFalse(self.created)
        self.reader['State']['ExitCode'] = 0;self.create_timeout = True
        with self.assertRaises(subprocess.TimeoutExpired): self.exercise()
        self.assertFalse(self.created);self.assertEqual('rm', self.calls[-1][1])

    def test_existing_reader_or_wrong_readonly_mount_is_not_deleted(self):
        self.created = True
        with self.assertRaisesRegex(ValueError, 'unused'): self.exercise()
        self.assertFalse(any(c[1] == 'rm' for c in self.calls))
        self.created = False;self.calls = [];self.reader['Mounts'][0]['RW'] = True
        with self.assertRaisesRegex(ValueError, 'read-only'): self.exercise()
        self.assertFalse(any(c[1] == 'rm' for c in self.calls))


if __name__ == '__main__': unittest.main()
