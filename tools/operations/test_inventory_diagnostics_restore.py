import json
import unittest
from unittest.mock import Mock, patch
from inventory_diagnostics_restore import metric_value, verify_inventory_metrics


class InventoryDiagnosticsRestoreTest(unittest.TestCase):
    def test_metric_parser_requires_one_finite_gauge_and_exact_name(self):
        for value in (None, True, float('nan'), float('inf'), '1'):
            request = Mock(return_value=(200, json.dumps({'name': 'test', 'measurements': [{'statistic': 'VALUE', 'value': value}]})))
            with self.assertRaisesRegex(RuntimeError, 'unavailable'):
                metric_value(request, 'test')
        for payload in ({'name': 'other', 'measurements': [{'statistic': 'VALUE', 'value': 1}]},
                        {'name': 'test', 'measurements': []},
                        {'name': 'test', 'measurements': [{'statistic': 'COUNT', 'value': 1}]}):
            with self.assertRaisesRegex(RuntimeError, 'shape'):
                metric_value(Mock(return_value=(200, json.dumps(payload))), 'test')

    def test_tag_is_encoded_and_non_success_is_not_a_zero(self):
        request = Mock(return_value=(200, json.dumps({'name': 'test', 'measurements': [{'statistic': 'VALUE', 'value': 2}]})))
        self.assertEqual(2, metric_value(request, 'test', 'outcome:failed'))
        request.assert_called_once_with('/actuator/metrics/test?tag=outcome%3Afailed')
        with self.assertRaisesRegex(RuntimeError, 'request failed'):
            metric_value(Mock(return_value=(503, '{}')), 'test')

    def test_failed_fixture_probe_always_removes_only_its_disposable_identity(self):
        sql = Mock()
        request = Mock(side_effect=[(200, json.dumps({'name': 'vzljot.inventory.diagnostics.available', 'measurements': [{'statistic': 'VALUE', 'value': 1}]})),
                                    (200, json.dumps({'name': 'vzljot.inventory.monitored', 'measurements': [{'statistic': 'VALUE', 'value': 0}]})),
                                    (500, '{}')])
        with patch('inventory_diagnostics_restore.time.sleep'):
            with self.assertRaisesRegex(RuntimeError, 'request failed'):
                verify_inventory_metrics(request, sql, Mock())
        self.assertEqual(2, sql.call_count)
        cleanup = sql.call_args.args[0]
        self.assertIn('DELETE FROM inventory_refresh_runtime WHERE installation_id=', cleanup)
        self.assertNotIn('TRUNCATE', cleanup)
        self.assertNotIn('vz_device_ref', cleanup)


if __name__ == '__main__':
    unittest.main()
