const SHEET_EDIT_EVENT_HEADERS = Object.freeze([
  'schemaVersion', 'eventId', 'batchId', 'workbookId', 'tabId', 'recordId',
  'fieldCode', 'baseVersion', 'observedAt', 'actorEmail', 'row', 'column',
  'oldRawValue', 'oldValueKnown', 'newRawValue', 'newValueSource', 'bindingState',
]);

const SHEET_EVENT_MAX_ROWS = 500;
const SHEET_EVENT_MAX_VALUE_UNITS = 500000;
const SHEET_RECORD_ID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

function parseSheetBinding([id, rawVersion]) {
  const version = typeof rawVersion === 'string' && rawVersion.length <= 10
    ? Number(rawVersion)
    : rawVersion;
  if (typeof id !== 'string' || id.length !== 36 || !SHEET_RECORD_ID.test(id)
      || !Number.isInteger(version) || version < 0 || version > 2147483647
      || (typeof rawVersion === 'string' && String(version) !== rawVersion)) {
    return { recordId: '', baseVersion: '', bindingState: 'UNBOUND' };
  }
  return { recordId: id.toLowerCase(), baseVersion: version, bindingState: 'BOUND' };
}

function buildSheetEditEventRows(input) {
  const {
    workbookId, tabId, firstRow, firstColumn, displayedValues, formulas, bindings,
    fieldsByColumn, oldValue, newValue, observedAt, actorEmail, nextId,
  } = input;
  const singleCell = displayedValues.length === 1 && displayedValues[0].length === 1;
  const oldValueKnown = singleCell && typeof oldValue === 'string';
  const oldRawValue = oldValueKnown ? oldValue : '';
  const events = [];
  let combinedUnits = 0;

  for (const [rowIndex, displayRow] of displayedValues.entries()) {
    const row = firstRow + rowIndex;
    if (row === 1) continue;
    const binding = parseSheetBinding(bindings[rowIndex]);

    for (const [columnIndex, displayed] of displayRow.entries()) {
      const column = firstColumn + columnIndex;
      if (!Object.prototype.hasOwnProperty.call(fieldsByColumn, column)) continue;

      const formula = formulas[rowIndex][columnIndex];
      let newRawValue = displayed;
      let newValueSource = 'CELL_DISPLAY';
      if (formula !== '') {
        newRawValue = formula;
        newValueSource = 'CELL_FORMULA';
      } else if (singleCell && typeof newValue === 'string') {
        newRawValue = newValue;
        newValueSource = 'EDIT_EVENT';
      }
      combinedUnits += oldRawValue.length + newRawValue.length;
      if (events.length === SHEET_EVENT_MAX_ROWS || combinedUnits > SHEET_EVENT_MAX_VALUE_UNITS) {
        throw new RangeError('EDIT_EVENT_LIMIT_EXCEEDED');
      }
      events.push([
        1, '', '', workbookId, tabId, binding.recordId, fieldsByColumn[column],
        binding.baseVersion, observedAt, actorEmail ?? '', row, column, oldRawValue,
        oldValueKnown, newRawValue, newValueSource, binding.bindingState,
      ]);
    }
  }

  if (events.length === 0) return events;
  const batchId = nextId();
  for (const event of events) {
    event[1] = nextId();
    event[2] = batchId;
  }
  return events;
}
