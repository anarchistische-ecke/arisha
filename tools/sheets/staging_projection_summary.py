"""Validate staging compare responses and summarize findings without cell values."""
from collections import Counter

from read_staging_events import ExportError


ROW_STATES = {'UNBOUND', 'DUPLICATE_BINDING', 'TARGET_MISSING', 'TARGET_NOT_REVIEWED',
              'VERSION_BEHIND', 'VERSION_AHEAD', 'VERSION_MATCH'}
CELL_STATES = {'MATCH', 'DIFFERENT', 'FORMULA', 'UNPROJECTABLE'}
EDIT_EVIDENCE = {'RECORDED_EVENT', 'UNEXPLAINED_EDIT'}
INVALID = 'Application comparison did not match the staging sample'


def same_cell(original, returned):
    if original is None:
        return returned is None
    if not isinstance(returned, dict) or returned.keys() != original.keys():
        return False
    tag, value = next(iter(original.items()))
    actual = returned[tag]
    if tag == 'numberValue':
        return type(actual) in (int, float) and actual == value
    return type(actual) is type(value) and actual == value


def summarize(sample, response, target_kind, editable_codes=()):
    if (not isinstance(response, dict) or type(response.get('tabId')) is not int
            or response['tabId'] != sample['tabId'] or response.get('targetKind') != target_kind):
        raise ExportError(INVALID)
    results = response.get('rows')
    if not isinstance(results, list) or len(results) != len(sample['rows']):
        raise ExportError(INVALID)
    codes = set(sample['fieldCodes'])
    row_counts, cell_counts = Counter(), Counter()
    issues = []
    for original, result in zip(sample['rows'], results):
        if (not isinstance(result, dict) or type(result.get('row')) is not int
                or result['row'] != original['row'] or 'recordId' not in result
                or result['recordId'] != original['recordId'] or 'sheetVersion' not in result
                or type(result['sheetVersion']) is not type(original['version'])
                or result['sheetVersion'] != original['version'] or 'applicationVersion' not in result):
            raise ExportError(INVALID)
        state, cells = result.get('state'), result.get('cells')
        sheet, app = result['sheetVersion'], result['applicationVersion']
        if not isinstance(state, str) or state not in ROW_STATES or not isinstance(cells, dict):
            raise ExportError(INVALID)
        if state.startswith('VERSION_'):
            if type(sheet) is not int or type(app) is not int or app < 0 or cells.keys() != codes:
                raise ExportError(INVALID)
            expected = 'VERSION_BEHIND' if sheet < app else 'VERSION_AHEAD' if sheet > app else 'VERSION_MATCH'
            if state != expected:
                raise ExportError(INVALID)
        else:
            valid_application_version = (type(app) is int and app >= 0
                                         if state == 'TARGET_NOT_REVIEWED' else app is None)
            if cells or (state == 'UNBOUND') != (original['recordId'] is None) or not valid_application_version:
                raise ExportError(INVALID)

        changed, edit_evidence = {}, {}
        for code, cell in cells.items():
            status = cell.get('state') if isinstance(cell, dict) else None
            if (not isinstance(status, str) or status not in CELL_STATES or 'observed' not in cell
                    or not same_cell(original['cells'][code], cell['observed'])):
                raise ExportError(INVALID)
            cell_counts[status] += 1
            if status != 'MATCH':
                changed[code] = status
            if 'editEvidence' in cell:
                evidence = cell['editEvidence']
                observed = original['cells'][code]
                if (not isinstance(evidence, str) or evidence not in EDIT_EVIDENCE
                        or status != 'DIFFERENT' or state != 'VERSION_MATCH' or code not in editable_codes
                        or observed is not None and 'stringValue' not in observed):
                    raise ExportError(INVALID)
                edit_evidence[code] = evidence
        row_counts[state] += 1
        if state != 'VERSION_MATCH' or changed:
            issue = {'row': original['row'], 'rowState': state, 'cells': changed}
            if edit_evidence:
                issue['editEvidence'] = edit_evidence
            issues.append(issue)
    return row_counts, cell_counts, issues
