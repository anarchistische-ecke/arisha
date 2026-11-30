"""Check that a resolved staging row is ready for field and version projection."""
from read_staging_events import ExportError
from repair_staging_projection import projected_value


def changes_for(receipt, observed, canonical, field_column, version_column):
    target = receipt['fieldCode']
    app_version, sheet_version = receipt['applicationVersion'], receipt['sheetVersion']
    if canonical['applicationVersion'] != app_version or sheet_version > app_version:
        raise ExportError('The current application version does not match this Sheet decision')
    cells = canonical['cells']
    cell = cells.get(target)
    if cell is None or cell['state'] not in ('MATCH', 'DIFFERENT') or any(
            value['state'] != 'MATCH' for code, value in cells.items() if code != target):
        raise ExportError('A formula, unprojectable or unrelated editable cell requires review')

    live_version = observed['version']
    if live_version == app_version and cell['state'] == 'MATCH':
        return []
    raw = receipt['observedRaw']
    live = observed['cells'][target]
    if live_version != sheet_version or (live != {'stringValue': raw} and not (live is None and raw == '')):
        raise ExportError('The copied Sheet version or reviewed literal changed')

    row = observed['row']
    changes = []
    if cell['state'] == 'DIFFERENT':
        changes.append({'row': row, 'column': field_column, 'value': projected_value(cell['expected'])})
    if live_version != app_version:
        changes.append({'row': row, 'column': version_column, 'value': {'numberValue': app_version}})
    return changes
