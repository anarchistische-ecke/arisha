import subprocess
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch
import backup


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

    def test_missing_running_app_is_not_started(self):
        with tempfile.TemporaryDirectory() as temporary:
            with patch.object(backup, 'ROOT', Path(temporary)), \
                 patch.object(backup, 'run', return_value=subprocess.CompletedProcess([], 0, stdout='')) as run:
                with self.assertRaisesRegex(RuntimeError, 'running application'):
                    backup.main()
                self.assertEqual(run.call_count, 1)


if __name__ == '__main__':
    unittest.main()
