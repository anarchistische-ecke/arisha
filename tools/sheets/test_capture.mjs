import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import { createContext, runInContext } from 'node:vm';

const scripts = ['edit_events.js', 'capture.js']
  .map(file => readFileSync(new URL(file, import.meta.url), 'utf8')).join('\n');
const ID = '53473621-6079-4826-8E9A-E0636B04A36D';
const WORKBOOK = 'synthetic-staging-workbook';
const plain = value => JSON.parse(JSON.stringify(value));

function fixture({ captureActorEmail = false, configure = () => {}, write = () => {} } = {}) {
  const expectedHeaders = Array(54).fill('');
  Object.assign(expectedHeaders, {
    16: 42, 19: 'Access', 20: 'Team keys', 25: 'Sanitary',
    52: '_app_uute_id', 53: '_app_version',
  });
  const config = {
    mode: 'STAGING', workbookId: WORKBOOK, eventTabId: 123, captureActorEmail,
    tabs: [{
      id: 0, kind: 'UUTE', layout: 'uute-sheet-google-2026-11-v2',
      recordIdColumn: 53, versionColumn: 54,
      fields: {
        17: { code: 'portalLoaded', header: 'NUMERIC_TALLY' },
        20: { code: 'accessNotes', header: 'Access' },
        21: { code: 'keysWithTeamNotes', header: 'Team keys' },
        26: { code: 'sanitaryNotes', header: 'Sanitary' },
      },
    }],
  };
  configure(config);
  if (config.tabs[0].kind === 'ISSUE') expectedHeaders[52] = '_app_issue_id';
  const appends = [];
  const triggers = [];
  const settings = new Map([
    ['ARISHA_SHEET_CAPTURE_CONFIG', JSON.stringify(config)],
    ['ARISHA_SHEET_CAPTURE_TRIGGER', 'trigger-id'],
  ]);
  let acquired = false;
  let counter = 0;
  let headers;
  const bindingValues = [[ID, '0'], [ID, 42]];
  const bindingFormulas = [['', ''], ['', '']];
  const tab = {
    getName: () => config.tabs[0].kind === 'UUTE' ? 'Текущее состояние УУТЭ' : 'Issues',
    getSheetId: () => 0,
    getRange: (row, column, height, width) => ({
      getDisplayValues: () => [expectedHeaders.slice(0, width).map(String)],
      getValues: () => column === 1 ? [expectedHeaders.slice(0, width)] : bindingValues.slice(row - 2, row - 2 + height),
      getFormulas: () => bindingFormulas.slice(row - 2, row - 2 + height),
    }),
  };
  const eventTab = {
    getSheetId: () => 123, isSheetHidden: () => true,
    getRange: () => ({ getDisplayValues: () => [headers] }),
    getProtections: () => [{ isWarningOnly: () => false, getUnprotectedRanges: () => [] }],
  };
  const workbook = {
    getId: () => WORKBOOK, getSheets: () => [tab, eventTab],
    getSheetByName: name => name === '_sync_events' ? eventTab : null,
  };
  const context = createContext({
    PropertiesService: { getScriptProperties: () => ({
      getProperty: name => settings.get(name), setProperty: (name, value) => settings.set(name, value),
    }) },
    Utilities: { getUuid: () => `generated-${++counter}` },
    SpreadsheetApp: { ProtectionType: { SHEET: 'SHEET' }, getActiveSpreadsheet: () => workbook },
    ScriptApp: {
      EventType: { ON_EDIT: 'ON_EDIT' }, getProjectTriggers: () => triggers,
      newTrigger: handler => ({ forSpreadsheet: source => ({ onEdit: () => ({ create: () => {
        const trigger = {
          getHandlerFunction: () => handler, getTriggerSourceId: () => source.getId(),
          getEventType: () => 'ON_EDIT', getUniqueId: () => 'created-trigger-id',
        };
        triggers.push(trigger);
        return trigger;
      } }) }) }),
    },
    LockService: { getScriptLock: () => ({
      waitLock: () => { assert.equal(acquired, false); acquired = true; },
      releaseLock: () => { assert.equal(acquired, true); acquired = false; },
    }) },
    Sheets: { Spreadsheets: { Values: { append: (...args) => {
      assert.equal(acquired, true);
      appends.push(plain(args));
      write();
    } } } },
  });
  runInContext(scripts, context);
  headers = plain(runInContext('SHEET_EDIT_EVENT_HEADERS', context));

  function invoke({ row = 2, column = 20, displayed = [['displayed']], formulas = displayed.map(values => values.map(() => '')),
      source = workbook, triggerUid = settings.get('ARISHA_SHEET_CAPTURE_TRIGGER'), sheet = tab, ...event } = {}) {
    const range = {
      getSheet: () => sheet, getRow: () => row, getColumn: () => column,
      getNumRows: () => displayed.length, getNumColumns: () => displayed[0].length,
      getDisplayValues: () => displayed, getFormulas: () => formulas,
    };
    try {
      context.captureArishaSheetEdit({ range, source, triggerUid, ...event });
    } finally {
      assert.equal(acquired, false);
    }
  }

  const events = (call = 0) => appends[call][0].values
    .map(row => Object.fromEntries(headers.map((name, index) => [name, row[index]])));
  return { invoke, appends, events, context, headers, eventTab, workbook, bindingValues, bindingFormulas,
    expectedHeaders, settings, triggers, idCount: () => counter };
}

test('records single edits using stable identity and RAW values', () => {
  const env = fixture();
  env.invoke({ oldValue: ' 00 ', value: '' });
  const [event] = env.events();
  assert.deepEqual(event, {
    schemaVersion: 1, eventId: 'generated-2', batchId: 'generated-1', workbookId: WORKBOOK, tabId: 0,
    recordId: ID.toLowerCase(), fieldCode: 'accessNotes', baseVersion: 0, observedAt: event.observedAt,
    actorEmail: '', row: 2, column: 20, oldRawValue: ' 00 ', oldValueKnown: true,
    newRawValue: '', newValueSource: 'EDIT_EVENT', bindingState: 'BOUND',
  });
  assert.match(event.observedAt, /^\d{4}-\d\d-\d\dT.*Z$/);
  assert.deepEqual(env.appends[0].slice(1), [WORKBOOK, "'_sync_events'!A:Q",
    { valueInputOption: 'RAW', insertDataOption: 'INSERT_ROWS' }]);
});

test('batches editable pasted cells, preserving formulas as text and unknown prior values', () => {
  const env = fixture({ captureActorEmail: true });
  env.invoke({ column: 19, displayed: [['reference', ' 001 ', 'computed'], ['reference', '', 'last']],
    formulas: [['', '', '=1+1'], ['', '', '']], oldValue: 'unexpected', value: 'unexpected',
    user: { getEmail: () => 'editor@example.test' } });
  const events = env.events();
  assert.deepEqual(events.map(event => [event.row, event.column, event.newRawValue, event.newValueSource]), [
    [2, 20, ' 001 ', 'CELL_DISPLAY'], [2, 21, '=1+1', 'CELL_FORMULA'],
    [3, 20, '', 'CELL_DISPLAY'], [3, 21, 'last', 'CELL_DISPLAY'],
  ]);
  assert.equal(new Set(events.map(event => event.batchId)).size, 1);
  assert.equal(new Set(events.map(event => event.eventId)).size, 4);
  assert.ok(events.every(event => !event.oldValueKnown && event.actorEmail === 'editor@example.test'));
});

test('ignores other workbook, tab, trigger and protected columns', () => {
  const env = fixture();
  env.invoke({ source: { getId: () => 'another-workbook' } });
  env.invoke({ triggerUid: 'wrong-trigger' });
  env.invoke({ triggerUid: null });
  env.invoke({ sheet: { getSheetId: () => 999 } });
  for (const column of [1, 6, 23, 24, 25, 45, 52, 53, 54]) env.invoke({ column });
  env.invoke({ row: 1 });
  assert.equal(env.appends.length, 0);
  assert.equal(env.idCount(), 0);
});

test('accepts a changing November tally and refuses position drift', () => {
  const env = fixture();
  env.expectedHeaders[16] = 43;
  env.invoke({ column: 17, value: 0 });
  assert.equal(env.events()[0].newRawValue, '0');
  assert.equal(env.events()[0].fieldCode, 'portalLoaded');
  env.expectedHeaders[25] = 'Shifted reference column';
  assert.throws(() => env.invoke({ column: 26 }), /SHEET_CAPTURE_LAYOUT_CHANGED/);
  const unsafe = fixture({ configure: config => {
    config.tabs[0].fields[25] = { code: 'sanitaryNotes', header: 'Wrong column' };
  } });
  assert.throws(() => unsafe.invoke(), /SHEET_CAPTURE_CONFIG_INVALID/);
});

test('records missing, formula and non-canonical bindings as unbound', () => {
  const env = fixture();
  env.bindingFormulas[0][0] = '=SomeFormula()';
  env.invoke();
  env.bindingFormulas[0][0] = '';
  env.bindingValues[0][1] = '02';
  env.invoke();
  env.bindingValues[0] = ['', ''];
  env.invoke();
  for (const i of [0, 1, 2]) {
    const [event] = env.events(i);
    assert.deepEqual([event.bindingState, event.recordId, event.baseVersion], ['UNBOUND', '', '']);
  }
});

test('fails before append for drift, metadata overwrite and oversize edits', () => {
  const env = fixture();
  env.headers[0] = 'changed';
  assert.throws(() => env.invoke(), /SHEET_CAPTURE_EVENT_TAB_INVALID/);
  env.headers[0] = 'schemaVersion';
  const protections = env.eventTab.getProtections;
  env.eventTab.getProtections = () => [];
  assert.throws(() => env.invoke(), /SHEET_CAPTURE_EVENT_TAB_INVALID/);
  env.eventTab.getProtections = protections;
  assert.throws(() => env.invoke({ displayed: [Array(35).fill('paste')] }), /SHEET_CAPTURE_RECONCILIATION_REQUIRED/);
  assert.throws(() => env.invoke({ displayed: Array(501).fill(['paste']) }), /SHEET_CAPTURE_RECONCILIATION_REQUIRED/);
  assert.throws(() => env.invoke({ displayed: [['x'.repeat(500001)]] }), /EDIT_EVENT_LIMIT_EXCEEDED/);
  assert.equal(env.appends.length, 0);
  assert.equal(env.idCount(), 0);
});

test('sanitizes uncertain append failures and does not retry a batch', () => {
  const env = fixture({ write: () => { throw new Error('private workbook content'); } });
  assert.throws(() => env.invoke(), /^Error: SHEET_CAPTURE_APPEND_UNCONFIRMED$/);
  assert.equal(env.appends.length, 1);
});

test('installs one trigger after workbook and layout checks and activates its exact identity', () => {
  const env = fixture();
  env.context.installArishaSheetCapture();
  env.context.installArishaSheetCapture();
  assert.equal(env.triggers.length, 1);
  env.invoke({ triggerUid: 'trigger-id' });
  assert.equal(env.appends.length, 0);
  env.invoke();
  assert.equal(env.events().length, 1);
});

test('matches the original UUTE column positions on the original staging layout', () => {
  const env = fixture({ configure: config => {
    const tab = config.tabs[0];
    tab.layout = 'uute-sheet-baseline-v1';
    tab.fields = { 25: { code: 'sanitaryNotes', header: 'Sanitary' } };
  } });
  env.expectedHeaders[24] = 'Sanitary';
  env.invoke({ column: 25 });
  assert.equal(env.events()[0].fieldCode, 'sanitaryNotes');
  env.invoke({ column: 26 });
  assert.equal(env.appends.length, 1);
});

test('only accepts the explicitly editable issue field catalogue', () => {
  const issueConfig = config => {
    config.tabs[0].kind = 'ISSUE';
    delete config.tabs[0].layout;
    config.tabs[0].fields = { 20: { code: 'description', header: 'Access' } };
  };
  const env = fixture({ configure: issueConfig });
  env.invoke();
  assert.equal(env.events()[0].fieldCode, 'description');
  const unsafe = fixture({ configure: config => {
    issueConfig(config);
    config.tabs[0].fields[20].code = 'state';
  } });
  assert.throws(() => unsafe.invoke(), /SHEET_CAPTURE_CONFIG_INVALID/);
});

function stagingV3Fixture(fields) {
  const env = fixture({ configure: config => {
    config.tabs[0].layout = 'uute-sheet-google-2026-12-v3';
    config.tabs[0].fields = fields;
  } });
  env.expectedHeaders[13] = 'Access';
  env.expectedHeaders[19] = 'Lighting';
  return env;
}

test('captures v3 access and lighting edits at distinct physical columns', () => {
  const env = stagingV3Fixture({
    14: { code: 'accessNotes', header: 'Access' },
    20: { code: 'lightingNotes', header: 'Lighting' },
  });
  for (const [index, column, field] of [[0, 14, 'accessNotes'], [1, 20, 'lightingNotes']]) {
    env.invoke({ column, value: 'fixture' });
    const [event] = env.events(index);
    assert.equal(event.column, column);
    assert.equal(event.fieldCode, field);
    assert.equal(event.recordId, ID.toLowerCase());
    assert.equal(event.baseVersion, 0);
  }
});

test('rejects misplaced or unconfirmed v3 fields before appending', () => {
  for (const [column, code] of [[20, 'accessNotes'], [11, 'portalLoaded'], [15, 'primaryAdmissionActDate']]) {
    const env = stagingV3Fixture({ [column]: { code, header: 'Synthetic' } });
    assert.throws(() => env.invoke({ column }), /SHEET_CAPTURE_CONFIG_INVALID/);
    assert.equal(env.appends.length, 0);
  }
});
