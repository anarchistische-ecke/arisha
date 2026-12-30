from datetime import datetime, timezone
import fcntl
import os
from pathlib import Path
import sys
import tempfile
from types import SimpleNamespace
import unittest
from unittest.mock import patch

import backup
import encrypted_backup
import metrics_collector
import monitor


class BackupLockTest(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name)
        self.path = self.root / 'backups/.backup.lock'
        self.path.parent.mkdir()
        self.path.write_text('existing lock')
        os.utime(self.path, (1000000000, 1000000000))
        self.original_mtime = self.path.stat().st_mtime_ns
        for module in (backup, encrypted_backup, metrics_collector, monitor):
            replace_root = patch.object(module, 'ROOT', self.root)
            replace_root.start()
            self.addCleanup(replace_root.stop)

    def test_overlapping_probes_do_not_report_a_backup(self):
        real_flock = fcntl.flock
        for outer, inner in [(monitor, metrics_collector), (metrics_collector, monitor)]:
            nested = []

            def probe_while_locked(fd, operation):
                real_flock(fd, operation)
                if operation & fcntl.LOCK_NB:
                    with patch.object(fcntl, 'flock', real_flock):
                        nested.append(inner.backup_active())

            with self.subTest(outer=outer.__name__), patch.object(fcntl, 'flock', probe_while_locked):
                self.assertFalse(outer.backup_active())
                self.assertEqual(nested, [False])
                self.assertEqual(self.path.stat().st_mtime_ns, self.original_mtime)

    def test_writer_defers_checks_and_only_old_writer_triggers_alarm(self):
        now = datetime.now(timezone.utc)
        disk = SimpleNamespace(total=100, free=80)
        with self.path.open('a') as lock, patch.object(monitor, 'assess_backup', return_value=None), \
                patch.object(monitor.shutil, 'disk_usage', return_value=disk), \
                patch.object(monitor, 'command', side_effect=AssertionError('unexpected service probe')):
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
            self.assertTrue(metrics_collector.backup_active())
            for seconds, expected in [(1801, ['BACKUP_JOB_STALLED']), (1800, [])]:
                stamp = int(now.timestamp()) - seconds
                os.utime(self.path, (stamp, stamp))
                result = monitor.collect_services(now.replace(microsecond=0))
                self.assertEqual(result.failures, expected)
                self.assertTrue(result.deferred_checks)

    def test_losing_backup_does_not_reset_the_active_writer_age(self):
        argv = ['encrypted_backup.py', '--age', 'fake', '--identity-file', 'fake',
                '--recipient-file', 'fake']
        with self.path.open('a') as lock, patch.object(os, 'umask'), \
                patch.object(sys, 'argv', argv), patch.object(sys, 'platform', 'linux'), \
                patch.object(encrypted_backup, 'install_termination_handler'):
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
            for job in (backup, encrypted_backup):
                with self.subTest(job=job.__name__), patch.object(job, 'capture') as capture:
                    with self.assertRaises(BlockingIOError):
                        job.main()
                    capture.assert_not_called()
                    self.assertEqual(self.path.stat().st_mtime_ns, self.original_mtime)
                    self.assertEqual(self.path.read_text(), 'existing lock')

    def test_successful_backup_refreshes_lock_and_releases_it(self):
        def capture():
            self.assertGreater(self.path.stat().st_mtime_ns, self.original_mtime)
            self.assertTrue(metrics_collector.backup_active())
            self.assertTrue(monitor.backup_active())

        with patch.object(os, 'umask'), patch.object(backup, 'capture', side_effect=capture) as run:
            backup.main()
            run.assert_called_once_with()
        self.assertFalse(metrics_collector.backup_active())
        self.assertFalse(monitor.backup_active())


if __name__ == '__main__':
    unittest.main()
