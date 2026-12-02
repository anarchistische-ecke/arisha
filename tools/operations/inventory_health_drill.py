#!/usr/bin/env python3
"""Exercise the health query through V31 in an isolated synthetic PostgreSQL instance."""
import argparse
from datetime import datetime, timezone
import hashlib
import json
import os
from pathlib import Path
import secrets
import subprocess
import sys
import time
import uuid
import metrics_collector
from inventory_activation_fixture import control_sql

from monitor import (ROOT, SOURCE_HEALTH_SQL, REFRESH_STALE_SECONDS,
                     assess_source_health, record, DEFERRED_CODES)

POSTGRES_IMAGE = 'postgres:18.6-alpine3.23@sha256:885cf05d376c7cf27afef02073e6bdac3841252537f16e244fd1c1e6a7c99fb1'
INSTALLATION = '10000000-0000-0000-0000-000000000094'
STATE_INSERT = """
INSERT INTO inventory_snapshot_state(installation_id,attempt_id,generation,last_attempt_at,
    last_success_at,content_hash,schema_fingerprint,capture_started_at,capture_completed_at,owner_epoch)
VALUES ('10000000-0000-0000-0000-000000000094','20000000-0000-0000-0000-000000000094',1,
    CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,repeat('a',64),repeat('b',64),
    CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0);
"""


def exercise(directory, realtime=False):
    name = 'vzljot-health-drill-' + uuid.uuid4().hex[:12]
    scenarios = []
    migrations = ROOT / 'backend/src/main/resources/db/migration'
    files = sorted(migrations.glob('V*__*.sql'), key=lambda path: int(path.name.split('__')[0][1:]))
    # V18/V19 add import/profile tables and V20 adds application-owned issue tables
    # and issue-only triggers. V21 and V22 add the separate Sheet staging ledgers,
    # V23 adds attribution for unattended Sheet intake, and V24 indexes those observations.
    # V25 adds the separate append-only resolution receipts for detected differences.
    # V26 adds bulk verification preview jobs and retained uploads.
    # V27 adds the independent TGK01 report profile catalog.
    # V28 adds the independent TGK01 report run queue and artifacts.
    # V29 retains TGK01 run manifests separately from the ZIP files.
    # V30 adds TGK01 comparison schedules and links dispatched runs.
    # V31 adds immutable bulk verification preparation plans.
    # V32 adds append-only bulk verification confirmations.
    # V33 adds the per-device verification command queue.
    # V34 adds immutable administrator command reviews.
    # V35 adds immutable device reassignment command receipts.
    # V36 adds reassignment execution leases and outcomes.
    # V37 adds immutable reassignment administrator reviews.
    # V38 records verified reassignment publication observations separately.
    # V39 retains reassignment source transaction coordinates for recovery.
    # None changes publication/control/runtime tables used
    # by the monitor or collector. Refuse revisions beyond the reviewed set.
    if ([int(path.name.split('__')[0][1:]) for path in files] != list(range(1, 40))
            or files[-1].name != 'V39__device_reassignment_attempt_journal.sql'):
        raise RuntimeError('INVENTORY_HEALTH_DRILL_SCHEMA_REVIEW_REQUIRED')
    created = False
    env = {key: value for key, value in os.environ.items() if not key.startswith(('POSTGRES_', 'PG'))}
    env['POSTGRES_PASSWORD'] = secrets.token_hex(32)
    status, events = directory / 'status.json', directory / 'events.jsonl'
    with (directory / 'commands.log').open('w') as log:
        def command(args, data=None, capture=False, timeout=30):
            try:
                result = subprocess.run(args, input=data, text=True, env=env, timeout=timeout,
                                        stdout=subprocess.PIPE if capture else log, stderr=log, check=True)
                return result.stdout.strip() if capture else None
            except (subprocess.SubprocessError, OSError):
                raise RuntimeError('INVENTORY_HEALTH_DRILL_COMMAND_FAILED') from None

        def sql(query, capture=False):
            return command(['docker', 'exec', '-i', name, 'psql', '-X', '-At', '-v', 'ON_ERROR_STOP=1',
                            '-U', 'health_drill', '-d', 'health_drill'],
                           "\\set QUIET 1\nSET jit=off; SET statement_timeout='5s';\n" + query, capture)

        def observe(expected, label, deferred=()):
            raw = sql(SOURCE_HEALTH_SQL, True)
            if 'private fixture diagnostic' in raw or INSTALLATION in raw:
                raise RuntimeError('INVENTORY_HEALTH_DRILL_PRIVACY_FAILED')
            failures = assess_source_health(raw, datetime.now(timezone.utc), False)
            if failures != expected:
                raise RuntimeError('INVENTORY_HEALTH_DRILL_ASSERTION_FAILED')
            transition = record(datetime.now(timezone.utc), failures, status, events,
                                emit=False, deferred_checks=deferred)
            scenarios.append({'case': label, 'result': 'PASSED', 'reasonCodes': failures,
                              'transitionCount': len(transition)})
            values = capture_metrics()
            classification = {
                'owner_conflict': 'INVENTORY_PUBLICATION_OWNER_CONFLICT',
                'activation_conflict': 'INVENTORY_ACTIVATION_CONFLICT', 'paused': 'INVENTORY_REFRESH_PAUSED',
                'epoch_mismatch': 'INVENTORY_OWNER_EPOCH_MISMATCH',
                'never_refreshed': 'INVENTORY_NEVER_REFRESHED',
                'clock_invalid': 'INVENTORY_CLOCK_INVALID', 'failed': 'INVENTORY_REFRESH_FAILED',
                'snapshot_invalid': 'INVENTORY_SNAPSHOT_INVALID', 'stale': 'INVENTORY_REFRESH_STALE'}
            actual = sorted(code for key, code in classification.items() if values['inventory'][key])
            if actual != expected:
                raise RuntimeError('INVENTORY_HEALTH_DRILL_METRICS_MISMATCH')
            if metrics_collector.collect(directory / 'metrics', lambda: values, lambda: False) != 'OK':
                raise RuntimeError('INVENTORY_HEALTH_DRILL_METRICS_STORAGE_FAILED')
            return failures

        def capture_metrics():
            try:
                raw = sql(metrics_collector.query_sql(), True)
            except RuntimeError:
                raise OSError('METRICS_PROBE_FAILED') from None
            if 'private fixture diagnostic' in raw or INSTALLATION in raw:
                raise RuntimeError('INVENTORY_HEALTH_DRILL_METRICS_PRIVACY_FAILED')
            return metrics_collector.parse_payload(raw)

        try:
            command(['docker', 'run', '--detach', '--name', name, '--network', 'none',
                     '-e', 'POSTGRES_USER=health_drill', '-e', 'POSTGRES_DB=health_drill',
                     '-e', 'POSTGRES_PASSWORD', POSTGRES_IMAGE])
            created = True
            deadline = time.monotonic() + 60
            while True:
                try:
                    sql('SELECT 1;')
                    break
                except RuntimeError:
                    if time.monotonic() >= deadline:
                        raise RuntimeError('INVENTORY_HEALTH_DRILL_START_FAILED') from None
                    time.sleep(.2)
            for path in files:
                sql(path.read_text())
            sql((ROOT / 'deploy/sql/postgres-roles.sql').read_text().replace('vzljot_operations', 'health_drill'))
            # Verify the exact collection transaction rejects mutation even though
            # the real runtime role otherwise has application write privileges.
            try:
                sql("BEGIN READ ONLY; SET LOCAL ROLE vzljot_runtime; DELETE FROM inventory_refresh_runtime; ROLLBACK;")
            except RuntimeError:
                scenarios.append({'case': 'metrics-transaction-denies-write', 'result': 'PASSED'})
            else:
                raise RuntimeError('INVENTORY_HEALTH_DRILL_METRICS_WRITE_ALLOWED')
            observe([], 'empty-inactive-installations')
            sql("""
                INSERT INTO vzljot_installation(id,installation_code,database_product,created_at,updated_at)
                VALUES ('10000000-0000-0000-0000-000000000094','health-drill','SYNTHETIC_FIXTURE',now(),now());
                INSERT INTO inventory_publication_owner(installation_id,owner,updated_at)
                VALUES ('10000000-0000-0000-0000-000000000094','FULL',now());
                """)
            observe(['INVENTORY_NEVER_REFRESHED'], 'full-owner-without-state')
            sql(STATE_INSERT)
            observe([], 'valid-current-snapshot')
            sql("""INSERT INTO inventory_refresh_runtime(installation_id,owner_epoch,attempt_id,started_at,
                lease_until,started_count,success_count,failure_count,expired_count,superseded_count,consecutive_failures)
                VALUES ('10000000-0000-0000-0000-000000000094',0,'30000000-0000-0000-0000-000000000094',
                now()-interval '10 seconds',now()+interval '110 seconds',8,3,2,1,2,2);""")
            values = capture_metrics()['inventory']
            expected = {'leased': 1, 'runtime_missing': 0, 'attempts_started': 8, 'attempts_succeeded': 3,
                        'attempts_failed': 2, 'attempts_expired': 1, 'attempts_superseded': 2, 'consecutive_failures': 2}
            if any(values[key] != value for key, value in expected.items()):
                raise RuntimeError('INVENTORY_HEALTH_DRILL_METRICS_COUNTER_FAILED')
            sql("UPDATE inventory_refresh_runtime SET started_at=now()-interval '130 seconds',lease_until=now()-interval '10 seconds';")
            values = capture_metrics()['inventory']
            if values['leased'] != 0 or values['lease_expired'] != 1:
                raise RuntimeError('INVENTORY_HEALTH_DRILL_METRICS_LEASE_FAILED')
            scenarios.append({'case': 'metrics-durable-counters-and-expired-lease', 'result': 'PASSED'})
            sql("UPDATE inventory_snapshot_state SET last_error='private fixture diagnostic';")
            observe(['INVENTORY_REFRESH_FAILED'], 'sanitized-failure')
            record(datetime.now(timezone.utc), [], status, events, emit=False,
                   deferred_checks=tuple(DEFERRED_CODES))
            if json.loads(status.read_text())['failures'] != ['INVENTORY_REFRESH_FAILED']:
                raise RuntimeError('INVENTORY_HEALTH_DRILL_DEFERRAL_FAILED')
            scenarios.append({'case': 'backup-deferral-retains-failure', 'result': 'PASSED'})
            sql('UPDATE inventory_snapshot_state SET last_error=null;')
            observe([], 'failure-recovery')
            sql('UPDATE inventory_publication_owner SET epoch=1;')
            observe(['INVENTORY_OWNER_EPOCH_MISMATCH'], 'obsolete-publication-epoch')
            if capture_metrics()['inventory']['runtime_epoch_mismatch'] != 1:
                raise RuntimeError('INVENTORY_HEALTH_DRILL_METRICS_EPOCH_FAILED')
            sql("UPDATE inventory_publication_owner SET epoch=0,owner='PILOT';")
            observe(['INVENTORY_PUBLICATION_OWNER_CONFLICT'], 'wrong-writer')
            sql("DELETE FROM inventory_publication_owner;")
            observe(['INVENTORY_PUBLICATION_OWNER_CONFLICT'], 'missing-writer')
            sql("""
                INSERT INTO inventory_publication_owner(installation_id,owner,updated_at)
                VALUES ('10000000-0000-0000-0000-000000000094','FULL',now());
                UPDATE inventory_snapshot_state SET content_hash=null;
                """)
            observe(['INVENTORY_SNAPSHOT_INVALID'], 'incomplete-publication')
            sql("UPDATE inventory_snapshot_state SET content_hash=repeat('a',64),last_success_at=now()+interval '10 minutes';")
            observe(['INVENTORY_CLOCK_INVALID'], 'future-success')
            sql('DELETE FROM inventory_snapshot_state;\n' + STATE_INSERT)
            observe([], 'restored-current-snapshot')
            command(['docker', 'stop', '--time', '5', name])
            if metrics_collector.collect(directory / 'metrics', capture_metrics, lambda: False) != 'UNAVAILABLE':
                raise RuntimeError('INVENTORY_HEALTH_DRILL_METRICS_OUTAGE_FAILED')
            if metrics_collector.read_latest(directory / 'metrics')['values'] is not None:
                raise RuntimeError('INVENTORY_HEALTH_DRILL_METRICS_STALE_VALUES')
            try:
                sql(SOURCE_HEALTH_SQL, True)
            except RuntimeError:
                record(datetime.now(timezone.utc), ['MONITOR_PROBE_FAILED'], status, events,
                       emit=False, deferred_checks=tuple(DEFERRED_CODES))
            else:
                raise RuntimeError('INVENTORY_HEALTH_DRILL_OUTAGE_NOT_OBSERVED')
            command(['docker', 'start', name])
            deadline = time.monotonic() + 30
            while True:
                try:
                    sql('SELECT 1;')
                    break
                except RuntimeError:
                    if time.monotonic() >= deadline:
                        raise RuntimeError('INVENTORY_HEALTH_DRILL_RECOVERY_FAILED') from None
                    time.sleep(.2)
            observe([], 'local-database-outage-recovery')
            detection = recovery = None
            if realtime:
                sql('DELETE FROM inventory_snapshot_state;\n' + STATE_INSERT)
                observe([], 'realtime-initial-current-snapshot')
                start = time.monotonic()
                # Poll immediately BEFORE the three-minute boundary to include
                # almost the worst one-minute cadence phase, then once per minute.
                next_poll = start + 59
                while True:
                    time.sleep(max(0, next_poll - time.monotonic()))
                    # A retry beginning is not evidence of a successful snapshot.
                    sql('UPDATE inventory_snapshot_state SET last_attempt_at=now();')
                    raw = sql(SOURCE_HEALTH_SQL, True)
                    failures = assess_source_health(raw, datetime.now(timezone.utc), False)
                    record(datetime.now(timezone.utc), failures, status, events, emit=False)
                    if failures == ['INVENTORY_REFRESH_STALE']:
                        detection = round(time.monotonic() - start, 3)
                        if detection > 300:
                            raise RuntimeError('INVENTORY_HEALTH_DRILL_DETECTION_TOO_SLOW')
                        break
                    if failures or time.monotonic() - start > 300:
                        raise RuntimeError('INVENTORY_HEALTH_DRILL_STALE_FAILED')
                    next_poll += 60
                sql('DELETE FROM inventory_snapshot_state;\n' + STATE_INSERT)
                start = time.monotonic()
                time.sleep(60)
                observe([], 'realtime-success-clears-stale')
                recovery = round(time.monotonic() - start, 3)
                if recovery > 300:
                    raise RuntimeError('INVENTORY_HEALTH_DRILL_RECOVERY_TOO_SLOW')
                scenarios.append({'case': 'realtime-stalled-success-despite-retries', 'result': 'PASSED'})
            else:
                sql("""UPDATE inventory_snapshot_state SET last_success_at=now()-interval '180 seconds',
                    capture_started_at=now()-interval '180 seconds',capture_completed_at=now()-interval '180 seconds',
                    last_attempt_at=now();""")
                observe(['INVENTORY_REFRESH_STALE'], 'three-minute-stale-boundary-despite-new-attempt')
                sql('DELETE FROM inventory_snapshot_state;\n' + STATE_INSERT)
                observe([], 'stale-recovery')
            sql(control_sql(INSTALLATION,1,'ACTIVE'))
            sql('UPDATE inventory_snapshot_state SET owner_epoch=1;')
            observe([], 'audited-active-current')
            sql(control_sql(INSTALLATION,2,'PAUSED'))
            observe(['INVENTORY_REFRESH_PAUSED'], 'paused-over-obsolete-publication')
            record(datetime.now(timezone.utc), [], status, events, emit=False, deferred_checks=('SOURCE_HEALTH',))
            if json.loads(status.read_text())['failures'] != ['INVENTORY_REFRESH_PAUSED']:
                raise RuntimeError('INVENTORY_HEALTH_DRILL_PAUSE_DEFERRAL_FAILED')
            sql("UPDATE inventory_activation_control SET state='ACTIVE';")
            observe(['INVENTORY_ACTIVATION_CONFLICT'], 'forged-resume')
            sql("DELETE FROM inventory_activation_control;")
            observe(['INVENTORY_ACTIVATION_CONFLICT'], 'missing-control-after-audit')
            sql(control_sql(INSTALLATION,3,'ACTIVE'))
            observe(['INVENTORY_OWNER_EPOCH_MISMATCH'], 'resume-requires-current-epoch-publication')
            sql('UPDATE inventory_snapshot_state SET owner_epoch=3;')
            observe([], 'audited-resumed-current')
            sql("UPDATE inventory_snapshot_state SET schema_fingerprint=repeat('f',64);")
            observe(['INVENTORY_ACTIVATION_CONFLICT'], 'publication-outside-reviewed-fingerprint')
            sql("UPDATE inventory_snapshot_state SET schema_fingerprint=repeat('b',64); UPDATE vzljot_installation SET database_product='Microsoft SQL Server';")
            observe(['INVENTORY_ACTIVATION_CONFLICT'], 'fixture-review-cannot-approve-native-source')
            sql("UPDATE vzljot_installation SET database_product='SYNTHETIC_FIXTURE';")
            observe([], 'activation-health-recovery')
        finally:
            if created:
                command(['docker', 'rm', '--force', '--volumes', name])
    report = {'status': 'VERIFIED', 'productionModified': False, 'vendorSourceAccessed': False,
              'syntheticOnly': True, 'querySha256': hashlib.sha256(SOURCE_HEALTH_SQL.encode()).hexdigest(),
              'metricsQuerySha256': hashlib.sha256(metrics_collector.query_sql().encode()).hexdigest(),
              'metricsLatestState': metrics_collector.read_latest(directory / 'metrics')['state'],
              'schemaMigrations': [path.name for path in files], 'scenarios': scenarios,
              'realtimeMeasured': realtime, 'cadenceSeconds': 60 if realtime else None,
              'staleAfterSeconds': REFRESH_STALE_SECONDS, 'detectionSeconds': detection,
              'recoverySeconds': recovery, 'containerRemoved': True,
              'finishedAtUtc': datetime.now(timezone.utc).isoformat()}
    (directory / 'verification.json').write_text(json.dumps(report, indent=2) + '\n')
    return report


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--realtime', action='store_true', help='Measure the real one-minute cadence (about five minutes)')
    parser.add_argument('--evidence-directory', required=True, type=Path)
    args = parser.parse_args()
    if sys.platform != 'linux':
        raise SystemExit('INVENTORY_HEALTH_DRILL_LINUX_REQUIRED')
    os.umask(0o077)
    directory = args.evidence_directory.resolve()
    allowed = (ROOT / 'artifacts/operations').resolve()
    if not directory.is_relative_to(allowed) or directory == allowed:
        raise SystemExit('INVENTORY_HEALTH_DRILL_PRIVATE_DIRECTORY_REQUIRED')
    directory.mkdir(parents=True, mode=0o700, exist_ok=False)
    report = exercise(directory, args.realtime)
    print(json.dumps({key: report[key] for key in ('status', 'productionModified', 'syntheticOnly',
                                                 'realtimeMeasured', 'detectionSeconds', 'recoverySeconds',
                                                 'containerRemoved', 'querySha256')}))


if __name__ == '__main__':
    try:
        main()
    except (RuntimeError, OSError, ValueError) as failure:
        # All command details stay in the private Linux log.
        code = str(failure) if isinstance(failure, RuntimeError) and str(failure).startswith('INVENTORY_HEALTH_DRILL_') else 'INVENTORY_HEALTH_DRILL_FAILED'
        raise SystemExit(code) from None
