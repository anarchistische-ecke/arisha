#!/usr/bin/env python3
"""Local production checks with durable state and transition alerts."""
import argparse
from dataclasses import dataclass
from datetime import datetime, timezone
import fcntl
import hashlib
import json
import os
import re
from pathlib import Path
import shutil
import subprocess
import sys

from backup import ROOT, COMPOSE
import metrics_collector
import operational_metrics
from inventory_activation import audited_sql

STATUS = ROOT / 'artifacts/operations/monitor-status.json'
EVENTS = ROOT / 'artifacts/operations/monitor-events.jsonl'
BACKUPS = ROOT / 'backups/encrypted'
MAX_EVENT_BYTES = 1024
BACKUP_HASH_CODES = frozenset({'BACKUP_HASH_MISMATCH', 'BACKUP_HASH_CHECK_FAILED'})
# Three minutes plus the one-minute cron cadence and two bounded 15-second
# probes leaves headroom inside the five-minute detection target. This is an
# operations warning, independent of the application's snapshot-age labels.
REFRESH_STALE_SECONDS = 180
INVENTORY_CODES = frozenset({
    'INVENTORY_PUBLICATION_OWNER_CONFLICT', 'INVENTORY_OWNER_EPOCH_MISMATCH',
    'INVENTORY_NEVER_REFRESHED', 'INVENTORY_REFRESH_FAILED',
    'INVENTORY_CLOCK_INVALID', 'INVENTORY_REFRESH_STALE',
    'INVENTORY_SNAPSHOT_INVALID', 'INVENTORY_STATUS_INVALID',
    'INVENTORY_ACTIVATION_CONFLICT', 'INVENTORY_REFRESH_PAUSED'})
DEFERRED_CODES = {
    'APPLICATION_HEALTH': operational_metrics.INCIDENT_CODES,
    'APPLICATION_TELEMETRY': operational_metrics.OBSERVATION_CODES,
    'METRICS_COLLECTION': metrics_collector.CODES,
    'SERVICE_HEALTH': frozenset(name + suffix for name in ('APP', 'POSTGRES', 'PROXY')
                               for suffix in ('_DOWN', '_UNHEALTHY')),
    'SOURCE_HEALTH': INVENTORY_CODES | frozenset({
        'PILOT_REFRESH_FAILED', 'PILOT_NEVER_REFRESHED', 'PILOT_CLOCK_INVALID',
        'PILOT_REFRESH_STALE', 'PILOT_STATUS_INVALID', 'MONITOR_SOURCE_STATUS_INVALID'}),
    'COMPOSE_PROBE': frozenset({'MONITOR_PROBE_FAILED'})}

# One bounded local PostgreSQL query. No installation IDs, names, source payload,
# error messages or vendor data leave the database. FULL ownership is itself the
# requirement for a current full snapshot, even if a future refresh flag is off.
SOURCE_HEALTH_SQL = audited_sql("""
WITH health AS (
    SELECT CASE
        WHEN o.owner IS DISTINCT FROM 'FULL' THEN 'INVENTORY_PUBLICATION_OWNER_CONFLICT'
        WHEN c.installation_id IS NULL AND (i.database_product IS DISTINCT FROM 'SYNTHETIC_FIXTURE'
          OR EXISTS(SELECT 1 FROM change_event h WHERE h.entity_type='INVENTORY_OWNERSHIP'
            AND h.entity_id=i.id AND h.event_type='INVENTORY_OWNERSHIP_HANDED_OFF')) THEN 'INVENTORY_ACTIVATION_CONFLICT'
        WHEN c.installation_id IS NOT NULL AND ((__ACTIVATION_SOURCE_VALID__) IS NOT TRUE
          OR c.owner_epoch<>o.epoch OR (__ACTIVATION_VALID__) IS NOT TRUE
          OR s.owner_epoch=o.epoch AND s.last_success_at IS NOT NULL
            AND s.schema_fingerprint IS DISTINCT FROM c.reviewed_fingerprint) THEN 'INVENTORY_ACTIVATION_CONFLICT'
        WHEN c.state='PAUSED' THEN 'INVENTORY_REFRESH_PAUSED'
        WHEN s.installation_id IS NULL THEN 'INVENTORY_NEVER_REFRESHED'
        WHEN s.owner_epoch<>o.epoch THEN 'INVENTORY_OWNER_EPOCH_MISMATCH'
        WHEN s.last_attempt_at>CURRENT_TIMESTAMP+interval '30 seconds'
          OR s.last_success_at>CURRENT_TIMESTAMP+interval '30 seconds'
          OR s.capture_started_at> s.capture_completed_at
          OR s.capture_completed_at> CURRENT_TIMESTAMP+interval '30 seconds'
            THEN 'INVENTORY_CLOCK_INVALID'
        WHEN s.last_error IS NOT NULL THEN 'INVENTORY_REFRESH_FAILED'
        WHEN s.last_success_at IS NULL THEN 'INVENTORY_NEVER_REFRESHED'
        WHEN s.generation<1 OR s.content_hash IS NULL OR s.schema_fingerprint IS NULL
          OR s.capture_started_at IS NULL OR s.capture_completed_at IS NULL
          OR s.capture_completed_at<>s.last_success_at
          OR s.content_hash !~ '^[0-9a-f]{64}$' OR s.schema_fingerprint !~ '^[0-9a-f]{64}$'
            THEN 'INVENTORY_SNAPSHOT_INVALID'
        WHEN s.last_success_at<=CURRENT_TIMESTAMP-make_interval(secs => STALE_SECONDS)
            THEN 'INVENTORY_REFRESH_STALE'
        ELSE NULL END reason
    FROM vzljot_installation i
    LEFT JOIN inventory_publication_owner o ON o.installation_id=i.id
    LEFT JOIN inventory_activation_control c ON c.installation_id=i.id
    LEFT JOIN change_event e ON e.id=c.last_event_id
    LEFT JOIN inventory_snapshot_state s ON s.installation_id=i.id
    WHERE o.owner='FULL' OR s.installation_id IS NOT NULL OR c.installation_id IS NOT NULL
    OR EXISTS(SELECT 1 FROM change_event h WHERE h.entity_type='INVENTORY_OWNERSHIP'
      AND h.entity_id=i.id AND h.event_type='INVENTORY_OWNERSHIP_HANDED_OFF')
), problems AS (SELECT reason,count(*) total FROM health WHERE reason IS NOT NULL GROUP BY reason)
SELECT json_build_object(
    'pilot',coalesce((SELECT json_build_object('success',last_success_at,'error',last_error IS NOT NULL)
                     FROM pilot_refresh_status WHERE id=1),'{"success":null,"error":false}'::json),
    'inventory',coalesce((SELECT json_object_agg(reason,total) FROM problems),'{}'::json))
""").replace('STALE_SECONDS', str(REFRESH_STALE_SECONDS))


@dataclass(frozen=True)
class CheckResult:
    failures: list
    deferred_checks: tuple = ()


def utc_now():
    return datetime.now(timezone.utc)


def age_seconds(value, now):
    # PostgreSQL JSON omits trailing fractional-second zeros. Python 3.9
    # accepts only three/six digits; pad without changing the actual instant.
    normalized = re.sub(r'\.(\d{1,6})(?=[+-]\d{2}:\d{2}$)',
                        lambda match: '.' + match.group(1).ljust(6, '0'), value.replace('Z', '+00:00'))
    parsed = datetime.fromisoformat(normalized)
    if parsed.tzinfo is None:
        raise ValueError('Timestamp has no offset')
    return (now - parsed).total_seconds()


def assess_backup(directory, now, max_age_hours=26):
    try:
        latest = json.loads((directory / 'latest.json').read_text())
        if latest.get('status') != 'VERIFIED_LOCAL':
            return 'BACKUP_UNVERIFIED'
        name = latest['archive']
        if Path(name).name != name or not name.endswith('.tar.gz.age'):
            return 'BACKUP_METADATA_INVALID'
        archive = directory / name
        checksum = directory / (name + '.sha256')
        if archive.is_symlink() or checksum.is_symlink() or not archive.is_file() or not checksum.is_file():
            return 'BACKUP_ARCHIVE_MISSING'
        if archive.stat().st_size == 0:
            return 'BACKUP_ARCHIVE_EMPTY'
        expected = checksum.read_text().strip().split('  ')
        if len(expected) != 2 or expected[1] != name or len(expected[0]) != 64:
            return 'BACKUP_CHECKSUM_INVALID'
        if age_seconds(latest['finishedAtUtc'], now) > max_age_hours * 3600:
            return 'BACKUP_STALE'
        if age_seconds(latest['finishedAtUtc'], now) < -300:
            return 'BACKUP_CLOCK_INVALID'
        return None
    except (OSError, ValueError, KeyError, TypeError, json.JSONDecodeError):
        return 'BACKUP_METADATA_INVALID'


def assess_services(services):
    failures = []
    for name in ('postgres', 'app', 'proxy'):
        service = services.get(name)
        if service is None or service.get('State') != 'running':
            failures.append(name.upper() + '_DOWN')
        elif name != 'proxy' and service.get('Health') != 'healthy':
            failures.append(name.upper() + '_UNHEALTHY')
    return failures


def assess_pilot(raw, now, max_age_seconds=REFRESH_STALE_SECONDS):
    try:
        data = json.loads(raw)
        if not isinstance(data, dict):
            return 'PILOT_STATUS_INVALID'
        if data.get('error'):
            return 'PILOT_REFRESH_FAILED'
        success = data.get('success')
        if not success:
            return 'PILOT_NEVER_REFRESHED'
        age = age_seconds(success, now)
        if age < -30:
            return 'PILOT_CLOCK_INVALID'
        if age >= max_age_seconds:
            return 'PILOT_REFRESH_STALE'
        return None
    except (ValueError, TypeError, AttributeError, json.JSONDecodeError):
        return 'PILOT_STATUS_INVALID'


def assess_source_health(raw, now, pilot_enabled):
    try:
        data = json.loads(raw)
        if not isinstance(data, dict) or set(data) != {'pilot', 'inventory'}:
            return ['MONITOR_SOURCE_STATUS_INVALID']
        counts = data['inventory']
        if not isinstance(counts, dict) or any(
                code not in INVENTORY_CODES or type(count) is not int or not 0 < count <= 1000000
                for code, count in counts.items()):
            return ['INVENTORY_STATUS_INVALID']
        problems = list(counts)
        if pilot_enabled:
            problem = assess_pilot(json.dumps(data['pilot']), now)
            if problem:
                problems.append(problem)
        return sorted(problems)
    except (ValueError, TypeError, json.JSONDecodeError):
        return ['MONITOR_SOURCE_STATUS_INVALID']


def command(args, timeout=15):
    return subprocess.run(args, check=True, text=True, capture_output=True, timeout=timeout).stdout.strip()


def backup_active():
    lock_path = ROOT / 'backups/.backup.lock'
    with lock_path.open('a') as lock:
        try:
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
            fcntl.flock(lock, fcntl.LOCK_UN)
            return False
        except BlockingIOError:
            return True


def collect_services(now):
    failures = []
    backup_problem = assess_backup(BACKUPS, now)
    if backup_problem:
        failures.append(backup_problem)
    disk = shutil.disk_usage(ROOT)
    used = 100 * (disk.total - disk.free) / disk.total
    if used >= 90:
        failures.append('DISK_90_PERCENT')
    elif used >= 80:
        failures.append('DISK_80_PERCENT')
    if backup_active():
        lock_age = now.timestamp() - (ROOT / 'backups/.backup.lock').stat().st_mtime
        if lock_age > 1800:
            failures.append('BACKUP_JOB_STALLED')
        return CheckResult(failures, tuple(DEFERRED_CODES))
    try:
        output = command([*COMPOSE, 'ps', '--format', 'json'])
        services = {entry['Service']: entry for entry in map(json.loads, output.splitlines())}
        failures.extend(assess_services(services))
        if services.get('postgres', {}).get('Health') == 'healthy' and services['postgres'].get('State') == 'running':
            raw = command([*COMPOSE, 'exec', '-T', 'postgres', 'psql', '-X', '-qAt', '-v', 'ON_ERROR_STOP=1',
                           '-U', 'vzljot_app', '-d', 'vzljot_operations', '-c',
                           "SET statement_timeout='5s'; SET jit=off;", '-c', SOURCE_HEALTH_SQL])
            failures.extend(assess_source_health(raw, now, pilot_auto_refresh_enabled()))
            if any(code in failures for code in ('MONITOR_SOURCE_STATUS_INVALID', 'INVENTORY_STATUS_INVALID', 'PILOT_STATUS_INVALID')):
                return CheckResult(sorted(set(failures)), ('SOURCE_HEALTH',))
        else:
            return CheckResult(sorted(set(failures)), ('SOURCE_HEALTH',))
    except (subprocess.SubprocessError, OSError, KeyError, ValueError):
        failures.append('MONITOR_PROBE_FAILED')
        return CheckResult(sorted(set(failures)), tuple(DEFERRED_CODES))
    return CheckResult(sorted(set(failures)))


def collect(now):
    result = collect_services(now)
    if not metrics_collector.enabled() or 'METRICS_COLLECTION' in result.deferred_checks:
        return result
    failures, deferred = metrics_collector.assess_collector(now)
    app_failures, app_deferred = metrics_collector.assess_operations(now)
    checks = result.deferred_checks + (('METRICS_COLLECTION',) if deferred else ())
    if app_deferred:
        checks += ('APPLICATION_HEALTH',)
    if deferred:
        # A deliberate backup suspension is neither a new application failure
        # nor evidence that earlier application observations recovered.
        app_failures = []
        checks += ('APPLICATION_TELEMETRY',)
    return CheckResult(sorted(set(result.failures + failures + app_failures)), checks)


def pilot_auto_refresh_enabled():
    for line in (ROOT / '.env.production').read_text().splitlines():
        if line.startswith('VZLJOT_PILOT_AUTO_REFRESH_ENABLED='):
            return line.partition('=')[2].strip().strip('"\'').lower() == 'true'
    return False


def write_atomic(path, data):
    temporary = path.with_name(path.name + '.tmp')
    with temporary.open('w') as stream:
        stream.write(data)
        stream.flush()
        os.fsync(stream.fileno())
    temporary.replace(path)
    directory = os.open(path.parent, os.O_RDONLY | os.O_DIRECTORY)
    try:
        os.fsync(directory)
    finally:
        os.close(directory)


def replay_events(stream, offset, active):
    if type(offset) is not int or not 0 <= offset <= stream.seek(0, os.SEEK_END):
        raise ValueError('Invalid monitor journal cursor')
    if offset:
        stream.seek(offset - 1)
        if stream.read(1) != b'\n':
            raise ValueError('Invalid monitor journal cursor')
    stream.seek(offset)
    while True:
        start = stream.tell()
        raw = stream.readline(MAX_EVENT_BYTES + 1)
        if not raw:
            return
        if len(raw) > MAX_EVENT_BYTES:
            raise ValueError('Monitor journal record exceeds size limit')
        if not raw.endswith(b'\n'):
            stream.truncate(start)
            return
        event = json.loads(raw)
        if (not isinstance(event, dict) or set(event) != {'kind', 'code', 'atUtc'}
                or event['kind'] not in ('RAISED', 'CLEARED')
                or not isinstance(event['code'], str) or not isinstance(event['atUtc'], str)
                or datetime.fromisoformat(event['atUtc'].replace('Z', '+00:00')).utcoffset() is None):
            raise ValueError('Invalid monitor journal record')
        if event['kind'] == 'RAISED':
            active.add(event['code'])
        else:
            active.discard(event['code'])


def record(now, failures, status_path=STATUS, events_path=EVENTS, emit=True, deferred_checks=(),
           retained_failures=()):
    try:
        status = json.loads(status_path.read_text())
    except (FileNotFoundError, ValueError):
        status = {}
    if not isinstance(status, dict):
        raise ValueError('Invalid monitor status')
    failures_in_status = status.get('failures', [])
    if not isinstance(failures_in_status, list) or not all(isinstance(code, str) for code in failures_in_status):
        raise ValueError('Invalid monitor status failures')

    previous = set(failures_in_status)
    with events_path.open('a+b') as stream:
        # The journal is committed before status. Reapply any complete entries
        # left by an interrupted status update before comparing observations.
        replay_events(stream, status.get('eventOffset', 0), previous)
        active = set(failures)
        deferred_codes = set().union(*(DEFERRED_CODES[check] for check in deferred_checks))
        active.update(previous & (deferred_codes | set(retained_failures)))
        events = ([{'kind': 'RAISED', 'code': code} for code in sorted(active - previous)]
                  + [{'kind': 'CLEARED', 'code': code} for code in sorted(previous - active)])
        stream.seek(0, os.SEEK_END)
        for event in events:
            event['atUtc'] = now.isoformat()
            stream.write((json.dumps(event, sort_keys=True) + '\n').encode())
        stream.flush()
        os.fsync(stream.fileno())
        offset = stream.tell()

    if emit:
        for event in events:
            priority = 'user.err' if event['kind'] == 'RAISED' else 'user.notice'
            subprocess.run(['logger', '-p', priority, '-t', 'vzljot-monitor',
                            event['kind'] + ' ' + event['code']], check=False)
    write_atomic(status_path, json.dumps({'checkedAtUtc': now.isoformat(),
                                          'status': 'ALERT' if active else 'DEFERRED' if deferred_checks else 'OK',
                                          'failures': sorted(active),
                                          'deferredChecks': list(deferred_checks),
                                          'eventOffset': offset}, indent=2) + '\n')
    return events


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--check-backup-hash', action='store_true',
                        help='Additionally hash the current encrypted archive (daily check)')
    args = parser.parse_args()
    os.umask(0o077)
    STATUS.parent.mkdir(parents=True, exist_ok=True, mode=0o700)
    # Serialize probes as well as writes: a delayed overlapping cron run must
    # not overwrite newer health or emit a spurious recovery transition.
    with (STATUS.parent / '.monitor.lock').open('w') as lock:
        fcntl.flock(lock, fcntl.LOCK_EX)
        now = utc_now()
        try:
            result = collect(now)
        except (OSError, ValueError, ZeroDivisionError):
            result = CheckResult(['MONITOR_PROBE_FAILED'], tuple(DEFERRED_CODES))
        failures = list(result.failures)
        if args.check_backup_hash and not any(code.startswith('BACKUP_') for code in failures):
            try:
                name = json.loads((BACKUPS / 'latest.json').read_text())['archive']
                expected = (BACKUPS / (name + '.sha256')).read_text().split('  ')[0]
                digest = hashlib.sha256()
                with (BACKUPS / name).open('rb') as archive:
                    for chunk in iter(lambda: archive.read(1024 * 1024), b''):
                        digest.update(chunk)
                if digest.hexdigest() != expected:
                    failures.append('BACKUP_HASH_MISMATCH')
            except (OSError, KeyError, ValueError):
                failures.append('BACKUP_HASH_CHECK_FAILED')
        retained = () if args.check_backup_hash else BACKUP_HASH_CODES
        record(now, failures, deferred_checks=result.deferred_checks, retained_failures=retained)
        status = json.loads(STATUS.read_text())
        print(json.dumps({key: status[key] for key in ('status', 'failures', 'deferredChecks')}))
        return 1 if status['failures'] else 0


if __name__ == '__main__':
    sys.exit(main())
