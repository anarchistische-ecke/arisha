#!/usr/bin/env python3
"""Verify a private backup directory in a disposable, network-isolated PostgreSQL."""
import argparse
import hashlib
import json
from pathlib import Path
import secrets
import subprocess
import time


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('backup', type=Path, help='Extracted directory containing manifest.json')
    args = parser.parse_args()
    directory = args.backup.resolve()
    manifest = json.loads((directory / 'manifest.json').read_text())
    for relative, expected in manifest['files'].items():
        path = (directory / relative).resolve()
        if not path.is_relative_to(directory) or not path.is_file():
            raise RuntimeError('Invalid or missing backup member')
        with path.open('rb') as stream:
            if hashlib.file_digest(stream, 'sha256').hexdigest() != expected:
                raise RuntimeError('Backup checksum mismatch: ' + relative)
    name = 'vzljot-restore-' + secrets.token_hex(6)
    def sql(statement, user='postgres', success=True):
        result = subprocess.run(['docker', 'exec', '-i', name, 'psql', '-X', '-v', 'ON_ERROR_STOP=1',
                                 '-U', user, '-d', 'vzljot_operations', '-At'], input=statement, text=True,
                                stdout=subprocess.PIPE, stderr=subprocess.PIPE)
        if (result.returncode == 0) != success:
            raise RuntimeError('Restore/permission SQL check failed: ' + result.stderr)
        return result.stdout.strip()
    try:
        subprocess.run(['docker', 'run', '-d', '--name', name, '--network', 'none',
                        '-e', 'POSTGRES_HOST_AUTH_METHOD=trust', '-e', 'POSTGRES_DB=vzljot_operations',
                        'postgres:18.6-alpine3.23'], check=True, stdout=subprocess.DEVNULL)
        for _ in range(120):
            if subprocess.run(['docker', 'exec', name, 'pg_isready', '-h', '127.0.0.1', '-U', 'postgres'],
                              stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL).returncode == 0:
                break
            time.sleep(.5)
        else:
            raise RuntimeError('Restore database did not become ready')
        with (directory / 'postgres.dump').open('rb') as dump:
            subprocess.run(['docker', 'exec', '-i', name, 'pg_restore', '-U', 'postgres', '-d',
                            'vzljot_operations', '--no-owner', '--no-acl', '--exit-on-error'], stdin=dump, check=True)
        root = Path(__file__).resolve().parents[2]
        sql((root / 'deploy/sql/postgres-roles.sql').read_text())
        counts = {}
        for table in sql("SELECT tablename FROM pg_tables WHERE schemaname='public' ORDER BY tablename").splitlines():
            quoted = '"' + table.replace('"', '""') + '"'
            counts[table] = int(sql('SELECT count(*) FROM public.' + quoted))
        # Check all non-expired artifacts against the database, not just the archive manifest.
        artifacts = sql("SELECT relative_path || '|' || sha256 || '|' || size_bytes FROM artifact WHERE expired_at IS NULL")
        verified = 0
        for row in artifacts.splitlines():
            relative, expected, size = row.split('|')
            path = (directory / 'artifacts' / relative).resolve()
            if not path.is_relative_to(directory / 'artifacts'):
                raise RuntimeError('Artifact escapes backup')
            with path.open('rb') as stream:
                actual = hashlib.file_digest(stream, 'sha256').hexdigest()
            if actual != expected or path.stat().st_size != int(size):
                raise RuntimeError('Restored artifact differs from database metadata')
            verified += 1
        # Prove effective privileges, including default grants for future migrations.
        sql('CREATE TABLE public.permission_probe (id integer);', 'vzljot_migrator')
        sql('INSERT INTO public.permission_probe VALUES (1); UPDATE public.permission_probe SET id=2; '
            'SELECT * FROM public.permission_probe; DELETE FROM public.permission_probe;', 'vzljot_runtime')
        for forbidden in ('CREATE TABLE public.forbidden(id integer)', 'DROP TABLE public.permission_probe',
                          'TRUNCATE public.permission_probe', 'DELETE FROM public.flyway_schema_history',
                          'CREATE ROLE forbidden', 'SET ROLE vzljot_migrator',
                          'CREATE TEMP TABLE forbidden(id integer)'):
            sql(forbidden, 'vzljot_runtime', success=False)
        sql('DROP TABLE public.permission_probe', 'vzljot_migrator')
        report = {'result': 'PASS', 'tables': counts, 'verified_artifacts': verified,
                  'role_boundary_checks': 'PASS', 'production_modified': False}
        (directory / 'restore-verification.json').write_text(json.dumps(report, indent=2) + '\n')
        print(json.dumps(report, indent=2))
    finally:
        subprocess.run(['docker', 'rm', '-f', '-v', name], check=True, stdout=subprocess.DEVNULL)


if __name__ == '__main__':
    main()
