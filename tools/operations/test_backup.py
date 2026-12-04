import subprocess
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch
import backup
import encrypted_backup


class BackupRecoveryTest(unittest.TestCase):
    def test_failed_dump_restarts_app_and_never_publishes_archive(self):
        calls = []
        def run(*args, **kwargs):
            calls.append(args)
            if args[0] == 'ps':
                return subprocess.CompletedProcess([], 0, stdout='test-container\n')
            if args[0] == 'exec':
                raise subprocess.CalledProcessError(1, 'pg_dump')
            return subprocess.CompletedProcess([], 0)
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            with patch.object(backup, 'ROOT', root), patch.object(backup, 'run', side_effect=run), \
                 patch.object(backup.subprocess, 'check_output', side_effect=['sha256:test\n', 'healthy\n']):
                with self.assertRaises(subprocess.CalledProcessError):
                    backup.main()
            self.assertIn(('start', 'app'), calls)
            self.assertFalse(list(root.rglob('*.tar.gz')))
            self.assertFalse(list(root.rglob('manifest.json')))

    def test_failed_dump_waits_for_app_health_before_starting_proxy(self):
        events = []
        inspection_results = iter(['sha256:test', 'unhealthy', 'starting', 'healthy'])

        def run(*args, **kwargs):
            events.append(('run',) + args)
            if args[0] == 'ps':
                return subprocess.CompletedProcess([], 0, stdout='test-container\n')
            if args[0] == 'exec':
                raise subprocess.CalledProcessError(1, 'pg_dump')
            return subprocess.CompletedProcess([], 0, stdout='')

        def check_output(args, **kwargs):
            result = next(inspection_results)
            events.append(('inspect', args[-1], result))
            return result + '\n'

        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            with patch.object(backup, 'ROOT', root), \
                 patch.object(backup, 'run', side_effect=run), \
                 patch.object(backup.subprocess, 'check_output', side_effect=check_output), \
                 patch.object(backup.time, 'sleep'):
                with self.assertRaises(subprocess.CalledProcessError) as raised:
                    backup.main()
            self.assertEqual(raised.exception.cmd, 'pg_dump')
            self.assertEqual(events[-5:], [
                ('run', 'start', 'app'),
                ('inspect', 'test-container', 'unhealthy'),
                ('inspect', 'test-container', 'starting'),
                ('inspect', 'test-container', 'healthy'),
                ('run', 'start', 'proxy'),
            ])
            self.assertFalse(list(root.rglob('*.tar.gz')))
            self.assertFalse(list(root.rglob('manifest.json')))

    def test_missing_running_app_is_not_started(self):
        with tempfile.TemporaryDirectory() as temporary:
            with patch.object(backup, 'ROOT', Path(temporary)), \
                 patch.object(backup, 'run', return_value=subprocess.CompletedProcess([], 0, stdout='')) as run:
                with self.assertRaisesRegex(RuntimeError, 'running application'):
                    backup.main()
                self.assertEqual(run.call_count, 1)

    def test_termination_during_owned_capture_still_restarts_the_original_application(self):
        calls = []
        def run(*args, **kwargs):
            calls.append(args)
            if args[0] == 'ps': return subprocess.CompletedProcess([], 0, stdout='owned-container\n')
            if args[0] == 'exec': raise SystemExit(143)
            return subprocess.CompletedProcess([], 0)
        with tempfile.TemporaryDirectory() as temporary, patch.object(backup, 'ROOT', Path(temporary)), \
                patch.object(backup, 'run', side_effect=run), \
                patch.object(backup.subprocess, 'check_output', side_effect=['sha256:synthetic\n', 'healthy\n']):
            with self.assertRaises(SystemExit): backup.main()
        self.assertIn(('start', 'app'), calls)

    def test_encrypted_backup_installs_termination_cleanup_and_refuses_nonlinux_before_files(self):
        arguments = ['encrypted_backup.py', '--age', '/synthetic/age', '--recipient-file', '/synthetic/recipient',
                     '--identity-file', '/synthetic/identity']
        with patch.object(encrypted_backup.sys, 'argv', arguments), patch.object(encrypted_backup.sys, 'platform', 'darwin'), \
                patch.object(encrypted_backup, 'install_termination_handler') as handler, \
                patch.object(encrypted_backup, 'capture') as capture:
            with self.assertRaisesRegex(ValueError, 'Linux'): encrypted_backup.main()
            handler.assert_called_once();capture.assert_not_called()


if __name__ == '__main__':
    unittest.main()
