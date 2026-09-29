#!/usr/bin/env python3
"""Privately save the separate discovery login on Linux; never change the app login."""
import getpass
import json
import os
from pathlib import Path
import tempfile

ROOT = Path(__file__).resolve().parents[2]


def main():
    if not os.isatty(0):
        raise SystemExit('Run interactively in your SSH terminal; do not pass the password in a command.')
    username = input('Discovery login [vzljot_operations_discovery]: ').strip() or 'vzljot_operations_discovery'
    password = getpass.getpass('Discovery password (hidden): ')
    if not password or any(c in username + password for c in '\r\n\0'):
        raise SystemExit('Invalid empty or multiline credential')
    if password != getpass.getpass('Confirm password (hidden): '):
        raise SystemExit('Passwords do not match; nothing saved')
    target = ROOT / '.discovery-credentials.json'
    with tempfile.NamedTemporaryFile(mode='w', dir=ROOT, prefix='.discovery-credentials.', suffix='.tmp', delete=False) as stream:
        temporary = Path(stream.name)
        os.chmod(temporary, 0o600)
        json.dump({'username': username, 'password': password}, stream)
        stream.write('\n')
    try:
        temporary.replace(target)
    finally:
        temporary.unlink(missing_ok=True)
    print('Saved private discovery credentials on Linux. Application credentials are unchanged.')


if __name__ == '__main__':
    main()
