#!/usr/bin/env python3
"""Standalone Linux launcher copied into each private recovery bundle."""
import argparse
import hashlib
import json
from itertools import chain
import os
from pathlib import Path, PurePosixPath
import re
import shutil
import stat
import sys
import tarfile
import tempfile

MAX_METADATA = 16 * 1024 * 1024


def sha(path):
    digest = hashlib.sha256()
    with path.open('rb') as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b''):
            digest.update(block)
    return digest.hexdigest()


def private_path(path):
    path = Path(path).absolute()
    if any(part.is_symlink() for part in (path, *path.parents)):
        raise ValueError('Recovery bundle path contains a link')
    return path


def unique_object(pairs):
    result = {}
    for key, value in pairs:
        if key in result:
            raise ValueError('Duplicate recovery bundle metadata key')
        result[key] = value
    return result


def verify_files(directory):
    directory = private_path(directory)
    metadata = directory / 'bundle.json'
    if not metadata.is_file() or metadata.is_symlink() or metadata.stat().st_size > MAX_METADATA:
        raise ValueError('Recovery bundle metadata is missing or exceeds bounds')
    manifest = json.loads(metadata.read_bytes(), object_pairs_hook=unique_object)
    if (not isinstance(manifest, dict) or manifest.get('version') != 'recovery-bundle-v1'
            or manifest.get('status') != 'PACKAGED_VERIFIED_NOT_EXERCISED'
            or manifest.get('nativeActivationAllowed') is not False):
        raise ValueError('Unsupported recovery bundle status/version/activation scope')
    files = manifest.get('files')
    if not isinstance(files, dict) or not files or len(files) > 1000 or 'bundle.json' in files:
        raise ValueError('Invalid recovery bundle file manifest')
    for name, entry in files.items():
        if not isinstance(name, str):
            raise ValueError('Invalid recovery bundle member path')
        path = PurePosixPath(name)
        if (path.is_absolute() or '..' in path.parts or str(path) != name or name == '.'
                or '\\' in name or len(path.parts) > 16):
            raise ValueError('Invalid recovery bundle member path')
        if (not isinstance(entry, dict) or set(entry) != {'sha256', 'bytes', 'executable'}
                or not re.fullmatch(r'[a-f0-9]{64}', str(entry['sha256']))
                or type(entry['bytes']) is not int or not 0 <= entry['bytes'] <= 32 * 1024**3
                or type(entry['executable']) is not bool):
            raise ValueError('Invalid recovery bundle member metadata')
    found = set()
    for count, path in enumerate(chain([directory], directory.rglob('*'))):
        mode = path.lstat().st_mode
        if count > 2000 or not (stat.S_ISREG(mode) or stat.S_ISDIR(mode)) or mode & 0o077:
            raise ValueError('Recovery bundle must contain private regular files/directories only')
        if stat.S_ISREG(mode):
            name = path.relative_to(directory).as_posix();found.add(name)
            if name != 'bundle.json':
                entry = files.get(name)
                if (entry is None or entry['bytes'] != path.stat().st_size or entry['sha256'] != sha(path)
                        or entry['executable'] != bool(mode & 0o100)):
                    raise ValueError('Recovery bundle member differs: ' + name)
    if found != set(files) | {'bundle.json'}:
        raise ValueError('Recovery bundle members differ from manifest')
    return manifest


def extract_source(archive_path, directory):
    with tarfile.open(archive_path) as archive:
        seen = set();total = 0
        for member in archive:
            name = member.name.rstrip('/') if member.isdir() else member.name
            path = PurePosixPath(name)
            if (path.is_absolute() or '..' in path.parts or str(path) != name or name == '.'
                    or '\\' in name or name in seen or not (member.isfile() or member.isdir())):
                raise ValueError('Unsafe recovery tools source member')
            seen.add(name);total += member.size
            if len(seen) > 20_000 or total > 2 * 1024**3 or member.size < 0:
                raise ValueError('Recovery tools source exceeds bounds')
        files = {member.name for member in archive.getmembers() if member.isfile()}
        if any(str(parent) in files for name in seen for parent in PurePosixPath(name).parents):
            raise ValueError('Recovery tools source file/directory conflict')
        for member in archive.getmembers():
            target = directory / member.name
            if member.isdir():
                target.mkdir(parents=True, exist_ok=True, mode=0o700)
            else:
                target.parent.mkdir(parents=True, exist_ok=True, mode=0o700)
                with archive.extractfile(member) as stream, target.open('xb') as output:
                    shutil.copyfileobj(stream, output, 1024 * 1024)
                target.chmod(0o700 if member.mode & 0o111 else 0o600)


def main():
    if not sys.platform.startswith('linux'):
        raise ValueError('Recovery bundles and runtime images must remain on Linux')
    os.umask(0o077)
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--bundle', type=Path, default=Path(__file__).absolute().parent)
    parser.add_argument('--operation', choices=('exercise', 'prepare-install', 'apply-install'), default='exercise')
    parser.add_argument('--identity-file', type=Path)
    parser.add_argument('--output', type=Path, help='Fresh Linux directory for the exercise report/log')
    parser.add_argument('--target', type=Path, help='Fresh Linux installation root, or its prepared plan for apply')
    parser.add_argument('--recipient-file', type=Path)
    parser.add_argument('--bind-ip')
    args = parser.parse_args()
    if args.operation == 'exercise' and (args.identity_file is None or args.output is None):
        parser.error('exercise requires --identity-file and --output')
    if args.operation == 'prepare-install' and any(value is None for value in (args.identity_file, args.recipient_file, args.target, args.bind_ip)):
        parser.error('prepare-install requires --identity-file, --recipient-file, --target and --bind-ip')
    if args.operation == 'apply-install' and args.target is None:
        parser.error('apply-install requires --target')
    directory = private_path(args.bundle)
    verify_files(directory)
    with tempfile.TemporaryDirectory(prefix='.recovery-tools-', dir=directory.parent) as temporary:
        source = Path(temporary)
        extract_source(directory / 'source/source.tar.gz', source)
        operations = source / 'tools/operations'
        if not (operations / 'recovery_bundle.py').is_file():
            raise ValueError('Bundle has no tested recovery runner')
        sys.path.insert(0, str(operations))
        from owned_process import install_termination_handler, run_owned
        install_termination_handler()
        if args.operation == 'exercise':
            command = [sys.executable, str(operations / 'recovery_bundle.py'), 'exercise',
                       '--bundle', str(directory), '--identity-file', str(args.identity_file.absolute()),
                       '--output', str(args.output.absolute())]
        else:
            command = [sys.executable, str(operations / 'recovery_install.py'),
                       'prepare' if args.operation == 'prepare-install' else 'apply', '--target', str(args.target.absolute())]
            if args.operation == 'prepare-install':
                command += ['--bundle', str(directory), '--identity-file', str(args.identity_file.absolute()),
                            '--recipient-file', str(args.recipient_file.absolute()), '--bind-ip', args.bind_ip]
        run_owned(command, timeout=3600)


if __name__ == '__main__':
    main()
