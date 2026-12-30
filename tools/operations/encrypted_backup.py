#!/usr/bin/env python3
"""Daily Linux-local encrypted recovery with bounded retention and no Mac transfer."""
import argparse
from datetime import datetime, timedelta, timezone
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import stat
import subprocess
import sys
import tempfile
from backup import (ROOT, COMPOSE, capture, configuration_inputs, exclusive_backup_lock,
                    file_sha256, public_status_size)
from owned_process import install_termination_handler
from recovery_preflight import manifest_bytes, unique_object

STAMP = re.compile(r'^\d{8}T\d{6}\.\d{6}Z\.tar\.gz\.age$')
HISTORY_LIMIT = 32
MAX_POINTER_BYTES = 64 * 1024


def previous_captures(path, new_archive):
    """Carry forward only bounded, well-formed receipts. They never drive pruning."""
    def opener(name, flags):
        return os.open(name, flags | os.O_NOFOLLOW | os.O_NONBLOCK)

    try:
        with open(path, 'rb', opener=opener) as stream:
            if not stat.S_ISREG(os.fstat(stream.fileno()).st_mode):
                raise ValueError
            raw = stream.read(MAX_POINTER_BYTES + 1)
        if len(raw) > MAX_POINTER_BYTES:
            raise ValueError
        pointer = json.loads(raw, object_pairs_hook=unique_object)
        if not isinstance(pointer, dict) or pointer.get('status') != 'VERIFIED_LOCAL':
            raise ValueError
        if 'verifiedCaptures' not in pointer:  # Legacy pointer. Never infer old receipts.
            return []
        rows = pointer['verifiedCaptures']
        if not isinstance(rows, list) or not 1 <= len(rows) <= HISTORY_LIMIT:
            raise ValueError
        newer = new_archive
        for row in rows:
            if (not isinstance(row, dict) or set(row) != {'archive', 'finishedAtUtc', 'image', 'sha256'}
                    or not all(isinstance(value, str) for value in row.values())
                    or not STAMP.fullmatch(row['archive']) or row['archive'] >= newer
                    or not re.fullmatch(r'sha256:[a-f0-9]{64}', row['image'])
                    or not re.fullmatch(r'[a-f0-9]{64}', row['sha256'])):
                raise ValueError
            datetime.strptime(row['archive'], '%Y%m%dT%H%M%S.%fZ.tar.gz.age')
            finished = datetime.fromisoformat(row['finishedAtUtc'])
            if finished.tzinfo != timezone.utc or finished.isoformat() != row['finishedAtUtc']:
                raise ValueError
            newer = row['archive']
        if any(pointer.get(key) != rows[0][key] for key in ('archive', 'finishedAtUtc')):
            raise ValueError
        return rows
    except FileNotFoundError:
        return []
    except (OSError, ValueError, RecursionError, OverflowError):
        print('Warning: invalid backup history, starting fresh.', file=sys.stderr)
        return []


def retention_plan(destination, keep, max_bytes, now=None):
    """Only select complete, checksum-verified archives owned by this job."""
    if keep < 1 or max_bytes < 1:
        raise ValueError('Retention must preserve at least one backup')
    now = now or datetime.now(timezone.utc)
    archives = sorted((p for p in destination.glob('*.age') if STAMP.fullmatch(p.name)), reverse=True)
    for path in archives:
        checksum = path.with_suffix(path.suffix + '.sha256')
        if path.is_symlink() or not path.is_file() or not checksum.is_file():
            raise RuntimeError('Incomplete backup; refusing automatic retention')
        if checksum.read_text().strip() != file_sha256(path) + '  ' + path.name:
            raise RuntimeError('Backup integrity failure; refusing automatic retention')
    if archives and archives[0].stat().st_size > max_bytes:
        raise RuntimeError('Newest archive exceeds storage cap; last recovery point preserved')
    retained, removed, size = [], [], 0
    for path in archives:
        captured = datetime.strptime(path.name.removesuffix('.tar.gz.age'), '%Y%m%dT%H%M%S.%fZ').replace(tzinfo=timezone.utc)
        if retained and (len(retained) >= keep or captured < now - timedelta(days=keep)
                         or size + path.stat().st_size > max_bytes):
            removed.append(path)
        else:
            retained.append(path)
            size += path.stat().st_size
    return retained, removed


def delete_archives(removed):
    for path in removed:
        path.unlink()
        path.with_suffix(path.suffix + '.sha256').unlink()


def prune(destination, keep, max_bytes):
    retained, removed = retention_plan(destination, keep, max_bytes)
    delete_archives(removed)
    return retained, removed


def sync_path(path):
    descriptor = os.open(path, os.O_RDONLY)
    try:
        os.fsync(descriptor)
    finally:
        os.close(descriptor)


def publish_latest(destination, status):
    with tempfile.NamedTemporaryFile(mode='w', dir=destination, prefix='.latest-', suffix='.tmp',
                                     delete=False) as output:
        temporary = Path(output.name)
        try:
            json.dump(status, output, indent=2)
            output.write('\n')
            output.flush()
            os.fsync(output.fileno())
            os.replace(temporary, destination / 'latest.json')
            sync_path(destination)
        finally:
            temporary.unlink(missing_ok=True)


def cleanup_staging(root, now=None):
    """Recover leftovers from interrupted jobs under the shared backup lock."""
    cutoff = (now or datetime.now(timezone.utc)).timestamp() - 86400
    pattern = re.compile(r'^\d{8}T\d{6}\.\d{6}Z(?:\.tar\.gz|\.tar\.partial)?$')
    for path in root.iterdir():
        if pattern.fullmatch(path.name) and not path.is_symlink() and path.stat().st_mtime < cutoff:
            if path.is_dir():
                shutil.rmtree(path)
            else:
                path.unlink()
    for path in (root / 'encrypted').glob('*.partial'):
        if re.fullmatch(r'\d{8}T\d{6}\.\d{6}Z\.tar\.gz\.partial', path.name) and path.stat().st_mtime < cutoff:
            path.unlink()


def ensure_space(max_bytes):
    # Reserve for dump, copied artifacts/config, compressed and encrypted staging.
    _, configuration = configuration_inputs(ROOT)
    status_history = public_status_size(ROOT)
    database = int(subprocess.check_output([*COMPOSE, 'exec', '-T', 'postgres', 'psql', '-X', '-At',
                   '-U', 'vzljot_app', '-d', 'vzljot_operations', '-c', 'SELECT pg_database_size(current_database())'], text=True))
    sizes = []
    for service, path in [('app', '/app/artifacts'), ('proxy', '/data')]:
        sizes.append(int(subprocess.check_output([*COMPOSE, 'exec', '-T', service, 'du', '-sk', path], text=True).split()[0]) * 1024)
    estimate = database + sum(sizes) + configuration + status_history + 16 * 1024 * 1024
    if estimate > max_bytes:
        raise RuntimeError('Source size exceeds backup storage budget; increase the reviewed limit')
    if shutil.disk_usage(ROOT).free < 1024 ** 3 + 4 * estimate:
        raise RuntimeError('Insufficient free space for safe staging plus 1 GiB reserve')
    return {'configurationBytes': configuration, 'statusHistoryUpperBytes': status_history,
            'databaseBytes': database, 'artifactBytes': sizes[0], 'proxyDataBytes': sizes[1],
            'sourceEstimateBytes': estimate, 'requiredFreeBytes': 1024 ** 3 + 4 * estimate}


def verify_encryption(age, identity, encrypted, expected):
    # Stream decryption to a hash, never another plaintext copy on disk.
    process = subprocess.Popen([age, '--decrypt', '--identity', str(identity), str(encrypted)], stdout=subprocess.PIPE)
    try:
        digest = hashlib.sha256()
        for chunk in iter(lambda: process.stdout.read(1024 * 1024), b''):
            digest.update(chunk)
        if process.wait() != 0 or digest.hexdigest() != expected:
            raise RuntimeError('Encrypted recovery verification failed')
    finally:
        process.stdout.close()
        if process.poll() is None:
            process.kill()
            process.wait()


def main():
    install_termination_handler()
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--age', required=True)
    parser.add_argument('--recipient-file', required=True, type=Path)
    parser.add_argument('--identity-file', required=True, type=Path)
    parser.add_argument('--keep', type=int, default=7, help='Maximum daily copies and age in days')
    parser.add_argument('--max-bytes', type=int, default=15_000_000_000)
    args = parser.parse_args()
    if not sys.platform.startswith('linux'):
        raise ValueError('Real encrypted recovery material must remain on Linux')
    os.umask(0o077)
    destination = ROOT / 'backups/encrypted'
    destination.mkdir(parents=True, exist_ok=True, mode=0o700)
    with exclusive_backup_lock(ROOT):
        if not args.identity_file.is_file():
            raise RuntimeError('Server recovery identity is missing')
        cleanup_staging(ROOT / 'backups')
        retention_plan(destination, args.keep, args.max_bytes)
        ensure_space(args.max_bytes)
        directory = ROOT / 'backups' / datetime.now(timezone.utc).strftime('%Y%m%dT%H%M%S.%fZ')
        archive = directory.parent / (directory.name + '.tar.gz')
        target = destination / (archive.name + '.age')
        partial = target.with_suffix('.partial')
        try:
            capture(directory)
            image = manifest_bytes((directory / 'manifest.json').read_bytes())['image']
            subprocess.run([args.age, '--encrypt', '--recipients-file', str(args.recipient_file),
                            '--output', str(partial), str(archive)], check=True)
            if partial.stat().st_size > args.max_bytes:
                raise RuntimeError('New encrypted backup exceeds storage limit')
            verify_encryption(args.age, args.identity_file, partial, file_sha256(archive))
            encrypted_digest = file_sha256(partial)
            checksum = target.with_suffix(target.suffix + '.sha256')
            with checksum.open('x') as checksum_stream:
                checksum_stream.write(encrypted_digest + '  ' + target.name + '\n')
            partial.rename(target)
            sync_path(target)
            sync_path(checksum)
            sync_path(destination)
            retained, removed = retention_plan(destination, args.keep, args.max_bytes)
            if not retained or retained[0] != target:
                raise RuntimeError('New backup is not the newest retained recovery point')
            status = {'status': 'VERIFIED_LOCAL', 'archive': target.name,
                      'finishedAtUtc': datetime.now(timezone.utc).isoformat(), 'offServerConfirmed': False,
                      'retained': len(retained), 'deleted': len(removed), 'maxBytes': args.max_bytes,
                      'keepDays': args.keep, 'retainedBytes': sum(p.stat().st_size for p in retained)}
            receipt = {'archive': target.name, 'finishedAtUtc': status['finishedAtUtc'],
                       'image': image, 'sha256': encrypted_digest}
            history = previous_captures(destination / 'latest.json', target.name)
            # Keep the previous pointer usable until the new archive and pointer are durable.
            publish_latest(destination, dict(status, verifiedCaptures=[receipt] + history[:HISTORY_LIMIT - 1]))
            delete_archives(removed)
            print(json.dumps(status))
        finally:
            partial.unlink(missing_ok=True)
            archive.unlink(missing_ok=True)
            archive.with_suffix('.partial').unlink(missing_ok=True)
            if directory.exists():
                shutil.rmtree(directory)


if __name__ == '__main__':
    main()
