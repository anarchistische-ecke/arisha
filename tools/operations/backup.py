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
import time

ROOT = Path(__file__).resolve().parents[2]
COMPOSE = ['docker', 'compose', '--env-file', str(ROOT / '.env.production'), '-f', str(ROOT / 'compose.prod.yml')]
if (ROOT / 'deploy/compose.homeserver.yml').exists():
    COMPOSE += ['-f', str(ROOT / 'deploy/compose.homeserver.yml')]


def run(*args, **kwargs):
    return subprocess.run([*COMPOSE, *args], check=True, **kwargs)


def main():
    os.umask(0o077)
    (ROOT / 'backups').mkdir(exist_ok=True, mode=0o700)
    with (ROOT / 'backups/.backup.lock').open('w') as lock:
        fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        capture()


def capture():
    directory = ROOT / 'backups' / datetime.datetime.now(datetime.timezone.utc).strftime('%Y%m%dT%H%M%S.%fZ')
    directory.mkdir(parents=True, mode=0o700)
    container = run('ps', '-q', 'app', capture_output=True, text=True).stdout.strip()
    if not container:
        raise RuntimeError('Expected a running application; no backup was taken')
    image = subprocess.check_output(['docker', 'inspect', '--format', '{{.Image}}', container], text=True).strip()
    try:
        run('stop', 'app', stdout=subprocess.DEVNULL)
        with (directory / 'postgres.dump').open('wb') as dump:
            run('exec', '-T', 'postgres', 'pg_dump', '-U', 'vzljot_app', '-d', 'vzljot_operations', '-Fc', stdout=dump)
        run('cp', 'app:/app/artifacts', str(directory / 'artifacts'), stdout=subprocess.DEVNULL)
    finally:
        run('start', 'app', stdout=subprocess.DEVNULL)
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
            with path.open('rb') as stream:
                files[str(path.relative_to(directory))] = hashlib.file_digest(stream, 'sha256').hexdigest()
    (directory / 'manifest.json').write_text(json.dumps({'format': 1, 'image': image, 'files': files}, indent=2) + '\n')
    archive = directory.parent / (directory.name + '.tar.gz')
    with tarfile.open(archive.with_suffix('.partial'), 'w:gz') as tar:
        tar.add(directory, arcname='backup')
    archive.with_suffix('.partial').rename(archive)
    print(archive)


if __name__ == '__main__':
    main()
