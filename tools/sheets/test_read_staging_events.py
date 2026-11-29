import json
from pathlib import Path
import stat
import tempfile
import unittest
from unittest.mock import Mock

from read_staging_events import ExportError, HEADERS, grid_range, read_page, write_private


WORKBOOK = 'synthetic-stage-workbook'
TAB = 123
EVENT = [
    1, 'event-uuid', 'batch-uuid', WORKBOOK, 0, 'record-uuid', 'accessNotes',
    0, '2026-11-29T19:00:00Z', '', 2, 20, ' 001 ', True, '=1+1',
    'CELL_FORMULA', 'BOUND',
]


def metadata(row_count=50):
    return {'spreadsheetId': WORKBOOK, 'sheets': [{'properties': {
        'sheetId': TAB, 'title': '_sync_events', 'hidden': True,
        'gridProperties': {'rowCount': row_count, 'columnCount': len(HEADERS)},
    }}]}


def matched(grid, values):
    return {'dataFilters': [{'gridRange': grid}], 'valueRange': {'values': values}}


class StagingEventReaderTest(unittest.TestCase):
    def test_reads_filtered_ranges_by_numeric_id_and_preserves_raw_cells(self):
        header = grid_range(TAB, 0, 1)
        data = grid_range(TAB, 39, 50)
        header_without_zeros = {key: value for key, value in header.items() if value != 0}
        fetch = Mock(side_effect=[metadata(), {'spreadsheetId': WORKBOOK, 'valueRanges': [
            matched(data, [EVENT]), matched(header_without_zeros, [HEADERS]),
        ]}])
        self.assertEqual(read_page(fetch, WORKBOOK, TAB, 40, 500), [EVENT])
        self.assertEqual(fetch.call_args.args, (
            f'/v4/spreadsheets/{WORKBOOK}/values:batchGetByDataFilter',
            {'dataFilters': [{'gridRange': header}, {'gridRange': data}],
             'majorDimension': 'ROWS', 'valueRenderOption': 'UNFORMATTED_VALUE'},
        ))

    def test_requires_event_tab_identity_before_reading_data(self):
        other = metadata()
        other['sheets'][0]['properties']['hidden'] = False
        fetch = Mock(return_value=other)
        with self.assertRaisesRegex(ExportError, 'tab configuration'):
            read_page(fetch, WORKBOOK, TAB, 2, 1)
        fetch.assert_called_once()

    def test_checks_header_even_when_first_row_is_outside_the_grid(self):
        header = grid_range(TAB, 0, 1)
        fetch = Mock(side_effect=[metadata(1), {'spreadsheetId': WORKBOOK, 'valueRanges': [
            matched(header, [HEADERS]),
        ]}])
        self.assertEqual(read_page(fetch, WORKBOOK, TAB, 2, 1), [])
        self.assertEqual(fetch.call_args.args[1]['dataFilters'], [{'gridRange': header}])

    def test_rejects_gaps_wrong_filters_and_header_drift(self):
        header = grid_range(TAB, 0, 1)
        data = grid_range(TAB, 1, 3)
        for ranges in (
            [matched(header, [HEADERS]), matched(data, [[], EVENT])],
            [matched(header, [HEADERS]), matched(grid_range(TAB + 1, 1, 3), [EVENT])],
            [matched(header, [['unknown']]), matched(data, [EVENT])],
            [matched(header, [HEADERS]), matched(data, [EVENT]), matched(data, [EVENT])],
        ):
            with self.subTest(ranges=len(ranges)):
                fetch = Mock(side_effect=[metadata(), {'spreadsheetId': WORKBOOK, 'valueRanges': ranges}])
                with self.assertRaises(ExportError):
                    read_page(fetch, WORKBOOK, TAB, 2, 2)

    def test_writes_private_event_file_without_overwriting_prior_evidence(self):
        with tempfile.TemporaryDirectory() as temporary:
            path = Path(temporary) / 'event-page.json'
            write_private(path, [EVENT])
            self.assertEqual(json.loads(path.read_bytes()), [EVENT])
            self.assertEqual(stat.S_IMODE(path.stat().st_mode), 0o600)
            with self.assertRaises(FileExistsError):
                write_private(path, [])
            self.assertEqual(json.loads(path.read_bytes()), [EVENT])


if __name__ == '__main__':
    unittest.main()
