import copy
from datetime import datetime, timedelta, timezone
import fcntl
import json
from pathlib import Path
import sqlite3
import subprocess
import tempfile
import textwrap
import unittest
from unittest.mock import patch

import metrics_collector as metrics
import monitor


def payload():
    return {'inventory': dict.fromkeys(metrics.COUNTS, 0) | {'snapshot_age': None},
            'pilot': {'success_age_seconds': None, 'failed': False, 'clock_invalid': False},
            'operations': {'sampledAt': None, 'sampleAgeSeconds': None, 'snapshot': None,
                           'delivery': {'pending': 0, 'retrying': 0, 'due': 0, 'oldestPendingAgeSeconds': None}}}


class MetricsCollectorTest(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory()
        self.addCleanup(self.temporary.cleanup)
        self.directory = Path(self.temporary.name) / 'metrics'
        self.now = datetime(2026, 10, 3, 12, tzinfo=timezone.utc)

    def collect(self, now=None, capture=payload, backup=False):
        return metrics.collect(self.directory, capture, lambda: backup, now or self.now)

    def test_sql_stays_identical_to_application_contract(self):
        java = (metrics.ROOT / 'backend/src/main/java/ru/vzljot/platform/inventory/InventoryDiagnosticsRepository.java').read_text()
        sql = textwrap.dedent(java.split('static final String SQL="""')[1].split('"""')[0]).strip()
        stored = Path(metrics.__file__).with_name('inventory_metrics.sql').read_text().split('\n', 1)[1].strip()
        self.assertEqual(sql.replace('?::timestamptz', 'CURRENT_TIMESTAMP'), stored)
        self.assertIn('BEGIN ISOLATION LEVEL REPEATABLE READ READ ONLY;', metrics.query_sql())
        self.assertIn('SET LOCAL ROLE vzljot_runtime;', metrics.query_sql())

    def test_parser_rejects_unknown_private_fields_and_invalid_numbers(self):
        valid = payload()
        self.assertEqual(valid, metrics.parse_payload(json.dumps(valid)))
        for key, value in [('monitored', True), ('failed', -1), ('attempts_started', 2**63),
                           ('snapshot_age', float('nan')), ('snapshot_age', -1), ('snapshot_age', True),
                           ('installation_id', 'private')]:
            invalid = copy.deepcopy(valid)
            invalid['inventory'][key] = value
            with self.assertRaises(ValueError):
                metrics.parse_payload(json.dumps(invalid))
        for raw in ('{"inventory":{},"inventory":{},"pilot":{}}', 'null', 'x' * (metrics.MAX_PAYLOAD_BYTES + 1)):
            with self.assertRaises(ValueError):
                metrics.parse_payload(raw)

    def test_old_history_keeps_new_activation_fields_unknown_and_cannot_be_written_as_current(self):
        legacy = payload()
        del legacy['operations']
        del legacy['inventory']['paused']
        del legacy['inventory']['activation_conflict']
        with self.assertRaises(ValueError):
            metrics.parse_payload(json.dumps(legacy))
        self.collect()
        with sqlite3.connect(self.directory / 'metrics.sqlite3') as db:
            db.execute('UPDATE samples SET payload=?', (json.dumps(legacy),))
        current = metrics.read_latest(self.directory)['values']
        self.assertIsNone(current['inventory']['paused'])
        self.assertIsNone(current['inventory']['activation_conflict'])
        self.assertIsNone(current['operations'])
        with self.assertRaises(ValueError):
            metrics.parse_payload(json.dumps(current))
        self.assertEqual('OK', self.collect(self.now + timedelta(seconds=60)))
        self.assertEqual(0, metrics.read_latest(self.directory)['values']['inventory']['paused'])

    def test_legacy_reader_does_not_accept_partial_new_fields_or_private_data(self):
        for removed in (('paused',), ('activation_conflict',), ('paused','activation_conflict','failed')):
            invalid = payload()
            for key in removed:
                del invalid['inventory'][key]
            with self.assertRaises(ValueError):
                metrics.parse_payload(json.dumps(invalid), historical=True)

    def test_restart_failure_deferral_and_recovery_keep_no_old_values(self):
        self.assertEqual('OK', self.collect())
        self.assertEqual('OK', metrics.read_latest(self.directory)['state'])
        def failing():
            raise subprocess.CalledProcessError(1, 'fixture', stderr='PRIVATE ERROR')
        self.assertEqual('UNAVAILABLE', self.collect(self.now + timedelta(seconds=60), failing))
        self.assertIsNone(metrics.read_latest(self.directory)['values'])
        self.assertEqual((['METRICS_COLLECTOR_FAILED'], False),
                         metrics.assess_collector(self.now + timedelta(seconds=61), self.directory))
        self.assertEqual('DEFERRED', self.collect(self.now + timedelta(seconds=120), failing, backup=True))
        self.assertIsNone(metrics.read_latest(self.directory)['values'])
        self.assertEqual(([], True), metrics.assess_collector(self.now + timedelta(seconds=121), self.directory))
        self.assertEqual('OK', self.collect(self.now + timedelta(seconds=180)))
        with sqlite3.connect(self.directory / 'metrics.sqlite3') as db:
            self.assertEqual(4, db.execute('SELECT count(*) FROM samples').fetchone()[0])
            self.assertNotIn('PRIVATE', repr(db.execute('SELECT * FROM samples').fetchall()))
        self.assertEqual(0o600, (self.directory / 'metrics.sqlite3').stat().st_mode & 0o777)

    def test_invalid_capture_is_failed_without_leaking_data(self):
        self.collect(capture=lambda: {'private': 'source text'})
        self.assertEqual('UNAVAILABLE', metrics.read_latest(self.directory)['state'])
        self.assertIsNone(metrics.read_latest(self.directory)['values'])

    def test_watchdog_boundaries_and_unknown_history(self):
        self.assertEqual((['METRICS_COLLECTOR_STATUS_INVALID'], False), metrics.assess_collector(self.now, self.directory))
        self.collect()
        for delta, code in [(179, None), (180, 'METRICS_COLLECTOR_STALE'),
                            (-30, None), (-31, 'METRICS_COLLECTOR_CLOCK_INVALID')]:
            self.assertEqual(([code] if code else [], False),
                             metrics.assess_collector(self.now + timedelta(seconds=delta), self.directory))
        with sqlite3.connect(self.directory / 'metrics.sqlite3') as db:
            db.execute('PRAGMA user_version=2')
        self.assertEqual((['METRICS_COLLECTOR_STATUS_INVALID'], False), metrics.assess_collector(self.now, self.directory))

    def test_retention_caps_rows_and_age(self):
        with patch.object(metrics, 'MAX_SAMPLES', 3):
            for second in range(5):
                self.collect(self.now + timedelta(seconds=second))
        with sqlite3.connect(self.directory / 'metrics.sqlite3') as db:
            self.assertEqual(3, db.execute('SELECT count(*) FROM samples').fetchone()[0])
        self.collect(self.now + timedelta(days=14, seconds=4))
        with sqlite3.connect(self.directory / 'metrics.sqlite3') as db:
            self.assertEqual(1, db.execute('SELECT count(*) FROM samples').fetchone()[0])

    def test_clock_reversal_and_overlap_do_not_replace_newer_samples(self):
        self.collect()
        with self.assertRaises(ValueError):
            self.collect(self.now - timedelta(seconds=1))
        with (self.directory / '.collector.lock').open('a') as lock:
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
            self.assertEqual('ALREADY_RUNNING', self.collect(self.now + timedelta(seconds=60)))
        self.assertEqual(self.now.isoformat(), metrics.read_latest(self.directory)['collectedAtUtc'])

    def test_failed_insert_rolls_back_retention(self):
        self.collect()
        with sqlite3.connect(self.directory / 'metrics.sqlite3') as db:
            db.execute("CREATE TRIGGER refuse BEFORE INSERT ON samples BEGIN SELECT RAISE(ABORT, 'fixture'); END")
        with self.assertRaises(sqlite3.Error):
            self.collect(self.now + timedelta(days=15))
        self.assertEqual(self.now.isoformat(), metrics.read_latest(self.directory)['collectedAtUtc'])

    def test_storage_limit_and_privacy_are_enforced(self):
        self.collect()
        db = metrics.connect(self.directory)
        try:
            self.assertEqual(metrics.MAX_PAGES, db.execute('PRAGMA max_page_count').fetchone()[0])
        finally:
            db.close()
        path = self.directory / 'metrics.sqlite3'
        path.chmod(0o644)
        with self.assertRaises(ValueError):
            self.collect(self.now + timedelta(seconds=1))
        path.chmod(0o600)
        path.rename(self.directory / 'original.sqlite3')
        path.symlink_to(self.directory / 'original.sqlite3')
        with self.assertRaises(ValueError):
            self.collect(self.now + timedelta(seconds=1))

    def test_monitor_defers_existing_failure_then_clears_on_recovery(self):
        status, events = self.directory / 'status.json', self.directory / 'events.jsonl'
        self.collect()
        monitor.record(self.now, ['METRICS_COLLECTOR_FAILED'], status, events, emit=False)
        with patch.object(metrics, 'enabled', return_value=True), \
             patch.object(monitor, 'collect_services', return_value=monitor.CheckResult([])), \
             patch.object(metrics, 'assess_operations', return_value=([], False)), \
             patch.object(metrics, 'assess_collector', return_value=([], True)):
            result = monitor.collect(self.now)
            monitor.record(self.now, result.failures, status, events, emit=False, deferred_checks=result.deferred_checks)
        self.assertEqual(['METRICS_COLLECTOR_FAILED'], json.loads(status.read_text())['failures'])
        with patch.object(metrics, 'enabled', return_value=True), \
             patch.object(monitor, 'collect_services', return_value=monitor.CheckResult([])), \
             patch.object(metrics, 'assess_operations', return_value=([], False)), \
             patch.object(metrics, 'assess_collector', return_value=([], False)):
            result = monitor.collect(self.now)
            monitor.record(self.now, result.failures, status, events, emit=False, deferred_checks=result.deferred_checks)
        self.assertEqual([], json.loads(status.read_text())['failures'])

    def test_monitor_raises_collector_failure_without_changing_source_results(self):
        with patch.object(metrics, 'enabled', return_value=True), \
             patch.object(monitor, 'collect_services', return_value=monitor.CheckResult(['PILOT_REFRESH_FAILED'])), \
             patch.object(metrics, 'assess_operations', return_value=([], False)), \
             patch.object(metrics, 'assess_collector', return_value=(['METRICS_COLLECTOR_STALE'], False)):
            self.assertEqual(['METRICS_COLLECTOR_STALE', 'PILOT_REFRESH_FAILED'], monitor.collect(self.now).failures)


if __name__ == '__main__':
    unittest.main()
