import copy
from datetime import datetime, timedelta, timezone
import fcntl
import json
import hashlib
from pathlib import Path
import subprocess
import struct
import tempfile
import unittest
from unittest.mock import patch

import release_prepare as prepare
import release_schema as schema


class ReleasePreparationTest(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory();self.addCleanup(self.temporary.cleanup)
        self.root = Path(self.temporary.name).resolve();self.output = self.root / 'artifacts/releases/preparation'
        self.now = datetime(2026, 10, 7, 0, 0, tzinfo=timezone.utc);self.now_fn = lambda: self.now
        self.age = self.root / 'age';header = bytearray(20);header[:6] = b'\x7fELF\x02\x01';header[18:20] = struct.pack('<H', 62)
        self.age.write_bytes(header+b'SYNTHETIC EXECUTABLE, NEVER EXECUTED');self.age.chmod(0o700)
        self.recipient = self.root / 'recipient';self.recipient.write_text('SYNTHETIC PUBLIC RECIPIENT')
        self.identity = self.root / 'identity';self.identity.write_text('SYNTHETIC PRIVATE KEY');self.identity.chmod(0o600)
        self.tools = self.root / 'tools/operations';self.tools.mkdir(parents=True)
        (self.tools / 'release_prepare.py').write_text('SYNTHETIC TESTED TOOL')
        (self.root / 'deploy/sql').mkdir(parents=True)
        self.roles_path = self.root / 'deploy/sql/postgres-roles.sql'
        self.roles_path.write_text('-- SYNTHETIC ROLE SQL, NEVER EXECUTED')
        self.source_files = {'tools/operations/release_prepare.py': prepare.sha(self.tools / 'release_prepare.py'),
                             'deploy/sql/postgres-roles.sql': prepare.sha(self.roles_path)}
        (self.root / '.env.production').write_text('SYNTHETIC ENVIRONMENT');(self.root / '.env.production').chmod(0o600)
        self.baseline = schema.contract([{'version': '16', 'description': 'Telemetry', 'type': 'SQL',
            'script': 'V16__telemetry.sql', 'checksum': 123, 'success': True}])
        self.upgraded = schema.contract(self.baseline['migrations'] + [{'version': '17', 'description': 'Synthetic upgrade',
            'type': 'SQL', 'script': 'V17__synthetic.sql', 'checksum': 456, 'success': True}])
        self.records = {}
        for label, character in (('candidate', 'a'), ('fallback', 'b')):
            path = self.root / 'artifacts/releases' / label;path.mkdir(parents=True)
            (path / 'image.tar').write_text('SYNTHETIC ARCHIVE ' + label)
            self.records[label] = dict(directory=str(path.relative_to(self.root)), image='vzljot-operations:'+label,
                imageId='sha256:'+character*64, sourceCommit=character*40, verification='synthetic-gate', architecture='amd64',
                jarSha256='c'*64, files={'image.tar': prepare.sha(path / 'image.tar')})
        self.graph = {'services': {'app': {'environment': {'SYNTHETIC_ENVIRONMENT': 'value'}}}}
        self.runtime = {name: dict(containerId=character*64, imageId='sha256:'+character*64) for name, character in
                        (('app', 'b'), ('postgres', 'd'), ('proxy', 'e'))}
        self.preflight = dict(version='release-preflight-v1', status='INPUTS_VERIFIED_NOT_DEPLOYED', project='vzljot-operations',
            releases=self.records, runtime=self.runtime, configurationFiles={'.env.production': prepare.sha(self.root / '.env.production')},
            currentGraphSha256=prepare.preflight.digest(self.graph), candidateGraphSha256='a'*64, fallbackGraphSha256='b'*64,
            nativeControlSha256=prepare.preflight.digest([]), nativeDecisionFiles={}, fullInstallationsChecked=0,
            nativeRegistrationEnabled=False, sourceAccessChanged=False, ownershipChanged=False, deploymentPerformed=False,
            remainingEvidence=['fresh-encrypted-backup-and-exact-restore'])
        self.durable = dict(result='PASS', verifiedWorkbooks=2, simulatedReceipts=2, productionModified=False,
            vendorSourceAccessed=False, sourceFixtureRestored=True, **{key: True for key in (
            'queuedRestart', 'immutableRetry', 'liveChangeExcludedFromFrozenWorkbook', 'databaseArtifactRecovery',
            'restoredPendingGeneration', 'operationalHistoryRecovery', 'operationalReceiptDeduplication')})
        self.calls = [];self.backups = [];self.reports = []
        self.change_final = False;self.fail_stage = None;self.mutate_report = lambda report, upgrade: None
        self.addCleanup(patch.stopall)
        patch.object(prepare, 'linux').start();patch.object(prepare, 'local_engine').start()
        patch.object(prepare.preflight, 'prepare', side_effect=self.preflight_command).start()
        patch.object(prepare.preflight, 'source', side_effect=lambda _: ({}, {}, self.source_files)).start()
        patch.object(prepare.preflight, 'release', side_effect=lambda root, path, candidate=False: copy.deepcopy(self.records['candidate' if candidate else 'fallback'])).start()
        patch.object(prepare.preflight, 'configuration_files', return_value=self.preflight['configurationFiles']).start()
        patch.object(prepare.preflight, 'render', side_effect=lambda root: copy.deepcopy(self.graph)).start()
        patch.object(prepare.preflight, 'running', side_effect=lambda root, env: copy.deepcopy(self.runtime)).start()
        patch.object(prepare.preflight, 'full_controls', return_value=[]).start()

    def preflight_command(self, root, candidate, fallback, output, decisions):
        output.mkdir();record = copy.deepcopy(self.preflight)
        if self.change_final and output.name == 'final': record['nativeControlSha256'] = 'f'*64
        (output / 'preflight.json').write_text(json.dumps(record))

    def report_value(self, point, upgrade):
        image = self.records['candidate' if upgrade else 'fallback']
        before = copy.deepcopy(self.baseline);after = copy.deepcopy(self.upgraded if upgrade else self.baseline)
        value = dict(result='PASS', resources_removed=True, production_modified=False, role_boundary_checks='PASS',
            application='UP; synthetic command transport', trusted_https_workflow='SYNTHETIC TRANSPORT',
            recovery_point=point['archive'], encrypted_archive_sha256=point['sha256'],
            restore_checks=dict(trustedHttps=True, administratorMetrics=True, durableInventory=True,
                                candidateUpgrade=upgrade, applicationRollback=upgrade),
            migration_history_before=before, migration_history_after=after,
            image_validation=dict(backupImageId=self.records['fallback']['imageId'], loadedImageId=image['imageId'],
                scope='CANDIDATE_UPGRADE' if upgrade else 'EXACT_BACKUP_IMAGE', sourceCommit=image['sourceCommit'],
                imageArchiveSha256=image['files']['image.tar']),
            recovery_preflight=dict(status='VERIFIED_CONTENTS', image=self.records['fallback']['imageId'],
                certificateKeyPairsChecked=2, webCaRootSha256=hashlib.sha256(b'SYNTHETIC PUBLIC CA').hexdigest()),
            durable_inventory=copy.deepcopy(self.durable), exercise_finished_at_utc=self.now.isoformat(),
            backup_age_at_exercise_finish_seconds=100, encrypted_exercise_elapsed_seconds=100,
            migration_validation=None, release_rollback=None)
        if upgrade:
            value['migration_validation'] = dict(result='PASS', beforeVersion=16, afterVersion=17,
                imageId=image['imageId'], role='vzljot_migrator', productionModified=False)
            value['release_rollback'] = dict(version='release-rollback-v1', result='PASS', scope='ISOLATED_UPGRADED_DATABASE',
                candidate=copy.deepcopy(self.records['candidate']), fallback=copy.deepcopy(self.records['fallback']),
                finalImageId=image['imageId'], applicationStopped=True, productionModified=False, vendorSourceAccessed=False,
                fallbackBackupBinding=dict(scope='EXACT_BACKUP_IMAGE', backupImageId=self.records['fallback']['imageId'],
                    loadedImageId=self.records['fallback']['imageId'], imageArchiveSha256=self.records['fallback']['files']['image.tar']),
                phases=[dict(phase=label, imageId=identity, quiescentRetention='PASS', activeRetention='PASS',
                    activeDurableWorkflow=copy.deepcopy(self.durable),
                    quiescentDatabase={'sha256': 'c'*64, 'tables': 1, 'rows': 1},
                    quiescentArtifacts={'sha256': 'd'*64, 'files': 1}, retainedInputs={'sha256': 'e'*64, 'tables': 1, 'rows': 2})
                    for label, identity in (('candidate-restart', image['imageId']), ('fallback', self.records['fallback']['imageId']),
                                            ('candidate-return', image['imageId']))])
        return value

    def command(self, arguments, **kwargs):
        self.calls.append(arguments)
        if self.fail_stage and self.fail_stage in arguments[1]: raise subprocess.CalledProcessError(1, arguments)
        if arguments[1].endswith('encrypted_backup.py'):
            directory = self.root / 'backups/encrypted';directory.mkdir(parents=True, exist_ok=True)
            name = '20261007T00000'+str(len(self.backups))+'.000000Z.tar.gz.age'
            (directory / name).write_text('SYNTHETIC ENCRYPTED POINT '+name)
            checksum = prepare.sha(directory / name)
            (directory / (name+'.sha256')).write_text(checksum+'  '+name)
            (directory / 'latest.json').write_text(json.dumps({'status': 'VERIFIED_LOCAL', 'archive': name}))
            self.backups.append({'archive': name, 'sha256': checksum});return
        name = arguments[arguments.index('--recovery-point')+1]
        point = next(p for p in self.backups if p['archive'] == name)
        output = Path(arguments[arguments.index('--output')+1]);output.mkdir()
        upgrade = '--rollback-release' in arguments
        record = self.report_value(point, upgrade);self.mutate_report(record, upgrade)
        target = output / 'restore-verification.json';target.write_text(json.dumps(record));self.reports.append(target)

    def exercise(self):
        return prepare.prepare(self.root, 'artifacts/releases/candidate', 'artifacts/releases/fallback', self.output,
            self.age, self.recipient, self.identity, execute=self.command, collect_schema=lambda root: copy.deepcopy(self.baseline), now=self.now_fn)

    def validate(self): return prepare.validate_prepared(self.root, self.output, collect_schema=lambda root: copy.deepcopy(self.baseline), now=self.now_fn)

    def test_preparation_collects_upgrade_first_and_new_exact_point_then_revalidates_without_deploying(self):
        value = self.exercise()
        self.assertEqual('PREPARED_NOT_DEPLOYED', value['status']);self.assertFalse(value['deploymentPerformed'])
        self.assertEqual(2, len(self.backups));self.assertEqual(4, len(self.calls))
        self.assertIn('--rollback-release', self.calls[1]);self.assertNotIn('--candidate-release', self.calls[3])
        self.assertEqual(self.backups[0], value['proofs']['upgrade']['point']);self.assertEqual(self.backups[1], value['proofs']['exact']['point'])
        self.assertEqual(self.source_files['deploy/sql/postgres-roles.sql'],
                         value['toolFiles']['deploy/sql/postgres-roles.sql'])
        self.assertEqual(value, self.validate())
        self.assertEqual(0o600, (self.output / 'preparation.json').stat().st_mode & 0o777)
        self.assertNotIn('SYNTHETIC PRIVATE KEY', (self.output / 'preparation.json').read_text())

    def test_stale_local_role_sql_is_rejected_before_any_preparation_command(self):
        self.roles_path.write_text('-- STALE LOCAL ROLE SQL')
        with self.assertRaisesRegex(ValueError, 'role SQL differs'):
            self.exercise()
        self.assertEqual([], self.calls)

    def test_drifted_local_role_sql_is_rejected_during_revalidation(self):
        self.exercise()
        self.roles_path.write_text('-- DRIFTED LOCAL ROLE SQL')
        with self.assertRaisesRegex(ValueError, 'Release execution tool changed'):
            self.validate()

    def test_old_producer_with_reassignment_enabled_is_refused(self):
        self.graph['services']['app']['environment']['VZLJOT_REASSIGN_CONFIRMATION_ENABLED'] = 'true'
        self.preflight['currentGraphSha256'] = prepare.preflight.digest(self.graph)
        self.exercise()
        with self.assertRaisesRegex(ValueError, 'Production release lane'):
            self.validate()

    def test_missing_cleanup_wrong_image_scope_point_checksum_role_or_probe_flags_refuse_success(self):
        mutations = [lambda r,u:r.update(resources_removed=False), lambda r,u:r['image_validation'].update(scope='EXACT_BACKUP_IMAGE'),
            lambda r,u:r.update(encrypted_archive_sha256='f'*64), lambda r,u:r.update(role_boundary_checks='SKIPPED'),
            lambda r,u:r['restore_checks'].update(administratorMetrics=False), lambda r,u:r['durable_inventory'].update(verifiedWorkbooks=1)]
        for index, mutation in enumerate(mutations):
            self.output = self.root / ('artifacts/releases/refusal-'+str(index));self.mutate_report = mutation
            with self.subTest(index=index), self.assertRaises(ValueError): self.exercise()
            self.assertEqual('FAILED_NOT_DEPLOYED', prepare.read(self.output / 'preparation.json')['status'])

    def test_missing_reordered_wrong_image_or_incomplete_active_fallback_phase_is_refused(self):
        mutations = [lambda p:p['phases'].pop(), lambda p:p['phases'].reverse(), lambda p:p['phases'][1].update(imageId='sha256:'+'f'*64),
            lambda p:p['phases'][1].pop('quiescentDatabase'),
            lambda p:p['phases'][1]['activeDurableWorkflow'].update(sourceFixtureRestored=False),
            lambda p:p['fallbackBackupBinding'].update(imageArchiveSha256='f'*64)]
        for index, mutation in enumerate(mutations):
            self.output = self.root / ('artifacts/releases/pair-refusal-'+str(index))
            self.mutate_report = lambda r,u: mutation(r['release_rollback']) if u else None
            with self.subTest(index=index), self.assertRaises(ValueError): self.exercise()

    def test_failed_owned_command_retains_failure_stage_and_does_not_proceed(self):
        self.fail_stage = 'run_encrypted_restore.py'
        with self.assertRaises(subprocess.CalledProcessError): self.exercise()
        value = prepare.read(self.output / 'preparation.json')
        self.assertEqual(('FAILED_NOT_DEPLOYED', 'UPGRADE_ROUND_TRIP'), (value['status'], value['stage']))
        self.assertEqual(2, len(self.calls));self.assertFalse(value['deploymentPerformed'])

    def test_changed_final_native_controls_refuse_the_prepared_state(self):
        self.change_final = True
        with self.assertRaisesRegex(ValueError, 'changed during preparation'): self.exercise()
        self.assertEqual('FAILED_NOT_DEPLOYED', prepare.read(self.output / 'preparation.json')['status'])

    def test_backup_that_reuses_the_latest_point_does_not_certify_fresh_recovery(self):
        original = self.command
        def command(arguments, **kwargs):
            if arguments[1].endswith('encrypted_backup.py') and self.backups: return
            return original(arguments, **kwargs)
        self.command = command
        with self.assertRaisesRegex(ValueError, 'new verified recovery point'): self.exercise()
        self.assertEqual('FRESH_RECOVERY_BACKUP', prepare.read(self.output / 'preparation.json')['stage'])

    def test_expired_recovery_future_completion_or_excessive_restore_duration_refused(self):
        mutations = [lambda r,u:r.update(backup_age_at_exercise_finish_seconds=86401),
            lambda r,u:r.update(exercise_finished_at_utc=(self.now+timedelta(minutes=1)).isoformat()),
            lambda r,u:r.update(encrypted_exercise_elapsed_seconds=14401) if not u else None]
        for index, mutation in enumerate(mutations):
            self.output = self.root / ('artifacts/releases/time-refusal-'+str(index));self.mutate_report = mutation
            with self.subTest(index=index), self.assertRaises(ValueError): self.exercise()

    def test_metadata_contract_mismatch_or_changed_checksum_refuses_readiness(self):
        self.mutate_report = lambda r,u:r['migration_validation'].update(afterVersion=16) if u else None
        with self.assertRaisesRegex(ValueError, 'versions differ'): self.exercise()

    def test_changed_or_missing_https_root_between_recovery_points_is_refused(self):
        self.mutate_report = lambda r,u:r['recovery_preflight'].update(webCaRootSha256='f'*64) if not u else None
        with self.assertRaisesRegex(ValueError,'trust root changed'): self.exercise()
        self.output = self.root/'artifacts/releases/missing-trust'
        self.mutate_report = lambda r,u:r['recovery_preflight'].pop('webCaRootSha256')
        with self.assertRaisesRegex(ValueError,'trust binding is missing'): self.exercise()

    def test_boolean_https_negative_duration_and_empty_database_fingerprint_are_refused(self):
        mutations = [lambda r,u:r.update(trusted_https_workflow=False),
            lambda r,u:r.update(encrypted_exercise_elapsed_seconds=-1),
            lambda r,u:r['release_rollback']['phases'][0]['quiescentDatabase'].update(tables=0) if u else None]
        for index, mutation in enumerate(mutations):
            self.output = self.root / ('artifacts/releases/shape-refusal-'+str(index));self.mutate_report = mutation
            with self.subTest(index=index), self.assertRaises(ValueError): self.exercise()

    def test_prepared_gate_rechecks_tools_reports_crypto_archives_runtime_schema_and_expiry(self):
        self.exercise()
        cases = [(self.tools / 'release_prepare.py', 'Execution tool changed'), (self.reports[0], 'Proof changed'),
                 (self.identity, 'Key changed'), (self.root / 'backups/encrypted' / self.backups[0]['archive'], 'Point changed')]
        for path, content in cases:
            original = path.read_bytes();path.write_text(content)
            with self.subTest(path=path), self.assertRaises(ValueError): self.validate()
            path.write_bytes(original)
        self.runtime['app']['containerId'] = 'f'*64
        with self.assertRaisesRegex(ValueError, 'configuration/runtime'): self.validate()
        self.runtime['app']['containerId'] = 'b'*64
        with self.assertRaisesRegex(ValueError, 'Production schema'):
            prepare.validate_prepared(self.root, self.output, collect_schema=lambda root:self.upgraded, now=self.now_fn)
        self.now += timedelta(days=1)
        with self.assertRaisesRegex(ValueError, 'expired'): self.validate()

    def test_unknown_or_changed_execution_tool_bytes_refused_before_backup(self):
        (self.tools / 'unverified.py').write_text('UNTESTED CODE')
        with self.assertRaisesRegex(ValueError, 'tools differ'): self.exercise()
        self.assertFalse(self.calls)

    def test_recovery_executable_architecture_is_checked_before_backup(self):
        self.age.write_bytes(b'UNRECOGNIZED EXECUTABLE')
        with self.assertRaisesRegex(ValueError, 'architecture'): self.exercise()
        self.assertFalse(self.calls)

    def test_lock_existing_output_and_private_key_permissions_guard_before_backup(self):
        self.output.parent.mkdir(exist_ok=True)
        with (self.output.parent / '.release.lock').open('a') as lock:
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
            with self.assertRaises(BlockingIOError): self.exercise()
        self.identity.chmod(0o644)
        with self.assertRaisesRegex(ValueError, 'private'): self.exercise()
        self.assertFalse(self.calls)
        self.identity.chmod(0o600);self.output.mkdir()
        with self.assertRaisesRegex(ValueError, 'fresh'): self.exercise()
        self.assertFalse(self.calls)


if __name__ == '__main__': unittest.main()
