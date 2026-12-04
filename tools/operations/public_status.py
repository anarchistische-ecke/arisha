#!/usr/bin/env python3
"""Independent, identity-free minute observations and a public 90-day status feed.

History stays on the host; only this allowlisted projection is copied to Caddy.
No source SQL connection is opened and no private metrics are published.
"""
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timezone
import argparse
import json
import math
import os
from pathlib import Path
import sqlite3
import subprocess
import tempfile
import time

from backup import ROOT, COMPOSE
import metrics_collector as metrics

DIRECTORY = ROOT / 'artifacts/operations/public-status'
ASSETS = ROOT / 'frontend/public/status'
STATUS_ASSET_NAMES = ('status.css', 'status.js', 'index.html')
COMPONENTS = ('application', 'database', 'storage', 'refresh', 'exports')
STATES = ('up', 'degraded', 'down', 'unknown', 'disabled')
DAYS = 90
INTERVAL = 60
MAX_SAMPLES = DAYS * 1440
DESTINATION = '/data/caddy/service-status'


def stamp(seconds):
    return datetime.fromtimestamp(seconds, timezone.utc).isoformat().replace('+00:00', 'Z')


def overall(states):
    if any(states[k] == 'down' for k in ('application', 'database', 'storage')):
        return 'down'
    if any(v in ('down', 'degraded') for v in states.values()):
        return 'degraded'
    if 'unknown' in states.values():
        return 'unknown'
    return 'up'


def observe_health(group):
    try:
        if group == 'liveness':
            # Traverse the real HTTPS gateway as well as the application. A
            # stopped proxy must never leave whole-service history green.
            settings = {}
            for line in (ROOT / '.env.production').read_text().splitlines():
                key, _, value = line.partition('=')
                if key in ('APP_HOSTNAME', 'APP_BIND_IP'):
                    settings[key] = value.strip().strip('\"\'')
            host, address = settings['APP_HOSTNAME'], settings['APP_BIND_IP']
            certificate = subprocess.run([*COMPOSE, 'exec', '-T', 'proxy', 'cat',
                '/data/caddy/pki/authorities/local/root.crt'], capture_output=True, timeout=5, check=True).stdout
            if not 0 < len(certificate) <= 65536:
                return 'down'
            with tempfile.TemporaryDirectory(prefix='vzljot-status-ca-') as temporary:
                ca = Path(temporary) / 'root.crt';ca.write_bytes(certificate)
                result = subprocess.run(['curl', '--fail', '--silent', '--show-error', '--noproxy', '*',
                    '--max-time', '6', '--cacert', str(ca), '--resolve', host + ':443:' + address,
                    'https://' + host + '/actuator/health/liveness'], capture_output=True, timeout=8, check=True)
            return 'up' if json.loads(result.stdout).get('status') == 'UP' else 'down'
        result = subprocess.run([*COMPOSE, 'exec', '-T', 'app', 'wget', '-q', '-T', '6', '-O', '-',
                                 'http://127.0.0.1:8080/actuator/health/' + group],
                                capture_output=True, timeout=9, check=True)
        return 'up' if json.loads(result.stdout).get('status') == 'UP' else 'down'
    except (OSError, ValueError, KeyError, subprocess.SubprocessError):
        return 'down'


def refresh_schedules():
    # Read only boolean switches; never retain or serialize the environment.
    switches = {}
    for line in (ROOT / '.env.production').read_text().splitlines():
        key, _, value = line.partition('=')
        if key in ('VZLJOT_PILOT_ENABLED', 'VZLJOT_PILOT_AUTO_REFRESH_ENABLED',
                   'VZLJOT_INVENTORY_ENABLED', 'VZLJOT_INVENTORY_SCHEDULE_ENABLED'):
            switches[key] = value.strip().strip('\"\'').lower() == 'true'
    return {
        'pilot': all(switches.get(k, False) for k in ('VZLJOT_PILOT_ENABLED', 'VZLJOT_PILOT_AUTO_REFRESH_ENABLED')),
        'native': all(switches.get(k, False) for k in ('VZLJOT_INVENTORY_ENABLED', 'VZLJOT_INVENTORY_SCHEDULE_ENABLED')),
    }


def native_refresh_state(inventory, scheduled):
    if inventory['monitored'] or inventory['full_owners']:
        if any(inventory[k] for k in ('owner_conflict', 'activation_conflict', 'snapshot_invalid', 'failed')):
            return 'down'
        if inventory['clock_invalid'] or inventory['runtime_clock_invalid']:
            return 'unknown'
        if inventory['paused'] or not scheduled:
            return 'degraded'
        if any(inventory[k] for k in ('stale', 'lease_expired', 'runtime_missing', 'runtime_epoch_mismatch')):
            return 'degraded'
        age = inventory['snapshot_age']
        if inventory['epoch_mismatch'] or inventory['never_refreshed'] or age is None:
            return 'unknown'
        if age >= 180:
            return 'degraded'
        return ('up' if inventory['monitored'] == inventory['full_owners'] == inventory['fresh']
                and inventory['monitored'] > 0 else 'unknown')
    return 'unknown' if scheduled else 'disabled'


def pilot_refresh_state(pilot, scheduled):
    if not scheduled:
        return 'disabled'
    age = pilot['success_age_seconds']
    return ('unknown' if pilot['clock_invalid'] else 'down' if pilot['failed']
            else 'unknown' if age is None else 'degraded' if age >= 300 else 'up')


def refresh_state(payload, schedules):
    # FULL fences pilot topology publication, while allowlisted pilot readings
    # continue independently. Neither active lane may conceal the other's failure.
    lanes = (native_refresh_state(payload['inventory'], schedules['native']),
             pilot_refresh_state(payload['pilot'], schedules['pilot']))
    rank = {'disabled': 0, 'up': 1, 'unknown': 2, 'degraded': 3, 'down': 4}
    return max(lanes, key=rank.get)


def from_metrics(payload, schedules):
    states = {'database': 'up', 'refresh': refresh_state(payload, schedules), 'exports': 'unknown'}
    operations = payload['operations']
    if operations and operations['snapshot'] and -30 <= operations['sampleAgeSeconds'] < 180:
        queues = operations['snapshot']['jobs'].values()
        states['exports'] = 'degraded' if any(q['staleRunning'] or (q.get('oldestQueuedAgeSeconds') or 0) >= 300
                                                  for q in queues) else 'up'
    return states


def capture():
    states = dict.fromkeys(COMPONENTS, 'unknown')
    with ThreadPoolExecutor(max_workers=2) as pool:
        app = pool.submit(observe_health, 'liveness')
        storage = pool.submit(observe_health, 'storage')
        try:
            schedules = refresh_schedules()
            if not any(schedules.values()):
                states['refresh'] = 'disabled'
            try:
                states.update(from_metrics(metrics.probe(), schedules))
            except (OSError, ValueError, TypeError, subprocess.SubprocessError):
                # Missing telemetry is not proof that PostgreSQL is unavailable.
                try:
                    result = subprocess.run([*COMPOSE, 'exec', '-T', 'postgres', 'psql', '-X', '-qAt',
                                             '-U', 'vzljot_app', '-d', 'vzljot_operations', '-c', 'SELECT 1'],
                                            capture_output=True, timeout=8)
                    states['database'] = 'up' if result.returncode == 0 and result.stdout.strip() == b'1' else 'down'
                except (OSError, subprocess.SubprocessError):
                    states['database'] = 'down'
        finally:
            states.update(application=app.result(), storage=storage.result())
    # A failed application path cannot prove a separate storage failure. Keep
    # successful direct storage evidence when only the gateway is unavailable.
    if states['application'] == 'down':
        if states['storage'] == 'down':
            states['storage'] = 'unknown'
        states['exports'] = 'unknown'
    return states


def connect(directory):
    directory.mkdir(parents=True, exist_ok=True, mode=0o700)
    metrics.private_path(directory, directory=True)
    path = directory / 'history.sqlite3'
    if path.exists() or path.is_symlink():
        metrics.private_path(path)
    else:
        os.close(os.open(path, os.O_CREAT | os.O_EXCL | os.O_WRONLY | os.O_NOFOLLOW, 0o600))
    for suffix in ('-journal', '-wal', '-shm'):
        if path.with_name(path.name + suffix).is_symlink():
            raise ValueError('Linked history journal')
    db = sqlite3.connect(path, timeout=2)
    db.execute('PRAGMA page_size=4096')
    db.execute('PRAGMA max_page_count=16384')  # 64 MiB hard cap
    db.execute('PRAGMA synchronous=FULL')
    db.execute('CREATE TABLE IF NOT EXISTS samples (minute INTEGER PRIMARY KEY, states TEXT NOT NULL)')
    return db


def restore_history(directory):
    """Recover the optional history snapshot already restored with application artifacts."""
    directory.mkdir(parents=True, exist_ok=True, mode=0o700)
    metrics.private_path(directory, directory=True)
    path = directory / 'history.sqlite3'
    if path.exists() or path.is_symlink():
        return
    result = subprocess.run([*COMPOSE, 'exec', '-T', 'app', 'sh', '-ec',
                             'test -f /app/artifacts/public-status/history.sqlite3 && cat /app/artifacts/public-status/history.sqlite3'],
                            capture_output=True, timeout=10)
    if result.returncode != 0:
        return
    if not 0 < len(result.stdout) <= 64 * 1024 * 1024:
        raise ValueError('Invalid recovered history size')
    temporary = directory / 'recovered.sqlite3'
    with temporary.open('xb') as stream:
        stream.write(result.stdout)
    temporary.chmod(0o600)
    try:
        with sqlite3.connect(temporary.as_uri() + '?mode=ro', uri=True) as db:
            if db.execute('PRAGMA quick_check').fetchone()[0] != 'ok':
                raise ValueError('Invalid recovered history')
            count = 0
            for at, raw in db.execute('SELECT minute,states FROM samples'):
                count += 1
                if type(at) is not int or at < 0 or at % 60 or count > MAX_SAMPLES:
                    raise ValueError('Invalid recovered sample')
                validate(json.loads(raw))
        temporary.rename(path)
    finally:
        temporary.unlink(missing_ok=True)


def validate(states):
    if not isinstance(states, dict) or set(states) != set(COMPONENTS) or any(s not in STATES for s in states.values()):
        raise ValueError('Invalid public component states')
    return states


def record(db, seconds, states):
    validate(states)
    if not math.isfinite(seconds) or seconds < 0:
        raise ValueError('Invalid time')
    minute = int(seconds // 60) * 60
    with db:
        latest = db.execute('SELECT max(minute) FROM samples').fetchone()[0]
        if latest is not None and minute < latest:
            raise ValueError('Clock moved backwards')
        # Keep the worst observation if manually rerun in the same minute.
        existing = db.execute('SELECT states FROM samples WHERE minute=?', (minute,)).fetchone()
        if existing:
            rank = {'disabled': 0, 'up': 1, 'unknown': 2, 'degraded': 3, 'down': 4}
            old = validate(json.loads(existing[0]))
            states = {k: max((old[k], states[k]), key=rank.get) for k in COMPONENTS}
        cutoff = int(minute // 86400) * 86400 - (DAYS - 1) * 86400
        db.execute('DELETE FROM samples WHERE minute<?', (cutoff,))
        db.execute('INSERT OR REPLACE INTO samples VALUES (?,?)', (minute, json.dumps(states, sort_keys=True)))
    return minute


def report(db, seconds, current):
    validate(current)
    today = int(seconds // 86400) * 86400
    start = today - (DAYS - 1) * 86400
    buckets = []
    for day in range(DAYS):
        at = start + day * 86400
        expected = 1440 if at < today else int((seconds - today) // 60) + 1
        buckets.append({'date': stamp(at)[:10], 'expected': expected,
                        'counts': {k: dict.fromkeys(STATES, 0) for k in ('overall', *COMPONENTS)}})
    rows = db.execute('SELECT minute,states FROM samples WHERE minute BETWEEN ? AND ? ORDER BY minute',
                      (start, int(seconds // 60) * 60)).fetchall()
    for at, raw in rows:
        states = validate(json.loads(raw))
        states = {'overall': overall(states), **states}
        bucket = buckets[int((at - start) // 86400)]
        for key, state in states.items():
            bucket['counts'][key][state] += 1
    for bucket in buckets:
        for counts in bucket['counts'].values():
            counts['unknown'] += bucket['expected'] - sum(counts.values())
    return {'version': 1, 'generatedAt': stamp(seconds), 'sampleIntervalSeconds': INTERVAL,
            'staleAfterSeconds': 180, 'historyStartedAt': stamp(rows[0][0]) if rows else None,
            'current': {'overall': overall(current), **current}, 'days': buckets}


def publish(document):
    # Only fixed filenames under a dedicated public directory. Never mount private history.
    content = json.dumps(document, separators=(',', ':'), allow_nan=False).encode()
    if len(content) > 256 * 1024:
        raise ValueError('Oversized public feed')
    command = 'umask 022; mkdir -p ' + DESTINATION + '; cat > ' + DESTINATION + '/summary.json.tmp && mv ' + DESTINATION + '/summary.json.tmp ' + DESTINATION + '/summary.json'
    subprocess.run([*COMPOSE, 'exec', '-T', 'proxy', 'sh', '-ec', command], input=content,
                   capture_output=True, check=True, timeout=10)


def install_assets(assets=None, compose_command=None):
    if assets is None:
        assets = {name: (ASSETS / name).read_bytes() for name in STATUS_ASSET_NAMES}
    if set(assets) != set(STATUS_ASSET_NAMES) or any(not isinstance(data, bytes) for data in assets.values()):
        raise ValueError('Expected all three public status assets')
    command = COMPOSE if compose_command is None else compose_command
    subprocess.run([*command, 'exec', '-T', 'proxy', 'mkdir', '-p', DESTINATION],
                   capture_output=True, check=True, timeout=10)
    for name in STATUS_ASSET_NAMES:
        subprocess.run([*command, 'exec', '-T', 'proxy', 'sh', '-ec',
                        'umask 022; cat > ' + DESTINATION + '/' + name + '.tmp && mv ' + DESTINATION + '/' + name + '.tmp ' + DESTINATION + '/' + name],
                       input=assets[name], capture_output=True, check=True, timeout=10)


def collect(directory=DIRECTORY, probe=capture, writer=publish, now=None, recover=False):
    with metrics.locked(directory) as acquired:
        if not acquired:
            return 'ALREADY_RUNNING'
        if recover:
            restore_history(directory)
        states = validate(probe())
        seconds = time.time() if now is None else now
        db = connect(directory)
        try:
            record(db, seconds, states)
            document = report(db, seconds, states)
        finally:
            db.close()
        writer(document)
    return document['current']['overall']


def main():
    os.umask(0o077)
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--install-assets', action='store_true')
    args = parser.parse_args()
    try:
        if args.install_assets:
            install_assets()
        state = collect(recover=True)
        print(json.dumps({'state': state}))
        return 0
    except (OSError, ValueError, TypeError, sqlite3.Error, subprocess.SubprocessError):
        print(json.dumps({'state': 'COLLECTION_FAILED'}))
        return 1


if __name__ == '__main__':
    raise SystemExit(main())
