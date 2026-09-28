#!/usr/bin/env python3
"""Pull encrypted backups over SSH; verify transfer hashes and report stale recovery points."""
import argparse
from datetime import datetime, timezone, timedelta
import fcntl
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess


def sha(path):
    digest = hashlib.sha256()
    with path.open('rb') as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b''):
            digest.update(chunk)
    return digest.hexdigest()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--server', required=True)
    parser.add_argument('--remote-root', required=True)
    parser.add_argument('--destination', required=True, type=Path)
    parser.add_argument('--notify', action='store_true', help='Show a macOS notification on a new failure')
    args = parser.parse_args()
    if not re.fullmatch(r'[a-zA-Z0-9_.-]+', args.server) or not re.fullmatch(r'/[a-zA-Z0-9_./-]+', args.remote_root):
        raise ValueError('Unsafe SSH host/path')
    os.umask(0o077)
    args.destination.mkdir(parents=True, exist_ok=True, mode=0o700)
    with (args.destination / '.pull.lock').open('w') as lock:
        fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        previous = {}
        status_path = args.destination / 'status.json'
        if status_path.exists():
            try:
                previous = json.loads(status_path.read_text())
            except (ValueError, OSError):
                previous = {}
        try:
            subprocess.run(['/usr/bin/rsync', '-rt',
                            '-e', '/usr/bin/ssh -o BatchMode=yes -o ConnectTimeout=15',
                            '--include=*.age', '--include=*.sha256', '--exclude=*',
                            args.server + ':' + args.remote_root.rstrip('/') + '/backups/encrypted/',
                            str(args.destination) + '/'], check=True, timeout=1800)
            verified = []
            for checksum in args.destination.glob('*.age.sha256'):
                checksum.chmod(0o600)
                expected, name = checksum.read_text().strip().split('  ', 1)
                if Path(name).name != name or not re.fullmatch(r'[a-f0-9]{64}', expected):
                    raise RuntimeError('Invalid backup checksum file')
                path = args.destination / name
                path.chmod(0o600)
                if sha(path) != expected:
                    raise RuntimeError('Backup transfer hash mismatch')
                # Timestamp is assigned by capture, not by transfer or local mtime.
                captured = datetime.strptime(name.split('.tar.gz.age')[0], '%Y%m%dT%H%M%S.%fZ').replace(tzinfo=timezone.utc)
                verified.append((captured, name))
            if not verified:
                raise RuntimeError('No complete off-server recovery point')
            latest, name = max(verified)
            if datetime.now(timezone.utc) - latest > timedelta(hours=36):
                raise RuntimeError('Off-server backup is older than 36 hours')
            status = {'status': 'OK', 'latest': name, 'verifiedArchives': len(verified),
                      'checkedAtUtc': datetime.now(timezone.utc).isoformat()}
        except Exception as error:
            status = {'status': 'FAILED', 'reason': type(error).__name__,
                      'checkedAtUtc': datetime.now(timezone.utc).isoformat()}
            (args.destination / 'status.json').write_text(json.dumps(status, indent=2) + '\n')
            if args.notify and previous.get('status') != 'FAILED':
                subprocess.run(['/usr/bin/osascript', '-e', 'display notification "Encrypted backup transfer failed or the recovery point is stale. Check VzljotBackups/encrypted/status.json." with title "Vzljot backup needs attention"'], check=False)
            raise
        (args.destination / 'status.json').write_text(json.dumps(status, indent=2) + '\n')
        print(json.dumps(status))


if __name__ == '__main__':
    main()
