-- Run as the existing cluster administrator against vzljot_operations.
-- Passwords are supplied separately over stdin, never in arguments or source.
\set ON_ERROR_STOP on
BEGIN;
SELECT 'CREATE ROLE vzljot_migrator LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS'
WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'vzljot_migrator') \gexec
SELECT 'CREATE ROLE vzljot_runtime LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS'
WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'vzljot_runtime') \gexec
REVOKE ALL ON DATABASE vzljot_operations FROM PUBLIC;
GRANT CONNECT ON DATABASE vzljot_operations TO vzljot_migrator, vzljot_runtime;
REVOKE ALL ON SCHEMA public FROM PUBLIC;
ALTER SCHEMA public OWNER TO vzljot_migrator;
-- Only application public-schema objects change owner; the cluster admin stays separate.
SELECT format('ALTER TABLE public.%I OWNER TO vzljot_migrator', tablename)
FROM pg_tables WHERE schemaname = 'public' \gexec
SELECT format('ALTER SEQUENCE public.%I OWNER TO vzljot_migrator', sequencename)
FROM pg_sequences WHERE schemaname = 'public' \gexec
GRANT USAGE ON SCHEMA public TO vzljot_runtime;
GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO vzljot_runtime;
GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO vzljot_runtime;
ALTER DEFAULT PRIVILEGES FOR ROLE vzljot_migrator IN SCHEMA public
    GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO vzljot_runtime;
ALTER DEFAULT PRIVILEGES FOR ROLE vzljot_migrator IN SCHEMA public
    GRANT USAGE, SELECT ON SEQUENCES TO vzljot_runtime;
-- Audit rows are immutable even if their row trigger is changed by a later migration.
REVOKE UPDATE, DELETE ON public.change_event FROM vzljot_runtime;
-- Baseline provenance is append-only; older fallback schemas may not have it yet.
SELECT 'REVOKE UPDATE, DELETE, TRUNCATE ON public.uute_baseline_import, public.uute_baseline_import_row FROM vzljot_runtime'
WHERE to_regclass('public.uute_baseline_import') IS NOT NULL
  AND to_regclass('public.uute_baseline_import_row') IS NOT NULL \gexec
SELECT 'REVOKE UPDATE, DELETE, TRUNCATE ON public.uute_operational_command FROM vzljot_runtime'
WHERE to_regclass('public.uute_operational_command') IS NOT NULL \gexec
SELECT 'REVOKE UPDATE, DELETE, TRUNCATE ON public.issue_comment, public.issue_transition, public.issue_command FROM vzljot_runtime'
WHERE to_regclass('public.issue_comment') IS NOT NULL
  AND to_regclass('public.issue_transition') IS NOT NULL
  AND to_regclass('public.issue_command') IS NOT NULL \gexec
SELECT 'REVOKE DELETE, TRUNCATE ON public.issue FROM vzljot_runtime'
WHERE to_regclass('public.issue') IS NOT NULL \gexec
SELECT 'REVOKE UPDATE, DELETE, TRUNCATE ON public.sheet_shadow_observation FROM vzljot_runtime'
WHERE to_regclass('public.sheet_shadow_observation') IS NOT NULL \gexec
SELECT 'REVOKE UPDATE, DELETE, TRUNCATE ON public.sheet_shadow_resolution FROM vzljot_runtime'
WHERE to_regclass('public.sheet_shadow_resolution') IS NOT NULL \gexec
SELECT 'REVOKE UPDATE, DELETE, TRUNCATE ON public.sheet_shadow_detected_resolution FROM vzljot_runtime'
WHERE to_regclass('public.sheet_shadow_detected_resolution') IS NOT NULL \gexec
SELECT 'REVOKE UPDATE, DELETE, TRUNCATE ON public.bulk_verification_preview_job FROM vzljot_runtime'
WHERE to_regclass('public.bulk_verification_preview_job') IS NOT NULL \gexec
SELECT 'REVOKE UPDATE, TRUNCATE ON public.bulk_verification_preview_payload FROM vzljot_runtime'
WHERE to_regclass('public.bulk_verification_preview_payload') IS NOT NULL \gexec
SELECT 'REVOKE DELETE, TRUNCATE ON public.sheet_shadow_checkpoint FROM vzljot_runtime'
WHERE to_regclass('public.sheet_shadow_checkpoint') IS NOT NULL \gexec
SELECT 'REVOKE INSERT, UPDATE, DELETE, TRUNCATE ON public.report_profile FROM vzljot_runtime'
WHERE to_regclass('public.report_profile') IS NOT NULL \gexec
SELECT 'REVOKE DELETE, TRUNCATE ON public.report_run FROM vzljot_runtime'
WHERE to_regclass('public.report_run') IS NOT NULL \gexec
SELECT 'REVOKE UPDATE, DELETE, TRUNCATE ON public.report_run_artifact FROM vzljot_runtime'
WHERE to_regclass('public.report_run_artifact') IS NOT NULL \gexec
SELECT 'GRANT UPDATE (expired_at) ON public.report_run_artifact TO vzljot_runtime'
WHERE to_regclass('public.report_run_artifact') IS NOT NULL \gexec
SELECT 'REVOKE UPDATE, DELETE, TRUNCATE ON public.report_run_manifest FROM vzljot_runtime'
WHERE to_regclass('public.report_run_manifest') IS NOT NULL \gexec
SELECT 'REVOKE DELETE, TRUNCATE ON public.report_schedule FROM vzljot_runtime'
WHERE to_regclass('public.report_schedule') IS NOT NULL \gexec
SELECT 'REVOKE UPDATE, DELETE, TRUNCATE ON public.bulk_verification_execution_plan FROM vzljot_runtime'
WHERE to_regclass('public.bulk_verification_execution_plan') IS NOT NULL \gexec
SELECT 'REVOKE UPDATE, DELETE, TRUNCATE ON public.bulk_verification_confirmation FROM vzljot_runtime'
WHERE to_regclass('public.bulk_verification_confirmation') IS NOT NULL \gexec
SELECT 'REVOKE UPDATE, DELETE, TRUNCATE ON public.bulk_verification_command FROM vzljot_runtime'
WHERE to_regclass('public.bulk_verification_command') IS NOT NULL \gexec
SELECT 'GRANT UPDATE (state, attempt_id, started_at, lease_until, finished_at, outcome, evidence_sha256, change_event_id)
ON public.bulk_verification_command TO vzljot_runtime'
WHERE to_regclass('public.bulk_verification_command') IS NOT NULL \gexec
SELECT 'GRANT UPDATE (reviewed_at) ON public.bulk_verification_command TO vzljot_runtime'
WHERE EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema='public'
  AND table_name='bulk_verification_command' AND column_name='reviewed_at') \gexec
SELECT 'REVOKE UPDATE, DELETE, TRUNCATE ON public.bulk_verification_command_review FROM vzljot_runtime'
WHERE to_regclass('public.bulk_verification_command_review') IS NOT NULL \gexec
SELECT 'REVOKE UPDATE, DELETE, TRUNCATE ON public.device_reassignment_command FROM vzljot_runtime'
WHERE to_regclass('public.device_reassignment_command') IS NOT NULL \gexec
SELECT 'GRANT UPDATE (state, attempt_id, started_at, lease_until, finished_at, outcome, evidence_sha256, change_event_id)
ON public.device_reassignment_command TO vzljot_runtime'
WHERE EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema='public'
  AND table_name='device_reassignment_command' AND column_name='state') \gexec
SELECT 'GRANT UPDATE (reviewed_at) ON public.device_reassignment_command TO vzljot_runtime'
WHERE EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema='public'
  AND table_name='device_reassignment_command' AND column_name='reviewed_at') \gexec
SELECT 'REVOKE UPDATE, DELETE, TRUNCATE ON public.device_reassignment_command_review FROM vzljot_runtime'
WHERE to_regclass('public.device_reassignment_command_review') IS NOT NULL \gexec
SELECT 'REVOKE UPDATE, DELETE, TRUNCATE ON public.device_reassignment_publication FROM vzljot_runtime'
WHERE to_regclass('public.device_reassignment_publication') IS NOT NULL \gexec
SELECT 'GRANT UPDATE (state, snapshot_generation, capture_started_at, observed_at)
ON public.device_reassignment_publication TO vzljot_runtime'
WHERE to_regclass('public.device_reassignment_publication') IS NOT NULL \gexec
SELECT 'REVOKE UPDATE, DELETE, TRUNCATE ON public.device_reassignment_attempt_journal FROM vzljot_runtime'
WHERE to_regclass('public.device_reassignment_attempt_journal') IS NOT NULL \gexec
-- Runtime must never rewrite migration history.
SELECT 'REVOKE ALL ON public.flyway_schema_history FROM vzljot_runtime'
WHERE to_regclass('public.flyway_schema_history') IS NOT NULL \gexec
COMMIT;
