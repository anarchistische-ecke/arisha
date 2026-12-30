#!/usr/bin/env python3
"""Export managed literal cells from a copied workbook for shadow comparison."""
import argparse
import json
import math
from pathlib import Path
import re
import sys
from urllib.parse import urlencode

from read_staging_events import ExportError, request, write_private, read_token


FIELDS = ('spreadsheetId,sheets(properties(sheetId,title,gridProperties(rowCount,columnCount)),'
          'data(startRow,startColumn,rowData(values(userEnteredValue))))')
BASELINE_COLUMNS = {
    13: 'workPrinciple', 14: 'heatSupplySource', 15: 'primaryAdmissionActDate',
    16: 'operationalState', 17: 'portalLoaded', 20: 'accessNotes', 21: 'keysWithTeamNotes',
    22: 'keysOnSiteNotes', 25: 'sanitaryNotes', 26: 'lightingNotes', 27: 'signalQualityLabelRaw',
    28: 'signalValue', 29: 'communicationState', 36: 'readiness', 37: 'projectState',
    38: 'rsoOutputApplicationNumber', 39: 'rsoOutputApplicationDate', 40: 'rsoInputApplicationNumber',
    41: 'rsoInputApplicationDate', 42: 'rsoInspectionDates', 43: 'commissioningComment',
}
ISSUE_CODES = {
    'categoryCode', 'priority', 'description', 'requiredAction', 'workResult', 'dueDate',
    'plannedWorkDate', 'actualWorkDate', 'materialRequirement', 'equipmentName',
    'equipmentQuantity', 'procurementCode',
}
REFERENCE_COLUMNS = {
    1: 'referenceLegacyOrdinal', 2: 'referenceContractNumber', 3: 'referenceSettlementCenter',
    4: 'referenceZhes', 5: 'referenceRso', 6: 'referenceCanonicalAddress',
    7: 'referenceGupTekAddress', 8: 'referenceTwoKAddress', 9: 'referenceTwoKHeatCenterType',
    11: 'referenceEircErpAddress', 12: 'referenceCalculatorNumber',
    18: 'referenceSiCode', 19: 'referenceCalculatorType',
}
BASELINE_ROLLUP_COLUMNS = {
    23: 'rollupFaultSummary', 30: 'rollupRequiredAction', 31: 'rollupVerificationResult',
    32: 'rollupMaterialNeed', 33: 'rollupRequiredEquipment', 34: 'rollupProcurementStatus',
    35: 'rollupWorkDateSummary',
}
BASELINE_CALCULATED_COLUMNS = {24: 'calcReadingFreshness', 44: 'calcApplicationDateComparison'}
DEVICE_PROJECTION_COLUMNS = dict.fromkeys(range(57, 101), 'inventoryDevices')
KIND_NAMES = {'UUTE': 'Текущее состояние УУТЭ', 'ISSUE': 'Issues'}
NOVEMBER = 'uute-sheet-google-2026-11-v2'
DECEMBER = 'uute-sheet-google-2026-12-v3'
BASELINE = 'uute-sheet-baseline-v1'
UUID_PATTERN = r'[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}'
MAX_TAB = 2147483647


# Baseline positions to their December equivalents. There is no single offset.
# Unconfirmed fields, split fault notes, and live formula columns are deliberately absent.
DECEMBER_POSITIONS = {
    1: 1, 2: 45, 3: 46, 5: 3, 6: 4, 7: 40, 8: 41, 9: 42, 11: 44, 12: 5,
    13: 6, 14: 7, 16: 8, 18: 12, 19: 13, 20: 14, 21: 15, 22: 16,
    **{column: column - 6 for column in range(25, 44)},
}


def uute_fields(fields, layout):
    if layout == DECEMBER:
        return {DECEMBER_POSITIONS[column]: code for column, code in fields.items()
                if column in DECEMBER_POSITIONS}
    if layout == NOVEMBER:
        return {column + 1 if column >= 24 else column: code for column, code in fields.items()}
    return fields


def protected_uute_columns(layout):
    if layout == DECEMBER:
        # Keep unidentified, reserved and formula cells outside the editable set.
        return set(range(1, 47)) - uute_fields(BASELINE_COLUMNS, layout).keys()
    return set(uute_fields(REFERENCE_COLUMNS | BASELINE_ROLLUP_COLUMNS | BASELINE_CALCULATED_COLUMNS, layout))


def tab_mapping(config, workbook, tab_id):
    try:
        if (config['mode'] != 'STAGING' or config['workbookId'] != workbook
                or type(config['eventTabId']) is not int or not 0 <= config['eventTabId'] <= MAX_TAB
                or not re.fullmatch(r'[A-Za-z0-9_-]{10,128}', workbook)):
            raise ExportError('Projection configuration does not match the staging workbook')
        tabs = config['tabs']
        ids = [tab['id'] for tab in tabs]
        if (not 1 <= len(tabs) <= 2 or len(set(ids)) != len(ids) or config['eventTabId'] in ids
                or any(type(number) is not int or not 0 <= number <= MAX_TAB for number in ids)):
            raise ExportError('Projection configuration contains invalid tab IDs')
        matches = [tab for tab in tabs if tab['id'] == tab_id]
        tab, = matches
        kind = tab['kind']
        identity, version = tab['recordIdColumn'], tab['versionColumn']
        if (kind not in KIND_NAMES or identity == version
                or any(type(number) is not int or not 1 <= number <= 100 for number in (identity, version))):
            raise ExportError('Projection configuration contains invalid binding columns')
        layout = tab.get('layout')
        if kind == 'UUTE' and ((identity, version) != (53, 54) or layout not in (BASELINE, NOVEMBER, DECEMBER)):
            raise ExportError('Projection configuration contains an unknown UUTE layout')
        columns = {}
        managed = uute_fields(BASELINE_COLUMNS, layout)
        for position, field in tab['fields'].items():
            column = int(position)
            code, header = field['code'], field['header']
            if (str(column) != position or not 1 <= column <= 100 or column in (identity, version)
                    or not isinstance(code, str) or not isinstance(header, str) or not header.strip()):
                raise ExportError('Projection configuration contains an invalid field column')
            if kind == 'UUTE':
                if (managed.get(column) != code
                        or layout == NOVEMBER and column == 17 and header != 'NUMERIC_TALLY'):
                    raise ExportError('Projection configuration contains an unmanaged UUTE field')
            elif code not in ISSUE_CODES:
                raise ExportError('Projection configuration contains an unmanaged Issue field')
            columns[column] = (code, header)
        for key, allowed in (('projectionReferenceFields', uute_fields(REFERENCE_COLUMNS, layout)),
                             ('projectionRollupFields', uute_fields(BASELINE_ROLLUP_COLUMNS, layout)),
                             ('projectionCalculatedFields', uute_fields(BASELINE_CALCULATED_COLUMNS, layout)),
                             ('projectionDeviceFields', DEVICE_PROJECTION_COLUMNS)):
            for position, field in tab.get(key, {}).items():
                column = int(position)
                code, header = field['code'], field['header']
                if (kind != 'UUTE' or str(column) != position or column in columns
                        or not isinstance(code, str) or allowed.get(column) != code
                        or not isinstance(header, str) or (header != '' and not header.strip())
                        or (not header and column != 1)):
                    raise ExportError('Projection configuration contains an unsupported protected column')
                columns[column] = (code, header)
        if not columns or len({code for code, _ in columns.values()}) != len(columns):
            raise ExportError('Projection field mappings must be distinct')
        return kind, identity, version, layout, dict(sorted(columns.items()))
    except ExportError:
        raise
    except (KeyError, TypeError, ValueError, AttributeError):
        raise ExportError('Invalid staging projection configuration') from None


def column_name(column):
    if column <= 26:
        return chr(ord('A') + column - 1)
    first, second = divmod(column - 1, 26)
    return column_name(first) + column_name(second + 1)


def raw_cell(row, column):
    cells = row.get('values', [])
    if not isinstance(cells, list):
        raise ExportError('Invalid staging projection row')
    if column > len(cells):
        return None
    value = cells[column - 1].get('userEnteredValue')
    if value is None or value == {}:
        return None
    if isinstance(value, dict) and len(value) == 1:
        key, scalar = next(iter(value.items()))
        if (key == 'stringValue' and isinstance(scalar, str) and len(scalar) <= 50000
                or key == 'formulaValue' and isinstance(scalar, str) and scalar.startswith('=') and len(scalar) <= 50000
                or key == 'boolValue' and type(scalar) is bool
                or key == 'numberValue' and (type(scalar) is int
                    or type(scalar) is float and math.isfinite(scalar))):
            return value
    raise ExportError('Invalid staging projection cell')


def literal_identity(id_cell):
    record = (id_cell or {}).get('stringValue')
    return record.lower() if isinstance(record, str) and re.fullmatch(UUID_PATTERN, record) else None


def binding(record, version_cell):
    value = version_cell or {}
    version = value.get('numberValue', value.get('stringValue'))
    if type(version) is str and re.fullmatch(r'(?:0|[1-9][0-9]{0,9})', version):
        version = int(version)
    if type(version) is float and version.is_integer():
        version = int(version)
    if record is None or type(version) is not int or not 0 <= version <= MAX_TAB:
        return None, None
    return record, version


def read_projection(fetch, config, workbook, tab_id, start, limit, *, allow_empty=False, identities=None):
    kind, identity, version, layout, columns = tab_mapping(config, workbook, tab_id)
    title = KIND_NAMES[kind]
    width = max(identity, version, *columns)
    right = column_name(width)
    last = start + limit - 1
    ranges = [f"'{title}'!A1:{right}1", f"'{title}'!A{start}:{right}{last}"]
    query = urlencode([('ranges', item) for item in ranges] + [('fields', FIELDS)])
    response = fetch(f'/v4/spreadsheets/{workbook}?{query}')
    try:
        sheet, = response['sheets']
        properties = sheet['properties']
        grid = properties['gridProperties']
        if (response['spreadsheetId'] != workbook or properties.get('sheetId', 0) != tab_id
                or properties['title'] != title or grid['columnCount'] < width or grid['rowCount'] < last):
            raise ExportError('Projection response does not match the copied workbook or range')
        spans = {}
        for data in sheet['data']:
            offset = data.get('startRow', 0)
            if offset in spans or data.get('startColumn', 0) != 0 or offset not in (0, start - 1):
                raise ExportError('Projection response contains an unexpected grid range')
            spans[offset] = data.get('rowData', [])
        header, = spans.get(0, [])
        if start - 1 not in spans:
            raise ExportError('Projection response omitted the selected grid range')
        data = spans[start - 1]
        if not isinstance(data, list) or len(data) > limit:
            raise ExportError('Projection response contains an unexpected row count')
        id_heading = '_app_uute_id' if kind == 'UUTE' else '_app_issue_id'
        if raw_cell(header, identity) != {'stringValue': id_heading} or raw_cell(header, version) != {'stringValue': '_app_version'}:
            raise ExportError('Projection binding headings changed')
        for column, (_, expected) in columns.items():
            value = raw_cell(header, column)
            if kind == 'UUTE' and layout == NOVEMBER and column == 17:
                number = (value or {}).get('numberValue')
                valid = type(number) in (int, float) and 0 <= number <= MAX_TAB and number == int(number)
            elif expected == '':
                valid = value is None or value == {'stringValue': ''}
            else:
                valid = value == {'stringValue': expected}
            if not valid:
                raise ExportError('Projection field headings changed')

        rows = []
        for number, row in enumerate(data, start):
            id_cell, version_cell = raw_cell(row, identity), raw_cell(row, version)
            cells = {code: raw_cell(row, column) for column, (code, _) in columns.items()}
            if id_cell is None and version_cell is None and all(value is None for value in cells.values()):
                continue
            identity_value = literal_identity(id_cell)
            if identities is not None and identity_value is not None:
                identities[number] = identity_value
            record, sheet_version = binding(identity_value, version_cell)
            rows.append({'row': number, 'recordId': record, 'version': sheet_version, 'cells': cells})
        if not rows and not allow_empty:
            raise ExportError('The selected projection range has no managed rows')
        return {'workbookId': workbook, 'tabId': tab_id,
                'fieldCodes': [code for code, _ in columns.values()], 'rows': rows}
    except ExportError:
        raise
    except (KeyError, TypeError, ValueError, AttributeError):
        raise ExportError('Staging projection response is malformed') from None


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--staging-workbook-id', required=True)
    parser.add_argument('--tab-id', required=True, type=int)
    parser.add_argument('--capture-config', required=True, type=Path)
    parser.add_argument('--first-row', required=True, type=int)
    parser.add_argument('--limit', type=int, default=100)
    parser.add_argument('--output', required=True, type=Path)
    args = parser.parse_args()
    if (not 0 <= args.tab_id <= MAX_TAB or not 1 <= args.limit <= 100
            or not 2 <= args.first_row <= 100002 - args.limit):
        parser.error('Invalid projection range')
    try:
        with args.capture_config.open('rb') as stream:
            raw = stream.read(65537)
        if len(raw) > 65536:
            raise ExportError('Projection configuration is too large')
        config = json.loads(raw)
        token = read_token()
        comparison = read_projection(lambda path: request(token, path), config,
                                     args.staging_workbook_id, args.tab_id, args.first_row, args.limit)
        payload_size = len(json.dumps(comparison, ensure_ascii=False, separators=(',', ':')).encode('utf-8')) + 1
        if payload_size > 2 * 1024 * 1024:
            raise ExportError('Projection sample is too large; choose fewer rows')
        write_private(args.output, comparison)
    except ExportError as error:
        print(error, file=sys.stderr)
        return 1
    except (OSError, ValueError, RecursionError):
        print('Could not read the staging configuration or write the private sample', file=sys.stderr)
        return 1
    print(f'Exported {len(comparison["rows"])} staging projection rows')
    return 0


if __name__ == '__main__':
    sys.exit(main())
