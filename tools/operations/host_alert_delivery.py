#!/usr/bin/env python3
"""Forward selected Linux monitor transitions independently of the application."""
import argparse
from datetime import datetime
import fcntl
import hashlib
import json
import os
from pathlib import Path
import stat
import sys
from tempfile import NamedTemporaryFile
import time
import uuid

from host_alert_webhook import HostAlertWebhook
from monitor import BACKUP_HASH_CODES, DEFERRED_CODES, EVENTS, MAX_EVENT_BYTES, STATUS


KNOWN_CODES = frozenset().union(*DEFERRED_CODES.values(), {
    'BACKUP_UNVERIFIED', 'BACKUP_METADATA_INVALID', 'BACKUP_ARCHIVE_MISSING',
    'BACKUP_ARCHIVE_EMPTY', 'BACKUP_CHECKSUM_INVALID', 'BACKUP_STALE',
    'BACKUP_CLOCK_INVALID', 'BACKUP_JOB_STALLED', 'DISK_80_PERCENT', 'DISK_90_PERCENT',
}, BACKUP_HASH_CODES)
TRANSITIONS = {'RAISED': 'OPENED', 'CLEARED': 'RECOVERED'}


def private_json(path):
    with os.fdopen(os.open(path, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK), 'rb') as file:
        info = os.fstat(file.fileno())
        if not stat.S_ISREG(info.st_mode) or info.st_mode & 0o077 or info.st_uid != os.getuid():
            raise ValueError('Private host alert file required')
        body = file.read(16385)
    if len(body) > 16384:
        raise ValueError('Host alert file is too large')
    return json.loads(body)


def config(path):
    value = private_json(path)
    if not isinstance(value, dict) or set(value) != {'url', 'token', 'codes'}:
        raise ValueError('Invalid host alert settings')
    destination = HostAlertWebhook(value['url'], value['token'])
    codes = value['codes']
    if not isinstance(codes, list) or not codes or any(not isinstance(c, str) or c not in KNOWN_CODES for c in codes):
        raise ValueError('Invalid host alert codes')
    scope = hashlib.sha256(json.dumps([value['url'], sorted(set(codes))]).encode()).hexdigest()
    return destination, frozenset(codes), scope


def save(path, state):
    with NamedTemporaryFile(mode='w', dir=path.parent, prefix='.' + path.name, delete=False) as file:
        pending = Path(file.name)
        try:
            json.dump(state, file, separators=(',', ':'))
            file.flush()
            os.fsync(file.fileno())
            pending.replace(path)
        finally:
            pending.unlink(missing_ok=True)
    directory = os.open(path.parent, os.O_RDONLY | os.O_DIRECTORY)
    try:
        os.fsync(directory)
    finally:
        os.close(directory)


def event_fields(event):
    if not isinstance(event, dict) or set(event) != {'kind', 'code', 'atUtc'}:
        raise ValueError('Invalid monitor transition')
    kind, code, when = event['kind'], event['code'], event['atUtc']
    if kind not in TRANSITIONS or code not in KNOWN_CODES or not isinstance(when, str):
        raise ValueError('Invalid monitor transition')
    observed = datetime.fromisoformat(when.replace('Z', '+00:00'))
    if observed.utcoffset() is None:
        raise ValueError('Invalid monitor timestamp')
    return code, TRANSITIONS[kind], observed


def anchor(events, offset):
    events.seek(max(0, offset - 128))
    return hashlib.sha256(events.read(min(128, offset))).hexdigest()


def initialize(state_path, event_path, status_path, scope, codes):
    with status_path.with_name('.monitor.lock').open('rb') as lock:
        fcntl.flock(lock, fcntl.LOCK_SH | fcntl.LOCK_NB)
        status = private_json(status_path)
        with event_path.open('rb') as events:
            info = os.fstat(events.fileno())
            if not stat.S_ISREG(info.st_mode):
                raise ValueError('Regular monitor log required')
            offset = info.st_size
            if 'eventOffset' in status:
                cursor = status['eventOffset']
                if type(cursor) is not int or not 0 <= cursor <= offset:
                    raise ValueError('Invalid monitor journal cursor')
                if cursor < offset:
                    raise BlockingIOError('Monitor journal has transitions pending status replay')
            if offset:
                events.seek(offset - 1)
                if events.read(1) != b'\n':
                    raise ValueError('Incomplete monitor log')
            pending = [{'kind': 'RAISED', 'code': code, 'atUtc': status['checkedAtUtc']}
                       for code in sorted(set(status['failures']) & codes)]
            for event in pending:
                event_fields(event)
            save(state_path, {'subscription': str(uuid.uuid4()), 'scope': scope, 'device': info.st_dev,
                              'inode': info.st_ino, 'offset': offset, 'anchor': anchor(events, offset),
                              'initial': pending, 'initial_index': 0})


def forward(state_path, event_path, destination, codes, scope):
    state = private_json(state_path)
    if state.get('scope') != scope:
        raise ValueError('Host alert destination or code selection changed')
    subscription = uuid.UUID(state['subscription'])
    deadline = time.monotonic() + 45
    with event_path.open('rb') as events:
        info = os.fstat(events.fileno())
        offset = state['offset']
        if (not stat.S_ISREG(info.st_mode) or (info.st_dev, info.st_ino) != (state['device'], state['inode'])
                or type(offset) is not int or not 0 <= offset <= info.st_size
                or anchor(events, offset) != state['anchor']):
            raise ValueError('Monitor log changed at delivery checkpoint')
        events.seek(offset)
        for _ in range(20):
            if time.monotonic() >= deadline:
                break
            if state['initial']:
                event = state['initial'][0]
                event_id = uuid.uuid5(subscription, f"initial:{state['initial_index']}")
                code, transition, observed = event_fields(event)
                destination.deliver(event_id, code, transition, observed)
                state['initial'].pop(0)
                state['initial_index'] += 1
            else:
                start = events.tell()
                raw = events.readline(MAX_EVENT_BYTES + 1)
                if len(raw) > MAX_EVENT_BYTES:
                    raise ValueError('Monitor transition exceeds size limit')
                if not raw.endswith(b'\n'):
                    break
                code, transition, observed = event_fields(json.loads(raw))
                if code in codes:
                    destination.deliver(uuid.uuid5(subscription, f'log:{start}'), code, transition, observed)
                state['offset'] = events.tell()
                state['anchor'] = anchor(events, state['offset'])
            save(state_path, state)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--config', required=True, type=Path)
    parser.add_argument('--initialize', action='store_true')
    args = parser.parse_args()
    os.umask(0o077)
    state_path = STATUS.with_name('host-alert-checkpoint.json')
    try:
        destination, codes, scope = config(args.config)
        with state_path.with_name('.host-alert.lock').open('a') as lock:
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
            if args.initialize:
                if state_path.exists() or state_path.is_symlink():
                    raise ValueError('Host alert checkpoint already exists')
                initialize(state_path, EVENTS, STATUS, scope, codes)
            else:
                forward(state_path, EVENTS, destination, codes, scope)
        return 0
    except BlockingIOError:
        return 75
    except (OSError, ValueError, KeyError, TypeError, RuntimeError):
        print('Host alert operation failed. Check the private configuration, checkpoint and receiver.', file=sys.stderr)
        return 1


if __name__ == '__main__':
    sys.exit(main())
