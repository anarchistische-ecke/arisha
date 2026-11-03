#!/usr/bin/env python3
"""Run one managed recovery-host job using private settings on Linux."""
import argparse
import json
import os
from pathlib import Path
import subprocess
import sys

from backup import ROOT
from owned_process import install_termination_handler, run_owned
from recovery_bundle import identity_file, linux, regular


JOBS = {'backup': 'encrypted_backup.py', 'collect': 'metrics_collector.py',
        'monitor': 'monitor.py', 'hash': 'monitor.py', 'status': 'public_status.py'}


def command(job, root=ROOT):
    if job not in JOBS:
        raise ValueError('Unknown recovery job')
    settings_path = regular(root / 'backups/recovery-tools/settings.json', 16 * 1024)
    if settings_path.stat().st_mode & 0o077:
        raise ValueError('Recovery job settings must remain private')
    settings = json.loads(settings_path.read_bytes())
    if settings.get('version') != 'recovery-jobs-v1':
        raise ValueError('Unsupported recovery job settings')
    result = [sys.executable, str(root / 'tools/operations' / JOBS[job])]
    if job == 'backup':
        identity = identity_file(settings['identityFile'])
        result += ['--age', str(regular(root / 'backups/recovery-tools/age')),
                   '--recipient-file', str(regular(root / 'backups/recovery-tools/recipients.txt')),
                   '--identity-file', str(identity), '--keep', '7', '--max-bytes', '15000000000']
    elif job == 'hash':
        result.append('--check-backup-hash')
    elif job == 'status':
        result.append('--install-assets')
    return result


def main():
    linux();os.umask(0o077);install_termination_handler()
    parser = argparse.ArgumentParser(description=__doc__);parser.add_argument('job', choices=JOBS)
    args = parser.parse_args()
    run_owned(command(args.job), timeout=1200 if args.job == 'backup' else 60,
              cleanup_timeout=240 if args.job == 'backup' else 30,
              stdout=sys.stdout, stderr=subprocess.STDOUT)


if __name__ == '__main__': main()
