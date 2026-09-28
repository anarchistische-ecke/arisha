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
from discovery_bundle import sha, utcnow, write_new, row_counts, QUERY_VERSION, DATASETS


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('output', type=Path)
    parser.add_argument('--container', required=True)
    args = parser.parse_args()
    os.umask(0o077)
    root = Path(__file__).resolve().parents[2]
    args.output.mkdir(parents=True, mode=0o700)  # fail if evidence already exists
    app = json.loads(subprocess.check_output(['docker', 'inspect', args.container]))[0]
    env = [value for value in app['Config']['Env'] if value.startswith('VZLJOT_SQL_')]
    status = {'queryVersion': QUERY_VERSION, 'capturedAtUtc': utcnow(), 'capabilityApproved': False,
              'scope': 'Read-only application principal; partial current evidence, not a DBA-approved bundle',
              'consistentSnapshot': False, 'queries': {name + '.sql': sha(SQL_DIR / (name + '.sql')) for name in DATASETS[:-1]},
              'datasets': {}}
    with tempfile.NamedTemporaryFile(mode='w', dir=args.output, prefix='.jdbc-env-', delete=False) as stream:
        private = Path(stream.name)
        stream.write('\n'.join(env) + '\n')
    try:
        command = ['docker', 'run', '--rm', '--env-file', str(private.resolve()),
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
        write_new(args.output / 'capture-status.json', status)
        print(json.dumps(status, indent=2))
    finally:
        private.unlink(missing_ok=True)


if __name__ == '__main__':
    main()
