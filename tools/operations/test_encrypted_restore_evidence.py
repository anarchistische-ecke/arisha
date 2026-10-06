import json
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import patch

import run_encrypted_restore as restore


class EncryptedRestoreEvidenceTest(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory();self.addCleanup(self.temporary.cleanup)
        self.root = Path(self.temporary.name).resolve();self.backups = self.root / 'backups/encrypted';self.backups.mkdir(parents=True)
        self.archive = self.backups / 'synthetic.tar.gz.age';self.archive.write_bytes(b'SYNTHETIC ENCRYPTED ARCHIVE STUB')
        self.checksum = restore.file_sha256(self.archive)
        (self.backups / 'latest.json').write_text(json.dumps({'status': 'VERIFIED_LOCAL', 'archive': self.archive.name}))
        (self.backups / (self.archive.name+'.sha256')).write_text(self.checksum + '  ' + self.archive.name)
        self.output = self.root / 'artifacts/releases/exercise'
        self.args = ['run_encrypted_restore.py', '--age', '/synthetic/age', '--identity-file', '/synthetic/private-key',
            '--app-image', 'vzljot-operations:candidate', '--candidate-release', 'artifacts/releases/candidate',
            '--rollback-release', 'artifacts/releases/fallback', '--output', str(self.output),
            '--https-workflow', '--metrics', '--durable-inventory']
        self.calls = [];self.failure = False;self.cleanup_confirmed = True;self.changed_archive = False
        self.addCleanup(patch.stopall)
        patch.object(restore, 'ROOT', self.root).start();patch.object(restore.sys, 'platform', 'linux').start()
        patch.object(restore.sys, 'argv', self.args).start();patch.object(restore, 'install_termination_handler').start()
        patch.object(restore, 'run_owned', side_effect=self.command).start()
        patch.object(restore, 'extract_backup', side_effect=self.extract).start();patch('builtins.print').start()

    def extract(self, archive, contents, **kwargs):
        directory = contents / 'synthetic';directory.mkdir()
        (directory / 'postgres.dump').write_bytes(b'SYNTHETIC DUMP STUB')
        return directory, {'status': 'VERIFIED_CONTENTS'}

    def command(self, command, **kwargs):
        self.calls.append((command, kwargs))
        if '--decrypt' in command:
            Path(command[command.index('--output')+1]).write_bytes(b'SYNTHETIC PLAINTEXT STUB');return
        directory = Path(command[2])
        (directory / 'release-rollback-verification.json').write_text(json.dumps({'result': 'PASS', 'scope': 'SYNTHETIC CHILD STUB'}))
        if self.failure: raise subprocess.CalledProcessError(1, command)
        if self.changed_archive: self.archive.write_bytes(b'CHANGED SYNTHETIC ARCHIVE')
        report = dict(result='PASS', application='SYNTHETIC CHILD STUB', trusted_https_workflow='STUB',
            verified_artifacts=0, restore_elapsed_seconds=0, resources_removed=self.cleanup_confirmed,
            durable_inventory={'result': 'PASS'}, release_rollback={'result': 'PASS'})
        (directory / 'restore-verification.json').write_text(json.dumps(report))

    def report(self): return json.loads((self.output / 'restore-verification.json').read_text())

    def test_fresh_evidence_binds_encrypted_point_and_only_succeeds_after_child_cleanup(self):
        restore.main()
        report = self.report()
        self.assertEqual('PASS', report['result']);self.assertTrue(report['resources_removed'])
        self.assertEqual(self.checksum, report['encrypted_archive_sha256'])
        self.assertEqual(self.archive.name, report['recovery_point'])
        self.assertEqual(3600, self.calls[1][1]['timeout'])
        self.assertIn('--rollback-release', self.calls[1][0])
        self.assertEqual([], list(self.root.glob('backups/restore-exercise-*')))
        self.assertEqual(0o600, (self.output / 'restore-verification.json').stat().st_mode & 0o777)

    def test_child_failure_preserves_failure_evidence_before_plaintext_erasure(self):
        self.failure = True
        with self.assertRaises(subprocess.CalledProcessError): restore.main()
        report = self.report()
        self.assertEqual('FAIL', report['result']);self.assertFalse(report['resources_removed'])
        self.assertEqual(self.checksum, report['encrypted_archive_sha256'])
        self.assertEqual('SYNTHETIC CHILD STUB', report['release_rollback']['scope'])
        self.assertNotIn('private-key', json.dumps(report))
        self.assertEqual([], list(self.root.glob('backups/restore-exercise-*')))

    def test_missing_cleanup_acknowledgement_or_changed_archive_never_publishes_success(self):
        self.cleanup_confirmed = False
        with self.assertRaisesRegex(RuntimeError, 'cleanup'): restore.main()
        self.assertEqual('FAIL', self.report()['result'])
        (self.output / 'restore-verification.json').unlink();self.output.rmdir()
        self.cleanup_confirmed = True;self.changed_archive = True
        with self.assertRaisesRegex(RuntimeError, 'changed'): restore.main()
        self.assertEqual('FAIL', self.report()['result'])

    def test_existing_or_outside_output_refused_before_decryption(self):
        self.output.mkdir(parents=True)
        with self.assertRaisesRegex(ValueError, 'fresh'): restore.main()
        self.assertFalse(self.calls)
        self.args[self.args.index('--output')+1] = str(self.root / 'backups/not-release')
        with self.assertRaisesRegex(ValueError, 'fresh'): restore.main()
        self.assertFalse(self.calls)

    def test_rollback_requires_complete_probe_arguments_and_separate_load(self):
        for flag in ('--output', '--candidate-release', '--https-workflow', '--metrics', '--durable-inventory'):
            arguments = list(self.args);index = arguments.index(flag)
            del arguments[index:index+2 if flag in ('--output', '--candidate-release') else index+1]
            with patch.object(restore.sys, 'argv', arguments), self.assertRaises(SystemExit): restore.main()
        with patch.object(restore.sys, 'argv', self.args+['--inventory-load']), self.assertRaises(SystemExit): restore.main()
        self.assertFalse(self.calls)

    def test_explicit_recovery_point_is_independent_of_latest_pointer(self):
        (self.backups / 'latest.json').write_text(json.dumps({'status': 'UNRELATED_NEW_POINTER', 'archive': '../other.age'}))
        self.args += ['--recovery-point', self.archive.name]
        restore.main()
        self.assertEqual(self.archive.name, self.report()['recovery_point'])
        self.assertIn('exercise_finished_at_utc', self.report())
        self.assertGreaterEqual(self.report()['backup_age_at_exercise_finish_seconds'], 0)

    def test_explicit_point_path_escape_or_symlink_refused_before_decryption(self):
        arguments = self.args+['--recovery-point', '../elsewhere.tar.gz.age']
        with patch.object(restore.sys, 'argv', arguments), self.assertRaisesRegex(RuntimeError, 'archive name'): restore.main()
        self.archive.unlink();self.archive.symlink_to(self.backups / 'latest.json')
        with patch.object(restore.sys, 'argv', self.args+['--recovery-point', self.archive.name]), self.assertRaisesRegex(ValueError, 'link'): restore.main()
        self.assertFalse(self.calls)


if __name__ == '__main__': unittest.main()
