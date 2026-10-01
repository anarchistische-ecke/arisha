import copy
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

from binding_review import packet
from discovery_bundle import digest, sha
from reconcile_workbook import candidates
from revalidate_bindings import compare_approved, main, reconcile_retained, replay_rows
from test_discovery_bundle import identity


class BindingContinuityTests(unittest.TestCase):
    def setUp(self):
        self.original = identity()
        values = [None] * 44
        values[5], values[11], values[18] = 'Street 7', '001', 'Type'
        self.report = {'reconciliationVersion': 2, 'sheet': 'test',
                       'rows': candidates([{'sourceRow': 2, 'values': values}], self.original),
                       'cells': [{'cell': column + '2', 'raw': value, 'type': 's', 'cached': None}
                                 for column, value in [('F', 'Street 7'), ('L', '001'), ('S', 'Type')]],
                       'summary': {'dispositions': {'matched': 1}}, 'automaticImportAllowed': False}
        self.hashes = {key: digest(key) for key in ('reconciliation', 'identity', 'workbook', 'fieldMap')}
        self.old_packet = packet(self.report, self.original, self.hashes, 'original')
        self.decisions = {'decisionVersion': 1, 'packetSha256': digest(self.old_packet), 'decisions': [{
            'sourceRow': 2, 'rowEvidenceSha256': self.old_packet['rows'][0]['rowEvidenceSha256'],
            'decision': 'APPROVE_BINDING', 'reviewer': 'Owner', 'reason': 'Reviewed exact match',
            'decidedAtUtc': '2026-01-01T00:00:00Z',
            'binding': {'kind': 'NODE_AND_SCHEME', 'deviceId': 3, 'nodeId': 2, 'attachmentId': 4, 'schemeId': 5}}]}

    def recheck(self, current):
        fresh = reconcile_retained(self.report, self.original, current, digest(current), 'current')
        packet_now = packet(fresh, current, {**self.hashes, 'identity': digest(current)}, 'current')
        return compare_approved(self.old_packet, packet_now, self.decisions, self.original, current)

    def test_unrelated_device_addition_preserves_decision_without_creating_approval(self):
        current = copy.deepcopy(self.original)
        current['devices'].append({'Id': 30, 'Name': 'Another', 'SerialNumber': 'unrelated', 'EquipTypeId': 6})
        before = copy.deepcopy(self.decisions)
        result = self.recheck(current)
        self.assertEqual(result['counts'], {'UNCHANGED_UNAMBIGUOUS': 1})
        self.assertFalse(result['newOwnerDecisionsRecorded'])
        self.assertFalse(result['automaticImportAllowed'])
        self.assertFalse(result['capabilityApproved'])
        self.assertEqual(self.decisions, before)

    def test_new_same_serial_device_requires_review_even_if_binding_still_exists(self):
        current = copy.deepcopy(self.original)
        current['devices'].append({'Id': 30, 'Name': 'Duplicate', 'SerialNumber': '001', 'EquipTypeId': 6})
        result = self.recheck(current)
        self.assertEqual(result['counts'], {'REVIEW_REQUIRED': 1})
        self.assertIn('CURRENT_MATCH_IS_NOT_UNAMBIGUOUS', result['rows'][0]['reasons'])

    def test_second_attachment_requires_review(self):
        current = copy.deepcopy(self.original)
        current['nodes'].append({'Id': 20, 'Name': 'Other node', 'AddressId': 1})
        current['attachments'].append({'Id': 40, 'NodeId': 20, 'EquipId': 3})
        self.assertEqual(self.recheck(current)['counts'], {'REVIEW_REQUIRED': 1})

    def test_changed_scheme_name_or_period_is_not_hidden_by_unchanged_candidate_ids(self):
        for key, value in [('Name', 'renamed'), ('TimeStart', '2026-01-01T00:00')]:
            current = copy.deepcopy(self.original)
            current['schemes'][0][key] = value
            self.assertIn('BOUND_SOURCE_CONTEXT_CHANGED', self.recheck(current)['rows'][0]['reasons'])

    def test_ended_scheme_and_changed_type_or_address_require_review(self):
        for section, key, value in [('schemes', 'TimeEnd', '2026-01-01T00:00'),
                                    ('types', 'Name', 'Different type'), ('addresses', 'Name', 'Other street')]:
            current = copy.deepcopy(self.original)
            current[section][0][key] = value
            self.assertEqual(self.recheck(current)['counts'], {'REVIEW_REQUIRED': 1})

    def test_changed_address_ancestor_requires_review(self):
        self.original['addresses'][0]['AddressId'] = 10
        self.original['addresses'].append({'Id': 10, 'Name': 'District', 'AddressId': None})
        current = copy.deepcopy(self.original)
        current['addresses'][1]['Name'] = 'Renamed district'
        self.assertIn('BOUND_SOURCE_CONTEXT_CHANGED', self.recheck(current)['rows'][0]['reasons'])

    def test_missing_selected_device_and_attachments_requires_review(self):
        current = copy.deepcopy(self.original)
        current['devices'], current['attachments'], current['schemes'], current['tgk01'] = [], [], [], []
        self.assertIn('CURRENT_BINDING_INVALID', self.recheck(current)['rows'][0]['reasons'])

    def test_formula_cached_identity_and_formula_only_row_replayed(self):
        self.report['cells'][1].update(type='f', raw='=fixture', cached='001')
        self.assertEqual(replay_rows(self.report, self.original), self.report['rows'])
        self.report['cells'][1]['cached'] = None
        self.assertEqual(replay_rows(self.report, self.original)[0]['disposition'], 'unmatched')
        report = {'reconciliationVersion': 2, 'rows': [{'sourceRow': 3}],
                  'cells': [{'cell': 'A3', 'raw': '=fixture', 'type': 'f', 'cached': None}]}
        self.assertIn('primary formulas', replay_rows(report, self.original)[0]['reasons'][0])

    def test_duplicate_cells_and_helper_columns_rejected(self):
        for bad in [self.report['cells'][0], {'cell': 'AS2', 'raw': 'helper', 'type': 's'},
                    {'cell': 'F999', 'raw': 'outside', 'type': 's'}]:
            report = copy.deepcopy(self.report)
            report['cells'].append(bad)
            with self.assertRaises(ValueError): replay_rows(report, self.original)

    def test_algorithm_or_retained_cell_drift_rejected_before_continuity_comparison(self):
        self.report['cells'][1]['raw'] = 'modified'
        with self.assertRaisesRegex(ValueError, 'do not reproduce'):
            reconcile_retained(self.report, self.original, self.original, 'hash', 'current')

    def test_incomplete_identity_rejected(self):
        current = copy.deepcopy(self.original)
        current['types'] = []
        with self.assertRaisesRegex(ValueError, 'identity evidence'):
            self.recheck(current)

    def test_cli_checks_hashes_and_preserves_original_files_and_outputs(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            workbook, fields = root / 'source.xlsx', root / 'fields.md'
            workbook.write_bytes(b'retained opaque workbook fixture')
            fields.write_text('retained field map')
            old_identity, current_identity, report_path = [root / name for name in ('old.json', 'now.json', 'report.json')]
            old_identity.write_text(json.dumps(self.original))
            current_identity.write_text(json.dumps(self.original))
            self.report.update(sourceSha256=sha(workbook), fieldMapSha256=sha(fields), identitySha256=sha(old_identity))
            report_path.write_text(json.dumps(self.report))
            hashes = {'workbook': sha(workbook), 'fieldMap': sha(fields), 'identity': sha(old_identity), 'reconciliation': sha(report_path)}
            old_packet = packet(self.report, self.original, hashes, 'original')
            packet_path, decisions_path = root / 'packet.json', root / 'decisions.json'
            packet_path.write_text(json.dumps(old_packet))
            decisions = copy.deepcopy(self.decisions)
            decisions['packetSha256'] = sha(packet_path)
            decisions['decisions'][0]['rowEvidenceSha256'] = old_packet['rows'][0]['rowEvidenceSha256']
            decisions_path.write_text(json.dumps(decisions))
            before = {path: path.read_bytes() for path in (workbook, fields, old_identity, packet_path, decisions_path, report_path)}
            args = ['tool', '--old-report', str(report_path), '--old-identity', str(old_identity),
                    '--old-packet', str(packet_path), '--decisions', str(decisions_path),
                    '--current-identity', str(current_identity), '--workbook', str(workbook),
                    '--field-map', str(fields), '--source-context', 'current', '--output', str(root / 'output')]
            with patch('sys.argv', args): main()
            result = json.loads((root / 'output/revalidation.json').read_text())
            self.assertEqual(result['counts'], {'UNCHANGED_UNAMBIGUOUS': 1})
            self.assertEqual({path: path.read_bytes() for path in before}, before)
            with patch('sys.argv', args), self.assertRaises(FileExistsError): main()
            workbook.write_bytes(b'changed workbook')
            args[-1] = str(root / 'changed-output')
            with patch('sys.argv', args), self.assertRaises(ValueError): main()
            self.assertFalse((root / 'changed-output').exists())


if __name__ == '__main__':
    unittest.main()
