#!/usr/bin/env python3
"""Verify original DDL bytes offline; never execute SQL or infer live approval."""
import argparse
import hashlib
import json
from pathlib import Path

EXPECTED_SHA256 = '0e4b0449dc8b5269efb3167308094293c52bce6b88f139f56dda286da0d7a5e9'
EXPECTED_SIZE = 2881874
EXPECTED_LINES = 36242


def inspect(path):
    digest = hashlib.sha256()
    size = 0
    with path.open('rb') as source:
        prefix = source.read(2)
        digest.update(prefix)
        size += len(prefix)
        for block in iter(lambda: source.read(1024 * 1024), b''):
            digest.update(block)
            size += len(block)
    encoding = 'utf-16' if prefix in (b'\xff\xfe', b'\xfe\xff') else None
    lines = None
    decode_error = False
    if encoding:
        try:
            with path.open('r', encoding=encoding) as source:
                lines = sum(1 for _ in source)
        except UnicodeError:
            decode_error = True
    sha = digest.hexdigest()
    matches = sha == EXPECTED_SHA256 and size == EXPECTED_SIZE and lines == EXPECTED_LINES and not decode_error
    return {
        'artifact': path.name,
        'sha256': sha,
        'sizeBytes': size,
        'encoding': encoding,
        'decodedLines': lines,
        'decodeError': decode_error,
        'expectedSha256': EXPECTED_SHA256,
        'baselineStatus': 'MATCH' if matches else 'MISMATCH',
        'liveInstallationVerified': False,
        'capabilitiesApproved': False,
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('ddl', type=Path)
    args = parser.parse_args()
    try:
        result = inspect(args.ddl)
    except OSError:
        print(json.dumps({'baselineStatus': 'UNREADABLE', 'capabilitiesApproved': False}))
        return 2
    print(json.dumps(result, ensure_ascii=False, indent=2))
    return 0 if result['baselineStatus'] == 'MATCH' else 1


if __name__ == '__main__':
    raise SystemExit(main())
