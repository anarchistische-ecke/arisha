#!/usr/bin/env python3
"""Capture a consistent, private PostgreSQL/artifact pair; always restart the app."""
from contextlib import contextmanager
import datetime
import hashlib
from itertools import chain
import fcntl
import json
import os
from pathlib import Path
import subprocess
import tarfile
import shutil
import sqlite3
import stat
import time
from compose_runtime import compose

ROOT = Path(__file__).resolve().parents[2]
COMPOSE = compose(ROOT)
MAX_STATUS_BYTES = 64 * 1024 * 1024


def run(*args, **kwargs):
    return subprocess.run([*COMPOSE, *args], check=True, **kwargs)


def file_sha256(path):
    digest = hashlib.sha256()
    with Path(path).open('rb') as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b''):
            digest.update(chunk)
    return digest.hexdigest()


def public_status_source(root):
    source = root / 'artifacts/operations/public-status/history.sqlite3'
    if source.is_symlink():
        raise ValueError('Invalid private status history')
    if not source.exists():
        return None
    metadata = source.stat()
    if not stat.S_ISREG(metadata.st_mode) or metadata.st_mode & 0o077 or metadata.st_size > MAX_STATUS_BYTES:
        raise ValueError('Invalid private status history')
    return source


def public_status_size(root):
    """The SQLite backup includes committed WAL pages as well as the main file."""
    source = public_status_source(root)
    if source is None:
        return 0
    size = source.stat().st_size
    wal = source.with_name(source.name + '-wal')
    if wal.is_symlink():
        raise ValueError('Invalid private status history')
    if wal.exists():
        metadata = wal.stat()
        if not stat.S_ISREG(metadata.st_mode) or metadata.st_mode & 0o077:
            raise ValueError('Invalid private status history')
        size += metadata.st_size
    return size


def configuration_inputs(root):
    """Share the copied roots and bounded logical size with backup admission."""
    sources = [root / '.env.production', root / 'compose.prod.yml', root / 'deploy']
    optional = root / '.discovery-credentials.json'
    if optional.exists() or optional.is_symlink():
        sources.append(optional)
    if not sources[2].is_dir() or sources[2].is_symlink():
        raise RuntimeError('Invalid backup configuration tree')
    size = files = members = 0
    for path in chain(sources, sources[2].rglob('*')):
        members += 1
        if path.is_symlink() or members > 20000:
            raise RuntimeError('Invalid or oversized backup configuration tree')
        metadata = path.stat()
        if stat.S_ISDIR(metadata.st_mode):
            if path != sources[2] and not path.is_relative_to(sources[2]):
                raise RuntimeError('Invalid backup configuration file')
        elif stat.S_ISREG(metadata.st_mode):
            files += 1
            if files > 10000 or metadata.st_size > 64 * 1024 * 1024:
                raise RuntimeError('Oversized backup configuration file set')
            size += metadata.st_size
        else:
            raise RuntimeError('Invalid backup configuration file')
    return tuple(sources), size


def copy_configuration(root, destination):
    sources, _ = configuration_inputs(root)
    destination.mkdir(mode=0o700)
    for source in sources:
        if source.is_dir():
            shutil.copytree(source, destination / source.name)
        else:
            shutil.copy2(source, destination / source.name)


def snapshot_public_status(directory):
    """Include a consistent optional status history in the existing artifact restore path."""
    source = public_status_source(ROOT)
    if source is None:
        return
    destination = directory / 'artifacts/public-status'
    destination.mkdir(parents=True, exist_ok=True, mode=0o700)
    with sqlite3.connect(source.as_uri() + '?mode=ro', uri=True, timeout=2) as original:
        with sqlite3.connect(destination / 'history.sqlite3', timeout=2) as snapshot:
            original.backup(snapshot)
    (destination / 'history.sqlite3').chmod(0o600)


def backup_active():
    # Concurrent health probes must only detect exclusive writers, never each other.
    with (ROOT / 'backups/.backup.lock').open('a') as lock:
        try:
            fcntl.flock(lock, fcntl.LOCK_SH | fcntl.LOCK_NB)
            return False
        except BlockingIOError:
            return True


@contextmanager
def exclusive_backup_lock(root):
    # Timestamp reflects the start of this backup, only once it owns the lock.
    with (root / 'backups/.backup.lock').open('a') as lock:
        fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        os.utime(lock.fileno(), None)
        yield


def main():
    os.umask(0o077)
    (ROOT / 'backups').mkdir(exist_ok=True, mode=0o700)
    with exclusive_backup_lock(ROOT):
        capture()


def wait_for_application_health(container):
    deadline = time.monotonic() + 180
    while True:
        remaining = deadline - time.monotonic()
        if remaining <= 0:
            raise RuntimeError('Application did not recover to healthy')
        health = subprocess.check_output([
            'docker', 'inspect', '--format',
            '{{if and .State.Running (not .State.Restarting) .State.Health}}'
            '{{.State.Health.Status}}{{else}}pending{{end}}', container,
        ], text=True, timeout=min(remaining, 5)).strip()
        if health == 'healthy':
            return
        time.sleep(min(1, remaining))


def capture(directory=None):
    directory = directory or ROOT / 'backups' / datetime.datetime.now(datetime.timezone.utc).strftime('%Y%m%dT%H%M%S.%fZ')
    directory.mkdir(parents=True, mode=0o700)
    container = run('ps', '-q', 'app', capture_output=True, text=True).stdout.strip()
    if not container:
        raise RuntimeError('Expected a running application; no backup was taken')
    image = subprocess.check_output(['docker', 'inspect', '--format', '{{.Image}}', container], text=True).strip()
    try:
        run('stop', 'proxy', 'app', stdout=subprocess.DEVNULL)
        with (directory / 'postgres.dump').open('wb') as dump:
            run('exec', '-T', 'postgres', 'pg_dump', '-U', 'vzljot_app', '-d', 'vzljot_operations', '-Fc', stdout=dump)
        run('cp', 'app:/app/artifacts', str(directory / 'artifacts'), stdout=subprocess.DEVNULL)
        snapshot_public_status(directory)
        run('cp', 'proxy:/data', str(directory / 'caddy-data'), stdout=subprocess.DEVNULL)
        copy_configuration(ROOT, directory / 'configuration')
    finally:
        try:
            run('start', 'app', stdout=subprocess.DEVNULL)
        finally:
            wait_for_application_health(container)
            run('start', 'proxy', stdout=subprocess.DEVNULL)
    # Include file hashes and immutable application image identity, never secrets.
    files = {}
    for path in sorted(directory.rglob('*')):
        if path.is_file():
            files[str(path.relative_to(directory))] = file_sha256(path)
    (directory / 'manifest.json').write_text(json.dumps({'format': 1, 'image': image, 'files': files}, indent=2) + '\n')
    archive = directory.parent / (directory.name + '.tar.gz')
    with tarfile.open(archive.with_suffix('.partial'), 'w:gz') as tar:
        tar.add(directory, arcname='backup')
    archive.with_suffix('.partial').rename(archive)
    print(archive)
    return archive


if __name__ == '__main__':
    main()
