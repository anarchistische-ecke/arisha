#!/usr/bin/env python3
"""Exercise production role grants inside the full gate's disposable PostgreSQL."""
from pathlib import Path
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[2]
DATABASE = 'vzljot_operations'


def main(container):
    def sql(statement, user='vzljot_verify', expected=True):
        result = subprocess.run(
            ['docker', 'exec', '-i', container, 'psql', '-X', '-A', '-t', '-v', 'ON_ERROR_STOP=1',
             '-U', user, '-d', DATABASE], input=statement, text=True, capture_output=True)
        if (result.returncode == 0) != expected:
            raise RuntimeError(f'Unexpected {user} permission result: {statement[:100]}: {result.stderr.strip()}')
        return result.stdout.strip()

    subprocess.run(['docker', 'exec', container, 'createdb', '-U', 'vzljot_verify', DATABASE], check=True)
    sql('''
        CREATE TABLE public.change_event (id integer PRIMARY KEY);
        CREATE TABLE public.outbox_event (id integer PRIMARY KEY, published_at timestamptz);
        CREATE TABLE public.flyway_schema_history (id integer PRIMARY KEY);
        INSERT INTO public.change_event VALUES (1);
    ''')
    sql((ROOT / 'deploy/sql/postgres-roles.sql').read_text())
    # The same provisioning file must work on the fallback schema without V18,
    # and remove destructive grants after the new immutable receipt tables exist.
    sql('''
        CREATE TABLE public.uute_baseline_import (id integer PRIMARY KEY);
        CREATE TABLE public.uute_baseline_import_row (id integer PRIMARY KEY);
        CREATE TABLE public.uute_operational_command (id integer PRIMARY KEY);
        CREATE TABLE public.issue (id integer PRIMARY KEY);
        CREATE TABLE public.issue_comment (id integer PRIMARY KEY);
        CREATE TABLE public.issue_transition (id integer PRIMARY KEY);
        CREATE TABLE public.issue_command (id integer PRIMARY KEY);
        CREATE TABLE public.sheet_shadow_checkpoint (id integer PRIMARY KEY);
        CREATE TABLE public.sheet_shadow_observation (id integer PRIMARY KEY);
        CREATE TABLE public.sheet_shadow_resolution (id integer PRIMARY KEY);
        CREATE TABLE public.sheet_shadow_detected_resolution (id integer PRIMARY KEY);
    ''', 'vzljot_migrator')
    sql((ROOT / 'deploy/sql/postgres-roles.sql').read_text())
    for table in ('uute_baseline_import', 'uute_baseline_import_row', 'uute_operational_command',
                  'issue_comment','issue_transition','issue_command','sheet_shadow_observation',
                  'sheet_shadow_resolution','sheet_shadow_detected_resolution'):
        sql(f'INSERT INTO public.{table} VALUES (1); SELECT id FROM public.{table}', 'vzljot_runtime')
        for operation in (f'UPDATE public.{table} SET id=id WHERE false',
                          f'DELETE FROM public.{table} WHERE false', f'TRUNCATE public.{table}'):
            sql(operation, 'vzljot_runtime', expected=False)
    sql('INSERT INTO public.issue VALUES (1); UPDATE public.issue SET id=2 WHERE id=1; SELECT id FROM public.issue', 'vzljot_runtime')
    for operation in ('DELETE FROM public.issue WHERE false','TRUNCATE public.issue'):
        sql(operation,'vzljot_runtime',expected=False)
    sql('INSERT INTO public.sheet_shadow_checkpoint VALUES (1); UPDATE public.sheet_shadow_checkpoint SET id=2',
        'vzljot_runtime')
    for operation in ('DELETE FROM public.sheet_shadow_checkpoint WHERE false', 'TRUNCATE public.sheet_shadow_checkpoint'):
        sql(operation, 'vzljot_runtime', expected=False)
    sql('''
        SELECT id FROM public.change_event;
        INSERT INTO public.change_event VALUES (2);
        INSERT INTO public.outbox_event VALUES (1, null);
        UPDATE public.outbox_event SET published_at=now() WHERE id=1;
    ''', 'vzljot_runtime')
    sql('CREATE TABLE public.permission_probe (id integer)', 'vzljot_migrator')
    sql('INSERT INTO public.permission_probe VALUES (1); UPDATE public.permission_probe SET id=2; '
        'DELETE FROM public.permission_probe WHERE id=2', 'vzljot_runtime')
    for statement in (
        'UPDATE public.change_event SET id=id WHERE false',
        'DELETE FROM public.change_event WHERE false',
        'TRUNCATE public.change_event',
        'ALTER TABLE public.change_event DISABLE TRIGGER ALL',
        'DELETE FROM public.flyway_schema_history WHERE false',
        'CREATE TABLE public.forbidden(id integer)',
        'SET ROLE vzljot_migrator',
    ):
        sql(statement, 'vzljot_runtime', expected=False)
    if sql("SELECT has_table_privilege('vzljot_runtime', 'public.change_event', 'UPDATE')") != 'f':
        raise RuntimeError('Runtime still has change_event UPDATE privilege')
    if sql("SELECT has_table_privilege('vzljot_runtime', 'public.change_event', 'DELETE')") != 'f':
        raise RuntimeError('Runtime still has change_event DELETE privilege')
    print('Runtime can append audit rows and maintain outbox; audit mutation and schema operations denied.')


if __name__ == '__main__':
    if len(sys.argv) != 2:
        raise SystemExit('Usage: check_postgres_roles.py DISPOSABLE_CONTAINER')
    main(sys.argv[1])
