#!/usr/bin/env python3
"""Project one audited decision to a copied Sheet and verify the row version."""
import argparse
from hmac import compare_digest
from pathlib import Path
import re
import sys
from urllib.parse import urlencode

from read_staging_events import ExportError, read_token, request, write_private
from read_staging_projection import MAX_TAB, UUID_PATTERN, tab_mapping
from reconcile_staging_projection import (AUTH_TOKEN, MAX_BATCH_BYTES, application_compare, json_bytes, read_json,
                                          request_staging_application, scan_projection, staging_origin)
from repair_staging_projection import DIGEST, event_state, plan_digest, protected_event_grid, projected_value, put_batch
from staging_decision_cells import changes_for
from staging_projection_summary import same_cell, summarize
from staging_repair_batch import update_batch

DECISION_PATH = '/api/v1/administration/sheets/shadow/projection/decisions'


def receipt_from_app(origin, credentials, workbook, tab, history_id):
    path = f'{DECISION_PATH}/{history_id}?' + urlencode({'workbookId': workbook, 'tabId': tab})
    cookie = f'VZLJOT_SESSION={credentials["session"]}; XSRF-TOKEN={credentials["csrf"]}'
    return request_staging_application(origin, 'GET', path, {'Cookie': cookie}, None, 'projection decision')


def validate_receipt(receipt, config, workbook, tab, history_id, kind, editable):
    if (not isinstance(receipt, dict) or receipt.get('historyEventId') != history_id
            or receipt.get('workbookId') != workbook or type(receipt.get('tabId')) is not int
            or receipt['tabId'] != tab or type(receipt.get('eventTabId')) is not int
            or receipt['eventTabId'] != config['eventTabId'] or receipt.get('targetKind') != kind
            or not isinstance(receipt.get('recordId'), str) or not re.fullmatch(UUID_PATTERN, receipt['recordId'])
            or not isinstance(receipt.get('fieldCode'), str) or receipt['fieldCode'] not in editable
            or not isinstance(receipt.get('observedRaw'), str) or len(receipt['observedRaw']) > 50000
            or any(type(receipt.get(key)) is not int or not 0 <= receipt[key] <= MAX_TAB
                   for key in ('sheetVersion', 'applicationVersion', 'lastLogRow'))
            or not 1 <= receipt['lastLogRow'] <= 100001
            or not isinstance(receipt.get('lastEventId'), (str, type(None)))
            or (receipt['lastEventId'] is None) != (receipt['lastLogRow'] == 1)
            or receipt['lastEventId'] is not None and not re.fullmatch(UUID_PATTERN, receipt['lastEventId'])
            or type(receipt.get('superseded')) is not bool):
        raise ExportError('The staging projection decision does not match the approved target')
    if receipt['superseded']:
        raise ExportError('A newer retained Sheet edit supersedes this staging decision')


def find_row(fetch, config, workbook, tab, first, last, page_size, record):
    samples, identities = scan_projection(fetch, config, workbook, tab, first, last, page_size)
    if sum(binding == record for binding in identities.values()) != 1:
        raise ExportError('The staging decision binding is missing or duplicated')
    for sample in samples:
        for row in sample['rows']:
            if row['recordId'] == record:
                return row
    raise ExportError('The staging decision row has an invalid version')


def prepare(fetch, compare, receipt, config, workbook, tab, first, last, page_size, history_id):
    kind, _, version_column, _, _ = tab_mapping(config, workbook, tab)
    source = next(item for item in config['tabs'] if item['id'] == tab)
    editable = {item['code']: int(column) for column, item in source['fields'].items()}
    validate_receipt(receipt, config, workbook, tab, history_id, kind, editable)
    record, field = receipt['recordId'], receipt['fieldCode']
    observed = find_row(fetch, config, workbook, tab, first, last, page_size, record)
    query = {'workbookId': workbook, 'tabId': tab, 'fieldCodes': list(editable), 'rows': [
        {**observed, 'cells': {code: observed['cells'][code] for code in editable}},
    ]}
    compared = compare(query)
    summarize(query, compared, kind, editable)
    canonical = compared['rows'][0]
    changes = changes_for(receipt, observed, canonical, editable[field], version_column)
    batch = update_batch(tab, changes) if changes else None
    if batch is not None and len(json_bytes(batch)) > MAX_BATCH_BYTES:
        raise ExportError('The staging decision projection exceeds its byte limit')
    return {'planVersion': 1, 'workbookId': workbook, 'tabId': tab, 'eventTabId': config['eventTabId'],
            'historyEventId': history_id, 'recordId': record, 'row': observed['row'], 'fieldCode': field,
            'firstRow': first, 'lastRow': last, 'pageSize': page_size,
            'beforeVersion': observed['version'], 'beforeValue': observed['cells'][field],
            'afterVersion': receipt['applicationVersion'],
            'afterValue': projected_value(canonical['cells'][field]['expected']), 'changes': changes}


def apply(fetch, build, receipt, write, config, workbook, tab, first, last, page_size, approved, digest, policy):
    if not DIGEST.fullmatch(digest) or not compare_digest(plan_digest(approved), digest):
        raise ExportError('The staging projection plan does not match the approved digest')
    rows = protected_event_grid(fetch, config, workbook, policy)
    event_tab = config['eventTabId']
    live = event_state(fetch, workbook, event_tab, rows)
    decision = receipt()
    plan = build(decision)
    if not compare_digest(plan_digest(plan), digest) or not plan['changes']:
        raise ExportError('The staging decision plan is stale or already applied')
    if (live[:2] != (decision['lastLogRow'], decision['lastEventId']) or receipt() != decision
            or event_state(fetch, workbook, event_tab, rows) != live):
        raise ExportError('The copied event log or application checkpoint changed. Run intake and replan.')
    batch = update_batch(tab, plan['changes'])
    try:
        write(batch)
        row = find_row(fetch, config, workbook, tab, first, last, page_size, plan['recordId'])
        if (row['row'] != plan['row'] or row['version'] != plan['afterVersion']
                or not verified_cell(plan['afterValue'], row['cells'][plan['fieldCode']])
                or rows != protected_event_grid(fetch, config, workbook, policy)
                or event_state(fetch, workbook, event_tab, rows) != live
                or build(receipt())['changes']):
            raise ExportError('The projected cell, version or event log could not be verified')
    except (OSError, ValueError, KeyError, TypeError, RecursionError):
        raise ExportError('A projection write was attempted but verification failed. Read the copy before retrying.') from None
    return len(plan['changes'])


def verified_cell(expected, observed):
    return same_cell(expected, observed) or expected is None and observed == {'stringValue': ''}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('mode', choices=('plan', 'apply'))
    parser.add_argument('--staging-workbook-id', required=True)
    parser.add_argument('--tab-id', type=int, required=True)
    parser.add_argument('--history-event-id', required=True)
    parser.add_argument('--capture-config', type=Path, required=True)
    parser.add_argument('--staging-origin', required=True)
    parser.add_argument('--staging-session', type=Path, required=True)
    parser.add_argument('--plan-file', type=Path, required=True)
    parser.add_argument('--first-row', type=int, default=2)
    parser.add_argument('--last-row', type=int, required=True)
    parser.add_argument('--page-size', type=int, default=100)
    parser.add_argument('--approve-sha256')
    parser.add_argument('--approved-editors', type=Path)
    parser.add_argument('--exclusive-copy', action='store_true')
    args = parser.parse_args()
    if (not 0 <= args.tab_id <= MAX_TAB or args.history_event_id != args.history_event_id.lower()
            or not re.fullmatch(UUID_PATTERN, args.history_event_id)):
        parser.error('Invalid staging tab or decision ID')
    if args.mode == 'apply' and not all((args.approve_sha256, args.approved_editors, args.exclusive_copy)):
        parser.error('Apply requires an approved plan digest, editor policy and an exclusive copy')
    try:
        origin = staging_origin(args.staging_origin)
        config = read_json(args.capture_config, 65536)
        workbook, tab, history_id = args.staging_workbook_id, args.tab_id, args.history_event_id
        tab_mapping(config, workbook, tab)
        credentials = read_json(args.staging_session, 4096, private=True)
        if (not isinstance(credentials, dict) or credentials.keys() != {'session', 'csrf'}
                or any(not isinstance(value, str) or not AUTH_TOKEN.fullmatch(value) for value in credentials.values())):
            raise ExportError('The staging administrator session file is invalid')
        if args.mode == 'plan' and (args.plan_file.exists() or args.plan_file.is_symlink()):
            raise ExportError('The staging projection plan file already exists')
        token = read_token()
        target = (config, workbook, tab, args.first_row, args.last_row, args.page_size)

        def fetch(path, body=None):
            return request(token, path, body)

        def compare(sample):
            return application_compare(origin, credentials, sample)

        def receipt():
            return receipt_from_app(origin, credentials, workbook, tab, history_id)

        def build(decision):
            return {**prepare(fetch, compare, decision, *target, history_id), 'applicationOrigin': list(origin)}

        if args.mode == 'plan':
            plan = build(receipt())
            write_private(args.plan_file, plan)
            print(f'Planned {len(plan["changes"])} cells. Approval digest {plan_digest(plan)}')
        else:
            plan = read_json(args.plan_file, MAX_BATCH_BYTES, private=True)
            policy = read_json(args.approved_editors, 65536)
            changed = apply(fetch, build, receipt, lambda batch: put_batch(token, workbook, batch),
                            *target, plan, args.approve_sha256, policy)
            print(f'Verified {changed} projected cells and an unchanged event-ID sequence')
    except ExportError as error:
        print(error, file=sys.stderr)
        return 1
    except (OSError, ValueError, RecursionError, KeyError, TypeError):
        print('Could not read the staging projection configuration or plan', file=sys.stderr)
        return 1
    return 0


if __name__ == '__main__':
    sys.exit(main())
