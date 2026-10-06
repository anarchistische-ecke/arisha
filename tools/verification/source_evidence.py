"""Bind a full gate to the source bytes it ran and the frontend it built."""
import hashlib
import json
from pathlib import Path
import subprocess


def digest(path):
    value = hashlib.sha256()
    with path.open('rb') as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b''):
            value.update(block)
    return value.hexdigest()


def source_hashes(root):
    names = subprocess.check_output(
        ['git', 'ls-files', '--cached', '--others', '--exclude-standard', '-z'], cwd=root)
    result = {}
    for name in sorted(set(filter(None, names.decode().split('\0')))):
        relative = Path(name)
        if relative.is_absolute() or '..' in relative.parts:
            raise RuntimeError('Unsafe verification source path')
        path = root / relative
        if any(part.is_symlink() for part in (path, *path.parents)):
            raise RuntimeError('Symlinked verification source: ' + name)
        # An intentional pre-gate deletion is absent from the tested source.
        if not path.exists():
            continue
        if not path.is_file():
            raise RuntimeError('Unsupported verification source: ' + name)
        result[name] = digest(path)
    return result


def write_json(path, value):
    path.write_text(json.dumps(value, indent=2, sort_keys=True) + '\n')


def freeze(root, directory):
    hashes = source_hashes(root)
    write_json(directory / 'tested-source-hashes.json', hashes)
    return hashes


def compare(root, directory, initial):
    current = source_hashes(root)
    changed = sorted(name for name in initial.keys() | current.keys()
                     if initial.get(name) != current.get(name))
    write_json(directory / 'workspace-comparison.json',
               {'status': 'CHANGED' if changed else 'MATCH', 'changedDuringGate': changed})
    if changed:
        raise RuntimeError('Source changed during full verification')


def static_files(directory):
    if any(part.is_symlink() for part in (directory, *directory.parents)):
        raise RuntimeError('Symlinked frontend build')
    result = {}
    for path in sorted(directory.rglob('*')):
        if path.is_symlink():
            raise RuntimeError('Symlinked frontend build')
        if path.is_file():
            result[str(path.relative_to(directory))] = digest(path)
    if 'index.html' not in result:
        raise RuntimeError('Frontend build has no index.html')
    return result
