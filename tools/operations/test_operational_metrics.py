import copy
from datetime import datetime, timedelta, timezone
import json
from pathlib import Path
import sqlite3
import tempfile
import unittest
from unittest.mock import patch

import metrics_collector as collector
import monitor
import operational_metrics as operations
import host_monitoring_drill
from test_metrics_collector import payload


def observation(now, reasons=()):
    snapshot = {'sampledAt': now.isoformat(), 'state': 'WARNING' if reasons else 'OK',
        'http': {key: {'available': True, 'value': 0.0} for key in operations.HTTP},
        'jvm': {key: {'available': True, 'value': 0.0} for key in operations.JVM},
        'inventory': {key: {'available': True, 'value': 0.0} for key in operations.INVENTORY},
        'jobs': {key: dict.fromkeys(operations.QUEUE_COUNTS, 0) for key in ('readings', 'inventory')},
        'outboxPending': 0, 'reasonCodes': list(reasons)}
    snapshot['inventory']['available']['value'] = 1.0
    for code in reasons:
        if code == 'EXPORT_QUEUE_STALE':
            snapshot['jobs']['inventory'].update(queued=1, oldestQueuedAgeSeconds=300.0)
        elif code == 'EXPORT_WORKER_STALE':
            snapshot['jobs']['readings'].update(running=1, staleRunning=1)
        elif code == 'INVENTORY_DIAGNOSTICS_UNAVAILABLE':
            snapshot['inventory']['available'] = {'available': False}
            snapshot['state'] = 'UNKNOWN'
        elif code.startswith('INVENTORY_'):
            snapshot['inventory'][code.removeprefix('INVENTORY_').lower()]['value'] = 1.0
    result = payload()
    result['operations'] = {'sampledAt': now.isoformat(), 'sampleAgeSeconds': 0.0, 'snapshot': snapshot,
        'delivery': {'pending': 0, 'retrying': 0, 'due': 0, 'oldestPendingAgeSeconds': None}}
    return result


class OperationalMetricsTest(unittest.TestCase):
    def setUp(self):
        self.now = datetime(2026, 10, 6, tzinfo=timezone.utc)
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.directory = Path(self.temp.name) / 'metrics'

    def collect(self, second=0, reasons=(), value=None, backup=False):
        now = self.now + timedelta(seconds=second)
        return collector.collect(self.directory, lambda: value or observation(now, reasons), lambda: backup, now)

    def test_actual_application_key_sets_and_reason_allowlist(self):
        java = (collector.ROOT / 'backend/src/main/java/ru/vzljot/platform/administration/OperationalTelemetry.java').read_text()
        for code in operations.REASONS:
            self.assertIn('"' + code + '"', java)
        self.assertEqual(observation(self.now), collector.parse_payload(json.dumps(observation(self.now))))
        for code in operations.REASONS:
            valid = observation(self.now, [code])
            self.assertEqual(valid, collector.parse_payload(json.dumps(valid)))

    def test_optional_nulls_and_unavailable_metrics_keep_unknown_values(self):
        value = observation(self.now)
        snapshot = value['operations']['snapshot']
        snapshot['http']['meanDurationMs'] = {'available': False}
        snapshot['jvm']['cpuUsage'] = {'available': False, 'value': None}
        snapshot['outboxOldestAgeSeconds'] = None
        snapshot['jobs']['inventory']['oldestRunningAgeSeconds'] = None
        self.assertEqual(value, collector.parse_payload(json.dumps(value)))

    def test_private_fields_are_rejected_at_every_level(self):
        for path in ((), ('operations',), ('operations', 'delivery'), ('operations', 'snapshot'),
                     ('operations', 'snapshot', 'http'), ('operations', 'snapshot', 'http', 'requests'),
                     ('operations', 'snapshot', 'jobs', 'inventory')):
            value = observation(self.now)
            target = value
            for key in path:
                target = target[key]
            target['private'] = 'credential source actor route path filter error'
            with self.assertRaises(ValueError):
                collector.parse_payload(json.dumps(value))
            self.collect(value=value)
            self.assertIsNone(collector.read_latest(self.directory)['values'])
            # Isolate each invalid sample without reversing the retained clock.
            self.now += timedelta(seconds=1)
        with sqlite3.connect(self.directory / 'metrics.sqlite3') as db:
            self.assertNotIn('credential', repr(db.execute('SELECT * FROM samples').fetchall()))

    def test_invalid_metrics_counters_and_ages_fail_closed(self):
        for bad in (True, -1, float('nan'), float('inf'), 'private', 10**1000):
            value = observation(self.now)
            value['operations']['snapshot']['http']['requests']['value'] = bad
            with self.assertRaises(ValueError):
                collector.parse_payload(json.dumps(value))
        for bad in (True, -1, 2**63, 1.5, 'private'):
            value = observation(self.now)
            value['operations']['snapshot']['jobs']['inventory']['queued'] = bad
            with self.assertRaises(ValueError):
                collector.parse_payload(json.dumps(value))
        for bad in (True, -1, float('nan'), float('inf')):
            value = observation(self.now)
            value['operations']['delivery']['oldestPendingAgeSeconds'] = bad
            with self.assertRaises(ValueError):
                collector.parse_payload(json.dumps(value))

    def test_inconsistent_availability_state_and_reason_cannot_claim_health(self):
        for mutate in (
            lambda s: s['http']['requests'].update(available=False),
            lambda s: s['http']['requests'].pop('value'),
            lambda s: s.update(reasonCodes=['PRIVATE']),
            lambda s: s.update(reasonCodes=['HTTP_SERVER_ERRORS']*2, state='WARNING'),
            lambda s: s.update(reasonCodes=['HTTP_SERVER_ERRORS']),
            lambda s: s['jobs']['readings'].update(staleRunning=1),
            lambda s: s['jobs']['readings'].update(queued=1, oldestQueuedAgeSeconds=300),
            lambda s: s['inventory']['failed'].update(value=1),
        ):
            value = observation(self.now)
            mutate(value['operations']['snapshot'])
            with self.assertRaises(ValueError):
                collector.parse_payload(json.dumps(value))

    def test_timestamp_and_database_key_must_agree(self):
        for bad in (None, True, '2026-10-06T00:00:00', 'private', '2026-10-06T01:00:00Z'):
            value = observation(self.now)
            value['operations']['snapshot']['sampledAt'] = bad
            with self.assertRaises(ValueError):
                collector.parse_payload(json.dumps(value))
        for key in ('sampledAt', 'sampleAgeSeconds'):
            value = payload()
            value['operations'][key] = self.now.isoformat() if key == 'sampledAt' else 0
            with self.assertRaises(ValueError):
                collector.parse_payload(json.dumps(value))

    def test_database_age_and_host_elapsed_have_exact_watchdog_boundaries(self):
        for age, elapsed, code in ((179, 0, None), (179, 1, 'APP_TELEMETRY_STALE'),
                                   (0, 180, 'APP_TELEMETRY_UNAVAILABLE'),
                                   (-30, 0, None), (-31, 0, 'APP_TELEMETRY_CLOCK_INVALID'),
                                   (0, -31, 'APP_TELEMETRY_CLOCK_INVALID')):
            value = observation(self.now)['operations']
            value['sampleAgeSeconds'] = age
            self.assertEqual(([code] if code else [], bool(code)), operations.assess(value, elapsed))

    def test_historical_pre_v16_samples_remain_unknown(self):
        self.collect()
        value = payload()
        del value['operations']
        with sqlite3.connect(self.directory / 'metrics.sqlite3') as db:
            db.execute('UPDATE samples SET payload=?', (json.dumps(value),))
        self.assertIsNone(collector.read_latest(self.directory)['values']['operations'])
        self.assertEqual((['APP_TELEMETRY_UNAVAILABLE'], True), collector.assess_operations(self.now, self.directory))
        with self.assertRaises(ValueError):
            collector.parse_payload(json.dumps(value))

    def test_pre_v16_schema_query_keeps_pilot_inventory_and_marks_application_unknown(self):
        query=collector.query_sql()
        self.assertIn("to_regclass('public.operational_telemetry')", query)
        self.assertIn('\\if :has_operational_tables', query)
        self.assertIn('SELECT NULL::json', query)
        value=payload();value['operations']=None
        self.assertEqual(value,collector.parse_payload(json.dumps(value)))
        self.collect(value=value)
        self.assertEqual((['APP_TELEMETRY_UNAVAILABLE'], True),collector.assess_operations(self.now,self.directory))

    def test_unknown_stale_failure_backup_preserve_incidents_until_observed_recovery(self):
        status, events = self.directory / 'status.json', self.directory / 'events.jsonl'
        collector_assess = lambda n: original_collector_assess(n, self.directory)
        app_assess = lambda n: original_app_assess(n, self.directory)
        original_collector_assess = collector.assess_collector
        original_app_assess = collector.assess_operations
        with patch.object(collector, 'enabled', return_value=True), \
             patch.object(monitor, 'collect_services', return_value=monitor.CheckResult([])):
            # Use actual private history, assessment and durable transition files.
            for second, reasons, backup in ((0, ['HTTP_SERVER_ERRORS'], False),
                    (60, ['HTTP_SERVER_ERRORS'], False), (120, [], True),
                    (180, ['INVENTORY_DIAGNOSTICS_UNAVAILABLE'], False), (240, [], False)):
                self.collect(second, reasons, backup=backup)
                now = self.now + timedelta(seconds=second)
                with patch.object(collector, 'assess_collector', side_effect=lambda n: collector_assess(n)), \
                     patch.object(collector, 'assess_operations', side_effect=lambda n: app_assess(n)):
                    result = monitor.collect(now)
                monitor.record(now, result.failures, status, events, emit=False, deferred_checks=result.deferred_checks)
                if second in (120, 180):
                    self.assertIn('APP_HTTP_SERVER_ERRORS', json.loads(status.read_text())['failures'])
            transitions = [json.loads(line) for line in events.read_text().splitlines()]
            http = [t for t in transitions if t['code'] == 'APP_HTTP_SERVER_ERRORS']
            self.assertEqual(['RAISED', 'CLEARED'], [t['kind'] for t in http])
            self.assertEqual('OK', json.loads(status.read_text())['status'])

    def test_http_counter_total_does_not_reopen_a_recovered_sampling_window(self):
        value = observation(self.now)
        value['operations']['snapshot']['http']['serverErrors']['value'] = 200
        self.assertEqual(([], False), operations.assess(operations.parse(value['operations']), 0))

    def test_physical_drill_linux_boundary_precedes_image_or_configuration_access(self):
        with patch.object(host_monitoring_drill.sys, 'platform', 'darwin'), \
             patch.object(host_monitoring_drill, 'saved_release') as image:
            with self.assertRaisesRegex(RuntimeError, 'Linux'):
                host_monitoring_drill.execute(None, None)
            image.assert_not_called()

    def test_disposable_services_have_real_health_probes_without_replacing_the_image(self):
        drill=host_monitoring_drill.HostDrill(Path(self.temp.name),Path(self.temp.name))
        with patch.object(host_monitoring_drill.CliDrill,'create',side_effect=lambda kind,name,args:args):
            postgres=drill.create('container',drill.name,['postgres:18.6-alpine3.23'])
            app=drill.create('container',drill.name+'-app',['sha256:'+'a'*64])
        self.assertIn('pg_isready',postgres[postgres.index('--health-cmd')+1])
        self.assertIn('/actuator/health/readiness',app[app.index('--health-cmd')+1])
        self.assertEqual('sha256:'+'a'*64,app[-1])
        self.assertNotIn('--entrypoint',app)

    def test_stale_missing_and_failed_observations_preserve_prior_fixed_incidents(self):
        self.collect(reasons=['EXPORT_QUEUE_STALE'])
        status, events = self.directory / 'status.json', self.directory / 'events.jsonl'
        monitor.record(self.now, ['APP_EXPORT_QUEUE_STALE'], status, events, emit=False)
        for second, value in ((60, payload()), (120, observation(self.now))):
            if second == 120:
                value['operations']['sampleAgeSeconds'] = 181
            self.collect(second, value=value)
            codes, deferred = collector.assess_operations(self.now+timedelta(seconds=second), self.directory)
            self.assertTrue(deferred)
            monitor.record(self.now, codes, status, events, emit=False, deferred_checks=('APPLICATION_HEALTH',))
            self.assertIn('APP_EXPORT_QUEUE_STALE', json.loads(status.read_text())['failures'])
        collector.collect(self.directory, lambda: {'private': 'raw failure'}, lambda: False,
                          self.now+timedelta(seconds=180))
        codes, deferred = collector.assess_operations(self.now+timedelta(seconds=180), self.directory)
        self.assertEqual((['APP_TELEMETRY_UNAVAILABLE'], True), (codes, deferred))
        monitor.record(self.now, codes, status, events, emit=False, deferred_checks=('APPLICATION_HEALTH',))
        self.assertIn('APP_EXPORT_QUEUE_STALE', json.loads(status.read_text())['failures'])
        self.collect(240)
        self.assertEqual(([], False), collector.assess_operations(self.now+timedelta(seconds=240), self.directory))
        recovered=monitor.record(self.now, [], status, events, emit=False)
        self.assertEqual({'APP_EXPORT_QUEUE_STALE', 'APP_TELEMETRY_UNAVAILABLE'}, {t['code'] for t in recovered})

    def test_duplicate_nested_keys_and_utf8_byte_bound_are_rejected(self):
        raw=json.dumps(observation(self.now))
        with self.assertRaises(ValueError):
            collector.parse_payload(raw.replace('"available": true', '"available": true, "available": true', 1))
        # Bound bytes, including Unicode; a character-count limit is insufficient.
        with patch.object(collector, 'MAX_PAYLOAD_BYTES', 4):
            with self.assertRaisesRegex(ValueError, 'Oversized'):
                collector.parse_payload('"яя"')

    def test_capacity_retires_oldest_samples_without_losing_latest_or_growing_file(self):
        # Maximal finite numeric widths make the payload occupy several pages.
        value = observation(self.now)
        for group in ('http', 'jvm'):
            for metric in value['operations']['snapshot'][group].values():
                metric['value'] = 1.7976931348623157e308
        for queue in value['operations']['snapshot']['jobs'].values():
            queue.update(dict.fromkeys(operations.QUEUE_COUNTS, 2**63-1))
        value['operations']['snapshot']['reasonCodes'] = ['EXPORT_WORKER_STALE']
        value['operations']['snapshot']['state'] = 'WARNING'
        with patch.object(collector, 'MAX_PAGES', 20):
            for second in range(50):
                self.collect(second, value=value)
        with sqlite3.connect(self.directory / 'metrics.sqlite3') as db:
            count = db.execute('SELECT count(*) FROM samples').fetchone()[0]
            self.assertGreater(count, 0)
            self.assertLess(count, 50)
        self.assertLessEqual((self.directory / 'metrics.sqlite3').stat().st_size, 20 * 4096)
        self.assertEqual((self.now + timedelta(seconds=49)).isoformat(), collector.read_latest(self.directory)['collectedAtUtc'])


if __name__ == '__main__':
    unittest.main()
