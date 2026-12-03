#!/usr/bin/env python3
"""Plan or apply a reviewed repair to application-owned cells on a staging copy."""
import argparse
from collections import Counter
from hashlib import sha256
from hmac import compare_digest
from http.client import HTTPException, HTTPSConnection
import json
import math
from pathlib import Path
import re
import sys

from audit_staging_protections import audit
from read_staging_events import ExportError, range_key, read_token, request, write_private
from read_staging_projection import (BASELINE_CALCULATED_COLUMNS, BASELINE_ROLLUP_COLUMNS, MAX_TAB,
                                     UUID_PATTERN, tab_mapping)
from reconcile_staging_projection import (MAX_BATCH_BYTES, RUNNER_TOKEN, application_compare, json_bytes,
                                          read_json, scan_projection, staging_origin)
from staging_projection_summary import same_cell, summarize
from staging_repair_batch import update_batch

MANAGED_OUTPUTS = {*BASELINE_CALCULATED_COLUMNS.values(), *BASELINE_ROLLUP_COLUMNS.values(), 'inventoryDevices'}
MAX_EVENT_GRID_ROWS = 100001
DIGEST = re.compile(r'[a-f0-9]{64}')


def plan_digest(plan):
    return sha256(json.dumps(plan, sort_keys=True, ensure_ascii=False, separators=(',', ':'),
                             allow_nan=False).encode('utf-8')).hexdigest()


def projected_value(value):
    if value is None:
        return None
    if isinstance(value, str) and len(value) <= 50000:
        return {'stringValue': value}
    if type(value) is int or type(value) is float and math.isfinite(value):
        return {'numberValue': value}
    raise ExportError('Invalid application projection value for a staging repair')


def prepare(fetch, compare, config, workbook, tab, first, last, page_size):
    kind, _, _, _, columns = tab_mapping(config, workbook, tab)
    writable = {code: position for position, (code, _) in columns.items() if code in MANAGED_OUTPUTS}
    if kind != 'UUTE' or not writable:
        raise ExportError('The staging tab has no configured application-owned repair outputs')
    source = next(item for item in config['tabs'] if item['id'] == tab)
    editable = {item['code'] for item in source['fields'].values()}
    samples, identities = scan_projection(fetch, config, workbook, tab, first, last, page_size)
    occurrences = Counter(identities.values())
    changes = []
    for sample in samples:
        rows = [row for row in sample['rows'] if row['recordId'] and occurrences[row['recordId']] == 1]
        if not rows:
            continue
        query = {**sample, 'rows': rows, 'fieldCodes': list(writable)}
        query['rows'] = [{**row, 'cells': {code: row['cells'][code] for code in writable}} for row in rows]
        compared = compare(query)
        summarize(query, compared, kind, editable)
        for row in compared['rows']:
            if row['state'] != 'VERSION_MATCH':
                continue
            for code, cell in row['cells'].items():
                if cell['state'] == 'DIFFERENT':
                    if 'expected' not in cell:
                        raise ExportError('Application comparison omitted the staging repair value')
                    changes.append({'row': row['row'], 'column': writable[code], 'field': code,
                                    'recordId': row['recordId'], 'version': row['sheetVersion'],
                                    'before': cell['observed'], 'value': projected_value(cell['expected'])})
                    if len(changes) > 100:
                        raise ExportError('A staging repair plan may contain at most 100 cells')
    plan = {'planVersion': 1, 'workbookId': workbook, 'tabId': tab, 'eventTabId': config['eventTabId'],
            'firstRow': first, 'lastRow': last, 'pageSize': page_size,
            'changes': sorted(changes, key=lambda cell: (cell['row'], cell['column']))}
    if changes and len(json_bytes(batch_for(plan))) > MAX_BATCH_BYTES:
        raise ExportError('The staging repair batch exceeds its byte limit')
    return plan


def batch_for(plan):
    return update_batch(plan['tabId'], [{key: cell[key] for key in ('row', 'column', 'value')}
                                        for cell in plan['changes']])


def protected_event_grid(fetch, config, workbook, policy):
    event_rows = None

    def reviewed_metadata(path):
        nonlocal event_rows
        response = fetch(path)
        result = [sheet['properties']['gridProperties']['rowCount'] for sheet in response['sheets']
                  if sheet['properties'].get('sheetId', 0) == config['eventTabId']]
        if len(result) == 1:
            event_rows = result[0]
        return response

    result = audit(reviewed_metadata, config, workbook, policy)
    if (result['status'] != 'PASSED' or type(event_rows) is not int
            or not 1 <= event_rows <= MAX_EVENT_GRID_ROWS):
        raise ExportError('The copied workbook protections or event-log size require review')
    return event_rows


def event_state(fetch, workbook, event_tab, rows):
    grid = {'sheetId': event_tab, 'startRowIndex': 0, 'endRowIndex': rows,
            'startColumnIndex': 1, 'endColumnIndex': 2}
    payload = {'dataFilters': [{'gridRange': grid}], 'majorDimension': 'ROWS',
               'valueRenderOption': 'UNFORMATTED_VALUE'}
    result = fetch(f'/v4/spreadsheets/{workbook}/values:batchGetByDataFilter', payload)
    try:
        selected, = result['valueRanges']
        matched, = selected['dataFilters']
        value_range = selected['valueRange']
        values = value_range['values']
        if (result['spreadsheetId'] != workbook or range_key(matched['gridRange']) != range_key(grid)
                or value_range.get('majorDimension', 'ROWS') != 'ROWS'
                or type(values) is not list or not 1 <= len(values) <= rows or values[0] != ['eventId']
                or any(not isinstance(row, list) or len(row) != 1 or not isinstance(row[0], str)
                       or not re.fullmatch(UUID_PATTERN, row[0]) for row in values[1:])):
            raise ValueError
    except (KeyError, TypeError, ValueError, AttributeError, IndexError):
        raise ExportError('The staging event log could not be verified') from None
    return len(values), values[-1][0] if len(values) > 1 else None, sha256(json_bytes(values)).digest()


def protected_event_state(fetch, config, workbook, policy):
    rows = protected_event_grid(fetch, config, workbook, policy)
    return rows, event_state(fetch, workbook, config['eventTabId'], rows)


def put_batch(token, workbook, batch):
    connection = HTTPSConnection('sheets.googleapis.com', timeout=15)
    try:
        connection.request('POST', f'/v4/spreadsheets/{workbook}:batchUpdate', json_bytes(batch),
                           {'Authorization': 'Bearer ' + token, 'Content-Type': 'application/json'})
        with connection.getresponse() as response:
            # The result is checked against fresh cell values and the event log even after a timeout.
            return response.status == 200
    except (OSError, HTTPException):
        return False
    finally:
        connection.close()


def apply(fetch, compare, write, config, workbook, tab, first, last, page_size, approved_plan, approved_digest, policy):
    if not DIGEST.fullmatch(approved_digest) or not compare_digest(plan_digest(approved_plan), approved_digest):
        raise ExportError('The staging repair plan does not match the approved digest')
    before = protected_event_state(fetch, config, workbook, policy)
    actual = prepare(fetch, compare, config, workbook, tab, first, last, page_size)
    if not compare_digest(plan_digest(actual), approved_digest) or not actual['changes']:
        raise ExportError('The staging repair plan is stale or empty')
    batch = batch_for(actual)
    if protected_event_state(fetch, config, workbook, policy) != before:
        raise ExportError('The copied event log or grid changed before repair. Run intake and replan.')
    try:
        write(batch)
        samples, identities = scan_projection(fetch, config, workbook, tab, first, last, page_size)
        observed = {row['row']: row for sample in samples for row in sample['rows']}
        counts = Counter(identities.values())
        for change in actual['changes']:
            row = observed.get(change['row'])
            if (row is None or row['recordId'] != change['recordId'] or row['version'] != change['version']
                    or counts[row['recordId']] != 1
                    or not same_cell(change['value'], row['cells'][change['field']])):
                raise ExportError('The staging repair could not be verified from fresh cell values')
        if protected_event_state(fetch, config, workbook, policy) != before:
            raise ExportError('The staging event log changed during repair')
    except (ExportError, OSError, ValueError, RecursionError, KeyError, TypeError):
        raise ExportError('A write was attempted but verification failed. Compare the copied workbook before retrying.') from None
    return len(actual['changes'])


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('mode', choices=('plan', 'apply'))
    parser.add_argument('--staging-workbook-id', required=True)
    parser.add_argument('--tab-id', type=int, required=True)
    parser.add_argument('--capture-config', type=Path, required=True)
    parser.add_argument('--staging-origin', required=True)
    parser.add_argument('--staging-token', type=Path, required=True)
    parser.add_argument('--plan-file', type=Path, required=True)
    parser.add_argument('--first-row', type=int, default=2)
    parser.add_argument('--last-row', type=int, required=True)
    parser.add_argument('--page-size', type=int, default=100)
    parser.add_argument('--approve-sha256')
    parser.add_argument('--approved-editors', type=Path)
    parser.add_argument('--exclusive-copy', action='store_true')
    args = parser.parse_args()
    if not 0 <= args.tab_id <= MAX_TAB:
        parser.error('Invalid staging repair tab ID')
    if args.mode == 'apply' and not all((args.approve_sha256, args.approved_editors, args.exclusive_copy)):
        parser.error('Apply requires an approved plan digest, editor policy and an exclusive copy')
    try:
        origin = staging_origin(args.staging_origin)
        config = read_json(args.capture_config, 65536)
        credentials = read_json(args.staging_token, 4096, private=True)
        if (not isinstance(credentials, dict) or credentials.keys() != {'bearer'}
                or not isinstance(credentials['bearer'], str) or not RUNNER_TOKEN.fullmatch(credentials['bearer'])):
            raise ExportError('The staging comparison credential file is invalid')
        if args.mode == 'plan' and (args.plan_file.exists() or args.plan_file.is_symlink()):
            raise ExportError('The staging repair plan file already exists')
        workbook = args.staging_workbook_id
        tab_mapping(config, workbook, args.tab_id)
        token = read_token()

        def fetch(path, body=None):
            return request(token, path, body)

        def compare(sample):
            return application_compare(origin, credentials, sample)

        target = (config, workbook, args.tab_id, args.first_row, args.last_row, args.page_size)
        if args.mode == 'plan':
            plan = prepare(fetch, compare, *target)
            write_private(args.plan_file, plan)
            print(f'Planned {len(plan["changes"])} cells. Approval digest {plan_digest(plan)}')
        else:
            plan = read_json(args.plan_file, 8 * 1024 * 1024, private=True)
            policy = read_json(args.approved_editors, 65536)
            changed = apply(fetch, compare, lambda batch: put_batch(token, workbook, batch),
                            *target, plan, args.approve_sha256, policy)
            print(f'Verified {changed} repaired staging cells and an unchanged event-ID sequence')
    except ExportError as error:
        print(error, file=sys.stderr)
        return 1
    except (OSError, ValueError, RecursionError, KeyError, TypeError):
        print('Could not read the staging repair configuration or plan', file=sys.stderr)
        return 1
    return 0


if __name__ == '__main__':
    sys.exit(main())
