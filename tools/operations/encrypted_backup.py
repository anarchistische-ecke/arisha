#!/usr/bin/env python3
"""Create an age-encrypted server backup. The private key never belongs on this host."""
import argparse
from datetime import datetime, timezone
import json
import os
from pathlib import Path
import subprocess
import sys
from backup import ROOT, file_sha256


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--age', required=True)
    parser.add_argument('--recipient-file', required=True, type=Path)
    args = parser.parse_args()
    os.umask(0o077)
    destination = ROOT / 'backups/encrypted'
    destination.mkdir(parents=True, exist_ok=True, mode=0o700)
    result = subprocess.check_output([sys.executable, str(ROOT / 'tools/operations/backup.py')], text=True)
    archive = Path(result.strip().splitlines()[-1])
    target = destination / (archive.name + '.age')
    partial = target.with_suffix('.partial')
    try:
        subprocess.run([args.age, '--encrypt', '--recipients-file', str(args.recipient_file),
                        '--output', str(partial), str(archive)], check=True)
        partial.rename(target)
        checksum = target.with_suffix(target.suffix + '.sha256')
        checksum.write_text(file_sha256(target) + '  ' + target.name + '\n')
        status = {'status': 'ENCRYPTED', 'archive': target.name,
                  'finishedAtUtc': datetime.now(timezone.utc).isoformat(),
                  'offServerConfirmed': False}
        (destination / 'latest.json').write_text(json.dumps(status, indent=2) + '\n')
        print('Encrypted backup ready: ' + target.name)
    finally:
        partial.unlink(missing_ok=True)


if __name__ == '__main__':
    main()
