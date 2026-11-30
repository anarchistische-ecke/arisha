#!/usr/bin/env python3
"""Read a bounded page from the hidden staging Sheet event log."""

import argparse
from http.client import HTTPException, HTTPSConnection
import json
import os
from pathlib import Path
import re
import sys
from urllib.parse import urlencode


HEADERS = [
    'schemaVersion', 'eventId', 'batchId', 'workbookId', 'tabId', 'recordId',
    'fieldCode', 'baseVersion', 'observedAt', 'actorEmail', 'row', 'column',
    'oldRawValue', 'oldValueKnown', 'newRawValue', 'newValueSource', 'bindingState',
]
FIELDS = 'spreadsheetId,sheets(properties(sheetId,title,hidden,gridProperties(rowCount,columnCount)))'
MAX_RESPONSE_BYTES = 6 * 1024 * 1024


class ExportError(ValueError):
    pass


def request(token, path, payload=None):
    connection = HTTPSConnection('sheets.googleapis.com', timeout=15)
    headers = {'Authorization': 'Bearer ' + token}
    data = None
    if payload is not None:
        data = json.dumps(payload).encode('utf-8')
        headers['Content-Type'] = 'application/json'
    try:
        connection.request('GET' if data is None else 'POST', path, data, headers)
        with connection.getresponse() as response:
            if response.status != 200:
                raise ExportError(f'Staging Sheets API returned HTTP {response.status}')
            raw = response.read(MAX_RESPONSE_BYTES + 1)
    except (OSError, HTTPException):
        raise ExportError('Staging Sheets API request failed') from None
    finally:
        connection.close()
    if len(raw) > MAX_RESPONSE_BYTES:
        raise ExportError('Staging Sheets API response is too large')
    try:
        return json.loads(raw)
    except (ValueError, RecursionError):
        raise ExportError('Staging Sheets API response is malformed') from None


def grid_range(sheet_id, start, end):
    return {
        'sheetId': sheet_id, 'startRowIndex': start, 'endRowIndex': end,
        'startColumnIndex': 0, 'endColumnIndex': len(HEADERS),
    }


def range_key(grid):
    return (grid.get('sheetId', 0), grid.get('startRowIndex', 0), grid['endRowIndex'],
            grid.get('startColumnIndex', 0), grid['endColumnIndex'])


def read_page(fetch, workbook, sheet_id, first_row, limit):
    base = '/v4/spreadsheets/' + workbook
    metadata = fetch(base + '?' + urlencode({'fields': FIELDS}))
    try:
        matching = [item['properties'] for item in metadata['sheets']
                    if item['properties'].get('sheetId', 0) == sheet_id]
        if metadata['spreadsheetId'] != workbook or len(matching) != 1:
            raise ExportError('Staging event tab identity does not match')
        tab, = matching
        grid = tab['gridProperties']
        if tab['title'] != '_sync_events' or tab.get('hidden') is not True \
                or type(grid['rowCount']) is not int or grid['rowCount'] < 1 \
                or type(grid['columnCount']) is not int or grid['columnCount'] < len(HEADERS):
            raise ExportError('Staging event tab configuration does not match')

        start = first_row - 1
        end = min(start + limit, grid['rowCount'])
        header = grid_range(sheet_id, 0, 1)
        data = grid_range(sheet_id, start, end) if start < end else None
        ranges = [header] if data is None else [header, data]
        payload = {'dataFilters': [{'gridRange': item} for item in ranges],
                   'majorDimension': 'ROWS', 'valueRenderOption': 'UNFORMATTED_VALUE'}
        response = fetch(base + '/values:batchGetByDataFilter', payload)
        if response['spreadsheetId'] != workbook:
            raise ExportError('Staging event workbook does not match')
        wanted = {range_key(item) for item in ranges}
        values = {}
        for item in response['valueRanges']:
            filter_match, = item['dataFilters']
            key = range_key(filter_match['gridRange'])
            value_range = item['valueRange']
            if key not in wanted or key in values or value_range.get('majorDimension', 'ROWS') != 'ROWS':
                raise ExportError('Staging event range does not match')
            values[key] = value_range.get('values', [])
        if set(values) != wanted or values[range_key(header)] != [HEADERS]:
            raise ExportError('Staging event log headings or range do not match')
        rows = [] if data is None else values[range_key(data)]
        if not isinstance(rows, list) or len(rows) > max(0, end - start):
            raise ExportError('Staging event range contains invalid rows')
        for row in rows:
            if not isinstance(row, list) or len(row) != len(HEADERS) \
                    or type(row[0]) is not int or row[0] != 1 or row[3] != workbook \
                    or any(type(value) not in (str, int, bool, type(None)) for value in row):
                raise ExportError('Staging event range contains invalid rows')
        return rows
    except ExportError:
        raise
    except (KeyError, TypeError, ValueError, AttributeError):
        raise ExportError('Staging Sheets response is malformed') from None


def write_private(path, rows):
    descriptor = os.open(path, os.O_CREAT | os.O_EXCL | os.O_WRONLY, 0o600)
    try:
        with os.fdopen(descriptor, 'w', encoding='utf-8') as stream:
            json.dump(rows, stream, ensure_ascii=False, separators=(',', ':'))
            stream.write('\n')
    except (OSError, ValueError):
        path.unlink()
        raise


def read_token():
    if sys.stdin.isatty():
        raise ExportError('Supply a short-lived read-only Google token on standard input')
    raw = sys.stdin.buffer.read(8193)
    if len(raw) > 8192 or not re.fullmatch(rb'[A-Za-z0-9._~+/-]{1,8192}={0,2}', raw.strip()):
        raise ExportError('Invalid Google access token on standard input')
    return raw.strip().decode('ascii')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--staging-workbook-id', required=True)
    parser.add_argument('--event-tab-id', type=int, required=True)
    parser.add_argument('--first-log-row', type=int, required=True)
    parser.add_argument('--limit', type=int, default=200)
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    if (not re.fullmatch(r'[A-Za-z0-9_-]{10,128}', args.staging_workbook_id)
            or not 0 <= args.event_tab_id <= 2147483647 or not 1 <= args.limit <= 500
            or not 2 <= args.first_log_row <= 100002 - args.limit):
        parser.error('Staging workbook or event range is invalid')
    try:
        token = read_token()
        if args.output.exists() or args.output.is_symlink():
            raise ExportError('Staging export output already exists')
        rows = read_page(lambda path, body=None: request(token, path, body),
                         args.staging_workbook_id, args.event_tab_id, args.first_log_row, args.limit)
        write_private(args.output, rows)
    except ExportError as error:
        print(error, file=sys.stderr)
        return 1
    except (OSError, ValueError):
        print('Staging export could not be written', file=sys.stderr)
        return 1
    print(f'Exported {len(rows)} staging events from log row {args.first_log_row}')
    return 0


if __name__ == '__main__':
    sys.exit(main())
