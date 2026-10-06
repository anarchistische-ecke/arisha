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
from release_source import confined
from recovery_bundle import regular


def write_report(target, report):
    with tempfile.NamedTemporaryFile(mode='w', prefix='.restore-report-', dir=target.parent, delete=False) as output:
        temporary = Path(output.name)
        try:
            json.dump(report, output, indent=2);output.write('\n');output.flush()
            temporary.chmod(0o600);temporary.replace(target)
        finally:
            temporary.unlink(missing_ok=True)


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
    parser.add_argument('--rollback-release', type=Path)
    parser.add_argument('--output', type=Path, help='Fresh retained Linux evidence directory for this exercise')
    parser.add_argument('--recovery-point', help='Explicit retained encrypted archive; independent of the latest pointer')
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
    if args.rollback_release and (not args.candidate_release or not args.output or not args.https_workflow
                                 or not args.metrics or not args.durable_inventory or args.inventory_load):
        parser.error('--rollback-release requires candidate, fresh output, HTTPS, metrics and durable inventory; load must be separate')
    started = time.monotonic()
    started_at = datetime.now(timezone.utc)
    backups = ROOT / 'backups/encrypted'
    if args.recovery_point:
        name = args.recovery_point
    else:
        latest = json.loads((backups / 'latest.json').read_text())
        if latest.get('status') != 'VERIFIED_LOCAL':
            raise RuntimeError('Latest recovery point was not verified')
        name = latest['archive']
    if Path(name).name != name or not name.endswith('.tar.gz.age'):
        raise RuntimeError('Invalid recovery archive name')
    archive = regular(backups / name)
    checksum = regular(backups / (name + '.sha256'), 1024).read_text().strip()
    if checksum != file_sha256(archive) + '  ' + name:
        raise RuntimeError('Encrypted recovery archive checksum failed')
    if args.output:
        output = confined(ROOT, args.output)
        if not output.is_relative_to(ROOT / 'artifacts/releases') or output.exists():
            raise ValueError('Restore evidence requires a fresh retained release directory')
        output.parent.mkdir(parents=True, exist_ok=True);output.mkdir(mode=0o700)
        target = output / 'restore-verification.json'
    else:
        target = backups / 'restore-verification.json'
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
        if args.rollback_release:
            command += ['--rollback-release', str(args.rollback_release)]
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
        try:
            run_owned(command, timeout=3600 if args.rollback_release else 1200, stdout=subprocess.DEVNULL)
            report = json.loads((restored / 'restore-verification.json').read_text())
            if report.get('resources_removed') is not True:
                raise RuntimeError('Restore child has not confirmed resource cleanup')
            if checksum != file_sha256(archive) + '  ' + name:
                raise RuntimeError('Encrypted recovery archive changed during exercise')
        except BaseException:
            failure = {'result': 'FAIL', 'recovery_point': name, 'encrypted_archive_sha256': checksum.split()[0],
                       'resources_removed': False, 'production_modified': False,
                       'scope': 'ISOLATED_RESTORE_CHILD_FAILED_OR_CLEANUP_UNCONFIRMED'}
            rollback_report = restored / 'release-rollback-verification.json'
            if rollback_report.is_file():
                try:
                    failure['release_rollback'] = json.loads(rollback_report.read_text())
                except (ValueError, OSError):
                    failure['rollback_report_valid'] = False
            write_report(target, failure)
            raise
        report['recovery_preflight'] = preflight
        report['encrypted_exercise_elapsed_seconds'] = round(time.monotonic() - started, 2)
        report['exercise_finished_at_utc'] = datetime.now(timezone.utc).isoformat()
        report['backup_age_at_exercise_start_seconds'] = round(
            started_at.timestamp() - (restored / 'postgres.dump').stat().st_mtime, 2)
        report['recovery_point'] = name
        report['backup_age_at_exercise_finish_seconds'] = round(
            datetime.now(timezone.utc).timestamp() - (restored / 'postgres.dump').stat().st_mtime, 2)
        report['encrypted_archive_sha256'] = checksum.split()[0]
        write_report(target, report)
        summary = {key: report[key] for key in ('result', 'application',
            'trusted_https_workflow', 'verified_artifacts', 'restore_elapsed_seconds',
            'encrypted_exercise_elapsed_seconds', 'backup_age_at_exercise_start_seconds')}
        if report.get('inventory_load') is not None:
            summary['inventory_load'] = report['inventory_load']
        summary['image_validation'] = report.get('image_validation')
        summary['migration_validation'] = report.get('migration_validation')
        if args.durable_inventory:
            summary['durable_inventory'] = report['durable_inventory']
        if args.rollback_release:
            summary['release_rollback'] = report['release_rollback']
        print(json.dumps(summary))
        if report['result'] != 'PASS':
            raise RuntimeError('Isolated restore or inventory load did not pass')


if __name__ == '__main__':
    try:
        main()
    except (OSError, ValueError, RuntimeError, subprocess.SubprocessError) as error:
        raise SystemExit(str(error))
