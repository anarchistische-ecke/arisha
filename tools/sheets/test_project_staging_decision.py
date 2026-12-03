import copy
import unittest

from project_staging_decision import apply, plan_digest, prepare
from read_staging_events import ExportError
from test_audit_staging_protections import POLICY
from test_repair_staging_projection import CopyFixture, EVENT, WORKBOOK
from test_read_staging_projection import RECORD_ID

DECISION = '00000000-0000-4000-8000-000000000007'


class DecisionProjectionTest(unittest.TestCase):
    def setUp(self):
        self.copy = CopyFixture()
        self.target = (self.copy.config, WORKBOOK, 0, 2, 3, 1)
        self.receipt = {'historyEventId': DECISION, 'workbookId': WORKBOOK, 'tabId': 0, 'eventTabId': 123,
                        'targetKind': 'UUTE', 'recordId': RECORD_ID, 'fieldCode': 'accessNotes',
                        'sheetVersion': 3, 'applicationVersion': 4, 'observedRaw': 'retain editable',
                        'lastLogRow': 2, 'lastEventId': EVENT, 'superseded': False}
        self.expected = {'accessNotes': '=corrected literal', 'sanitaryNotes': None}
        self.values = self.copy.rows[2]['values']

    def compare(self, sample):
        self.assertEqual(set(sample['fieldCodes']), self.expected.keys())
        row, = sample['rows']
        cells = {}
        for code, value in row['cells'].items():
            expected = self.expected[code]
            projected = {'stringValue': expected} if expected is not None else None
            cells[code] = {'state': 'MATCH' if value == projected else 'DIFFERENT',
                           'observed': value, 'expected': expected}
        return {'tabId': 0, 'targetKind': 'UUTE', 'rows': [
            {'row': row['row'], 'recordId': row['recordId'], 'sheetVersion': row['version'],
             'applicationVersion': 4, 'state': 'VERSION_MATCH' if row['version'] == 4 else 'VERSION_BEHIND',
             'cells': cells},
        ]}

    def plan(self, evidence=None):
        return prepare(self.copy.fetch, self.compare, evidence or self.receipt, *self.target, DECISION)

    def run_apply(self, plan, write=None):
        return apply(self.copy.fetch, self.plan, lambda: copy.deepcopy(self.receipt), write or self.copy.write,
                     *self.target, plan, plan_digest(plan), POLICY)

    def test_writes_one_field_and_version_together_then_replans_as_noop(self):
        plan = self.plan()
        self.assertEqual(plan['changes'], [{'row': 2, 'column': 20, 'value': {'stringValue': '=corrected literal'}},
                                           {'row': 2, 'column': 54, 'value': {'numberValue': 4}}])
        self.assertEqual(self.run_apply(plan), 2)
        self.assertEqual(self.plan()['changes'], [])
        self.assertEqual(self.values[24]['userEnteredValue'], {'formulaValue': '=NOW()'})
        self.assertEqual(self.copy.writes, 1)

    def test_refuses_to_advance_when_another_editable_value_or_reviewed_literal_changed(self):
        self.values[25] = {'userEnteredValue': {'stringValue': 'unreviewed text'}}
        with self.assertRaisesRegex(ExportError, 'unrelated editable'):
            self.plan()
        self.values[25] = {}
        self.values[19]['userEnteredValue']['stringValue'] = 'changed after the decision'
        with self.assertRaisesRegex(ExportError, 'reviewed literal changed'):
            self.plan()
        self.assertEqual(self.copy.writes, 0)

    def test_unprocessed_event_and_superseded_decision_refuse_before_write(self):
        plan = self.plan()
        self.copy.log.append([DECISION])
        with self.assertRaisesRegex(ExportError, 'checkpoint changed'):
            self.run_apply(plan)
        self.copy.log.pop()
        self.receipt['superseded'] = True
        with self.assertRaisesRegex(ExportError, 'supersedes'):
            self.run_apply(plan)
        self.assertEqual(self.copy.writes, 0)

    def test_refuses_before_write_when_protection_removed_after_build(self):
        plan = self.plan()

        def build(decision):
            built = self.plan(decision)
            self.copy.metadata['sheets'][0]['protectedRanges'] = []
            return built

        with self.assertRaisesRegex(ExportError, 'workbook protections'):
            apply(self.copy.fetch, build, lambda: copy.deepcopy(self.receipt), self.copy.write,
                  *self.target, plan, plan_digest(plan), POLICY)
        self.assertEqual(self.copy.writes, 0)

    def test_lost_acknowledgement_is_verified_without_a_second_write(self):
        plan = self.plan()

        def write(batch):
            self.copy.write(batch)
            return False

        self.assertEqual(self.run_apply(plan, write), 2)
        with self.assertRaisesRegex(ExportError, 'stale or already applied'):
            self.run_apply(plan)
        self.assertEqual(self.copy.writes, 1)

    def test_refuses_to_confirm_a_projection_if_the_application_advanced(self):
        plan = self.plan()

        def write(batch):
            self.copy.write(batch)
            self.expected['accessNotes'] = 'newer application value'

        with self.assertRaisesRegex(ExportError, 'write was attempted'):
            self.run_apply(plan, write)
        self.assertEqual(self.copy.writes, 1)
