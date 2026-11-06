import os
import sqlite3
import subprocess
import tempfile
import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import patch

import backup
import encrypted_backup


class BackupSpaceTest(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory()
        self.addCleanup(self.temporary.cleanup)
        self.root = Path(self.temporary.name)
        (self.root / '.env.production').write_bytes(b'SYNTHETIC_ENV=true\n')
        (self.root / 'compose.prod.yml').write_bytes(b'services: {}\n')
        inputs = self.root / 'deploy/private-native-policy/fixture'
        inputs.mkdir(parents=True)
        for name in ('source.bundle', 'verification.tar.gz'):
            with (inputs / name).open('wb') as stream:
                stream.truncate(40 * 1024 * 1024)
        self.database = 2 * 1024 * 1024
        self.artifact_kib = 1024
        self.proxy_kib = 512
        self.old_estimate = self.database + (self.artifact_kib + self.proxy_kib) * 1024 + 16 * 1024 * 1024

    def admit(self, free, max_bytes=15_000_000_000):
        with patch.object(encrypted_backup, 'ROOT', self.root), \
             patch.object(encrypted_backup.subprocess, 'check_output', side_effect=[
                 str(self.database), str(self.artifact_kib) + '\t/app/artifacts\n',
                 str(self.proxy_kib) + '\t/data\n']), \
             patch.object(encrypted_backup.shutil, 'disk_usage', return_value=SimpleNamespace(free=free)):
            return encrypted_backup.ensure_space(max_bytes)

    def test_large_retained_configuration_is_reserved_before_backup_admission(self):
        # This free space passed the old guard, but cannot safely stage its
        # retained source/configuration. No real Docker or production stop runs.
        old_threshold = 1024 ** 3 + 4 * self.old_estimate
        with self.assertRaisesRegex(RuntimeError, 'Insufficient free space'):
            self.admit(old_threshold + 1)
        _, config_bytes = backup.configuration_inputs(self.root)
        threshold = 1024 ** 3 + 4 * (self.old_estimate + config_bytes)
        with self.assertRaisesRegex(RuntimeError, 'Insufficient free space'):
            self.admit(threshold - 1)
        budget = self.admit(threshold)
        self.assertEqual(budget['configurationBytes'], config_bytes)
        self.assertEqual(budget['requiredFreeBytes'], threshold)

    def test_source_budget_includes_configuration_even_with_plenty_of_disk(self):
        with self.assertRaisesRegex(RuntimeError, 'Source size exceeds'):
            self.admit(100 * 1024 ** 3, self.old_estimate + 1)

    def test_estimated_configuration_is_the_configuration_actually_copied(self):
        (self.root / '.discovery-credentials.json').write_bytes(b'SYNTHETIC_PRIVATE_INPUT')
        _, size = backup.configuration_inputs(self.root)
        destination = self.root / 'captured'
        backup.copy_configuration(self.root, destination)
        members = {p.relative_to(destination).as_posix() for p in destination.rglob('*') if p.is_file()}
        self.assertEqual(members, {'.env.production', 'compose.prod.yml', '.discovery-credentials.json',
            'deploy/private-native-policy/fixture/source.bundle',
            'deploy/private-native-policy/fixture/verification.tar.gz'})
        self.assertEqual(sum(p.stat().st_size for p in destination.rglob('*') if p.is_file()), size)
        self.assertEqual(destination.stat().st_mode & 0o777, 0o700)

    def test_link_or_special_configuration_fails_before_any_container_probe(self):
        for kind in ('link', 'fifo'):
            with self.subTest(kind=kind):
                path = self.root / 'deploy/unexpected'
                if kind == 'link':path.symlink_to(self.root / 'absent-outside-input')
                else:os.mkfifo(path)
                try:
                    with patch.object(encrypted_backup, 'ROOT', self.root), \
                         patch.object(encrypted_backup.subprocess, 'check_output') as probe:
                        with self.assertRaisesRegex(RuntimeError, 'configuration'):
                            encrypted_backup.ensure_space(15_000_000_000)
                        probe.assert_not_called()
                finally:path.unlink()

    def test_status_wal_is_included_in_the_snapshot_staging_budget(self):
        directory = self.root / 'artifacts/operations/public-status'
        directory.mkdir(parents=True)
        database = directory / 'history.sqlite3';database.write_bytes(b'SYNTHETIC_DB');database.chmod(0o600)
        wal = directory / 'history.sqlite3-wal';wal.write_bytes(b'SYNTHETIC_COMMITTED_WAL');wal.chmod(0o600)
        size = database.stat().st_size + wal.stat().st_size
        _, config_bytes = backup.configuration_inputs(self.root)
        threshold = 1024 ** 3 + 4 * (self.old_estimate + config_bytes + size)
        with self.assertRaisesRegex(RuntimeError, 'Insufficient free space'):
            self.admit(threshold - 1)
        self.assertEqual(self.admit(threshold)['statusHistoryUpperBytes'], size)
        wal.unlink();wal.symlink_to(self.root / 'absent-private-file')
        with self.assertRaisesRegex(ValueError, 'private status history'):
            backup.public_status_size(self.root)

    def test_uncheckpointed_status_history_snapshot_fits_the_reserved_upper_size(self):
        directory = self.root / 'artifacts/operations/public-status';directory.mkdir(parents=True)
        path = directory / 'history.sqlite3'
        with sqlite3.connect(path) as original:
            path.chmod(0o600)
            original.execute('PRAGMA journal_mode=WAL');original.execute('PRAGMA wal_autocheckpoint=0')
            original.execute('CREATE TABLE synthetic_history(value BLOB)')
            original.execute('INSERT INTO synthetic_history VALUES (?)', (b'SYNTHETIC_OBSERVATION' * 8192,))
            original.commit()
            self.assertTrue(path.with_name(path.name + '-wal').exists())
            reserved = backup.public_status_size(self.root)
            destination = self.root / 'snapshot'
            with patch.object(backup, 'ROOT', self.root):backup.snapshot_public_status(destination)
            copied = destination / 'artifacts/public-status/history.sqlite3'
            self.assertLessEqual(copied.stat().st_size, reserved)
            with sqlite3.connect(copied) as restored:
                self.assertEqual(restored.execute('SELECT length(value) FROM synthetic_history').fetchone()[0],
                                 len(b'SYNTHETIC_OBSERVATION') * 8192)

    def test_configuration_failure_during_capture_still_recovers_both_services(self):
        (self.root / 'deploy/unexpected').symlink_to(self.root / 'absent-private-input')
        calls = []
        def run(*args, **kwargs):
            calls.append(args)
            if args[0] == 'ps':return subprocess.CompletedProcess([], 0, stdout='synthetic-container\n')
            if args[0] == 'cp':Path(args[2]).mkdir()
            return subprocess.CompletedProcess([], 0)
        with patch.object(backup, 'ROOT', self.root), patch.object(backup, 'run', side_effect=run), \
             patch.object(backup.subprocess, 'check_output', side_effect=['sha256:synthetic\n', 'healthy\n']):
            with self.assertRaisesRegex(RuntimeError, 'configuration'):
                backup.capture(self.root / 'capture')
        self.assertIn(('start', 'app'), calls);self.assertIn(('start', 'proxy'), calls)
        self.assertFalse(list(self.root.glob('*.tar.gz')))


if __name__ == '__main__':
    unittest.main()
