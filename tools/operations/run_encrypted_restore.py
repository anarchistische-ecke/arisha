#!/usr/bin/env python3
"""Run the isolated restore from a verified encrypted Linux backup, then erase plaintext."""
import argparse
from datetime import datetime, timezone
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import time

from backup import ROOT, file_sha256
from owned_process import install_termination_handler, run_owned
from recovery_preflight import extract_backup
from runtime_images import POSTGRES_IMAGE, PROXY_IMAGE, immutable_image


def main():
    install_termination_handler()
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--age', required=True, type=Path)
    parser.add_argument('--identity-file', required=True, type=Path)
    parser.add_argument('--app-image', required=True)
    parser.add_argument('--postgres-image', default=POSTGRES_IMAGE)
    parser.add_argument('--proxy-image', default=PROXY_IMAGE)
    parser.add_argument('--image-archive', type=Path)
    parser.add_argument('--candidate-release', type=Path)
    parser.add_argument('--https-workflow', action='store_true')
    parser.add_argument('--xlsx-export', action='store_true')
    parser.add_argument('--selected-xlsx-export', action='store_true')
    parser.add_argument('--inventory-load', action='store_true')
    parser.add_argument('--metrics', action='store_true')
    parser.add_argument('--inventory-metrics', action='store_true')
    parser.add_argument('--durable-inventory', action='store_true')
    parser.add_argument('--reading-xlsx', action='store_true')
    parser.add_argument('--history', action='store_true')
    parser.add_argument('--jobs', action='store_true')
    parser.add_argument('--events', action='store_true')
    parser.add_argument('--users', action='store_true')
    parser.add_argument('--login-source', action='store_true')
    parser.add_argument('--password-policy', action='store_true')
    parser.add_argument('--search', action='store_true')
    args = parser.parse_args()
    os.umask(0o077)
    if not sys.platform.startswith('linux'):
        raise ValueError('Real recovery material and runtime images must remain on Linux')
    immutable_image(args.postgres_image)
    immutable_image(args.proxy_image)
    started = time.monotonic()
    started_at = datetime.now(timezone.utc)
    backups = ROOT / 'backups/encrypted'
    latest = json.loads((backups / 'latest.json').read_text())
    if latest.get('status') != 'VERIFIED_LOCAL':
        raise RuntimeError('Latest recovery point was not verified')
    name = latest['archive']
    if Path(name).name != name or not name.endswith('.tar.gz.age'):
        raise RuntimeError('Invalid recovery archive name')
    archive = backups / name
    checksum = (backups / (name + '.sha256')).read_text().strip()
    if checksum != file_sha256(archive) + '  ' + name:
        raise RuntimeError('Encrypted recovery archive checksum failed')
    with tempfile.TemporaryDirectory(prefix='restore-exercise-', dir=ROOT / 'backups') as temporary:
        location = Path(temporary)
        plaintext = location / 'backup.tar.gz'
        run_owned([str(args.age), '--decrypt', '--identity', str(args.identity_file),
                   '--output', str(plaintext), str(archive)], timeout=120)
        contents = location / 'contents'
        contents.mkdir(mode=0o700)
        restored, preflight = extract_backup(plaintext, contents, require_https=args.https_workflow)
        plaintext.unlink()
        command = [sys.executable, str(ROOT / 'tools/operations/restore_drill.py'),
                   str(restored), '--app-image', args.app_image,
                   '--postgres-image', args.postgres_image, '--proxy-image', args.proxy_image]
        if args.image_archive:
            command += ['--image-archive', str(args.image_archive)]
        if args.candidate_release:
            command += ['--candidate-release', str(args.candidate_release)]
        if args.https_workflow:
            command.append('--https-workflow')
        if args.xlsx_export:
            command.append('--xlsx-export')
        if args.selected_xlsx_export:
            command.append('--selected-xlsx-export')
        if args.reading_xlsx:
            command.append('--reading-xlsx')
        if args.history:
            command.append('--history')
        if args.jobs:
            command.append('--jobs')
        if args.events:
            command.append('--events')
        if args.users:
            command.append('--users')
        if args.login_source:
            command.append('--login-source')
        if args.password_policy:
            command.append('--password-policy')
        if args.search:
            command.append('--search')
        if args.metrics:
            command.append('--metrics')
        if args.inventory_metrics:
            command.append('--inventory-metrics')
        if args.durable_inventory:
            command.append('--durable-inventory')
        if args.inventory_load:
            command.append('--inventory-load')
        run_owned(command, timeout=1200, stdout=subprocess.DEVNULL)
        report = json.loads((restored / 'restore-verification.json').read_text())
        report['recovery_preflight'] = preflight
        report['encrypted_exercise_elapsed_seconds'] = round(time.monotonic() - started, 2)
        report['backup_age_at_exercise_start_seconds'] = round(
            started_at.timestamp() - (restored / 'postgres.dump').stat().st_mtime, 2)
        report['recovery_point'] = name
        target = backups / 'restore-verification.json'
        temporary_report = backups / 'restore-verification.json.tmp'
        temporary_report.write_text(json.dumps(report, indent=2) + '\n')
        temporary_report.replace(target)
        summary = {key: report[key] for key in ('result', 'application',
            'trusted_https_workflow', 'verified_artifacts', 'restore_elapsed_seconds',
            'encrypted_exercise_elapsed_seconds', 'backup_age_at_exercise_start_seconds')}
        if report.get('inventory_load') is not None:
            summary['inventory_load'] = report['inventory_load']
        summary['image_validation'] = report.get('image_validation')
        summary['migration_validation'] = report.get('migration_validation')
        if args.durable_inventory:
            summary['durable_inventory'] = report['durable_inventory']
        print(json.dumps(summary))
        if report['result'] != 'PASS':
            raise RuntimeError('Isolated restore or inventory load did not pass')


if __name__ == '__main__':
    try:
        main()
    except (OSError, ValueError, RuntimeError, subprocess.SubprocessError) as error:
        raise SystemExit(str(error))
