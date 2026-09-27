#!/usr/bin/env python3
"""DBA-operated read-only ODBC collector; no application connection or production defaults."""
import argparse
import json
import os
from pathlib import Path
from collect_mapping import TABLES
from discovery_bundle import VERSION, DATASETS, row_counts, sha, utcnow, write_new

SQL_DIR = Path(__file__).parent / 'dba'


def quote(identifier):
    return '[' + identifier.replace(']', ']]') + ']'


def sample_sql(table, columns, device_ids):
    if table not in TABLES or not {'EquipId', 'TimeStamp', 'SourceTime', 'Time'} <= set(columns):
        raise ValueError('Unsupported archive or missing timestamp/owner columns')
    if len(columns) != len(set(columns)) or not device_ids or len(device_ids) > 3 or any(type(i) is not int for i in device_ids):
        raise ValueError('Require one to three explicit equipment IDs')
    selected = ','.join(quote(c) for c in columns)
    # One source device per query; bounded earliest/latest samples preserve boundaries.
    queries = []
    for device in device_ids:
        queries.append(f'''SELECT {selected} FROM (
 SELECT TOP(36) {selected} FROM dbo.{quote(table)} WHERE EquipId={device} ORDER BY TimeStamp ASC
 ) first_rows UNION SELECT {selected} FROM (
 SELECT TOP(36) {selected} FROM dbo.{quote(table)} WHERE EquipId={device} ORDER BY TimeStamp DESC
 ) last_rows ORDER BY [TimeStamp] FOR JSON PATH, INCLUDE_NULL_VALUES;''')
    return queries


def json_results(connection, sql):
    cursor = connection.cursor()
    try:
        cursor.execute(sql)
        values = []
        while True:
            if cursor.description:
                values.append(json.loads(''.join(str(row[0]) for row in cursor.fetchall())))
            if not cursor.nextset():
                break
        return values
    finally:
        cursor.close()


def collect(connection, output, database, source_id, collector, samples):
    if output.exists():
        raise ValueError('Use a new output directory for every collection')
    output.mkdir(parents=True, mode=0o700)
    output.chmod(0o700)
    connection.timeout = 60
    with connection.cursor() as cursor:
        cursor.execute('SET NOCOUNT ON; SET LOCK_TIMEOUT 10000;')
        actual = cursor.execute('SELECT DB_NAME()').fetchone()[0]
    if actual != database:
        raise ValueError('Connection database differs from explicit expected database')
    manifest = {'bundleVersion': VERSION, 'queryVersion': VERSION, 'sourceId': source_id,
                'database': database, 'collector': collector, 'capturedAtUtc': utcnow(),
                'scope': 'DBA export; current state claimed by collector, not independently attested',
                'consistentSnapshot': False, 'capabilityApproved': False, 'files': {},
                'queries': {p.name: sha(p) for p in sorted(SQL_DIR.glob('*.sql'))},
                'collectorSha256': sha(__file__), 'sampleSelection': samples}
    data = {}
    for name in DATASETS[:-1]:
        started = utcnow()
        values = json_results(connection, (SQL_DIR / (name + '.sql')).read_text())
        if len(values) != (4 if name == 'schema' else 1):
            raise ValueError('Unexpected SQL result count')
        data[name] = values if name == 'schema' else values[0]
        path = output / (name + '.json')
        write_new(path, data[name])
        manifest['files'][path.name] = {'sha256': sha(path), 'rowCounts': row_counts(data[name]),
                                      'startedAtUtc': started, 'finishedAtUtc': utcnow()}
    archives = []
    for table in TABLES:
        columns = [c['channel'] for c in data['channels'] if c['tableName'] == table]
        ids = samples.get(table, [])
        entry = {'archive': table, 'status': 'NOT_SELECTED', 'rows': [], 'startedAtUtc': utcnow(),
                 'samplePolicy': 'first and last 36 stored rows for each explicitly selected device; not exhaustive'}
        if not columns:
            entry['status'] = 'NOT_VISIBLE_OR_ABSENT'
        elif ids:
            rows = []
            query_hashes = []
            from discovery_bundle import digest
            for sql in sample_sql(table, columns, ids):
                query_hashes.append(digest(sql))
                rows.extend(json_results(connection, sql)[0])
            entry.update(status='COLLECTED', rows=rows, querySha256=query_hashes)
        entry['finishedAtUtc'] = utcnow()
        archives.append(entry)
    path = output / 'readings.json'
    write_new(path, archives)
    manifest['files'][path.name] = {'sha256': sha(path), 'rowCounts': row_counts(archives),
                                  'sampleRowCounts': {r['archive']: len(r['rows']) for r in archives}}
    manifest['finishedAtUtc'] = utcnow()
    write_new(output / 'manifest.json', manifest)
    return manifest


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('output', type=Path)
    parser.add_argument('--database', required=True)
    parser.add_argument('--source-id', required=True)
    parser.add_argument('--collector', required=True)
    parser.add_argument('--samples', type=Path, required=True, help='JSON object mapping fixed archive names to 1–3 device IDs; {} permits identity-only collection')
    parser.add_argument('--connection-env', default='VZLJOT_DISCOVERY_ODBC')
    args = parser.parse_args()
    from discovery_bundle import read
    samples = read(args.samples)
    if not isinstance(samples, dict) or not set(samples) <= set(TABLES):
        raise ValueError('Invalid sample selection')
    for ids in samples.values():
        if not isinstance(ids, list) or not 1 <= len(ids) <= 3 or len(set(ids)) != len(ids) or any(type(i) is not int for i in ids):
            raise ValueError('Invalid equipment IDs')
    connection_string = os.environ.get(args.connection_env)
    if not connection_string:
        raise ValueError('Connection environment variable is missing')
    import pyodbc
    with pyodbc.connect(connection_string, autocommit=True, timeout=15) as connection:
        collect(connection, args.output, args.database, args.source_id, args.collector, samples)
    print('Bundle written. Run offline validation; capability approval remains false.')


if __name__ == '__main__':
    try:
        main()
    except Exception:
        # Driver errors may include host, user or connection-string secrets.
        raise SystemExit('Collection failed. Check dependency, permissions and local connection settings. Partial output is not a complete bundle; use a new directory for retry.')
