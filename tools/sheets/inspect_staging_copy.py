#!/usr/bin/env python3
"""Check a trial workbook before configuring capture. Read only the tab list and BA:BD."""
import argparse
from datetime import datetime, timezone
from pathlib import Path
import re
import sys
from urllib.parse import urlencode

from read_staging_events import ExportError, read_token, request, write_private
from read_staging_projection import FIELDS, KIND_NAMES, MAX_TAB, column_name
from staging_binding_summary import BindingSummary

METADATA = 'spreadsheetId,sheets(properties(sheetId,title,sheetType,hidden,gridProperties(rowCount,columnCount)))'
TITLE = KIND_NAMES['UUTE']
BATCH = 500


def tab_index(response, workbook):
    if response['spreadsheetId'] != workbook or not isinstance(response['sheets'], list):
        raise ExportError('Workbook identity or tab metadata differs')
    tabs = {}
    ids = set()
    for sheet in response['sheets']:
        props = sheet['properties']
        name, tab_id = props['title'], props.get('sheetId', 0)
        if (type(tab_id) is not int or not 0 <= tab_id <= MAX_TAB or tab_id in ids
                or not isinstance(name, str) or not name or name in tabs
                or type(props.get('hidden', False)) is not bool):
            raise ExportError('Invalid or ambiguous tab metadata')
        ids.add(tab_id)
        tabs[name] = sheet
    return tabs


def dimensions(tabs, tab_id):
    props = tabs[TITLE]['properties']
    grid = props['gridProperties']
    rows, columns = grid['rowCount'], grid['columnCount']
    if (props.get('sheetId', 0) != tab_id or props.get('sheetType', 'GRID') != 'GRID'
            or type(rows) is not int or type(columns) is not int or not 1 <= rows <= 100000
            or not 1 <= columns <= 18278):
        raise ExportError('Unexpected UUTE tab or unsupported grid size')
    return rows, columns


def inspect_copy(fetch, workbook, tab_id):
    if (not isinstance(workbook, str) or not re.fullmatch(r'[A-Za-z0-9_-]{10,128}', workbook)
            or type(tab_id) is not int or not 0 <= tab_id <= MAX_TAB):
        raise ExportError('Invalid staging workbook or UUTE tab identifier')
    base = f'/v4/spreadsheets/{workbook}?'
    try:
        tabs = tab_index(fetch(base + urlencode({'fields': METADATA})), workbook)
        rows, columns = dimensions(tabs, tab_id)
        events = tabs.get('_sync_events')
        event_status = 'MISSING'
        if events is not None:
            event_status = 'HIDDEN' if events['properties'].get('hidden') else 'VISIBLE'
        for name in ('_sync_events', KIND_NAMES['ISSUE']):
            if name in tabs and tabs[name]['properties'].get('sheetType', 'GRID') != 'GRID':
                raise ExportError('Expected regular staging grids')
        summary = BindingSummary()
        width = min(4, columns - 52)
        if width > 0:
            for first in range(1, rows + 1, BATCH):
                last = min(rows, first + BATCH - 1)
                cells = f"'{TITLE}'!BA{first}:{column_name(52 + width)}{last}"
                page = tab_index(fetch(base + urlencode({'ranges': cells, 'fields': FIELDS})), workbook)
                if set(page) != {TITLE} or dimensions(page, tab_id) != (rows, columns):
                    raise ExportError('Staging tab changed during the scan')
                grid, = page[TITLE]['data']
                offset = grid.get('startRow', 0)
                data = grid.get('rowData', [])
                if (type(offset) is not int or offset != first - 1
                        or type(grid.get('startColumn')) is not int or grid.get('startColumn') != 52
                        or not isinstance(data, list) or len(data) > last - first + 1):
                    raise ExportError('Unexpected staging binding range')
                for number, row in enumerate(data, first):
                    if not isinstance(row.get('values', []), list) or len(row.get('values', [])) > width:
                        raise ExportError('Unexpected staging binding columns')
                    summary.add(number, row)
        report = summary.report()
        present = (event_status == 'HIDDEN' and KIND_NAMES['ISSUE'] in tabs
                   and report['headings'] == 'MATCH' and report['boundRows'] > 0
                   and not report['invalidRows'] and not report['duplicateIds'])
        return dict(report, reportVersion=1, checkedAt=datetime.now(timezone.utc).isoformat(),
                    status='STRUCTURE_PRESENT' if present else 'REVIEW_REQUIRED',
                    eventTab=event_status, issuesTab=KIND_NAMES['ISSUE'] in tabs,
                    gridRows=rows, gridColumns=columns)
    except ExportError:
        raise
    except (KeyError, TypeError, ValueError, AttributeError) as error:
        raise ExportError('Malformed or missing staging tab data') from error


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--staging-workbook-id', required=True)
    parser.add_argument('--uute-tab-id', type=int, required=True)
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    try:
        if args.output.exists() or args.output.is_symlink():
            raise ExportError('Staging inspection report already exists')
        token = read_token()
        report = inspect_copy(lambda path: request(token, path), args.staging_workbook_id, args.uute_tab_id)
        write_private(args.output, report)
    except ExportError as error:
        print(error, file=sys.stderr)
        return 1
    except (OSError, ValueError, RecursionError):
        print('Could not read the staging grid or write the inspection report', file=sys.stderr)
        return 1
    print('Staging copy inspection', report['status'])
    return 0 if report['status'] == 'STRUCTURE_PRESENT' else 2


if __name__ == '__main__':
    sys.exit(main())
