#!/usr/bin/env python3
"""Compare two TGK01 files without approving a golden baseline or executing generators."""
import argparse
from collections import Counter
from datetime import datetime
from decimal import Decimal, DecimalException
import hashlib
import json
from pathlib import Path
import re

WIDTHS = {'SI-1': 20, 'SI-4': 26, 'SI-5': 33}
REQUIRED_HEADERS = {'1', '2', '3', '4', '11', '12', '13', '14', '15', '16', '17'}
NUMBER = re.compile(r'[+-]?(?:\d+(?:\.\d*)?|\.\d+)(?:[eE][+-]?\d+)?', re.ASCII)
START, END = '$$$data_start$$$', '$$$data_end$$$'


def parse_report(raw, scheme):
    if scheme not in WIDTHS:
        raise ValueError('Unsupported comparison scheme')
    if raw.startswith(b'\xff\xfe'):
        encoding, bom, body = 'utf-16-le', 'UTF16_LE', raw[2:]
    elif raw.startswith(b'\xfe\xff'):
        encoding, bom, body = 'utf-16-be', 'UTF16_BE', raw[2:]
    elif raw.startswith(b'\xef\xbb\xbf'):
        encoding, bom, body = 'utf-8', 'UTF8', raw[3:]
    else:
        encoding, bom, body = 'utf-8', None, raw
    text = body.decode(encoding, errors='strict')
    if '\x00' in text:
        raise ValueError('NUL text or BOM-less UTF-16 is not accepted')
    endings = Counter(re.findall(r'\r\n|\r|\n', text))
    lines = re.split(r'\r\n|\r|\n', text)
    terminated = bool(text) and text[-1] in '\r\n'
    if terminated:
        lines.pop()
    if lines.count(START) != 1 or lines.count(END) != 1:
        raise ValueError('Expected exactly one data-start and data-end marker')
    start, end = lines.index(START), lines.index(END)
    if end != len(lines)-1 or end < start+3:
        raise ValueError('Invalid data block boundaries or trailing content')
    headers = lines[:start]
    tokens = [re.findall(r'\$\$\$(\d+)\$\$\$', line) for line in headers]
    if (len(headers) != len(REQUIRED_HEADERS) or any(len(t) != 1 for t in tokens)
            or {t[0] for t in tokens} != REQUIRED_HEADERS):
        raise ValueError('Missing, repeated or unexpected header tokens')
    columns, units = lines[start+1].split('\t'), lines[start+2].split('\t')
    rows = [line.split('\t') for line in lines[start+3:end]]
    if any(len(r) != WIDTHS[scheme] for r in [columns, units, *rows]):
        raise ValueError('Scheme column width mismatch')
    keys = []
    for row in rows:
        if not re.fullmatch(r'\d{2}\.\d{2}\.\d{4}', row[0], re.ASCII):
            raise ValueError('Invalid report date syntax')
        try:
            datetime.strptime(row[0], '%d.%m.%Y')
        except ValueError:
            raise ValueError('Invalid calendar date') from None
        if not re.fullmatch(r'(?:[1-9]|1[0-9]|2[0-4])', row[1], re.ASCII):
            raise ValueError('Expected report hour 1 through 24')
        keys.append((row[0], row[1]))
    if len(keys) != len(set(keys)):
        raise ValueError('Duplicate date/hour key; cannot reconcile unambiguously')
    return {'encoding': encoding, 'bom': bom, 'lineEndings': dict(endings), 'finalLineEnding': terminated,
            'headers': headers, 'columns': columns, 'units': units, 'keys': keys, 'rows': rows}


def cell_difference(expected, actual):
    if expected == actual:
        return None
    # Numeric equivalence is diagnostic only; even equivalent spelling fails byte parity.
    if NUMBER.fullmatch(expected) and NUMBER.fullmatch(actual):
        try:
            return 'NUMERIC_SPELLING' if Decimal(expected) == Decimal(actual) else 'NUMERIC_VALUE'
        except DecimalException:
            return 'NUMERIC_UNCOMPARED'
    if expected in ('', '-') or actual in ('', '-'):
        return 'MISSING_TOKEN_OR_VALUE'
    return 'TEXT_VALUE'


def compare(expected_bytes, actual_bytes, scheme, expected_name, actual_name):
    reports, errors = {}, {}
    for side, raw in [('expected', expected_bytes), ('actual', actual_bytes)]:
        try:
            reports[side] = parse_report(raw, scheme)
        except (ValueError, UnicodeError) as error:
            # Validation reasons never echo source cells or header contents.
            errors[side] = type(error).__name__ if isinstance(error, UnicodeError) else str(error)
    hashes = {side: hashlib.sha256(raw).hexdigest() for side, raw in [('expected', expected_bytes), ('actual', actual_bytes)]}
    result = {'kind': 'UNAPPROVED_REPORT_COMPARISON', 'approved': False, 'scheme': scheme,
              'sourceTrustVerified': False, 'sha256': hashes, 'valid': not errors, 'errors': errors,
              'bytesEqual': expected_bytes == actual_bytes, 'filenameEqual': expected_name == actual_name,
              'exactFileMatch': not errors and expected_bytes == actual_bytes and expected_name == actual_name}
    if errors:
        return result
    expected, actual = reports['expected'], reports['actual']
    result['formats'] = {side: {k: r[k] for k in ('encoding', 'bom', 'lineEndings', 'finalLineEnding')} for side, r in reports.items()}
    result['headerLinesEqual'] = expected['headers'] == actual['headers']
    result['columnLabelsEqual'] = expected['columns'] == actual['columns']
    result['unitsEqual'] = expected['units'] == actual['units']
    result['rowOrderEqual'] = expected['keys'] == actual['keys']
    eindex = {k: (i, row) for i, (k, row) in enumerate(zip(expected['keys'], expected['rows']), 1)}
    aindex = {k: (i, row) for i, (k, row) in enumerate(zip(actual['keys'], actual['rows']), 1)}
    result['rows'] = {'expected': len(eindex), 'actual': len(aindex),
                      'missing': len(eindex.keys()-aindex.keys()), 'unexpected': len(aindex.keys()-eindex.keys())}
    differences, examples = Counter(), []
    for key, (expected_row, cells) in eindex.items():
        if key not in aindex:
            continue
        actual_row, other = aindex[key]
        for position, (left, right) in enumerate(zip(cells, other), 1):
            category = cell_difference(left, right)
            if category:
                differences[category] += 1
                if len(examples) < 100:
                    examples.append({'expectedDataRow': expected_row, 'actualDataRow': actual_row,
                                     'column': position, 'category': category})
    result['cellDifferences'] = dict(differences)
    result['differenceLocations'] = examples
    result['locationsTruncated'] = sum(differences.values()) > len(examples)
    return result


if __name__ == '__main__':
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('expected', type=Path)
    p.add_argument('actual', type=Path)
    p.add_argument('--scheme', choices=WIDTHS, required=True)
    p.add_argument('--output', type=Path, required=True)
    a = p.parse_args()
    if a.output.resolve() in {a.expected.resolve(), a.actual.resolve()}:
        p.error('Output must not overwrite either input report')
    result = compare(a.expected.read_bytes(), a.actual.read_bytes(), a.scheme, a.expected.name, a.actual.name)
    a.output.parent.mkdir(parents=True, exist_ok=True)
    a.output.write_text(json.dumps(result, ensure_ascii=False, indent=2)+'\n')
    print(json.dumps({k: result[k] for k in ('valid', 'bytesEqual', 'filenameEqual', 'exactFileMatch')}))
    raise SystemExit(2 if not result['valid'] else 0 if result['exactFileMatch'] else 1)
