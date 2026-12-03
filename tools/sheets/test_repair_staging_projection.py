from copy import deepcopy
from http.client import RemoteDisconnected
import json
import re
import unittest
from unittest.mock import Mock, patch
from urllib.parse import parse_qs, urlsplit

from read_staging_events import ExportError
from repair_staging_projection import apply, plan_digest, prepare, put_batch
from staging_repair_batch import update_batch
from test_audit_staging_protections import POLICY, workbook
from test_read_staging_projection import CONFIG, RECORD_ID, WORKBOOK, row

EVENT = '00000000-0000-4000-8000-000000000001'
ROLLUP = 'rollupFaultSummary'
DATE = 'calcApplicationDateComparison'


class CopyFixture:
    def __init__(self):
        self.config = deepcopy(CONFIG)
        self.config['tabs'][0].update({
            'projectionReferenceFields': {'6': {'code': 'referenceCanonicalAddress', 'header': 'Address'}},
            'projectionRollupFields': {'23': {'code': ROLLUP, 'header': 'Issues'}},
            'projectionCalculatedFields': {'25': {'code': 'calcReadingFreshness', 'header': 'Freshness'},
                                           '45': {'code': DATE, 'header': 'Date check'}},
        })
        self.header = row(c6={'stringValue': 'Address'}, c20={'stringValue': 'Access'},
                          c23={'stringValue': 'Issues'}, c25={'stringValue': 'Freshness'},
                          c26={'stringValue': 'Sanitary'}, c45={'stringValue': 'Date check'},
                          c53={'stringValue': '_app_uute_id'}, c54={'stringValue': '_app_version'})
        self.rows = {2: row(c6={'stringValue': 'retain address'}, c20={'stringValue': 'retain editable'},
                            c23={'stringValue': 'old rollup'}, c25={'formulaValue': '=NOW()'},
                            c45={'stringValue': 'old calculated result'}, c53={'stringValue': RECORD_ID},
                            c54={'numberValue': 3})}
        self.metadata = workbook()
        self.log = [['eventId'], [EVENT]]
        self.writes = 0

    def fetch(self, path, body=None):
        if body is not None:
            return {'spreadsheetId': WORKBOOK, 'valueRanges': [
                {'dataFilters': body['dataFilters'], 'valueRange': {'values': self.log}},
            ]}
        query = parse_qs(urlsplit(path).query)
        if 'protectedRanges' in query['fields'][0]:
            return self.metadata
        start, end = map(int, re.search(r'!A(\d+):[A-Z]+(\d+)$', query['ranges'][1]).groups())
        return deepcopy({'spreadsheetId': WORKBOOK, 'sheets': [{
            'properties': self.metadata['sheets'][0]['properties'],
            'data': [{'rowData': [self.header]}, {'startRow': start - 1, 'rowData': [
                self.rows.get(index, {}) for index in range(start, end + 1)]}],
        }]})

    def compare(self, sample):
        self.assert_protected_fields(sample)
        expected = {ROLLUP: '=canonical literal', 'calcReadingFreshness': 'Recent', DATE: None}
        return {'tabId': 0, 'targetKind': 'UUTE', 'rows': [
            {'row': item['row'], 'recordId': item['recordId'], 'sheetVersion': item['version'],
             'applicationVersion': 3, 'state': 'VERSION_MATCH' if item['version'] == 3 else 'VERSION_BEHIND',
             'cells': {code: {'observed': value, 'expected': expected[code],
                              'state': 'FORMULA' if value and 'formulaValue' in value else 'DIFFERENT'}
                       for code, value in item['cells'].items()}}
            for item in sample['rows']
        ]}

    @staticmethod
    def assert_protected_fields(sample):
        assert set(sample['fieldCodes']) == {ROLLUP, 'calcReadingFreshness', DATE}

    def write(self, batch):
        self.writes += 1
        for request in batch['requests']:
            update = request['updateCells']
            position = update['start']
            self.rows[position['rowIndex'] + 1]['values'][position['columnIndex']] = update['rows'][0]['values'][0]


class StagingRepairTest(unittest.TestCase):
    def setUp(self):
        self.copy = CopyFixture()
        self.target = (self.copy.config, WORKBOOK, 0, 2, 3, 1)

    def plan(self):
        return prepare(self.copy.fetch, self.copy.compare, *self.target)

    def run_apply(self, plan, *, write=None, digest=None):
        return apply(self.copy.fetch, self.copy.compare, write or self.copy.write, *self.target,
                     plan, digest if digest is not None else plan_digest(plan), POLICY)

    def test_revalidates_and_writes_only_protected_literals_or_clears(self):
        plan = self.plan()
        self.assertEqual([(cell['column'], cell['value']) for cell in plan['changes']], [
            (23, {'stringValue': '=canonical literal'}), (45, None),
        ])
        self.assertEqual(self.run_apply(plan), 2)
        self.assertEqual(self.copy.writes, 1)
        cells = self.copy.rows[2]['values']
        self.assertEqual(cells[5]['userEnteredValue'], {'stringValue': 'retain address'})
        self.assertEqual(cells[19]['userEnteredValue'], {'stringValue': 'retain editable'})
        self.assertEqual(cells[24]['userEnteredValue'], {'formulaValue': '=NOW()'})

    def test_refuses_duplicate_binding_stale_approval_and_failed_protection(self):
        plan = self.plan()
        self.copy.rows[3] = row(c53={'stringValue': RECORD_ID})
        self.assertEqual(self.plan()['changes'], [])
        with self.assertRaisesRegex(ExportError, 'stale or empty'):
            self.run_apply(plan)
        self.copy.rows.pop(3)
        with self.assertRaisesRegex(ExportError, 'approved digest'):
            self.run_apply(plan, digest='0' * 64)
        self.copy.metadata['sheets'][0]['protectedRanges'] = []
        with self.assertRaisesRegex(ExportError, 'protections'):
            self.run_apply(plan)
        self.assertEqual(self.copy.writes, 0)

    def test_refuses_before_write_when_comparison_surfaces_new_event(self):
        plan = self.plan()

        def compare(sample):
            comparison = self.copy.compare(sample)
            self.copy.log.append(['00000000-0000-4000-8000-000000000009'])
            return comparison

        with self.assertRaisesRegex(ExportError, 'changed before repair'):
            apply(self.copy.fetch, compare, self.copy.write, *self.target,
                  plan, plan_digest(plan), POLICY)
        self.assertEqual(self.copy.writes, 0)

    def test_uncertain_write_is_not_repeated_and_changed_trigger_log_refuses_success(self):
        plan = self.plan()
        no_write = Mock(return_value=False)
        with self.assertRaisesRegex(ExportError, 'write was attempted'):
            self.run_apply(plan, write=no_write)
        no_write.assert_called_once()

        def additional_event(batch):
            self.copy.write(batch)
            self.copy.log.append(['00000000-0000-4000-8000-000000000009'])

        with self.assertRaisesRegex(ExportError, 'write was attempted'):
            self.run_apply(plan, write=additional_event)
        self.assertEqual(self.copy.writes, 1)

    def test_write_transport_attempts_the_fixed_batch_endpoint_once(self):
        batch = update_batch(0, [{'row': 2, 'column': 23, 'value': {'numberValue': 0.0}}])
        self.assertEqual(batch['requests'][0]['updateCells']['fields'], 'userEnteredValue')
        with patch('repair_staging_projection.HTTPSConnection') as transport:
            client = transport.return_value
            client.getresponse.side_effect = RemoteDisconnected()
            self.assertFalse(put_batch('synthetic', WORKBOOK, batch))
            client.request.assert_called_once()
            method, path, body, _ = client.request.call_args.args
            self.assertEqual((method, path), ('POST', f'/v4/spreadsheets/{WORKBOOK}:batchUpdate'))
            self.assertEqual(json.loads(body), batch)
        with self.assertRaises(ExportError):
            update_batch(0, [{'row': 2, 'column': 23, 'value': {'formulaValue': '=2'}}])
