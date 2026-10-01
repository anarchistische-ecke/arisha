#!/usr/bin/env python3
"""Capture SQL-2012 metadata with an existing deployment's read-only JDBC credentials.

Run on the application server after compiling Sql2012Evidence.java into the
private artifacts/sql-probe directory beside the deployment's JDBC driver.
Partial evidence is explicit and is never marked as an accepted DBA bundle.
"""
import argparse
import json
import os
from pathlib import Path
import subprocess
import tempfile
from collect_dba_export import dataset_value, sample_sql, SQL_DIR
from collect_mapping import TABLES
from build_source_read_grants import scope
from discovery_bundle import sha, utcnow, write_new, row_counts, QUERY_VERSION, DATASETS, VERSION, read


def load_credentials(path):
    if path.is_symlink() or not path.is_file() or path.stat().st_mode & 0o077:
        raise ValueError('Discovery credentials must be a regular private mode-0600 file')
    data = json.loads(path.read_text())
    if not isinstance(data, dict) or set(data) != {'username', 'password'} or any(
            not isinstance(data[key], str) or not data[key] or any(ord(c) in (0, 10, 13) for c in data[key])
            for key in ('username', 'password')):
        raise ValueError('Invalid discovery credential fields')
    return data


def load_sample_selection(path):
    if path.is_symlink() or not path.is_file() or path.stat().st_mode & 0o077:
        raise ValueError('Sample selection must be a regular private file')
    selection = read(path)
    if not isinstance(selection, dict) or not set(selection) <= set(TABLES):
        raise ValueError('Sample selection must use the fixed hourly archive list')
    for devices in selection.values():
        if not isinstance(devices, list) or not 1 <= len(devices) <= 3 or any(
                type(device) is not int or device <= 0 for device in devices) or len(set(devices)) != len(devices):
            raise ValueError('Select one to three distinct positive integer equipment IDs per archive')
    return selection


def owner_key_guard(table):
    if table not in TABLES:
        raise ValueError('Unsupported archive for bounded samples')
    # Fail rather than scan an archive without an enabled, unfiltered owner/key index.
    guard = f"""IF NOT EXISTS (SELECT 1 FROM sys.indexes i
JOIN sys.index_columns firstKey ON firstKey.object_id=i.object_id AND firstKey.index_id=i.index_id AND firstKey.key_ordinal=1
JOIN sys.columns firstColumn ON firstColumn.object_id=i.object_id AND firstColumn.column_id=firstKey.column_id
JOIN sys.index_columns secondKey ON secondKey.object_id=i.object_id AND secondKey.index_id=i.index_id AND secondKey.key_ordinal=2
JOIN sys.columns secondColumn ON secondColumn.object_id=i.object_id AND secondColumn.column_id=secondKey.column_id
WHERE i.object_id=OBJECT_ID(N'dbo.{table}') AND i.is_disabled=0 AND i.is_hypothetical=0 AND i.has_filter=0
AND firstColumn.name=N'EquipId' AND secondColumn.name=N'TimeStamp')
    THROW 50013, 'Enabled owner/key index required for bounded archive samples.', 1;
"""
    return guard


def bounded_query(table, columns, devices):
    return owner_key_guard(table) + '\n'.join(sample_sql(table, columns, devices))


def collect_bounded_samples(schema, identity, selection, execute):
    columns = {table: allowed for table, allowed, _ in scope(schema)}
    known = {row['Id'] for row in identity['devices']}
    if any(device not in known for devices in selection.values() for device in devices):
        raise ValueError('Sample owner is absent from the captured inventory')
    samples, queries = [], {}
    for table in TABLES:
        devices = selection.get(table)
        if not devices:
            samples.append({'archive': table, 'status': 'NOT_SELECTED', 'rows': []})
            continue
        query = bounded_query(table, columns[table], devices)
        queries[table] = query
        result = execute(table, query)
        if result.get('status') != 'COLLECTED':
            samples.append({'archive': table, 'status': 'UNAVAILABLE', 'rows': [],
                            'errorCode': result.get('errorCode'), 'sqlState': result.get('sqlState')})
            continue
        sets = result['results']
        if len(sets) != len(devices) or any(not isinstance(rows, list) for rows in sets):
            raise ValueError('Unexpected bounded sample result sets')
        rows = []
        for device, subset in zip(devices, sets):
            if len(subset) > 72 or any(not isinstance(row, dict) or type(row.get('EquipId')) is not int
                                      or row['EquipId'] != device or set(row) != set(columns[table]) for row in subset):
                raise ValueError('Unexpected sample owner, row bound or column scope')
            rows.extend(subset)
        samples.append({'archive': table, 'status': 'COLLECTED', 'rows': rows,
                        'deviceIds': list(devices),
                        'samplePolicy': 'At most 36 lowest plus 36 highest TimeStamp rows per explicit owner; not exhaustive or semantically approved'})
    return samples, queries


def run_jdbc(root, app, private, query_directory):
    command = ['docker', 'run', '--rm', '--user', f'{os.getuid()}:{os.getgid()}', '--env-file', str(private.resolve()),
               '--network', 'vzljot-operations_default',
               '-v', str(root / 'deploy/certs') + ':/app/certs:ro',
               '-v', str(root / 'artifacts/sql-probe') + ':/probe:ro',
               '-v', str(query_directory.resolve()) + ':/queries:ro', '--entrypoint', 'java']
    for host in app['HostConfig'].get('ExtraHosts') or []:
        command += ['--add-host', host]
    command += [app['Image'], '-cp', '/probe:/probe/mssql-jdbc.jar', 'Sql2012Evidence', '/queries']
    return json.loads(subprocess.check_output(command, text=True, timeout=330))


def publish_metadata_bundle(output, status, source_id, samples=None, selection=None):
    if any(status['datasets'].get(name, {}).get('status') != 'COLLECTED' for name in DATASETS[:-1]):
        return False
    environment = read(output / 'environment.json')
    if samples is None:
        samples = [{'archive': table, 'status': 'NOT_SELECTED', 'rows': [],
                    'samplePolicy': 'Metadata-only capture; no archive rows requested or read'} for table in TABLES]
    write_new(output / 'readings.json', samples)
    files = {}
    for name in DATASETS:
        path = output / (name + '.json')
        files[path.name] = {'sha256': sha(path), 'rowCounts': row_counts(read(path))}
    files['readings.json']['sampleRowCounts'] = {sample['archive']: len(sample['rows']) for sample in samples}
    manifest = {'bundleVersion': VERSION, 'queryVersion': QUERY_VERSION,
                'sourceId': source_id, 'database': environment['database'],
                'collector': environment['collectorLogin'],
                'capturedAtUtc': status['capturedAtUtc'], 'finishedAtUtc': status['finishedAtUtc'],
                'scope': 'Current identity/metadata capture; explicit bounded samples; approvals remain separate' if selection else
                         'Current identity/metadata capture; no archive samples; approvals remain separate',
                'consistentSnapshot': False, 'capabilityApproved': False,
                'files': files, 'queries': status['queries'], 'collectorSha256': sha(__file__),
                'sampleSelection': selection or {}, 'sampleQueries': status.get('sampleQueries', {}),
                'valueEncoding': {'decimal': 'exact string', 'binary': '0x hex',
                                                         'datetime': 'ISO 8601; no inferred timezone'}}
    write_new(output / 'manifest.json', manifest)
    return True


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('output', type=Path)
    parser.add_argument('--container', required=True)
    parser.add_argument('--credentials-file', type=Path, help='Private discovery username/password JSON; app credentials remain unchanged')
    parser.add_argument('--source-id', help='Publish a DBA-format evidence bundle if all five metadata datasets succeed')
    parser.add_argument('--samples-file', type=Path, help='Private reviewed selection: fixed hourly archives to one to three actual IDs each')
    args = parser.parse_args()
    os.umask(0o077)
    selection = load_sample_selection(args.samples_file) if args.samples_file else {}
    if args.samples_file and not args.source_id:
        raise ValueError('Sample capture requires a source identifier and complete evidence bundle')
    root = Path(__file__).resolve().parents[2]
    args.output.mkdir(parents=True, mode=0o700)  # fail if evidence already exists
    app = json.loads(subprocess.check_output(['docker', 'inspect', args.container]))[0]
    env = [value for value in app['Config']['Env'] if value.startswith('VZLJOT_SQL_')]
    if args.credentials_file:
        credentials = load_credentials(args.credentials_file)
        env = [value for value in env if not value.startswith(('VZLJOT_SQL_USER=', 'VZLJOT_SQL_PASSWORD='))]
        env += ['VZLJOT_SQL_USER=' + credentials['username'], 'VZLJOT_SQL_PASSWORD=' + credentials['password']]
    status = {'queryVersion': QUERY_VERSION, 'capturedAtUtc': utcnow(), 'capabilityApproved': False,
              'scope': 'Separate discovery principal; current evidence, not a DBA-approved bundle' if args.credentials_file else
                       'Read-only application principal; partial current evidence, not a DBA-approved bundle',
              'consistentSnapshot': False, 'queries': {name + '.sql': sha(SQL_DIR / (name + '.sql')) for name in DATASETS[:-1]},
              'datasets': {}}
    with tempfile.NamedTemporaryFile(mode='w', dir=args.output, prefix='.jdbc-env-', delete=False) as stream:
        private = Path(stream.name)
        stream.write('\n'.join(env) + '\n')
    try:
        # The private host evidence/queries are owned by the operator, not the app UID.
        result = run_jdbc(root, app, private, SQL_DIR)
        for name, item in result.items():
            if item['status'] == 'COLLECTED':
                data = dataset_value(name, item['results'])
                path = args.output / (name + '.json')
                write_new(path, data)
                status['datasets'][name] = {'status': 'COLLECTED', 'sha256': sha(path), 'rowCounts': row_counts(data)}
            else:
                status['datasets'][name] = item
        samples = None
        if selection and all(status['datasets'].get(name, {}).get('status') == 'COLLECTED' for name in DATASETS[:-1]):
            queries_path = args.output / 'sample-queries'
            queries_path.mkdir(mode=0o700)
            with tempfile.TemporaryDirectory(dir=args.output, prefix='.sample-query-') as directory:
                query_directory = Path(directory)
                for name in ('environment', 'schema', 'identity', 'channels'):
                    (query_directory / (name + '.sql')).write_text('SELECT 1 AS placeholder;')
                def execute(table, query):
                    (query_directory / 'permissions.sql').write_text(query)
                    (queries_path / (table + '.sql')).write_text(query)
                    item = run_jdbc(root, app, private, query_directory)['permissions']
                    print('Bounded sample:', table, item['status'], flush=True)
                    return item
                samples, queries = collect_bounded_samples(read(args.output / 'schema.json'),
                    read(args.output / 'identity.json'), selection, execute)
                status['sampleQueries'] = {table: sha(queries_path / (table + '.sql')) for table in queries}
                status['sampleSelectionSha256'] = sha(args.samples_file)
        status['finishedAtUtc'] = utcnow()
        status['metadataBundlePublished'] = bool(args.source_id and publish_metadata_bundle(
            args.output, status, args.source_id, samples, selection))
        write_new(args.output / 'capture-status.json', status)
        print(json.dumps(status, indent=2))
    finally:
        private.unlink(missing_ok=True)


if __name__ == '__main__':
    main()
