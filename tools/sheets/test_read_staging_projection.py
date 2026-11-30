import copy
import unittest
from urllib.parse import parse_qs, urlsplit

from read_staging_events import ExportError
from read_staging_projection import NOVEMBER, read_projection, tab_mapping


WORKBOOK = 'synthetic-stage-workbook'
RECORD_ID = '70000000-0000-0000-0000-000000000001'
CONFIG = {
    'mode': 'STAGING', 'workbookId': WORKBOOK, 'eventTabId': 123,
    'tabs': [{
        'id': 0, 'kind': 'UUTE', 'layout': NOVEMBER, 'recordIdColumn': 53, 'versionColumn': 54,
        'fields': {'20': {'code': 'accessNotes', 'header': 'Access'},
                   '26': {'code': 'sanitaryNotes', 'header': 'Sanitary'}},
    }],
}


def row(**cells):
    values = [{} for _ in range(54)]
    for column, value in cells.items():
        values[int(column[1:]) - 1] = {'userEnteredValue': value}
    return {'values': values}


def fixture():
    return {'spreadsheetId': WORKBOOK, 'sheets': [{
        'properties': {'title': 'Текущее состояние УУТЭ', 'gridProperties': {'rowCount': 100, 'columnCount': 54}},
        'data': [
            {'rowData': [row(c20={'stringValue': 'Access'}, c26={'stringValue': 'Sanitary'},
                             c53={'stringValue': '_app_uute_id'}, c54={'stringValue': '_app_version'})]},
            {'startRow': 10, 'rowData': [
                row(c20={'stringValue': '=literal'}, c26={'formulaValue': '=1+1'},
                    c33={'stringValue': 'out-of-scope'}, c53={'stringValue': RECORD_ID}, c54={'numberValue': 3.0}),
                {},
                row(c20={'stringValue': 'text'}, c53={'formulaValue': '=' + RECORD_ID}, c54={'stringValue': '003'}),
            ]},
        ],
    }]}


class StagingProjectionReaderTest(unittest.TestCase):
    def test_exports_only_literal_managed_data_at_reported_physical_rows(self):
        def fetch(path):
            url = urlsplit(path)
            self.assertEqual(url.path, '/v4/spreadsheets/' + WORKBOOK)
            self.assertEqual(parse_qs(url.query)['ranges'], [
                "'Текущее состояние УУТЭ'!A1:BB1", "'Текущее состояние УУТЭ'!A11:BB13"])
            self.assertIn('userEnteredValue', parse_qs(url.query)['fields'][0])
            return fixture()

        payload = read_projection(fetch, CONFIG, WORKBOOK, 0, 11, 3)
        self.assertEqual(payload['rows'], [
            {'row': 11, 'recordId': RECORD_ID, 'version': 3, 'cells': {
                'accessNotes': {'stringValue': '=literal'}, 'sanitaryNotes': {'formulaValue': '=1+1'}}},
            {'row': 13, 'recordId': None, 'version': None, 'cells': {
                'accessNotes': {'stringValue': 'text'}, 'sanitaryNotes': None}},
        ])

    def test_refuses_wrong_tab_header_range_or_workbook(self):
        for change in ('workbook', 'tab', 'header', 'range'):
            with self.subTest(change=change):
                source = fixture()
                sheet = source['sheets'][0]
                if change == 'workbook':
                    source['spreadsheetId'] = 'different-workbook'
                elif change == 'tab':
                    sheet['properties']['sheetId'] = 5
                elif change == 'header':
                    sheet['data'][0]['rowData'][0]['values'][19]['userEnteredValue'] = {'formulaValue': '="Access"'}
                else:
                    sheet['data'][1]['startRow'] = 12
                with self.assertRaises(ExportError):
                    read_projection(lambda _: source, CONFIG, WORKBOOK, 0, 11, 3)

    def test_blocks_protected_column_and_old_november_offset(self):
        for column, code in (('24', 'accessNotes'), ('25', 'sanitaryNotes'), ('33', None)):
            config = copy.deepcopy(CONFIG)
            config['tabs'][0]['fields'][column] = {'code': code, 'header': 'Incorrect'}
            with self.assertRaises(ExportError):
                tab_mapping(config, WORKBOOK, 0)

    def test_issue_tab_preserves_literals_and_refuses_formula_identity(self):
        config = {'mode': 'STAGING', 'workbookId': WORKBOOK, 'eventTabId': 123, 'tabs': [{
            'id': 5, 'kind': 'ISSUE', 'recordIdColumn': 2, 'versionColumn': 3,
            'fields': {'1': {'code': 'description', 'header': 'Description'},
                       '4': {'code': 'equipmentQuantity', 'header': 'Quantity'}},
        }]}
        source = {'spreadsheetId': WORKBOOK, 'sheets': [{
            'properties': {'sheetId': 5, 'title': 'Issues', 'gridProperties': {'rowCount': 100, 'columnCount': 54}},
            'data': [
                {'rowData': [row(c1={'stringValue': 'Description'}, c2={'stringValue': '_app_issue_id'},
                                 c3={'stringValue': '_app_version'}, c4={'stringValue': 'Quantity'})]},
                {'startRow': 1, 'rowData': [
                    row(c1={'stringValue': '  text  '}, c2={'stringValue': RECORD_ID},
                        c3={'stringValue': '0'}, c4={'numberValue': 2.5}),
                    row(c1={'stringValue': 'second'}, c2={'formulaValue': '=A2'}, c3={'numberValue': 7}),
                ]},
            ],
        }]}
        payload = read_projection(lambda _: source, config, WORKBOOK, 5, 2, 2)
        self.assertEqual(payload['tabId'], 5)
        self.assertEqual(payload['fieldCodes'], ['description', 'equipmentQuantity'])
        self.assertEqual(payload['rows'], [
            {'row': 2, 'recordId': RECORD_ID, 'version': 0, 'cells': {
                'description': {'stringValue': '  text  '}, 'equipmentQuantity': {'numberValue': 2.5}}},
            {'row': 3, 'recordId': None, 'version': None, 'cells': {
                'description': {'stringValue': 'second'}, 'equipmentQuantity': None}},
        ])

    def test_includes_only_explicit_reference_fields_and_accepts_the_blank_ordinal_header(self):
        config = copy.deepcopy(CONFIG)
        config['tabs'][0]['projectionReferenceFields'] = {
            '1': {'code': 'referenceLegacyOrdinal', 'header': ''},
            '6': {'code': 'referenceCanonicalAddress', 'header': 'Address'},
        }
        source = fixture()
        data = source['sheets'][0]['data']
        data[0]['rowData'][0]['values'][5] = {'userEnteredValue': {'stringValue': 'Address'}}
        data[1]['rowData'][0]['values'][0] = {'userEnteredValue': {'stringValue': '017'}}
        data[1]['rowData'][0]['values'][5] = {'userEnteredValue': {'stringValue': 'source address'}}
        payload = read_projection(lambda _: source, config, WORKBOOK, 0, 11, 3)
        self.assertEqual(payload['fieldCodes'],
                         ['referenceLegacyOrdinal', 'referenceCanonicalAddress', 'accessNotes', 'sanitaryNotes'])
        self.assertEqual(payload['rows'][0]['cells']['referenceLegacyOrdinal'], {'stringValue': '017'})
        self.assertEqual(payload['rows'][0]['cells']['referenceCanonicalAddress'], {'stringValue': 'source address'})
        self.assertNotIn('referenceCanonicalAddress', config['tabs'][0]['fields'])

    def test_refuses_reference_mappings_for_spacers_or_other_reference_positions(self):
        for column in ('7', '10', '24', '53'):
            config = copy.deepcopy(CONFIG)
            config['tabs'][0]['projectionReferenceFields'] = {
                column: {'code': 'referenceCanonicalAddress', 'header': 'Address'},
            }
            with self.subTest(column=column), self.assertRaises(ExportError):
                tab_mapping(config, WORKBOOK, 0)

    def test_rollups_use_reviewed_columns_in_each_layout(self):
        for layout, action_column, other_layout_column in (('uute-sheet-baseline-v1', 30, 31), (NOVEMBER, 31, 30)):
            with self.subTest(layout=layout):
                config = copy.deepcopy(CONFIG)
                tab = config['tabs'][0]
                tab['layout'] = layout
                if layout != NOVEMBER:
                    tab['fields']['25'] = tab['fields'].pop('26')
                tab['projectionRollupFields'] = {
                    '23': {'code': 'rollupFaultSummary', 'header': 'Faults'},
                    str(action_column): {'code': 'rollupRequiredAction', 'header': 'Action'},
                }
                columns = tab_mapping(config, WORKBOOK, 0)[-1]
                self.assertEqual(columns[23], ('rollupFaultSummary', 'Faults'))
                self.assertEqual(columns[action_column], ('rollupRequiredAction', 'Action'))
                tab['projectionRollupFields'][str(other_layout_column)] = tab['projectionRollupFields'].pop(str(action_column))
                with self.assertRaises(ExportError):
                    tab_mapping(config, WORKBOOK, 0)

    def test_calculated_date_and_devices_use_protected_layout_coordinates(self):
        config = copy.deepcopy(CONFIG)
        tab = config['tabs'][0]
        tab['projectionCalculatedFields'] = {
            '25': {'code': 'calcReadingFreshness', 'header': 'Readings'},
            '45': {'code': 'calcApplicationDateComparison', 'header': 'Dates'},
        }
        tab['projectionDeviceFields'] = {'57': {'code': 'inventoryDevices', 'header': 'Devices'}}
        expected = tab_mapping(config, WORKBOOK, 0)[-1]
        self.assertEqual(expected[25], ('calcReadingFreshness', 'Readings'))
        self.assertEqual(expected[45], ('calcApplicationDateComparison', 'Dates'))
        self.assertEqual(expected[57], ('inventoryDevices', 'Devices'))
        tab['projectionDeviceFields']['55'] = tab['projectionDeviceFields'].pop('57')
        with self.assertRaises(ExportError):
            tab_mapping(config, WORKBOOK, 0)
