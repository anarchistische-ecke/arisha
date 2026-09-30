#!/usr/bin/env python3
"""Compare two retained SQL Server permission captures with the pilot grant script."""
import argparse
from datetime import datetime, timezone
import hashlib
import json
from pathlib import Path
import re


GRANT = re.compile(r'^\s*GRANT SELECT ON OBJECT::dbo\.([A-Za-z0-9_]+)\s*\(([^)]+)\)\s+TO\s+', re.I | re.M)


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def expected_columns(path):
    source = path.read_text()
    grants = GRANT.findall(source)
    if not grants or len(grants) != len(re.findall(r'^\s*GRANT SELECT\b', source, re.I | re.M)):
        raise ValueError('Pilot grant script contains an unrecognized SELECT statement')
    columns = [(table.casefold(), column.strip().casefold())
               for table, listed in grants for column in listed.split(',')]
    if len(columns) != len(set(columns)):
        raise ValueError('Pilot grant script repeats a column')
    return set(columns)


def inspect(path):
    rows = json.loads(path.read_text())
    if not isinstance(rows, list):
        raise ValueError('Permission result must be an array')
    seen, selected, writable, deletable, tables = set(), set(), set(), set(), set()
    for row in rows:
        if not isinstance(row, dict) or not all(isinstance(row.get(key), str) and row[key]
                for key in ('schemaName', 'tableName', 'columnName')):
            raise ValueError('Invalid permission identity')
        if any(type(row.get(key)) is not int or row[key] not in (0, 1)
               for key in ('canSelect', 'canUpdateObject', 'canDeleteObject')):
            raise ValueError('Permission result contains an unknown effective right')
        key = tuple(row[key].casefold() for key in ('schemaName', 'tableName', 'columnName'))
        if key in seen:
            raise ValueError('Duplicate permission column')
        seen.add(key)
        if key[0] != 'dbo':
            raise ValueError('Unexpected schema in fixed permission query')
        tables.add(key[1])
        if row['canSelect']:
            selected.add((key[1], key[2]))
        if row['canUpdateObject']:
            writable.add(key[1])
        if row['canDeleteObject']:
            deletable.add(key[1])
    return {'visibleRows': len(rows), 'visibleTables': sorted(tables),
            'selected': selected, 'updateTables': sorted(writable), 'deleteTables': sorted(deletable)}


def assess(application, discovery, pilot_grants):
    app, separate = inspect(application), inspect(discovery)
    expected = expected_columns(pilot_grants)
    result = {
        'version': 1,
        'generatedAtUtc': datetime.now(timezone.utc).isoformat(),
        'capabilityApproved': False,
        'inputs': {name: {'sha256': digest(path)} for name, path in
                   [('applicationPermissions', application), ('discoveryPermissions', discovery),
                    ('pilotGrantScript', pilot_grants)]},
        'application': {
            'visibleRows': app['visibleRows'], 'visibleTables': app['visibleTables'],
            'selectedColumns': [list(pair) for pair in sorted(app['selected'])],
            'selectedCount': len(app['selected']),
            'missingPilotColumns': [list(pair) for pair in sorted(expected - app['selected'])],
            'extraSelectedColumns': [list(pair) for pair in sorted(app['selected'] - expected)],
            'updateTables': app['updateTables'], 'deleteTables': app['deleteTables'],
        },
        'discovery': {
            'visibleRows': separate['visibleRows'], 'visibleTables': separate['visibleTables'],
            'selectedCount': len(separate['selected']),
            'applicationOnlyColumns': [list(pair) for pair in sorted(app['selected'] - separate['selected'])],
            'discoveryOnlyColumns': [list(pair) for pair in sorted(separate['selected'] - app['selected'])],
            'updateTables': separate['updateTables'], 'deleteTables': separate['deleteTables'],
        },
        'pilotGrantMatches': app['selected'] == expected and not app['updateTables'] and not app['deleteTables'],
        'limitations': [
            'The fixed permission query covers only visible columns on selected dbo tables.',
            'The two accounts were captured separately; this is not a consistent snapshot.',
            'Effective permissions require DBA review; this comparison grants no capability.',
        ],
    }
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('application', type=Path)
    parser.add_argument('discovery', type=Path)
    parser.add_argument('pilot_grants', type=Path)
    parser.add_argument('--output', required=True, type=Path)
    args = parser.parse_args()
    if args.output.exists():
        raise SystemExit('Use a new output path; retained evidence is immutable')
    result = assess(args.application, args.discovery, args.pilot_grants)
    args.output.parent.mkdir(parents=True, exist_ok=True, mode=0o700)
    args.output.write_text(json.dumps(result, ensure_ascii=False, indent=2) + '\n')
    args.output.chmod(0o600)
    print('Pilot grant matches captured application rights:', result['pilotGrantMatches'])
    if not result['pilotGrantMatches']:
        raise SystemExit(1)


if __name__ == '__main__':
    main()
