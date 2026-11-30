import type { components } from '../api/generated';

export type Sample = components['schemas']['SheetShadowProjectionSample'];

const FAIL = 'Неверный файл выборки Google Таблиц.';
const WORKBOOK_RE = /^[A-Za-z0-9_-]{10,128}$/;
const FIELD_RE = /^[a-z][A-Za-z0-9]{0,63}$/;
const UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;
const MAX_STR = 50000;
const MAX_INT = 2147483647;

function fail(): never {
  throw new Error(FAIL);
}

function isRecord(v: unknown): v is Record<string, unknown> {
  return typeof v === 'object' && v !== null && !Array.isArray(v);
}

function intIn(v: unknown, min: number, max: number): v is number {
  return typeof v === 'number' && Number.isInteger(v) && v >= min && v <= max;
}

function strOk(v: unknown): v is string {
  return typeof v === 'string' && v.length <= MAX_STR;
}

function exactlyKeys(o: Record<string, unknown>, keys: string[]): boolean {
  const own = Object.keys(o);
  if (own.length !== keys.length) return false;
  return keys.every((k) => Object.prototype.hasOwnProperty.call(o, k));
}

function cellOk(v: unknown): boolean {
  if (v === null) return true;
  if (!isRecord(v)) return false;
  const keys = Object.keys(v);
  if (keys.length !== 1) return false;
  const key = keys[0];
  const val = v[key];
  switch (key) {
    case 'stringValue':
      return strOk(val);
    case 'formulaValue':
      return strOk(val) && val.startsWith('=');
    case 'numberValue':
      return typeof val === 'number' && Number.isFinite(val);
    case 'boolValue':
      return typeof val === 'boolean';
    default:
      return false;
  }
}

export function parseDetectedSample(text: string): Sample {
  let data: unknown;
  try {
    data = JSON.parse(text);
  } catch {
    fail();
  }
  if (!isRecord(data)) fail();

  if (!exactlyKeys(data, ['workbookId', 'tabId', 'fieldCodes', 'rows'])) fail();
  const { workbookId, tabId, fieldCodes, rows } = data;

  if (typeof workbookId !== 'string' || workbookId.trim() !== workbookId || !WORKBOOK_RE.test(workbookId)) fail();
  if (!intIn(tabId, 0, MAX_INT)) fail();

  if (!Array.isArray(fieldCodes) || fieldCodes.length < 1 || fieldCodes.length > 44) fail();
  const seen = new Set<string>();
  for (const code of fieldCodes) {
    if (typeof code !== 'string' || code.trim() !== code || !FIELD_RE.test(code)) fail();
    if (seen.has(code)) fail();
    seen.add(code);
  }

  if (!Array.isArray(rows) || rows.length < 1 || rows.length > 100) fail();
  let prevRow = 1;
  for (const row of rows) {
    if (!isRecord(row)) fail();
    if (!exactlyKeys(row, ['row', 'recordId', 'version', 'cells'])) fail();
    const { row: rowNum, recordId, version, cells } = row;
    if (!intIn(rowNum, 2, 100001) || rowNum <= prevRow) fail();
    prevRow = rowNum;
    if (recordId === null) {
      if (version !== null) fail();
    } else {
      if (typeof recordId !== 'string' || recordId.length !== 36 || !UUID_RE.test(recordId)) fail();
      if (!intIn(version, 0, MAX_INT)) fail();
    }
    if (!isRecord(cells)) fail();
    const codes = fieldCodes as string[];
    if (!exactlyKeys(cells, codes)) fail();
    for (const code of codes) {
      if (!cellOk(cells[code])) fail();
    }
  }

  return data as Sample;
}
