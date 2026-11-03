#!/usr/bin/env python3
"""Capture a consistent, private PostgreSQL/artifact pair; always restart the app."""
import datetime
import hashlib
import fcntl
import json
import os
from pathlib import Path
import subprocess
import tarfile
import shutil
import sqlite3
import time
from compose_runtime import compose

ROOT = Path(__file__).resolve().parents[2]
COMPOSE = compose(ROOT)


def run(*args, **kwargs):
    return subprocess.run([*COMPOSE, *args], check=True, **kwargs)


def file_sha256(path):
    digest = hashlib.sha256()
    with Path(path).open('rb') as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b''):
            digest.update(chunk)
    return digest.hexdigest()


def snapshot_public_status(directory):
    """Include a consistent optional status history in the existing artifact restore path."""
    source = ROOT / 'artifacts/operations/public-status/history.sqlite3'
    if not source.exists():
        return
    if source.is_symlink() or source.stat().st_mode & 0o077 or source.stat().st_size > 64 * 1024 * 1024:
        raise ValueError('Invalid private status history')
    destination = directory / 'artifacts/public-status'
    destination.mkdir(parents=True, exist_ok=True, mode=0o700)
    with sqlite3.connect(source.as_uri() + '?mode=ro', uri=True, timeout=2) as original:
        with sqlite3.connect(destination / 'history.sqlite3', timeout=2) as snapshot:
            original.backup(snapshot)
    (destination / 'history.sqlite3').chmod(0o600)


def main():
    os.umask(0o077)
    (ROOT / 'backups').mkdir(exist_ok=True, mode=0o700)
    with (ROOT / 'backups/.backup.lock').open('w') as lock:
        fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        capture()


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
        config = directory / 'configuration'
        config.mkdir(mode=0o700)
        for name in ('.env.production', 'compose.prod.yml'):
            shutil.copy2(ROOT / name, config / name)
        discovery_credentials = ROOT / '.discovery-credentials.json'
        if discovery_credentials.is_file():
            shutil.copy2(discovery_credentials, config / discovery_credentials.name)
        shutil.copytree(ROOT / 'deploy', config / 'deploy')
    finally:
        try:
            run('start', 'app', stdout=subprocess.DEVNULL)
        finally:
            run('start', 'proxy', stdout=subprocess.DEVNULL)
        for _ in range(180):
            health = subprocess.check_output(['docker', 'inspect', '--format', '{{.State.Health.Status}}', container], text=True).strip()
            if health == 'healthy':
                break
            time.sleep(1)
        else:
            raise RuntimeError('Application did not recover to healthy after backup')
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
