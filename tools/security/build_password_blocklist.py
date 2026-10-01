#!/usr/bin/env python3
"""Build a pinned offline blocklist from a public newline-delimited UTF-8 corpus."""
import argparse
import hashlib
import json
from pathlib import Path
import re
from urllib.parse import urlsplit

MAX_ENTRIES = 2_000_000


def build(raw, expected_sha256, source_url, source_version):
    if not re.fullmatch('[a-f0-9]{64}', expected_sha256) or hashlib.sha256(raw).hexdigest() != expected_sha256:
        raise ValueError('Public password corpus checksum mismatch')
    url = urlsplit(source_url)
    if url.scheme != 'https' or not url.netloc or url.username or url.password or url.query or url.fragment:
        raise ValueError('Expected a public HTTPS provenance URL without credentials')
    # Delimiters only: do not trim, normalize, case-fold or replace password bytes.
    lines = raw.split(b'\n')
    if lines[-1] == b'': lines.pop()
    if b'\r\n' in raw:
        if any(line and not line.endswith(b'\r') for line in lines):
            raise ValueError('Mixed corpus line endings')
        lines = [line[:-1] if line.endswith(b'\r') else line for line in lines]
    hashes = set()
    empty = eligible = 0
    for line in lines:
        text = line.decode('utf-8', errors='strict')
        if not text:
            empty += 1
            continue
        hashes.add(hashlib.sha256(line).digest())
    if not hashes or len(hashes) > MAX_ENTRIES:
        raise ValueError('Invalid offline password corpus size')
    # Count eligibility from unique plaintext values only at build time; neither
    # plaintext nor individual plaintext examples are written to the application.
    eligible = sum(12 <= len(line.decode('utf-8')) <= 1024 for line in set(lines) if line)
    binary = b''.join(sorted(hashes))
    manifest = {'format': 'sha256-utf8-sorted-v1', 'entryCount': len(hashes),
                'sha256': hashlib.sha256(binary).hexdigest(), 'sourceUrl': source_url,
                'sourceVersion': source_version, 'sourceSha256': expected_sha256,
                'sourceLineCount': len(lines), 'emptyLinesExcluded': empty,
                'duplicateEntriesExcluded': len(lines) - empty - len(hashes),
                'entriesWithinPasswordLengthPolicy': eligible,
                'passwordTransforms': 'none', 'runtimeNetworkAccess': False}
    return binary, manifest


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--source', type=Path, required=True)
    parser.add_argument('--expected-sha256', required=True)
    parser.add_argument('--source-url', required=True)
    parser.add_argument('--source-version', required=True)
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    binary, manifest = build(args.source.read_bytes(), args.expected_sha256, args.source_url, args.source_version)
    args.output.mkdir(parents=True, exist_ok=True)
    (args.output / 'blocked-sha256.bin').write_bytes(binary)
    (args.output / 'manifest.json').write_text(json.dumps(manifest, indent=2, ensure_ascii=False) + '\n')
    print(json.dumps({'entryCount': manifest['entryCount'], 'sha256': manifest['sha256'],
                      'entriesWithinPasswordLengthPolicy': manifest['entriesWithinPasswordLengthPolicy']}))


if __name__ == '__main__':
    main()
