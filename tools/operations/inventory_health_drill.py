#!/usr/bin/env python3
"""Exercise the real V12 health query in an isolated, synthetic PostgreSQL instance."""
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
    if not files or int(files[-1].name.split('__')[0][1:]) != 12:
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
            return command(['docker', 'exec', '-i', name, 'psql', '-X', '-qAt', '-v', 'ON_ERROR_STOP=1',
                            '-U', 'health_drill', '-d', 'health_drill'],
                           "SET statement_timeout='5s';\n" + query, capture)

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
            return failures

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
        finally:
            if created:
                command(['docker', 'rm', '--force', '--volumes', name])
    report = {'status': 'VERIFIED', 'productionModified': False, 'vendorSourceAccessed': False,
              'syntheticOnly': True, 'querySha256': hashlib.sha256(SOURCE_HEALTH_SQL.encode()).hexdigest(),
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
