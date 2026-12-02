#!/usr/bin/env python3
"""Pair two matching reassignment SQL preflight observations without issuing approval."""
import argparse
import hashlib
import json
from pathlib import Path
from uuid import UUID

FORMAT = 'arisha-reassignment-installed-preflight-v1'
SHARED = ('server', 'sourceDatabase', 'ledgerDatabase', 'sourceFork', 'ledgerFork', 'ledgerEpoch', 'absenceMode')
FIELDS = {*SHARED, 'format', 'role', 'login', 'restricted'}


def _validate(record, role):
    if (not isinstance(record, dict) or record.keys() != FIELDS or record['format'] != FORMAT
            or record['role'] != role or record['restricted'] is not True):
        raise ValueError(f'Invalid {role} preflight record')
    for field in ('server', 'sourceDatabase', 'ledgerDatabase', 'login'):
        value = record[field]
        if (not isinstance(value, str) or not value or value != value.strip() or len(value) > 128
                or any(ord(char) < 32 or ord(char) == 127 for char in value)):
            raise ValueError(f'Invalid {role} {field}')
    for field in ('sourceFork', 'ledgerFork', 'ledgerEpoch'):
        value = record[field]
        if not isinstance(value, str) or str(UUID(value)) != value:
            raise ValueError(f'Invalid {role} {field}')
    if (record['sourceDatabase'].casefold() == record['ledgerDatabase'].casefold()
            or record['sourceFork'] == record['ledgerFork']
            or record['absenceMode'] not in ('SETTLED_ABSENT', 'UNPROVEN_ABSENT')):
        raise ValueError(f'Invalid {role} source and ledger pairing')


def pair(writer, recovery):
    _validate(writer, 'WRITER')
    _validate(recovery, 'RECOVERY')
    if writer['login'].casefold() == recovery['login'].casefold():
        raise ValueError('Separate writer and recovery logins are required')
    if any(writer[key] != recovery[key] for key in SHARED):
        raise ValueError('Writer and recovery preflight observations describe different sources')
    return {'format': 'arisha-reassignment-preflight-pair-v1',
            **{key: writer[key] for key in SHARED},
            'writerLogin': writer['login'], 'recoveryLogin': recovery['login']}


def read_record(path):
    def unique_fields(items):
        fields = dict(items)
        if len(fields) != len(items):
            raise ValueError('Duplicate preflight field')
        return fields

    with path.open('rb') as stream:
        raw = stream.read(16_385)
    if len(raw) > 16_384:
        raise ValueError('Preflight record exceeds 16 KiB')
    return json.loads(raw, object_pairs_hook=unique_fields), hashlib.sha256(raw).hexdigest()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--writer', required=True, type=Path)
    parser.add_argument('--recovery', required=True, type=Path)
    args = parser.parse_args()
    try:
        writer, writer_hash = read_record(args.writer)
        recovery, recovery_hash = read_record(args.recovery)
        summary = pair(writer, recovery)
        summary.update(writerEvidenceSha256=writer_hash, recoveryEvidenceSha256=recovery_hash)
        print(json.dumps(summary, indent=2))
    except (OSError, ValueError) as error:
        parser.exit(1, f'{error}\n')


if __name__ == '__main__':
    main()
