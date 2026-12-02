import json
from pathlib import Path
import tempfile
import unittest

from inventory_activation import AUDIT_SQL, audited_sql
from inventory_activation_fixture import control_sql
from inventory_health_drill import exercise


class InventoryActivationTest(unittest.TestCase):
    def test_shared_audit_predicate_is_required_exactly_once(self):
        self.assertEqual('('+AUDIT_SQL+')', audited_sql('(__ACTIVATION_VALID__)'))
        for sql in ('SELECT 1', '__ACTIVATION_VALID__ __ACTIVATION_VALID__'):
            with self.assertRaises(ValueError):
                audited_sql(sql)

    def test_disposable_fixture_builder_refuses_unvalidated_sql_inputs(self):
        installation='10000000-0000-0000-0000-000000000094'
        for arguments in [("'unsafe",1,'ACTIVE'),(installation,True,'ACTIVE'),
                          (installation,0,'ACTIVE'),(installation,1,"'unsafe"),
                          (installation,1,'ACTIVE',"'unsafe")]:
            with self.assertRaises(ValueError):
                control_sql(*arguments)

    def test_real_postgres_monitor_collector_and_transition_parity_with_audited_control(self):
        # Own synthetic Docker database only. The required full gate runs this
        # alongside its other real-database checks; no production configuration is read.
        with tempfile.TemporaryDirectory(prefix='inventory-audit-drill-') as temporary:
            report=exercise(Path(temporary))
            self.assertEqual('VERIFIED',report['status'])
            self.assertFalse(report['productionModified'])
            self.assertFalse(report['vendorSourceAccessed'])
            self.assertIn('V20__structured_issues.sql',report['schemaMigrations'])
            self.assertIn('V21__sheet_shadow_intake.sql',report['schemaMigrations'])
            self.assertIn('V22__sheet_shadow_resolution.sql',report['schemaMigrations'])
            self.assertIn('V23__sheet_shadow_intake_runner.sql',report['schemaMigrations'])
            self.assertIn('V24__sheet_shadow_projection_observation_index.sql',report['schemaMigrations'])
            self.assertIn('V25__sheet_shadow_detected_resolution.sql',report['schemaMigrations'])
            self.assertIn('V26__bulk_verification_preview_jobs.sql',report['schemaMigrations'])
            self.assertIn('V27__tgk01_report_profile_versions.sql',report['schemaMigrations'])
            self.assertIn('V28__tgk01_report_runs.sql',report['schemaMigrations'])
            self.assertIn('V29__tgk01_report_manifests.sql',report['schemaMigrations'])
            self.assertIn('V30__tgk01_report_schedules.sql',report['schemaMigrations'])
            self.assertIn('V31__bulk_verification_execution_plans.sql',report['schemaMigrations'])
            self.assertIn('V32__bulk_verification_confirmations.sql',report['schemaMigrations'])
            self.assertIn('V33__bulk_verification_commands.sql',report['schemaMigrations'])
            self.assertIn('V34__bulk_verification_command_reviews.sql',report['schemaMigrations'])
            self.assertIn('V35__device_reassignment_commands.sql',report['schemaMigrations'])
            self.assertIn('V36__device_reassignment_lifecycle.sql',report['schemaMigrations'])
            self.assertIn('V37__device_reassignment_command_reviews.sql',report['schemaMigrations'])
            self.assertIn('V38__device_reassignment_publications.sql',report['schemaMigrations'])
            self.assertTrue(report['containerRemoved'])
            cases={case['case'] for case in report['scenarios']}
            self.assertTrue({'audited-active-current','paused-over-obsolete-publication',
                'forged-resume','missing-control-after-audit','resume-requires-current-epoch-publication',
                'publication-outside-reviewed-fingerprint','fixture-review-cannot-approve-native-source',
                'activation-health-recovery'} <= cases)
            self.assertNotIn('private fixture diagnostic',json.dumps(report))
