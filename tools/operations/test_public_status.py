import json
import subprocess
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

import public_status as status
from test_metrics_collector import payload


class PublicStatusTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.directory = Path(self.temp.name) / 'history'
        self.db = status.connect(self.directory)
        self.addCleanup(self.db.close)
        self.now = 1793707200  # A fixed UTC minute.
        self.up = dict.fromkeys(status.COMPONENTS, 'up')

    def test_missing_minutes_and_unobserved_days_are_unknown_not_uptime(self):
        status.record(self.db, self.now, self.up)
        status.record(self.db, self.now + 120, self.up | {'database': 'down'})
        report = status.report(self.db, self.now + 120, self.up)
        total = {state: sum(d['counts']['overall'][state] for d in report['days']) for state in status.STATES}
        self.assertEqual(total['up'], 1)
        self.assertEqual(total['down'], 1)
        self.assertGreater(total['unknown'], 128000)
        self.assertEqual(len(report['days']), 90)
        for day in report['days']:
            self.assertEqual(sum(day['counts']['overall'].values()), day['expected'])

    def test_core_failure_vs_auxiliary_failure_and_disabled_component(self):
        self.assertEqual(status.overall(self.up | {'refresh': 'down'}), 'degraded')
        self.assertEqual(status.overall(self.up | {'database': 'down'}), 'down')
        self.assertEqual(status.overall(self.up | {'storage': 'unknown'}), 'unknown')
        self.assertEqual(status.overall(self.up | {'refresh': 'disabled'}), 'up')

    def test_retention_repeat_minute_and_backward_clock(self):
        status.record(self.db, self.now, self.up | {'application': 'down'})
        status.record(self.db, self.now + 1, self.up)
        report = status.report(self.db, self.now + 1, self.up)
        self.assertEqual(sum(d['counts']['application']['down'] for d in report['days']), 1)
        with self.assertRaises(ValueError):
            status.record(self.db, self.now - 60, self.up)
        status.record(self.db, self.now + 91 * 86400, self.up)
        self.assertEqual(self.db.execute('SELECT count(*) FROM samples').fetchone()[0], 1)

    def test_only_allowlisted_public_states_are_stored_and_published(self):
        with self.assertRaises(ValueError):
            status.record(self.db, self.now, self.up | {'hostname': 'private-host'})
        sent = []
        status.collect(self.directory, lambda: self.up, sent.append, self.now)
        document = sent[0]
        self.assertEqual(set(document['current']), {'overall', *status.COMPONENTS})
        self.assertLess(len(json.dumps(document)), 256 * 1024)
        raw = json.dumps(document)
        for secret in ('password', 'hostname', 'device', 'last_error', 'payload'):
            self.assertNotIn(secret, raw)

    def test_stale_missing_and_failed_refresh_are_never_healthy(self):
        values = payload()
        self.assertEqual(status.from_metrics(values, {'pilot': False, 'native': False})['refresh'], 'disabled')
        self.assertEqual(status.from_metrics(values, {'pilot': True, 'native': False})['refresh'], 'unknown')
        values['pilot'].update(success_age_seconds=301)
        self.assertEqual(status.from_metrics(values, {'pilot': True, 'native': False})['refresh'], 'degraded')
        values['pilot']['failed'] = True
        self.assertEqual(status.from_metrics(values, {'pilot': True, 'native': False})['refresh'], 'down')
        values['pilot']['clock_invalid'] = True
        self.assertEqual(status.from_metrics(values, {'pilot': True, 'native': False})['refresh'], 'unknown')
        self.assertEqual(status.from_metrics(values, {'pilot': True, 'native': False})['exports'], 'unknown')

    def test_caddy_destination_never_mounts_private_history(self):
        with patch.object(status.subprocess, 'run') as run:
            status.publish({'safe': True})
        command = run.call_args.args[0]
        self.assertIn(status.DESTINATION + '/summary.json.tmp', command[-1])
        self.assertNotIn('history.sqlite3', command[-1])
        self.assertEqual(json.loads(run.call_args.kwargs['input']), {'safe': True})

    def native(self):
        values = payload()
        values['inventory'].update(monitored=1, full_owners=1, fresh=1, snapshot_age=20)
        values['pilot']['success_age_seconds'] = 20
        return values

    def test_full_inventory_and_independent_pilot_reading_failures_are_observed(self):
        values = self.native()
        values['pilot'].update(success_age_seconds=86400, failed=True)
        scheduled = {'pilot': True, 'native': True}
        self.assertEqual(status.from_metrics(values, scheduled)['refresh'], 'down')
        self.assertEqual(status.from_metrics(values, scheduled | {'pilot': False})['refresh'], 'up')
        values['pilot'].update(success_age_seconds=1, failed=False)
        values['inventory'].update(failed=1, fresh=0)
        self.assertEqual(status.from_metrics(values, scheduled)['refresh'], 'down')

    def test_full_pause_disabled_scheduler_and_broken_authority_are_not_green(self):
        scheduled = {'pilot': True, 'native': True}
        for key in ('paused', 'stale', 'lease_expired', 'runtime_missing', 'runtime_epoch_mismatch'):
            with self.subTest(key=key):
                values = self.native();values['inventory'][key] = 1
                self.assertEqual(status.from_metrics(values, scheduled)['refresh'], 'degraded')
        self.assertEqual(status.from_metrics(self.native(), scheduled | {'native': False})['refresh'], 'degraded')
        for key in ('owner_conflict', 'activation_conflict', 'snapshot_invalid'):
            with self.subTest(key=key):
                values = self.native();values['inventory'][key] = 1
                self.assertEqual(status.from_metrics(values, scheduled)['refresh'], 'down')

    def test_missing_unknown_or_inconsistent_native_evidence_never_uses_green_pilot(self):
        scheduled = {'pilot': True, 'native': True}
        values = payload();values['pilot']['success_age_seconds'] = 1
        self.assertEqual(status.from_metrics(values, scheduled)['refresh'], 'unknown')
        for changes in ({'clock_invalid': 1}, {'runtime_clock_invalid': 1}, {'epoch_mismatch': 1},
                        {'never_refreshed': 1}, {'snapshot_age': None}, {'fresh': 0}, {'full_owners': 0},
                        {'monitored': 2}):
            with self.subTest(changes=changes):
                values = self.native();values['inventory'].update(changes)
                self.assertEqual(status.from_metrics(values, scheduled)['refresh'], 'unknown')

    def test_native_stale_boundary_and_multiple_installations(self):
        scheduled = {'pilot': False, 'native': True};values = self.native()
        values['inventory'].update(monitored=2, full_owners=2, fresh=2, snapshot_age=179.999)
        self.assertEqual(status.from_metrics(values, scheduled)['refresh'], 'up')
        values['inventory']['snapshot_age'] = 180
        self.assertEqual(status.from_metrics(values, scheduled)['refresh'], 'degraded')
        values['inventory'].update(snapshot_age=20, fresh=1, failed=1)
        self.assertEqual(status.from_metrics(values, scheduled)['refresh'], 'down')

    def test_native_freshness_cannot_hide_missing_stale_or_clock_invalid_readings(self):
        scheduled = {'pilot': True, 'native': True}
        for changes, expected in (({'success_age_seconds': None}, 'unknown'),
                                  ({'success_age_seconds': 300}, 'degraded'),
                                  ({'clock_invalid': True}, 'unknown')):
            with self.subTest(changes=changes):
                values = self.native();values['pilot'].update(changes)
                self.assertEqual(status.from_metrics(values, scheduled)['refresh'], expected)
                self.assertEqual(status.from_metrics(values, scheduled | {'pilot': False})['refresh'], 'up')

    def test_configuration_reads_both_schedule_lanes_without_publishing_other_fields(self):
        root = Path(self.temp.name)
        (root / '.env.production').write_text('VZLJOT_INVENTORY_ENABLED=true\n'
            'VZLJOT_INVENTORY_SCHEDULE_ENABLED="true"\nVZLJOT_PILOT_ENABLED=true\n'
            'VZLJOT_PILOT_AUTO_REFRESH_ENABLED=false\nUNRELATED_PRIVATE_VALUE=not-retained\n')
        with patch.object(status, 'ROOT', root):
            self.assertEqual(status.refresh_schedules(), {'native': True, 'pilot': False})

    def test_capture_uses_native_lane_and_keeps_missing_native_metrics_unknown(self):
        with patch.object(status, 'observe_health', return_value='up'), \
             patch.object(status, 'refresh_schedules', return_value={'pilot': False, 'native': True}), \
             patch.object(status.metrics, 'probe', return_value=self.native()):
            self.assertEqual(status.capture()['refresh'], 'up')
        with patch.object(status, 'observe_health', return_value='up'), \
             patch.object(status, 'refresh_schedules', return_value={'pilot': False, 'native': True}), \
             patch.object(status.metrics, 'probe', side_effect=ValueError('unavailable')), \
             patch.object(status.subprocess, 'run', return_value=subprocess.CompletedProcess([], 0, b'1', b'')):
            observed = status.capture()
        self.assertEqual(observed['database'], 'up')
        self.assertEqual(observed['refresh'], 'unknown')

    def test_timed_out_database_probe_still_reports_other_components(self):
        with patch.object(status, 'observe_health', return_value='up'), \
             patch.object(status, 'refresh_schedules', return_value={'pilot': False, 'native': False}), \
             patch.object(status.metrics, 'probe', side_effect=ValueError('unavailable')), \
             patch.object(status.subprocess, 'run', side_effect=subprocess.TimeoutExpired('probe', 8)):
            observed = status.capture()
        self.assertEqual(observed['database'], 'down')
        self.assertEqual(observed['application'], 'up')
        self.assertEqual(observed['storage'], 'up')
        self.assertEqual(observed['exports'], 'unknown')
        self.assertEqual(status.overall(observed), 'down')

    def test_application_observation_includes_the_trusted_https_gateway(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            (root / '.env.production').write_text('APP_HOSTNAME=status.test\nAPP_BIND_IP=192.0.2.1\n')
            ca = subprocess.CompletedProcess([], 0, b'test certificate', b'')
            up = subprocess.CompletedProcess([], 0, b'{"status":"UP"}', b'')
            with patch.object(status, 'ROOT', root), patch.object(status.subprocess, 'run', side_effect=[ca, up]) as run:
                self.assertEqual(status.observe_health('liveness'), 'up')
            args = run.call_args.args[0]
            self.assertIn('--cacert', args)
            self.assertIn('status.test:443:192.0.2.1', args)
            self.assertNotIn('--insecure', args)
            self.assertFalse(Path(args[args.index('--cacert') + 1]).exists())
            with patch.object(status, 'ROOT', root), patch.object(status.subprocess, 'run', side_effect=subprocess.CalledProcessError(1, 'proxy')):
                self.assertEqual(status.observe_health('liveness'), 'down')

    def test_gateway_outage_preserves_successfully_observed_storage(self):
        with patch.object(status, 'observe_health', side_effect=lambda group: 'down' if group == 'liveness' else 'up'), \
             patch.object(status, 'refresh_schedules', return_value={'pilot': False, 'native': False}), \
             patch.object(status.metrics, 'probe', return_value=payload()):
            observed = status.capture()
        self.assertEqual(observed['storage'], 'up')
        self.assertEqual(observed['application'], 'down')
        self.assertEqual(status.overall(observed), 'down')

class StatusBackupTest(unittest.TestCase):
    def test_snapshot_and_restore_keep_observations_but_not_private_metrics(self):
        import backup
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            directory = root / 'artifacts/operations/public-status'
            db = status.connect(directory)
            states = dict.fromkeys(status.COMPONENTS, 'up')
            status.record(db, 1793707200, states)
            db.close()
            point = root / 'backup'
            with patch.object(backup, 'ROOT', root):
                backup.snapshot_public_status(point)
            snapshot = point / 'artifacts/public-status/history.sqlite3'
            self.assertEqual(snapshot.stat().st_mode & 0o077, 0)
            result = type('Result', (), {'returncode': 0, 'stdout': snapshot.read_bytes()})()
            recovered = root / 'recovered'
            with patch.object(status.subprocess, 'run', return_value=result):
                status.restore_history(recovered)
            db = status.connect(recovered)
            try:
                self.assertEqual(db.execute('SELECT count(*) FROM samples').fetchone()[0], 1)
                self.assertEqual(status.report(db, 1793707200, states)['historyStartedAt'], status.stamp(1793707200))
            finally:
                db.close()


if __name__ == '__main__':
    unittest.main()
