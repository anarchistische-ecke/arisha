import json
from datetime import datetime, timedelta, timezone
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
import monitor

from monitor import assess_backup, assess_pilot, assess_services, assess_source_health, record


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

    def test_source_health_reports_only_fixed_aggregate_codes(self):
        self.assertEqual(['INVENTORY_OWNER_EPOCH_MISMATCH', 'INVENTORY_REFRESH_FAILED', 'PILOT_REFRESH_FAILED'],
                         assess_source_health(json.dumps({'pilot': {'error': True}, 'inventory': {
                             'INVENTORY_REFRESH_FAILED': 2, 'INVENTORY_OWNER_EPOCH_MISMATCH': 1}}), self.now, True))
        self.assertEqual([], assess_source_health(json.dumps({'pilot': None, 'inventory': {}}), self.now, False))
        for invalid in ({'raw_source_name': 1}, {'INVENTORY_REFRESH_FAILED': True},
                        {'INVENTORY_REFRESH_FAILED': -1}, {'INVENTORY_REFRESH_FAILED': 0},
                        {'INVENTORY_REFRESH_FAILED': 'private diagnostic'}, [], None):
            self.assertEqual(['INVENTORY_STATUS_INVALID'], assess_source_health(
                json.dumps({'pilot': {}, 'inventory': invalid}), self.now, False))
        for invalid in ('invalid', '[]', 'null', '{"rows":"private source data"}'):
            self.assertEqual(['MONITOR_SOURCE_STATUS_INVALID'], assess_source_health(invalid, self.now, True))

    def test_pilot_age_boundary_and_malformed_status(self):
        for age, expected in ((179, None), (180, 'PILOT_REFRESH_STALE'),
                              (-30, None), (-31, 'PILOT_CLOCK_INVALID')):
            self.assertEqual(expected, assess_pilot(json.dumps({
                'success': (self.now - timedelta(seconds=age)).isoformat()}), self.now))
        for invalid in ('[]', 'null', '{"success":42}', '{"success":"2026-09-30T02:00:00"}'):
            self.assertEqual('PILOT_STATUS_INVALID', assess_pilot(invalid, self.now))

    def test_postgres_short_fractions_remain_valid_across_offsets_and_preserve_age(self):
        for fraction in ('1','12','123','1234','12345','123456'):
            expected=self.now.replace(microsecond=int(fraction.ljust(6,'0')))
            for stamp in ('2026-09-30T02:00:00.'+fraction+'+00:00',
                          '2026-09-30T02:00:00.'+fraction+'Z',
                          '2026-09-30T05:00:00.'+fraction+'+03:00'):
                self.assertEqual(0,monitor.age_seconds(stamp,expected))
                self.assertIsNone(assess_pilot(json.dumps({'success':stamp}),expected))
                self.assertEqual('PILOT_REFRESH_STALE',assess_pilot(json.dumps({'success':stamp}),expected+timedelta(seconds=180)))

    def test_pause_and_activation_conflict_raise_persist_and_clear_only_on_observed_recovery(self):
        for code in ('INVENTORY_REFRESH_PAUSED','INVENTORY_ACTIVATION_CONFLICT'):
            raw=json.dumps({'pilot': None,'inventory': {code: 1}})
            self.assertEqual([code], assess_source_health(raw,self.now,False))
            with tempfile.TemporaryDirectory() as temporary:
                root=Path(temporary);status=root/'status.json';events=root/'events.jsonl'
                record(self.now,[code],status,events,emit=False)
                self.assertEqual([],record(self.now,[],status,events,emit=False,deferred_checks=('SOURCE_HEALTH',)))
                self.assertEqual([code],json.loads(status.read_text())['failures'])
                self.assertEqual('CLEARED',record(self.now,[],status,events,emit=False)[0]['kind'])

    def test_backup_and_database_deferral_preserve_alerts_until_observed_recovery(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            status, events = root / 'status.json', root / 'events.jsonl'
            prior = ['APP_DOWN', 'INVENTORY_REFRESH_FAILED', 'PILOT_REFRESH_FAILED', 'DISK_80_PERCENT']
            record(self.now, prior, status, events, emit=False)
            transition = record(self.now, [], status, events, emit=False,
                                deferred_checks=tuple(monitor.DEFERRED_CODES))
            self.assertEqual(['DISK_80_PERCENT'], [entry['code'] for entry in transition])
            current = json.loads(status.read_text())
            self.assertEqual('ALERT', current['status'])
            self.assertEqual(prior[:3], current['failures'])
            # A second invocation loads persisted state; neither restart nor a
            # database outage clears a source failure without a successful probe.
            record(self.now, ['POSTGRES_DOWN'], status, events, emit=False, deferred_checks=('SOURCE_HEALTH',))
            self.assertEqual(['INVENTORY_REFRESH_FAILED', 'PILOT_REFRESH_FAILED', 'POSTGRES_DOWN'],
                             json.loads(status.read_text())['failures'])
            cleared = record(self.now, [], status, events, emit=False)
            self.assertEqual(3, len(cleared))
            self.assertTrue(all(entry['kind'] == 'CLEARED' for entry in cleared))
            self.assertEqual('OK', json.loads(status.read_text())['status'])

    def test_no_checks_cannot_report_ok_and_backup_failure_is_still_observed(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            status, events = root / 'status.json', root / 'events.jsonl'
            record(self.now, [], status, events, emit=False, deferred_checks=('SOURCE_HEALTH',))
            self.assertEqual('DEFERRED', json.loads(status.read_text())['status'])
            record(self.now, ['BACKUP_STALE'], status, events, emit=False, deferred_checks=('SOURCE_HEALTH',))
            self.assertEqual('ALERT', json.loads(status.read_text())['status'])

    def test_collect_checks_full_inventory_when_pilot_is_disabled(self):
        services = '\n'.join(json.dumps({'Service': name, 'State': 'running', 'Health': 'healthy'})
                             for name in ('app', 'postgres', 'proxy'))
        with patch.object(monitor, 'assess_backup', return_value=None), \
             patch.object(monitor.shutil, 'disk_usage', return_value=type('Disk', (), {'total': 100, 'free': 50})()), \
             patch.object(monitor, 'backup_active', return_value=False), \
             patch.object(monitor, 'pilot_auto_refresh_enabled', return_value=False), \
             patch.object(monitor, 'command', side_effect=[services, json.dumps({
                 'pilot': {'error': True}, 'inventory': {'INVENTORY_REFRESH_STALE': 2}})]) as command:
            result = monitor.collect(self.now)
            self.assertEqual(['INVENTORY_REFRESH_STALE'], result.failures)
            self.assertEqual((), result.deferred_checks)
            self.assertEqual(2, command.call_count)

    def test_invalid_query_output_defers_existing_source_alerts(self):
        services = json.dumps({'Service': 'postgres', 'State': 'running', 'Health': 'healthy'})
        with patch.object(monitor, 'assess_backup', return_value=None), \
             patch.object(monitor.shutil, 'disk_usage', return_value=type('Disk', (), {'total': 100, 'free': 50})()), \
             patch.object(monitor, 'backup_active', return_value=False), \
             patch.object(monitor, 'pilot_auto_refresh_enabled', return_value=True), \
             patch.object(monitor, 'command', side_effect=[services, 'malformed']):
            result = monitor.collect(self.now)
            self.assertIn('MONITOR_SOURCE_STATUS_INVALID', result.failures)
            self.assertEqual(('SOURCE_HEALTH',), result.deferred_checks)


if __name__ == '__main__':
    unittest.main()
