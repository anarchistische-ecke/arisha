import copy
import json
import random
import unittest
from urllib.parse import parse_qs, urlsplit

from audit_staging_protections import audit, tab_requirements
from read_staging_events import ExportError
from read_staging_projection import DECEMBER
from staging_protection_geometry import column_gaps
from test_read_staging_projection import CONFIG, WORKBOOK

USER = 'approved-user@example.test'
POLICY = {'users': [USER], 'groups': []}


def hard(tab_id, *, holes=(), **bounds):
    return {'range': {'sheetId': tab_id, **bounds}, 'requestingUserCanEdit': True,
            'editors': {'users': [USER]}, 'unprotectedRanges': list(holes)}


EDITABLE = [
    {'sheetId': 0, 'startRowIndex': 1, 'startColumnIndex': column - 1, 'endColumnIndex': column}
    for column in (20, 26)
]


def workbook(source_protections=None, event_protections=None, hidden=True):
    return {'spreadsheetId': WORKBOOK, 'sheets': [
        {'properties': {'sheetId': 0, 'title': 'Текущее состояние УУТЭ',
                        'gridProperties': {'rowCount': 120, 'columnCount': 56}},
         'protectedRanges': [hard(0, holes=EDITABLE)] if source_protections is None else source_protections},
        {'properties': {'sheetId': 123, 'title': '_sync_events', 'sheetType': 'GRID', 'hidden': hidden,
                        'gridProperties': {'rowCount': 200, 'columnCount': 26}},
         'protectedRanges': [hard(123)] if event_protections is None else event_protections},
    ]}


class StagingProtectionAuditTest(unittest.TestCase):
    def test_december_layout_protects_relocated_references_and_ambiguous_columns(self):
        config = copy.deepcopy(CONFIG)
        tab = config['tabs'][0]
        tab['layout'] = DECEMBER
        tab['fields'] = {'14': {'code': 'accessNotes', 'header': 'Access'}}
        result = tab_requirements(config, WORKBOOK, tab, 120, 56)
        for column in (4, 5, 9, 10, 11, 12, 13, 24, 38, 40, 44, 45, 46, 53, 54, 55, 56):
            self.assertEqual(result[column - 1], (0, 120))
        self.assertEqual(result[13], (0, 1))

    def test_reads_metadata_only_and_preserves_editable_data_holes(self):
        def fetch(path):
            query = urlsplit(path)
            self.assertEqual(query.path, '/v4/spreadsheets/' + WORKBOOK)
            mask, = parse_qs(query.query)['fields']
            self.assertIn('protectedRanges(', mask)
            self.assertNotIn('rowData', mask)
            return workbook()

        report = audit(fetch, CONFIG, WORKBOOK, POLICY)
        self.assertEqual(report['status'], 'PASSED')
        self.assertNotIn(USER, json.dumps(report))
        self.assertEqual(report['tabs'][0]['gaps'], [])
        self.assertEqual(report['tabs'][0]['lockedEditableRanges'], [])

    def test_reports_hard_protection_that_blocks_an_editable_column(self):
        locked = hard(0, startRowIndex=4, endRowIndex=6, startColumnIndex=19, endColumnIndex=20)
        report = audit(lambda _: workbook([hard(0, holes=EDITABLE), locked]), CONFIG, WORKBOOK, POLICY)
        self.assertEqual(report['status'], 'REVIEW_REQUIRED')
        self.assertEqual(report['tabs'][0]['lockedEditableRanges'], [{'column': 20, 'firstRow': 5, 'lastRow': 6}])

    def test_reports_the_gap_from_warning_only_protection_and_credits_independent_hard_coverage(self):
        hole = {'sheetId': 0, 'startRowIndex': 7, 'endRowIndex': 9,
                'startColumnIndex': 5, 'endColumnIndex': 6}
        repair = hard(0, startRowIndex=7, endRowIndex=9, startColumnIndex=5, endColumnIndex=6)
        warning = {**repair, 'warningOnly': True}
        source = hard(0, holes=[*EDITABLE, hole])
        report = audit(lambda _: workbook([source, warning]), CONFIG, WORKBOOK, POLICY)
        self.assertEqual(report['status'], 'REVIEW_REQUIRED')
        self.assertEqual(report['tabs'][0]['gaps'], [{'column': 6, 'firstRow': 8, 'lastRow': 9}])
        covered = audit(lambda _: workbook([source, repair]), CONFIG, WORKBOOK, POLICY)
        self.assertEqual(covered['status'], 'PASSED')

    def test_flags_broad_or_unverifiable_editors_even_with_independent_hard_coverage(self):
        outsiders = hard(123, startColumnIndex=22, endColumnIndex=23)
        outsiders['editors'] = {'groups': ['unapproved-group@example.test']}
        domain = hard(0)
        domain['editors']['domainUsersCanEdit'] = True
        invisible = hard(0)
        del invisible['editors']
        report = audit(lambda _: workbook([hard(0), domain, invisible], [hard(123), outsiders]), CONFIG,
                       WORKBOOK, POLICY)
        self.assertEqual(report['tabs'][0]['issues'], ['EDITORS_OUTSIDE_POLICY', 'EDITORS_UNVERIFIED'])
        self.assertEqual(report['tabs'][1]['issues'], ['EDITORS_OUTSIDE_POLICY'])
        self.assertNotIn('unapproved-group', json.dumps(report))

    def test_event_tab_requires_hidden_whole_sheet_protection_without_exceptions(self):
        event = hard(123, startRowIndex=0, endRowIndex=200, startColumnIndex=0, endColumnIndex=26)
        report = audit(lambda _: workbook(event_protections=[event], hidden=False), CONFIG, WORKBOOK, POLICY)
        self.assertEqual(report['tabs'][1]['issues'], ['EVENT_TAB_VISIBLE', 'WHOLE_EVENT_TAB_PROTECTION_REQUIRED'])
        self.assertEqual(report['tabs'][1]['gaps'], [])

    def test_checks_protected_coordinates_for_both_layouts_and_rejects_editable_overlap(self):
        config = copy.deepcopy(CONFIG)
        november = tab_requirements(config, WORKBOOK, config['tabs'][0], 120, 56)
        for column in (23, 25, 31, 36, 45, 53, 54, 55, 56):
            self.assertEqual(november[column - 1], (0, 120))
        self.assertEqual(november[19], (0, 1))
        config['tabs'][0]['layout'] = 'uute-sheet-baseline-v1'
        config['tabs'][0]['fields']['25'] = config['tabs'][0]['fields'].pop('26')
        baseline = tab_requirements(config, WORKBOOK, config['tabs'][0], 120, 56)
        for column in (23, 24, 30, 35, 44):
            self.assertEqual(baseline[column - 1], (0, 120))
        config['tabs'][0]['additionalProtectedColumns'] = [20]
        with self.assertRaisesRegex(ExportError, 'overlap'):
            audit(lambda _: workbook(), config, WORKBOOK, POLICY)

    def test_configured_device_projection_requires_hard_data_row_protection(self):
        config = copy.deepcopy(CONFIG)
        tab = config['tabs'][0]
        tab['projectionDeviceFields'] = {'58': {'code': 'inventoryDevices', 'header': 'Devices'}}
        self.assertEqual(tab_requirements(config, WORKBOOK, tab, 120, 58)[57], (0, 120))
        with self.assertRaises(ExportError):
            tab_requirements(config, WORKBOOK, tab, 120, 56)

    def test_refuses_bad_workbook_or_grid_identity(self):
        for mismatch in ('workbook', 'duplicate tab', 'wrong range tab'):
            data = workbook()
            if mismatch == 'workbook':
                data['spreadsheetId'] = 'a-different-workbook'
            elif mismatch == 'duplicate tab':
                data['sheets'].append(data['sheets'][0])
            else:
                data['sheets'][0]['protectedRanges'] = [hard(123)]
            with self.subTest(mismatch=mismatch), self.assertRaises(ExportError):
                audit(lambda _: data, CONFIG, WORKBOOK, POLICY)

    def test_interval_geometry_matches_a_cell_by_cell_oracle(self):
        rng = random.Random(23)

        def rect():
            rs, re = sorted(rng.sample(range(11), 2))
            cs, ce = sorted(rng.sample(range(6), 2))
            return rs, re, cs, ce

        def contains(box, row, column):
            return box[0] <= row < box[1] and box[2] <= column < box[3]

        for _ in range(40):
            protections = [(rect(), [rect(), rect()]) for _ in range(4)]
            for column in range(5):
                gap_rows = {row for start, end in column_gaps(column, (1, 9), protections) for row in range(start, end)}
                oracle = {row for row in range(1, 9) if not any(
                    contains(parent, row, column) and not any(contains(hole, row, column) for hole in holes)
                    for parent, holes in protections)}
                self.assertEqual(gap_rows, oracle)
