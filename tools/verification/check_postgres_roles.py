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
        CREATE TABLE public.change_event (id uuid PRIMARY KEY,entity_type text,entity_id uuid,event_type text,
            source text,observed_at timestamptz,after_values jsonb);
        CREATE TABLE public.outbox_event (id integer PRIMARY KEY, published_at timestamptz);
        CREATE TABLE public.flyway_schema_history (id integer PRIMARY KEY);
        INSERT INTO public.change_event VALUES ('00000000-0000-0000-0000-000000000001');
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
        CREATE TABLE public.app_user (id uuid PRIMARY KEY);
        CREATE TABLE public.vz_device_ref (id uuid PRIMARY KEY,installation_id uuid,external_device_id integer);
        CREATE TABLE public.vzljot_installation (id uuid PRIMARY KEY);
        INSERT INTO public.app_user VALUES ('00000000-0000-0000-0000-000000000001');
        CREATE FUNCTION public.reject_change_event_mutation()
        RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'Immutable'; END; $$;
    ''', 'vzljot_migrator')
    migrations = ROOT / 'backend/src/main/resources/db/migration'
    for name in ('V26__bulk_verification_preview_jobs.sql', 'V27__tgk01_report_profile_versions.sql',
                 'V28__tgk01_report_runs.sql', 'V29__tgk01_report_manifests.sql',
                 'V30__tgk01_report_schedules.sql', 'V31__bulk_verification_execution_plans.sql',
                 'V32__bulk_verification_confirmations.sql', 'V33__bulk_verification_commands.sql',
                 'V34__bulk_verification_command_reviews.sql',
                 'V35__device_reassignment_commands.sql', 'V36__device_reassignment_lifecycle.sql',
                 'V37__device_reassignment_command_reviews.sql', 'V38__device_reassignment_publications.sql',
                 'V39__device_reassignment_attempt_journal.sql'):
        sql((migrations / name).read_text(), 'vzljot_migrator')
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
    live = '00000000-0000-0000-0000-000000000002'
    expired = '00000000-0000-0000-0000-000000000003'
    sql(f'''
        INSERT INTO public.bulk_verification_preview_job
        SELECT id, '00000000-0000-0000-0000-000000000001', request_key, repeat('a',64), repeat('b',64),
               repeat('c',64), repeat('d',64), 'CSV', false, 'comma', 1, now()-interval '2 days', retain_until
          FROM (VALUES ('{live}'::uuid, 'live', now()+interval '1 day'),
                       ('{expired}'::uuid, 'expired', now()-interval '1 day')) AS fixtures(id,request_key,retain_until);
        INSERT INTO public.bulk_verification_preview_payload
        SELECT id, decode('01','hex'), '{{}}' FROM public.bulk_verification_preview_job;
    ''', 'vzljot_runtime')
    for operation in ('UPDATE public.bulk_verification_preview_job SET total_rows=2 WHERE false',
                      'DELETE FROM public.bulk_verification_preview_job WHERE false',
                      'TRUNCATE public.bulk_verification_preview_job',
                      "UPDATE public.bulk_verification_preview_payload SET preview_json='{}' WHERE false",
                      'TRUNCATE public.bulk_verification_preview_payload'):
        sql(operation, 'vzljot_runtime', expected=False)
    sql(f"DELETE FROM public.bulk_verification_preview_payload WHERE job_id='{live}'",
        'vzljot_runtime', expected=False)
    sql('SELECT purge_expired_bulk_verification_previews()', 'vzljot_runtime')
    if sql('SELECT job_id FROM public.bulk_verification_preview_payload', 'vzljot_runtime') != live:
        raise RuntimeError('Runtime purge did not preserve only the retained preview payload')
    if sql('SELECT count(*) FROM public.bulk_verification_preview_job', 'vzljot_runtime') != '2':
        raise RuntimeError('Runtime purge removed retained preview metadata')
    sql('''
        SELECT id FROM public.change_event;
        INSERT INTO public.change_event VALUES ('00000000-0000-0000-0000-000000000002');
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
    if sql("SELECT version FROM public.report_profile WHERE code='TGK01'", 'vzljot_runtime') != '1':
        raise RuntimeError('Runtime could not read the initial TGK01 report profile')
    for statement in (
        'INSERT INTO public.report_profile (id) SELECT id FROM public.report_profile WHERE false',
        'UPDATE public.report_profile SET display_name=display_name WHERE false',
        'DELETE FROM public.report_profile WHERE false',
        'TRUNCATE public.report_profile',
    ):
        sql(statement, 'vzljot_runtime', expected=False)
    for statement in (
        'DELETE FROM public.report_run WHERE false',
        'TRUNCATE public.report_run',
        'UPDATE public.report_run_artifact SET sha256=sha256 WHERE false',
        'DELETE FROM public.report_run_artifact WHERE false',
        'TRUNCATE public.report_run_artifact',
        'UPDATE public.report_run_manifest SET sha256=sha256 WHERE false',
        'DELETE FROM public.report_run_manifest WHERE false',
        'TRUNCATE public.report_run_manifest',
        'DELETE FROM public.report_schedule WHERE false',
        'TRUNCATE public.report_schedule',
        'UPDATE public.bulk_verification_execution_plan SET payload_json=payload_json WHERE false',
        'DELETE FROM public.bulk_verification_execution_plan WHERE false',
        'TRUNCATE public.bulk_verification_execution_plan',
        'UPDATE public.bulk_verification_confirmation SET reason=reason WHERE false',
        'DELETE FROM public.bulk_verification_confirmation WHERE false',
        'TRUNCATE public.bulk_verification_confirmation',
        'UPDATE public.bulk_verification_command SET device_id=device_id WHERE false',
        'DELETE FROM public.bulk_verification_command WHERE false',
        'TRUNCATE public.bulk_verification_command',
        'UPDATE public.bulk_verification_command_review SET reason=reason WHERE false',
        'DELETE FROM public.bulk_verification_command_review WHERE false',
        'TRUNCATE public.bulk_verification_command_review',
        'UPDATE public.device_reassignment_command SET plan_json=plan_json WHERE false',
        'DELETE FROM public.device_reassignment_command WHERE false',
        'TRUNCATE public.device_reassignment_command',
        'UPDATE public.device_reassignment_command_review SET reason=reason WHERE false',
        'DELETE FROM public.device_reassignment_command_review WHERE false',
        'TRUNCATE public.device_reassignment_command_review',
        'UPDATE public.device_reassignment_publication SET source_link_id=source_link_id WHERE false',
        'DELETE FROM public.device_reassignment_publication WHERE false',
        'TRUNCATE public.device_reassignment_publication',
        'UPDATE public.device_reassignment_attempt_journal SET source_transaction_id=source_transaction_id WHERE false',
        'DELETE FROM public.device_reassignment_attempt_journal WHERE false',
        'TRUNCATE public.device_reassignment_attempt_journal',
    ):
        sql(statement, 'vzljot_runtime', expected=False)
    sql('UPDATE public.bulk_verification_command SET state=state,reviewed_at=reviewed_at WHERE false', 'vzljot_runtime')
    sql('UPDATE public.device_reassignment_command SET state=state,attempt_id=attempt_id,'
        'started_at=started_at,lease_until=lease_until,finished_at=finished_at,outcome=outcome,'
        'evidence_sha256=evidence_sha256,change_event_id=change_event_id,reviewed_at=reviewed_at WHERE false', 'vzljot_runtime')
    sql('UPDATE public.device_reassignment_publication SET state=state,snapshot_generation=snapshot_generation,'
        'capture_started_at=capture_started_at,observed_at=observed_at WHERE false', 'vzljot_runtime')
    sql("""
        INSERT INTO public.vz_device_ref(id) VALUES ('00000000-0000-0000-0000-000000000090');
        INSERT INTO public.device_reassignment_command
            (id,owner_id,device_id,request_key,request_sha256,plan_sha256,contract_sha256,plan_json,
             reauthenticated_at,confirmed_at)
        VALUES ('00000000-0000-0000-0000-000000000091','00000000-0000-0000-0000-000000000001',
                '00000000-0000-0000-0000-000000000090','journal-role-test',repeat('a',64),repeat('b',64),
                repeat('c',64),'{"sourceDestinationNodeId":12}',now(),now());
        UPDATE public.device_reassignment_command
        SET state='EXECUTING',attempt_id='00000000-0000-0000-0000-000000000092',
            started_at=now(),lease_until=now()+interval '2 minutes'
        WHERE id='00000000-0000-0000-0000-000000000091';
        INSERT INTO public.device_reassignment_attempt_journal
            (command_id,attempt_id,phase,contract_sha256,source_transaction_id,source_link_id,source_node_id)
        VALUES ('00000000-0000-0000-0000-000000000091','00000000-0000-0000-0000-000000000092','BOUND',
                repeat('c',64),30,NULL,NULL),
               ('00000000-0000-0000-0000-000000000091','00000000-0000-0000-0000-000000000092','PRECOMMIT',
                repeat('c',64),30,21,12);
        SELECT source_transaction_id FROM public.device_reassignment_attempt_journal;
    """, 'vzljot_runtime')
    sql('UPDATE public.report_run SET state=state WHERE false', 'vzljot_runtime')
    sql('UPDATE public.report_run_artifact SET expired_at=now() WHERE false', 'vzljot_runtime')
    print('Runtime can append audit rows and maintain outbox; audit mutation and schema operations denied.')


if __name__ == '__main__':
    if len(sys.argv) != 2:
        raise SystemExit('Usage: check_postgres_roles.py DISPOSABLE_CONTAINER')
    main(sys.argv[1])
