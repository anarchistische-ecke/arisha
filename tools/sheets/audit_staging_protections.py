#!/usr/bin/env python3
"""Audit protected columns and the hidden event log in an approved staging copy."""
import argparse
from datetime import datetime, timezone
from pathlib import Path
import re
import sys
from urllib.parse import urlencode

from read_staging_events import ExportError, HEADERS, read_token, request, write_private
from read_staging_projection import (BASELINE_CALCULATED_COLUMNS, BASELINE_ROLLUP_COLUMNS, KIND_NAMES,
                                     MAX_TAB, REFERENCE_COLUMNS, tab_mapping, uute_column_for_layout)
from reconcile_staging_projection import read_json
from staging_protection_geometry import column_gaps, subtract

FIELDS = ('spreadsheetId,sheets(properties(sheetId,title,sheetType,hidden,gridProperties(rowCount,columnCount)),'
          'protectedRanges(range,warningOnly,requestingUserCanEdit,unprotectedRanges,'
          'editors(users,groups,domainUsersCanEdit)))')
EMAIL = re.compile(r'[^\s@,;]+@[^\s@,;]+')
RANGE_AXES = ('startRowIndex', 'endRowIndex', 'startColumnIndex', 'endColumnIndex')
BASELINE_FRESHNESS_COLUMN = 24


def approved_editors(policy):
    if not isinstance(policy, dict) or policy.keys() != {'users', 'groups'}:
        raise ExportError('The protection policy must list approved users and groups')
    return {kind: editor_set(policy[kind]) for kind in ('users', 'groups')}


def editor_set(addresses):
    if (not isinstance(addresses, list) or len(addresses) > 300
            or any(not isinstance(value, str) or len(value) > 254 or not EMAIL.fullmatch(value)
                   for value in addresses)):
        raise ExportError('Protection editor addresses are invalid')
    return {value.casefold() for value in addresses}


def rectangle(grid, tab_id, row_count, column_count):
    if not isinstance(grid, dict) or type(grid.get('sheetId', 0)) is not int or grid.get('sheetId', 0) != tab_id:
        raise ExportError('Protection range does not belong to the expected tab')
    bounds = tuple(grid.get(key, default) for key, default in zip(RANGE_AXES, (0, row_count, 0, column_count)))
    if any(type(value) is not int for value in bounds):
        raise ExportError('Protection range indexes are invalid')
    r0, r1, c0, c1 = bounds
    if not (0 <= r0 < r1 <= row_count and 0 <= c0 < c1 <= column_count):
        raise ExportError('Protection range falls outside the expected grid')
    return bounds


def protection_issues(sheet, tab_id, row_count, column_count, required, policy, *, event=False, editable=()):
    protections = sheet.get('protectedRanges', [])
    if not isinstance(protections, list) or len(protections) > 500:
        raise ExportError('Invalid staging protection metadata')
    accepted = []
    hard_ranges = []
    issues = set()
    valid_entire_event_tab = False

    for protection in protections:
        if not isinstance(protection, dict) or type(protection.get('warningOnly', False)) is not bool:
            raise ExportError('Invalid staging protection metadata')
        if protection.get('warningOnly', False):
            continue
        grid = protection.get('range')
        if grid is None:
            issues.add('PROTECTION_RANGE_UNRESOLVED')
            continue
        parent = rectangle(grid, tab_id, row_count, column_count)
        whole_sheet = not any(key in grid for key in RANGE_AXES)
        holes = protection.get('unprotectedRanges', [])
        if not isinstance(holes, list) or len(holes) > 500 or holes and not whole_sheet:
            raise ExportError('Invalid unprotected ranges in staging metadata')
        holes = [rectangle(hole, tab_id, row_count, column_count) for hole in holes]
        hard_ranges.append((parent, holes))
        r0, r1, c0, c1 = parent
        if not event and not any(c0 <= column < c1 and r0 < end and start < r1
                                 for column, (start, end) in required.items()):
            continue
        editors = protection.get('editors')
        if protection.get('requestingUserCanEdit') is not True or not isinstance(editors, dict):
            issues.add('EDITORS_UNVERIFIED')
            continue
        domain = editors.get('domainUsersCanEdit', False)
        if type(domain) is not bool:
            raise ExportError('Invalid protection editor metadata')
        if domain or any(editor_set(editors.get(kind, [])) - policy[kind] for kind in ('users', 'groups')):
            issues.add('EDITORS_OUTSIDE_POLICY')
            continue
        accepted.append((parent, holes))
        if event and whole_sheet and not holes:
            valid_entire_event_tab = True

    if event:
        if not valid_entire_event_tab:
            issues.add('WHOLE_EVENT_TAB_PROTECTION_REQUIRED')
        if sheet['properties'].get('hidden') is not True:
            issues.add('EVENT_TAB_VISIBLE')
    gaps = [
        {'column': column + 1, 'firstRow': first + 1, 'lastRow': last}
        for column, span in sorted(required.items())
        for first, last in column_gaps(column, span, accepted)
    ]
    locked_editable = [
        {'column': column + 1, 'firstRow': first + 1, 'lastRow': last}
        for column in sorted(editable)
        for first, last in subtract((1, row_count), column_gaps(column, (1, row_count), hard_ranges))
    ] if row_count > 1 else []
    return {'tabId': tab_id, 'issues': sorted(issues), 'gaps': gaps, 'lockedEditableRanges': locked_editable}


def tab_requirements(config, workbook, source, row_count, column_count):
    kind, identity, version, layout, columns = tab_mapping(config, workbook, source['id'])
    protected = {identity, version}
    if kind == 'UUTE':
        protected.update(REFERENCE_COLUMNS)
        protected.update(range(53, 57))
        protected.update(uute_column_for_layout(column, layout)
                         for column in {BASELINE_FRESHNESS_COLUMN} | BASELINE_CALCULATED_COLUMNS.keys()
                         | BASELINE_ROLLUP_COLUMNS.keys())
        protected.update(int(column) for column in source.get('projectionDeviceFields', {}))
    additional = source.get('additionalProtectedColumns', [])
    if not isinstance(additional, list) or len(additional) > 100 or any(
            type(column) is not int or not 1 <= column <= 100 for column in additional):
        raise ExportError('Additional protected columns are invalid')
    protected.update(additional)
    editable = {int(column) for column in source['fields']}
    if protected & editable or max(protected | columns.keys()) > column_count:
        raise ExportError('Protected and editable staging columns overlap or exceed the grid')
    return {column - 1: (0, row_count) if column in protected else (0, 1)
            for column in protected | columns.keys()}


def audit(fetch, config, workbook, policy):
    allowed = approved_editors(policy)
    try:
        sources = config['tabs']
        if not isinstance(sources, list) or not 1 <= len(sources) <= 2:
            raise ExportError('Invalid staging source tabs')
        for source in sources:
            tab_mapping(config, workbook, source['id'])
        expected = {source['id']: (KIND_NAMES[source['kind']], source) for source in sources}
        if len({source['kind'] for source in sources}) != len(sources):
            raise ExportError('Duplicate staging tab kind')
        event_id = config['eventTabId']
        expected[event_id] = ('_sync_events', None)
        response = fetch(f'/v4/spreadsheets/{workbook}?' + urlencode({'fields': FIELDS}))
        if response['spreadsheetId'] != workbook or not isinstance(response['sheets'], list):
            raise ExportError('Protection metadata does not match the staging workbook')
        results = {}
        for sheet in response['sheets']:
            properties = sheet['properties']
            tab_id = properties.get('sheetId', 0)
            if type(tab_id) is not int or not 0 <= tab_id <= MAX_TAB:
                raise ExportError('Invalid staging tab identity in protection metadata')
            if tab_id not in expected:
                continue
            title, source = expected[tab_id]
            grid = properties['gridProperties']
            rows, columns = grid['rowCount'], grid['columnCount']
            if (tab_id in results or properties['title'] != title or properties.get('sheetType', 'GRID') != 'GRID'
                    or any(type(size) is not int or size < 1 for size in (rows, columns))):
                raise ExportError('Staging tab identity or grid does not match')
            if source is None and columns < len(HEADERS):
                raise ExportError('The event log grid is narrower than the required event schema')
            required = ({column: (0, rows) for column in range(len(HEADERS))} if source is None
                        else tab_requirements(config, workbook, source, rows, columns))
            editable = () if source is None else {int(column) - 1 for column in source['fields']}
            results[tab_id] = protection_issues(sheet, tab_id, rows, columns, required, allowed,
                                               event=source is None, editable=editable)
        if results.keys() != expected.keys():
            raise ExportError('Protection metadata is missing a required staging tab')
        passed = all(not item['issues'] and not item['gaps'] and not item['lockedEditableRanges']
                     for item in results.values())
        return {'reportVersion': 1, 'workbookId': workbook, 'checkedAt': datetime.now(timezone.utc).isoformat(),
                'status': 'PASSED' if passed else 'REVIEW_REQUIRED', 'tabs': [results[key] for key in sorted(results)]}
    except ExportError:
        raise
    except (KeyError, TypeError, ValueError, AttributeError):
        raise ExportError('Staging workbook protection metadata is malformed') from None


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--staging-workbook-id', required=True)
    parser.add_argument('--capture-config', required=True, type=Path)
    parser.add_argument('--approved-editors', required=True, type=Path)
    parser.add_argument('--output', required=True, type=Path)
    args = parser.parse_args()
    try:
        if args.output.exists() or args.output.is_symlink():
            raise ExportError('Staging protection report already exists')
        config = read_json(args.capture_config, 65536)
        policy = read_json(args.approved_editors, 65536, private=True)
        token = read_token()
        report = audit(lambda path: request(token, path), config, args.staging_workbook_id, policy)
        write_private(args.output, report)
    except ExportError as error:
        print(error, file=sys.stderr)
        return 1
    except (OSError, ValueError, RecursionError):
        print('Could not read the staging configuration or write the protection report', file=sys.stderr)
        return 1
    print(f'Staging protection audit {report["status"]} across {len(report["tabs"])} tabs')
    return 0 if report['status'] == 'PASSED' else 2


if __name__ == '__main__':
    sys.exit(main())
