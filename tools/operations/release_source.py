#!/usr/bin/env python3
"""Prepare committed source and full-gate evidence for a Linux image build.

This prepares code/evidence only. It cannot deploy or authorize native activation.
Saved application images and real recovery material remain on the Linux host.
"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import tarfile
import tempfile

ROOT = Path(__file__).resolve().parents[2]


def sha(path):
    value = hashlib.sha256()
    with path.open('rb') as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b''):
            value.update(block)
    return value.hexdigest()


def confined(root, path):
    path = Path(path)
    if not path.is_absolute():
        path = root / path
    if '..' in path.parts or not path.is_relative_to(root):
        raise ValueError('Release path escapes repository')
    if any(part.is_symlink() for part in (path, *path.parents)):
        raise ValueError('Symlinked release path')
    return path


def hash_map(path):
    value = json.loads(path.read_text())
    if not isinstance(value, dict) or not value:
        raise ValueError('Missing evidence hashes')
    for name, digest in value.items():
        relative = Path(name)
        if relative.is_absolute() or '..' in relative.parts or not relative.parts or not re.fullmatch(r'[a-f0-9]{64}', str(digest)):
            raise ValueError('Invalid evidence hash entry')
    return value


def evidence_files(directory):
    result = {}
    for path in directory.rglob('*'):
        if path.is_symlink():
            raise ValueError('Symlinked verification evidence')
        if path.is_file():
            result[str(path.relative_to(directory))] = sha(path)
    return result


def prepare(root, commit, verification, output):
    root = Path(root).resolve()
    verification = confined(root, verification)
    output = confined(root, output)
    if not verification.is_relative_to(root / 'artifacts/verification') or not verification.is_dir():
        raise ValueError('Expected retained full-gate directory')
    if not any(output.is_relative_to(root / name) for name in ('artifacts/releases', 'artifacts/deployment')):
        raise ValueError('Expected a release artifact directory')
    if output.exists():
        raise ValueError('Release output already exists')
    if not re.fullmatch(r'[a-f0-9]{40}', commit):
        raise ValueError('Pin an exact source commit')
    if commit not in subprocess.check_output(['git', 'rev-list', '--all'], cwd=root, text=True).splitlines():
        raise ValueError('Source commit is not retained by repository refs')
    retained_evidence = evidence_files(verification)
    success = (verification / 'SUCCESS.txt').read_text()
    if not re.fullmatch(r'Backend: [1-9][0-9]* tests, zero skips\. All verification stages passed\.\n', success):
        raise ValueError('Full gate did not pass')
    comparison = json.loads((verification / 'workspace-comparison.json').read_text())
    if comparison != {'status': 'MATCH', 'changedDuringGate': []}:
        raise ValueError('Full gate source did not match')
    tested = hash_map(verification / 'tested-source-hashes.json')
    static = hash_map(verification / 'expected-static.json')
    if 'index.html' not in static:
        raise ValueError('Static evidence has no entrypoint')
    tree = subprocess.check_output(['git', 'ls-tree', '-rz', commit], cwd=root).decode().split('\0')
    expected = set()
    for row in filter(None, tree):
        metadata, name = row.split('\t', 1)
        mode, kind, _ = metadata.split()
        if mode not in ('100644', '100755') or kind != 'blob':
            raise ValueError('Unsupported linked source member')
        expected.add(name)
    output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix='.release-source-', dir=output.parent) as temporary:
        stage = Path(temporary)
        archive = stage / 'source.tar.gz'
        subprocess.run(['git', 'archive', '--format=tar.gz', '-o', str(archive), commit], cwd=root, check=True)
        actual = {}
        with tarfile.open(archive, 'r:gz') as tar:
            for member in tar.getmembers():
                name = Path(member.name)
                if name.is_absolute() or '..' in name.parts or not (member.isfile() or member.isdir()):
                    raise ValueError('Unsafe source archive member')
                if member.isfile():
                    if member.name in actual:
                        raise ValueError('Duplicate source archive member')
                    digest = hashlib.sha256()
                    with tar.extractfile(member) as stream:
                        for block in iter(lambda: stream.read(1024 * 1024), b''):
                            digest.update(block)
                    actual[member.name] = digest.hexdigest()
        if set(actual) != expected or set(actual) != set(tested) or any(tested.get(name) != digest for name, digest in actual.items()):
            raise ValueError('Committed source differs from full gate')
        subprocess.run(['git', 'bundle', 'create', str(stage / 'source.bundle'), '--all'], cwd=root, check=True)
        with tarfile.open(stage / 'verification.tar.gz', 'w:gz') as tar:
            tar.add(verification, arcname=verification.name)
        shutil.copyfile(verification / 'expected-static.json', stage / 'expected-static.json')
        if evidence_files(verification) != retained_evidence:
            raise ValueError('Verification evidence changed during preparation')
        manifest = {'version': 'release-source-v1', 'source_commit': commit,
                    'verification': verification.name, 'nativeActivationAllowed': False,
                    'verifiedSourceFiles': len(actual), 'verifiedStaticFiles': len(static)}
        for name in ('source.tar.gz', 'source.bundle', 'verification.tar.gz', 'expected-static.json'):
            manifest[name.replace('.', '_') + '_sha256'] = sha(stage / name)
        (stage / 'source-manifest.json').write_text(json.dumps(manifest, indent=2) + '\n')
        # Reserve the destination without replacing even an empty existing directory.
        output.mkdir(mode=0o700)
        try:
            for path in stage.iterdir():
                os.rename(path, output / path.name)
        except BaseException:
            shutil.rmtree(output)
            raise
    return manifest


def main():
    os.umask(0o077)
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--source-commit', required=True)
    parser.add_argument('--verification', type=Path, required=True)
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    print(json.dumps(prepare(ROOT, args.source_commit, args.verification, args.output)))


if __name__ == '__main__':
    main()
