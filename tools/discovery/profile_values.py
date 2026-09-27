#!/usr/bin/env python3
"""Read-only channel occupancy counts; no measurement or status interpretation."""
import argparse
from datetime import datetime, timezone
import hashlib
import json
from pathlib import Path
from collect_mapping import TABLES, query
from publish_mapping import METADATA

NUMERIC = {'float', 'real', 'int', 'bigint', 'smallint', 'tinyint', 'decimal', 'numeric', 'money', 'smallmoney', 'bit'}


def columns_for(catalog, table):
    if table not in TABLES:
        raise ValueError('Archive outside fixed discovery scope')
    columns = [c for c in catalog if c['tableName'] == table and c['channel'] not in METADATA]
    if not columns or len({c['channel'] for c in columns}) != len(columns):
        raise ValueError('Missing or duplicate channel metadata')
    return columns


def count_sql(table, columns):
    if table not in TABLES:
        raise ValueError('Archive outside fixed discovery scope')
    expressions = ['EquipId', 'COUNT_BIG(*) AS rows']
    for i, column in enumerate(columns):
        name = '[' + column['channel'].replace(']', ']]') + ']'
        expressions.append(f'COUNT_BIG({name}) AS n{i}')
        if column['sqlType'] in NUMERIC:
            expressions.append(f'SUM(CASE WHEN {name}=0 THEN CAST(1 AS bigint) ELSE 0 END) AS z{i}')
    select = ",\n".join(expressions)
    return f"SELECT {select}\nFROM dbo.[{table}] GROUP BY EquipId ORDER BY EquipId FOR JSON PATH,INCLUDE_NULL_VALUES;"


def summarize(table, columns, devices):
    if len({d['EquipId'] for d in devices}) != len(devices):
        raise ValueError('Duplicate device aggregate')
    if any(not isinstance(d['rows'], int) or d['rows'] <= 0 for d in devices):
        raise ValueError('Device aggregates must contain positive row counts')
    total = sum(d['rows'] for d in devices)
    channels = []
    for i, column in enumerate(columns):
        numeric = column['sqlType'] in NUMERIC
        nonnull = zeros = allnull = partial = 0
        for d in devices:
            n, z = d[f'n{i}'], d[f'z{i}'] if numeric else None
            if not isinstance(n, int) or not 0 <= n <= d['rows']:
                raise ValueError('Invalid non-null count')
            if numeric and (not isinstance(z, int) or not 0 <= z <= n):
                raise ValueError('Invalid zero count')
            nonnull += n
            zeros += z if numeric else 0
            allnull += n == 0
            partial += 0 < n < d['rows']
        channels.append({'column': column['channel'], 'sqlType': column['sqlType'],
                         'rows': total, 'nullRows': total - nonnull, 'nonNullRows': nonnull,
                         'zeroRows': zeros if numeric else None,
                         'nonZeroRows': nonnull - zeros if numeric else None,
                         'devicesWithAllNullRows': allnull, 'devicesWithPartialNullRows': partial,
                         'devicesWithNoNullRows': len(devices) - allnull - partial,
                         'semanticApproved': False})
    return {'table': table, 'rows': total, 'devicesWithRows': len(devices), 'channels': channels,
            'allNullChannels': sum(total > 0 and c['nonNullRows'] == 0 for c in channels),
            'partialNullChannels': sum(0 < c['nonNullRows'] < total for c in channels),
            'noNullChannels': sum(total > 0 and c['nonNullRows'] == total for c in channels)}


def collect(output, mapping, backup_manifest):
    catalog_path = mapping/'channel-catalog.json'
    profile_path = mapping/'archive-profiles.json'
    catalog = json.loads(catalog_path.read_text())
    expected = {p['table']: p['coverage'] for p in json.loads(profile_path.read_text())}
    output.mkdir(parents=True, exist_ok=True, mode=0o700)
    private, summaries = [], []
    for table in TABLES:
        columns = columns_for(catalog, table)
        devices = query(count_sql(table, columns))
        summary = summarize(table, columns, devices)
        if summary['rows'] != expected[table]['rows'] or summary['devicesWithRows'] != expected[table]['devices']:
            raise ValueError('Archive count differs from retained mapping evidence')
        private.append({'table': table, 'columns': [c['channel'] for c in columns], 'devices': devices})
        summaries.append(summary)
        print(json.dumps({k: v for k, v in summary.items() if k != 'channels'}), flush=True)
    document = {'kind': 'OBSERVED_VALUE_COUNTS_NOT_QUALITY', 'approved': False,
                'sourceBackupSha256': json.loads(backup_manifest.read_text())['sha256'],
                'limits': ['Counts cover stored rows only; absent intervals are not null rows.',
                           'Zero is a stored numeric value; no status code or quality meaning is inferred.',
                           'Non-numeric columns have null zero/non-zero counts; no coercion is performed.',
                           'Non-null occupancy does not establish valid readings or channel applicability.',
                           'No measurements, device IDs, names or serials are published.'], 'tables': summaries}
    private_path, public_path = output/'device-value-counts.json', output/'channel-value-summary.json'
    private_path.write_text(json.dumps(private, indent=2)+'\n')
    public_path.write_text(json.dumps(document, ensure_ascii=False, indent=2)+'\n')
    paths = [private_path, public_path, catalog_path, profile_path, backup_manifest]
    (output/'manifest.json').write_text(json.dumps({
        'capturedAtUtc': datetime.now(timezone.utc).isoformat(),
        'sourceBackupSha256': document['sourceBackupSha256'],
        'files': {str(p): hashlib.sha256(p.read_bytes()).hexdigest() for p in paths}}, indent=2)+'\n')


if __name__ == '__main__':
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('output', type=Path)
    p.add_argument('mapping', type=Path)
    p.add_argument('backup_manifest', type=Path)
    a = p.parse_args()
    collect(a.output, a.mapping, a.backup_manifest)
