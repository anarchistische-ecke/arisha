import json
from datetime import datetime, timedelta, timezone
from pathlib import Path
import tempfile
import unittest

from monitor import assess_backup, assess_pilot, assess_services, record


class MonitorTest(unittest.TestCase):
    def setUp(self):
        self.now = datetime(2026, 9, 30, 2, tzinfo=timezone.utc)

    def test_backup_missing_stale_and_current(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            self.assertEqual('BACKUP_METADATA_INVALID', assess_backup(root, self.now))
            name = '20260930T010000.000000Z.tar.gz.age'
            (root / name).write_bytes(b'encrypted')
            (root / (name + '.sha256')).write_text('0' * 64 + '  ' + name + '\n')
            latest = {'status': 'VERIFIED_LOCAL', 'archive': name,
                      'finishedAtUtc': (self.now - timedelta(hours=31)).isoformat()}
            (root / 'latest.json').write_text(json.dumps(latest))
            self.assertEqual('BACKUP_STALE', assess_backup(root, self.now))
            latest['finishedAtUtc'] = (self.now - timedelta(hours=1)).isoformat()
            (root / 'latest.json').write_text(json.dumps(latest))
            self.assertIsNone(assess_backup(root, self.now))
            (root / (name + '.sha256')).unlink()
            self.assertEqual('BACKUP_ARCHIVE_MISSING', assess_backup(root, self.now))

    def test_service_and_pilot_failures(self):
        self.assertEqual(['APP_UNHEALTHY', 'PROXY_DOWN'], assess_services({
            'postgres': {'State': 'running', 'Health': 'healthy'},
            'app': {'State': 'running', 'Health': 'unhealthy'}}))
        self.assertEqual('PILOT_REFRESH_FAILED', assess_pilot(json.dumps({
            'success': self.now.isoformat(), 'error': 'PILOT_REFRESH_FAILED'}), self.now))
        self.assertEqual('PILOT_REFRESH_STALE', assess_pilot(json.dumps({
            'success': (self.now - timedelta(minutes=6)).isoformat(), 'error': None}), self.now))
        self.assertIsNone(assess_pilot(json.dumps({
            'success': (self.now - timedelta(minutes=2)).isoformat(), 'error': None}), self.now))

    def test_transitions_are_durable_and_not_repeated(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            status, events = root / 'status.json', root / 'events.jsonl'
            self.assertEqual([{'kind': 'RAISED', 'code': 'APP_DOWN', 'atUtc': self.now.isoformat()}],
                             record(self.now, ['APP_DOWN'], status, events, emit=False))
            self.assertEqual([], record(self.now, ['APP_DOWN'], status, events, emit=False))
            self.assertEqual([{'kind': 'CLEARED', 'code': 'APP_DOWN', 'atUtc': self.now.isoformat()}],
                             record(self.now, [], status, events, emit=False))
            self.assertEqual(2, len(events.read_text().splitlines()))
            self.assertEqual('OK', json.loads(status.read_text())['status'])


if __name__ == '__main__':
    unittest.main()
