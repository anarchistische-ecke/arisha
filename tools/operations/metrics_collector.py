#!/usr/bin/env python3
"""Bounded host-local aggregate history. Never store identities, payloads or errors."""
import argparse
from contextlib import contextmanager
from datetime import datetime, timezone
import fcntl
import json
import math
import os
from pathlib import Path
import sqlite3
import subprocess
import time

from backup import ROOT, COMPOSE
from inventory_activation import audited_sql
import operational_metrics

DIRECTORY = ROOT / 'artifacts/operations/metrics'
MAX_SAMPLES = 20160
RETENTION_SECONDS = 14 * 86400
MAX_PAGES = 16384  # 64 MiB at SQLite's explicit 4096-byte page size.
MAX_PAYLOAD_BYTES = 16384
COUNTS = frozenset('monitored full_owners owner_conflict epoch_mismatch never_refreshed '
                   'clock_invalid failed snapshot_invalid stale fresh activation_conflict paused runtime_missing '
                   'runtime_epoch_mismatch runtime_clock_invalid leased lease_expired '
                   'consecutive_failures attempts_started attempts_succeeded attempts_failed '
                   'attempts_expired attempts_superseded'.split())
STATES = frozenset({'OK', 'UNAVAILABLE', 'DEFERRED'})
CODES = frozenset({'METRICS_COLLECTOR_FAILED', 'METRICS_COLLECTOR_STALE',
                   'METRICS_COLLECTOR_STATUS_INVALID', 'METRICS_COLLECTOR_CLOCK_INVALID'})


def enabled():
    try:
        lines = (ROOT / '.env.production').read_text().splitlines()
    except FileNotFoundError:
        return False
    return any(line.startswith('METRICS_COLLECTOR_ENABLED=') and
               line.partition('=')[2].strip().strip('"\'').lower() == 'true' for line in lines)


def unique_object(pairs):
    result = {}
    for key, value in pairs:
        if key in result:
            raise ValueError('Duplicate field')
        result[key] = value
    return result


def age(value):
    return value is None or (type(value) in (int, float) and math.isfinite(value) and value >= 0)


def parse_payload(raw, historical=False):
    if len(raw.encode('utf-8')) > MAX_PAYLOAD_BYTES:
        raise ValueError('Oversized aggregate')
    data = json.loads(raw, object_pairs_hook=unique_object)
    old_operations = historical and isinstance(data, dict) and set(data) == {'inventory', 'pilot'}
    if not isinstance(data, dict) or not old_operations and set(data) != {'inventory', 'pilot', 'operations'}:
        raise ValueError('Invalid aggregate')
    inventory, pilot = data['inventory'], data['pilot']
    legacy = historical and isinstance(inventory, dict) and set(inventory) == (COUNTS - {'activation_conflict', 'paused'}) | {'snapshot_age'}
    if not isinstance(inventory, dict) or not legacy and set(inventory) != COUNTS | {'snapshot_age'}:
        raise ValueError('Invalid inventory fields')
    if any(type(inventory[key]) is not int or not 0 <= inventory[key] <= 2**63-1 for key in (COUNTS - {'activation_conflict', 'paused'} if legacy else COUNTS)):
        raise ValueError('Invalid counter')
    if not age(inventory['snapshot_age']):
        raise ValueError('Invalid snapshot age')
    if not isinstance(pilot, dict) or set(pilot) != {'success_age_seconds', 'failed', 'clock_invalid'}:
        raise ValueError('Invalid pilot fields')
    if not age(pilot['success_age_seconds']) or any(type(pilot[key]) is not bool for key in ('failed', 'clock_invalid')):
        raise ValueError('Invalid pilot value')
    if legacy:
        inventory.update(activation_conflict=None, paused=None)  # Unknown historical fields, never fabricated zeros.
    if old_operations:
        data['operations'] = None
    elif data['operations'] is not None:
        operational_metrics.parse(data['operations'])
    return data


def query_sql():
    inventory = audited_sql(Path(__file__).with_name('inventory_metrics.sql').read_text())
    def aggregate(operations):
        return """WITH inventory AS (
""" + inventory + """
), operations AS (
""" + operations + """
)
SELECT json_build_object('inventory',(SELECT row_to_json(inventory) FROM inventory),
  'operations',(SELECT * FROM operations),
  'pilot',coalesce((SELECT json_build_object(
    'success_age_seconds',CASE WHEN last_success_at<=CURRENT_TIMESTAMP
      THEN extract(epoch FROM CURRENT_TIMESTAMP-last_success_at) ELSE NULL END,
    'failed',last_error IS NOT NULL,
    'clock_invalid',coalesce(last_success_at>CURRENT_TIMESTAMP+interval '30 seconds',false))
    FROM pilot_refresh_status WHERE id=1),
    '{"success_age_seconds":null,"failed":false,"clock_invalid":false}'::json));
"""
    # psql chooses a literal query branch before PostgreSQL resolves table names.
    # The saved V14 rollback image/database has no V16 telemetry tables. Continue
    # observing inventory/pilot there while explicitly marking application metrics
    # unknown, rather than breaking all host collection or fabricating zeros.
    return """BEGIN ISOLATION LEVEL REPEATABLE READ READ ONLY;
SET LOCAL ROLE vzljot_runtime;
SET LOCAL jit=off;
SET LOCAL statement_timeout='5s';
SET LOCAL lock_timeout='2s';
SELECT to_regclass('public.operational_telemetry') IS NOT NULL
   AND to_regclass('public.operational_alert') IS NOT NULL AS has_operational_tables \\gset
\\if :has_operational_tables
""" + aggregate(operational_metrics.SQL) + """\\else
""" + aggregate('SELECT NULL::json') + """\\endif
ROLLBACK;
"""


def probe():
    result = subprocess.run([*COMPOSE, 'exec', '-T', 'postgres', 'psql', '-X', '-qAt',
                             '-v', 'ON_ERROR_STOP=1', '-U', 'vzljot_app', '-d', 'vzljot_operations'],
                            input=query_sql(), text=True, capture_output=True, check=True, timeout=15)
    return parse_payload(result.stdout.strip())


def backup_active():
    with (ROOT / 'backups/.backup.lock').open('a') as lock:
        try:
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
            return False
        except BlockingIOError:
            return True


def private_path(path, directory=False):
    if path.is_symlink():
        raise ValueError('Symlink not allowed')
    st = path.stat()
    if st.st_uid != os.getuid() or st.st_mode & 0o077 or (directory and not path.is_dir()):
        raise ValueError('Private owner-only path required')


@contextmanager
def locked(directory):
    directory.mkdir(parents=True, exist_ok=True, mode=0o700)
    private_path(directory, directory=True)
    fd = os.open(directory / '.collector.lock', os.O_CREAT | os.O_RDWR | os.O_NOFOLLOW, 0o600)
    with os.fdopen(fd, 'w') as lock:
        try:
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError:
            yield False
            return
        yield True


def connect(directory):
    path = directory / 'metrics.sqlite3'
    if path.exists() or path.is_symlink():
        private_path(path)
    else:
        os.close(os.open(path, os.O_CREAT | os.O_EXCL | os.O_WRONLY | os.O_NOFOLLOW, 0o600))
    for suffix in ('-journal', '-wal', '-shm'):
        if path.with_name(path.name + suffix).is_symlink():
            raise ValueError('Symlink not allowed')
    db = sqlite3.connect(path, timeout=2)
    try:
        version = db.execute('PRAGMA user_version').fetchone()[0]
        if version not in (0, 1):
            raise ValueError('Unsupported history version')
        db.execute('PRAGMA page_size=4096')
        db.execute('PRAGMA journal_mode=DELETE')
        db.execute('PRAGMA synchronous=FULL')
        db.execute(f'PRAGMA max_page_count={MAX_PAGES}')
        db.execute('''CREATE TABLE IF NOT EXISTS samples (
            at REAL PRIMARY KEY, state TEXT NOT NULL CHECK(state IN ('OK','UNAVAILABLE','DEFERRED')),
            duration_seconds REAL NOT NULL CHECK(duration_seconds>=0), payload TEXT,
            CHECK((state='OK' AND payload IS NOT NULL) OR (state<>'OK' AND payload IS NULL)))''')
        db.execute('PRAGMA user_version=1')
        return db
    except Exception:
        db.close()
        raise


def append(directory, now, state, duration, payload):
    if state not in STATES or not math.isfinite(duration) or duration < 0:
        raise ValueError('Invalid sample')
    serialized = json.dumps(parse_payload(json.dumps(payload)), separators=(',', ':')) if state == 'OK' else None
    if state != 'OK' and payload is not None:
        raise ValueError('Failed samples cannot retain values')
    at = now.timestamp()
    if now.tzinfo is None or not math.isfinite(at):
        raise ValueError('Invalid observation time')
    db = connect(directory)
    try:
        prune = 0
        while True:
            try:
                with db:
                    db.execute('BEGIN IMMEDIATE')
                    latest = db.execute('SELECT max(at) FROM samples').fetchone()[0]
                    if latest is not None and at <= latest:
                        raise ValueError('Non-increasing observation time')
                    db.execute('DELETE FROM samples WHERE at<=?', (at - RETENTION_SECONDS,))
                    db.execute('DELETE FROM samples WHERE at IN (SELECT at FROM samples ORDER BY at DESC LIMIT -1 OFFSET ?)',
                               (MAX_SAMPLES - 1,))
                    if prune:
                        db.execute('DELETE FROM samples WHERE at IN (SELECT at FROM samples ORDER BY at LIMIT ?)', (prune,))
                    db.execute('INSERT INTO samples VALUES (?,?,?,?)', (at, state, duration, serialized))
                break
            except sqlite3.OperationalError as failure:
                # SQLITE_FULL rolls back the entire transaction, including pruning.
                # Retry by retiring oldest samples, preserving the hard 64 MiB cap.
                # Other failures must never erase history or pretend to collect.
                # Python 3.9 lacks SQLite's named error attributes/constants.
                code = getattr(failure, 'sqlite_errorcode', None)
                if not (code == 13 or code is None and str(failure) == 'database or disk is full'):
                    raise
                count = db.execute('SELECT count(*) FROM samples').fetchone()[0]
                if not count or prune >= count:
                    raise
                prune = min(count, max(1, count // 8, prune * 2))
    finally:
        db.close()


def read_latest(directory):
    private_path(directory, directory=True)
    path = directory / 'metrics.sqlite3'
    private_path(path)
    db = sqlite3.connect(path.as_uri() + '?mode=ro', uri=True, timeout=2)
    try:
        if db.execute('PRAGMA user_version').fetchone()[0] != 1:
            raise ValueError('Unsupported history version')
        row = db.execute('SELECT at,state,duration_seconds,payload FROM samples ORDER BY at DESC LIMIT 1').fetchone()
        if row is None:
            raise ValueError('Empty history')
        at, state, duration, payload = row
        if state not in STATES or not math.isfinite(at) or not math.isfinite(duration) or duration < 0:
            raise ValueError('Invalid sample')
        if state == 'OK':
            payload = parse_payload(payload, historical=True)
        elif payload is not None:
            raise ValueError('Unexpected values')
        return {'collectedAtUtc': datetime.fromtimestamp(at, timezone.utc).isoformat(),
                'state': state, 'durationSeconds': duration, 'values': payload}
    finally:
        db.close()


def assess_collector(now, directory=DIRECTORY):
    try:
        latest = read_latest(directory)
        seconds = (now - datetime.fromisoformat(latest['collectedAtUtc'])).total_seconds()
        if seconds < -30:
            return ['METRICS_COLLECTOR_CLOCK_INVALID'], False
        if seconds >= 180:
            return ['METRICS_COLLECTOR_STALE'], False
        if latest['state'] == 'DEFERRED':
            return [], True
        return (['METRICS_COLLECTOR_FAILED'] if latest['state'] == 'UNAVAILABLE' else []), False
    except (OSError, ValueError, TypeError, OverflowError, sqlite3.Error):
        return ['METRICS_COLLECTOR_STATUS_INVALID'], False


def assess_operations(now, directory=DIRECTORY):
    try:
        latest = read_latest(directory)
        elapsed = (now - datetime.fromisoformat(latest['collectedAtUtc'])).total_seconds()
        values = latest['values']
        return operational_metrics.assess(values['operations'] if values else None, elapsed)
    except (OSError, ValueError, TypeError, OverflowError, sqlite3.Error):
        return ['APP_TELEMETRY_UNAVAILABLE'], True


def collect(directory=DIRECTORY, capture=probe, is_backup_active=backup_active, now=None):
    with locked(directory) as acquired:
        if not acquired:
            return 'ALREADY_RUNNING'
        started = time.monotonic()
        payload = None
        try:
            if is_backup_active():
                state = 'DEFERRED'
            else:
                payload = capture()
                parse_payload(json.dumps(payload))
                state = 'OK'
        except (OSError, ValueError, TypeError, subprocess.SubprocessError):
            state, payload = 'UNAVAILABLE', None
        append(directory, now or datetime.now(timezone.utc), state, time.monotonic() - started, payload)
        return state


def main():
    os.umask(0o077)
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--summary', action='store_true', help='Read the latest aggregate sample without collecting')
    args = parser.parse_args()
    try:
        if args.summary:
            print(json.dumps(read_latest(DIRECTORY), sort_keys=True))
            return 0
        if not enabled():
            print(json.dumps({'state': 'DISABLED'}))
            return 0
        state = collect()
        print(json.dumps({'state': state}))
        return int(state == 'UNAVAILABLE')
    except (OSError, ValueError, TypeError, sqlite3.Error):
        print(json.dumps({'state': 'STORAGE_UNAVAILABLE'}))
        return 1


if __name__ == '__main__':
    raise SystemExit(main())
