from datetime import datetime, timezone, timedelta
import hashlib
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
import pull_backups


class PullVerificationTest(unittest.TestCase):
    def run_pull(self, age_hours=0, tamper=False):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        root = Path(temporary.name)
        stamp = datetime.now(timezone.utc) - timedelta(hours=age_hours)
        name = stamp.strftime('%Y%m%dT%H%M%S.%fZ.tar.gz.age')
        payload = b'synthetic encrypted fixture'
        (root / name).write_bytes(payload + (b'changed' if tamper else b''))
        (root / (name + '.sha256')).write_text(hashlib.sha256(payload).hexdigest() + '  ' + name + '\n')
        arguments = ['pull_backups.py', '--server', 'synthetic', '--remote-root', '/synthetic', '--destination', str(root)]
        with patch('sys.argv', arguments), patch.object(pull_backups.subprocess, 'run'):
            if tamper or age_hours > 36:
                with self.assertRaises(RuntimeError):
                    pull_backups.main()
            else:
                pull_backups.main()
        return json.loads((root / 'status.json').read_text())

    def test_valid_transfer_has_confirmed_recovery_point(self):
        self.assertEqual(self.run_pull()['status'], 'OK')

    def test_changed_bytes_fail_even_when_transfer_succeeds(self):
        self.assertEqual(self.run_pull(tamper=True)['status'], 'FAILED')

    def test_fresh_transfer_of_old_backup_is_still_stale(self):
        self.assertEqual(self.run_pull(age_hours=37)['status'], 'FAILED')


if __name__ == '__main__':
    unittest.main()
