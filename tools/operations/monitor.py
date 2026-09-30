#!/usr/bin/env python3
"""Local production checks with durable state and transition alerts."""
import argparse
from datetime import datetime, timezone
import fcntl
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys

from backup import ROOT, COMPOSE

STATUS = ROOT / 'artifacts/operations/monitor-status.json'
EVENTS = ROOT / 'artifacts/operations/monitor-events.jsonl'
BACKUPS = ROOT / 'backups/encrypted'


def utc_now():
    return datetime.now(timezone.utc)


def age_seconds(value, now):
    parsed = datetime.fromisoformat(value.replace('Z', '+00:00'))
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


def assess_pilot(raw, now, max_age_seconds=300):
    try:
        data = json.loads(raw)
        if data.get('error'):
            return 'PILOT_REFRESH_FAILED'
        success = data.get('success')
        if not success:
            return 'PILOT_NEVER_REFRESHED'
        age = age_seconds(success, now)
        if age < -300:
            return 'PILOT_CLOCK_INVALID'
        if age > max_age_seconds:
            return 'PILOT_REFRESH_STALE'
        return None
    except (ValueError, TypeError, json.JSONDecodeError):
        return 'PILOT_STATUS_INVALID'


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


def collect(now):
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
        return failures
    try:
        output = command([*COMPOSE, 'ps', '--format', 'json'])
        services = {entry['Service']: entry for entry in map(json.loads, output.splitlines())}
        failures.extend(assess_services(services))
        if services.get('postgres', {}).get('Health') == 'healthy' and pilot_auto_refresh_enabled():
            raw = command([*COMPOSE, 'exec', '-T', 'postgres', 'psql', '-X', '-At',
                           '-U', 'vzljot_app', '-d', 'vzljot_operations', '-c',
                           "SELECT json_build_object('success',last_success_at,'error',last_error) FROM pilot_refresh_status WHERE id=1"])
            problem = assess_pilot(raw, now)
            if problem:
                failures.append(problem)
    except (subprocess.SubprocessError, OSError, KeyError, ValueError):
        failures.append('MONITOR_PROBE_FAILED')
    return sorted(set(failures))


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


def record(now, failures, status_path=STATUS, events_path=EVENTS, emit=True):
    try:
        old = json.loads(status_path.read_text()).get('failures', [])
    except (OSError, ValueError):
        old = []
    active, previous = set(failures), set(old)
    events = ([{'kind': 'RAISED', 'code': code} for code in sorted(active - previous)]
              + [{'kind': 'CLEARED', 'code': code} for code in sorted(previous - active)])
    with events_path.open('a') as stream:
        for event in events:
            event['atUtc'] = now.isoformat()
            stream.write(json.dumps(event, sort_keys=True) + '\n')
            if emit:
                priority = 'user.err' if event['kind'] == 'RAISED' else 'user.notice'
                subprocess.run(['logger', '-p', priority, '-t', 'vzljot-monitor',
                                event['kind'] + ' ' + event['code']], check=False)
        stream.flush()
        os.fsync(stream.fileno())
    write_atomic(status_path, json.dumps({'checkedAtUtc': now.isoformat(),
                                          'status': 'ALERT' if failures else 'OK',
                                          'failures': failures}, indent=2) + '\n')
    return events


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--check-backup-hash', action='store_true',
                        help='Additionally hash the current encrypted archive (daily check)')
    args = parser.parse_args()
    os.umask(0o077)
    STATUS.parent.mkdir(parents=True, exist_ok=True, mode=0o700)
    now = utc_now()
    try:
        failures = collect(now)
    except (OSError, ValueError, ZeroDivisionError):
        failures = ['MONITOR_PROBE_FAILED']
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
    with (STATUS.parent / '.monitor.lock').open('w') as lock:
        fcntl.flock(lock, fcntl.LOCK_EX)
        if not args.check_backup_hash:
            try:
                previous = json.loads(STATUS.read_text()).get('failures', [])
                failures.extend(code for code in previous if code in
                                ('BACKUP_HASH_MISMATCH', 'BACKUP_HASH_CHECK_FAILED'))
            except (OSError, ValueError):
                pass
        record(now, sorted(set(failures)))
        print(json.dumps({'status': 'ALERT' if failures else 'OK', 'failures': sorted(set(failures))}))
        return 1 if failures else 0


if __name__ == '__main__':
    sys.exit(main())
