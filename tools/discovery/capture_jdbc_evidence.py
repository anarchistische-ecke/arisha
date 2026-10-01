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
from collect_dba_export import dataset_value, SQL_DIR
from collect_mapping import TABLES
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


def publish_metadata_bundle(output, status, source_id):
    if any(status['datasets'].get(name, {}).get('status') != 'COLLECTED' for name in DATASETS[:-1]):
        return False
    environment = read(output / 'environment.json')
    samples = [{'archive': table, 'status': 'NOT_SELECTED', 'rows': [],
                'samplePolicy': 'Metadata-only capture; no archive rows requested or read'} for table in TABLES]
    write_new(output / 'readings.json', samples)
    files = {}
    for name in DATASETS:
        path = output / (name + '.json')
        files[path.name] = {'sha256': sha(path), 'rowCounts': row_counts(read(path))}
    files['readings.json']['sampleRowCounts'] = {table: 0 for table in TABLES}
    manifest = {'bundleVersion': VERSION, 'queryVersion': QUERY_VERSION,
                'sourceId': source_id, 'database': environment['database'],
                'collector': environment['collectorLogin'],
                'capturedAtUtc': status['capturedAtUtc'], 'finishedAtUtc': status['finishedAtUtc'],
                'scope': 'Current identity/metadata capture; no archive samples; approvals remain separate',
                'consistentSnapshot': False, 'capabilityApproved': False,
                'files': files, 'queries': status['queries'], 'collectorSha256': sha(__file__),
                'sampleSelection': {}, 'valueEncoding': {'decimal': 'exact string', 'binary': '0x hex',
                                                         'datetime': 'ISO 8601; no inferred timezone'}}
    write_new(output / 'manifest.json', manifest)
    return True


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('output', type=Path)
    parser.add_argument('--container', required=True)
    parser.add_argument('--credentials-file', type=Path, help='Private discovery username/password JSON; app credentials remain unchanged')
    parser.add_argument('--source-id', help='Publish a metadata-only DBA-format bundle if all five datasets succeed')
    args = parser.parse_args()
    os.umask(0o077)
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
        command = ['docker', 'run', '--rm', '--user', f'{os.getuid()}:{os.getgid()}', '--env-file', str(private.resolve()),
                   '--network', 'vzljot-operations_default',
                   '-v', str(root / 'deploy/certs') + ':/app/certs:ro',
                   '-v', str(root / 'artifacts/sql-probe') + ':/probe:ro',
                   '-v', str(SQL_DIR.resolve()) + ':/queries:ro', '--entrypoint', 'java']
        for host in app['HostConfig'].get('ExtraHosts') or []:
            command += ['--add-host', host]
        command += [app['Image'], '-cp', '/probe:/probe/mssql-jdbc.jar', 'Sql2012Evidence', '/queries']
        raw = subprocess.check_output(command, text=True)
        result = json.loads(raw)
        for name, item in result.items():
            if item['status'] == 'COLLECTED':
                data = dataset_value(name, item['results'])
                path = args.output / (name + '.json')
                write_new(path, data)
                status['datasets'][name] = {'status': 'COLLECTED', 'sha256': sha(path), 'rowCounts': row_counts(data)}
            else:
                status['datasets'][name] = item
        status['finishedAtUtc'] = utcnow()
        status['metadataBundlePublished'] = bool(args.source_id and publish_metadata_bundle(args.output, status, args.source_id))
        write_new(args.output / 'capture-status.json', status)
        print(json.dumps(status, indent=2))
    finally:
        private.unlink(missing_ok=True)


if __name__ == '__main__':
    main()
