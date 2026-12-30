const ARISHA_SHEET_CAPTURE_CONFIG = 'ARISHA_SHEET_CAPTURE_CONFIG';
const ARISHA_SHEET_CAPTURE_TRIGGER = 'ARISHA_SHEET_CAPTURE_TRIGGER';
const ARISHA_EDIT_HANDLER = 'captureArishaSheetEdit';
const ARISHA_EVENT_TAB_NAME = '_sync_events';
const ARISHA_MAX_EDIT_CELLS = 10000;
const ARISHA_MAX_MANAGED_COLUMN = 100;
const ARISHA_UUTE_BASELINE = 'uute-sheet-baseline-v1';
const ARISHA_UUTE_NOVEMBER = 'uute-sheet-google-2026-11-v2';

const ARISHA_UUTE_DECEMBER = 'uute-sheet-google-2026-12-v3';

const ARISHA_UUTE_DECEMBER_EARLY = { 6: 13, 7: 14, 8: 16 };
const ARISHA_UUTE_FIELDS = {
  13: 'workPrinciple', 14: 'heatSupplySource', 15: 'primaryAdmissionActDate',
  16: 'operationalState', 17: 'portalLoaded', 20: 'accessNotes', 21: 'keysWithTeamNotes',
  22: 'keysOnSiteNotes', 25: 'sanitaryNotes', 26: 'lightingNotes', 27: 'signalQualityLabelRaw',
  28: 'signalValue', 29: 'communicationState', 36: 'readiness', 37: 'projectState',
  38: 'rsoOutputApplicationNumber', 39: 'rsoOutputApplicationDate', 40: 'rsoInputApplicationNumber',
  41: 'rsoInputApplicationDate', 42: 'rsoInspectionDates', 43: 'commissioningComment',
};
const ARISHA_ISSUE_FIELDS = new Set([
  'categoryCode', 'priority', 'description', 'requiredAction', 'workResult', 'dueDate',
  'plannedWorkDate', 'actualWorkDate', 'materialRequirement', 'equipmentName',
  'equipmentQuantity', 'procurementCode',
]);

function arishaIsManagedField(tab, number, code) {
  if (tab.kind === 'ISSUE') return ARISHA_ISSUE_FIELDS.has(code);
  if (tab.layout === ARISHA_UUTE_DECEMBER) {
    // The December sheet moved the references and split several columns.
    const original = ARISHA_UUTE_DECEMBER_EARLY[number];
    if (original) return ARISHA_UUTE_FIELDS[original] === code;
    if ((number >= 14 && number <= 16) || (number >= 19 && number <= 37)) {
      return ARISHA_UUTE_FIELDS[number + 6] === code;
    }
    return false;
  }
  if (tab.layout === ARISHA_UUTE_NOVEMBER && number === 24) return false;
  const baselineColumn = tab.layout === ARISHA_UUTE_NOVEMBER && number > 24 ? number - 1 : number;
  return ARISHA_UUTE_FIELDS[baselineColumn] === code;
}

function arishaCaptureConfig(properties) {
  let config;
  try {
    config = JSON.parse(properties.getProperty(ARISHA_SHEET_CAPTURE_CONFIG));
  } catch (error) {
    throw new Error('SHEET_CAPTURE_CONFIG_INVALID');
  }
  const invalid = () => { throw new Error('SHEET_CAPTURE_CONFIG_INVALID'); };
  const tabId = value => Number.isSafeInteger(value) && value >= 0;
  const column = value => Number.isInteger(value) && value > 0 && value <= ARISHA_MAX_MANAGED_COLUMN;
  if (!config || config.mode !== 'STAGING' || typeof config.workbookId !== 'string'
      || !/^[a-zA-Z0-9_-]{10,128}$/.test(config.workbookId) || !tabId(config.eventTabId)
      || !Array.isArray(config.tabs) || config.tabs.length < 1 || config.tabs.length > 2
      || typeof config.captureActorEmail !== 'boolean') invalid();

  const seenTabs = new Set([config.eventTabId]);
  const seenKinds = new Set();
  for (const tab of config.tabs) {
    if (!tab || (tab.kind !== 'UUTE' && tab.kind !== 'ISSUE') || seenKinds.has(tab.kind)
        || !tabId(tab.id) || seenTabs.has(tab.id) || !column(tab.recordIdColumn)
        || !column(tab.versionColumn) || tab.recordIdColumn === tab.versionColumn
        || !tab.fields || typeof tab.fields !== 'object' || Array.isArray(tab.fields)) invalid();
    if (tab.kind === 'UUTE' && (tab.recordIdColumn !== 53 || tab.versionColumn !== 54
        || ![ARISHA_UUTE_BASELINE, ARISHA_UUTE_NOVEMBER, ARISHA_UUTE_DECEMBER].includes(tab.layout))) invalid();
    seenTabs.add(tab.id);
    seenKinds.add(tab.kind);

    const fieldEntries = Object.entries(tab.fields);
    if (fieldEntries.length === 0) invalid();
    const seenCodes = new Set();
    for (const [index, field] of fieldEntries) {
      const number = Number(index);
      if (!column(number) || String(number) !== index || number === tab.recordIdColumn
          || number === tab.versionColumn || !field || typeof field.code !== 'string'
          || !arishaIsManagedField(tab, number, field.code) || seenCodes.has(field.code)
          || typeof field.header !== 'string' || field.header.trim() === '') invalid();
      if (tab.layout === ARISHA_UUTE_NOVEMBER && number === 17 && field.header !== 'NUMERIC_TALLY') invalid();
      seenCodes.add(field.code);
    }
  }
  return config;
}

function arishaCheckTabLayout(sheet, tab) {
  const width = Math.max(tab.recordIdColumn, tab.versionColumn, ...Object.keys(tab.fields).map(Number));
  const expectedName = tab.kind === 'UUTE' ? 'Текущее состояние УУТЭ' : 'Issues';
  if (sheet.getName() !== expectedName) throw new Error('SHEET_CAPTURE_LAYOUT_CHANGED');
  const headerRow = sheet.getRange(1, 1, 1, width);
  const [headers] = headerRow.getDisplayValues();
  const novemberTally = tab.kind === 'UUTE' && tab.layout === ARISHA_UUTE_NOVEMBER && tab.fields[17]
    ? headerRow.getValues()[0][16]
    : null;
  const expectedId = tab.kind === 'UUTE' ? '_app_uute_id' : '_app_issue_id';
  const matchesField = ([column, field]) => {
    const index = Number(column) - 1;
    if (tab.kind === 'UUTE' && tab.layout === ARISHA_UUTE_NOVEMBER && index === 16) {
      return Number.isSafeInteger(novemberTally) && novemberTally >= 0;
    }
    return headers[index] === field.header;
  };
  if (headers[tab.recordIdColumn - 1] !== expectedId || headers[tab.versionColumn - 1] !== '_app_version'
      || !Object.entries(tab.fields).every(matchesField)) {
    throw new Error('SHEET_CAPTURE_LAYOUT_CHANGED');
  }
}

function arishaCheckEventTab(workbook, eventTabId) {
  const sheet = workbook.getSheetByName(ARISHA_EVENT_TAB_NAME);
  if (!sheet || sheet.getSheetId() !== eventTabId || !sheet.isSheetHidden()) {
    throw new Error('SHEET_CAPTURE_EVENT_TAB_INVALID');
  }
  const [headers] = sheet.getRange(1, 1, 1, SHEET_EDIT_EVENT_HEADERS.length).getDisplayValues();
  const protectedTab = sheet.getProtections(SpreadsheetApp.ProtectionType.SHEET)
    .some(protection => !protection.isWarningOnly() && protection.getUnprotectedRanges().length === 0);
  if (!protectedTab || SHEET_EDIT_EVENT_HEADERS.some((header, index) => headers[index] !== header)) {
    throw new Error('SHEET_CAPTURE_EVENT_TAB_INVALID');
  }
}

function installArishaSheetCapture() {
  const lock = LockService.getScriptLock();
  lock.waitLock(5000);
  try {
    const properties = PropertiesService.getScriptProperties();
    const config = arishaCaptureConfig(properties);
    const workbook = SpreadsheetApp.getActiveSpreadsheet();
    if (!workbook || workbook.getId() !== config.workbookId) throw new Error('SHEET_CAPTURE_WORKBOOK_MISMATCH');
    arishaCheckEventTab(workbook, config.eventTabId);
    for (const tab of config.tabs) {
      const sheet = workbook.getSheets().find(candidate => candidate.getSheetId() === tab.id);
      if (!sheet) throw new Error('SHEET_CAPTURE_LAYOUT_CHANGED');
      arishaCheckTabLayout(sheet, tab);
    }
    const triggers = ScriptApp.getProjectTriggers().filter(trigger => trigger.getHandlerFunction() === ARISHA_EDIT_HANDLER);
    if (triggers.length > 1 || triggers.some(trigger => trigger.getTriggerSourceId() !== config.workbookId
        || trigger.getEventType() !== ScriptApp.EventType.ON_EDIT)) throw new Error('SHEET_CAPTURE_TRIGGER_INVALID');
    const trigger = triggers[0] ?? ScriptApp.newTrigger(ARISHA_EDIT_HANDLER).forSpreadsheet(workbook).onEdit().create();
    properties.setProperty(ARISHA_SHEET_CAPTURE_TRIGGER, trigger.getUniqueId());
  } finally {
    lock.releaseLock();
  }
}

function captureArishaSheetEdit(event) {
  if (!event?.range || !event.source || !event.triggerUid) return;
  const properties = PropertiesService.getScriptProperties();
  if (String(event.triggerUid) !== properties.getProperty(ARISHA_SHEET_CAPTURE_TRIGGER)) return;
  const config = arishaCaptureConfig(properties);
  if (event.source.getId() !== config.workbookId) return;
  const sheet = event.range.getSheet();
  const tab = config.tabs.find(candidate => candidate.id === sheet.getSheetId());
  if (!tab) return;

  const firstRow = event.range.getRow();
  const firstColumn = event.range.getColumn();
  const rowCount = event.range.getNumRows();
  const columnCount = event.range.getNumColumns();
  const containsColumn = column => column >= firstColumn && column < firstColumn + columnCount;
  if (firstRow === 1 && rowCount === 1) return;
  if (!Object.keys(tab.fields).some(containsColumn)) return;
  if (rowCount > SHEET_EVENT_MAX_ROWS + (firstRow === 1 ? 1 : 0)
      || rowCount * columnCount > ARISHA_MAX_EDIT_CELLS
      || containsColumn(tab.recordIdColumn) || containsColumn(tab.versionColumn)) {
    throw new Error('SHEET_CAPTURE_RECONCILIATION_REQUIRED');
  }

  const observedAt = new Date().toISOString();
  const lock = LockService.getScriptLock();
  lock.waitLock(5000);
  try {
    if (String(event.triggerUid) !== properties.getProperty(ARISHA_SHEET_CAPTURE_TRIGGER)) return;
    arishaCheckTabLayout(sheet, tab);
    arishaCheckEventTab(event.source, config.eventTabId);
    const firstIdentityColumn = Math.min(tab.recordIdColumn, tab.versionColumn);
    const identityWidth = Math.abs(tab.recordIdColumn - tab.versionColumn) + 1;
    const identityRange = sheet.getRange(firstRow, firstIdentityColumn, rowCount, identityWidth);
    const identityFormulas = identityRange.getFormulas();
    const idIndex = tab.recordIdColumn - firstIdentityColumn;
    const versionIndex = tab.versionColumn - firstIdentityColumn;
    const bindings = identityRange.getValues().map((values, index) => {
      const formulas = identityFormulas[index];
      return [formulas[idIndex] ? '' : values[idIndex], formulas[versionIndex] ? '' : values[versionIndex]];
    });
    const fieldsByColumn = Object.fromEntries(Object.entries(tab.fields).map(([column, field]) => [column, field.code]));
    const rows = buildSheetEditEventRows({
      workbookId: config.workbookId, tabId: tab.id, firstRow, firstColumn,
      displayedValues: event.range.getDisplayValues(), formulas: event.range.getFormulas(), bindings, fieldsByColumn,
      oldValue: arishaEventScalar(event.oldValue), newValue: arishaEventScalar(event.value),
      observedAt, actorEmail: arishaEventActorEmail(event, config.captureActorEmail), nextId: () => Utilities.getUuid(),
    });
    if (rows.length) {
      try {
        Sheets.Spreadsheets.Values.append(
          { majorDimension: 'ROWS', values: rows }, config.workbookId, "'_sync_events'!A:Q",
          { valueInputOption: 'RAW', insertDataOption: 'INSERT_ROWS' },
        );
      } catch (error) {
        throw new Error('SHEET_CAPTURE_APPEND_UNCONFIRMED');
      }
    }
  } finally {
    lock.releaseLock();
  }
}

function arishaEventScalar(value) {
  if (typeof value === 'string') return value;
  if (typeof value === 'number' && Number.isFinite(value)) return String(value);
  if (typeof value === 'boolean') return value ? 'TRUE' : 'FALSE';
  return undefined;
}

function arishaEventActorEmail(event, enabled) {
  if (!enabled) return '';
  try {
    const email = event.user?.getEmail();
    return typeof email === 'string' && email.length <= 254 ? email : '';
  } catch (error) {
    return '';
  }
}
