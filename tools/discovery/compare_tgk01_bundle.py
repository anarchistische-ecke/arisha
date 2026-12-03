#!/usr/bin/env python3
"""Reconcile a TGK01 comparison ZIP and an independently declared reference cycle."""
import argparse
from collections import Counter
from datetime import date, datetime, timezone
import hashlib
import json
import os
from pathlib import Path, PurePosixPath
import re
import stat
import tempfile
import unicodedata
from uuid import UUID
import zipfile

from compare_reports import WIDTHS, compare
from tgk01_zip_layout import MAX_CONTENT, MAX_ITEM, MAX_ITEMS, MAX_MANIFEST, MAX_ZIP, inventory, read_member

SHA256 = re.compile(r'[0-9a-f]{64}')
COMMIT = re.compile(r'[0-9a-f]{40}')
ERROR_CODE = re.compile(r'[A-Z][A-Z0-9_]{0,79}')
SETTINGS = ({'report.contract', 'header.contract.label', 'header.scheme.label', 'header.type.label', 'header.serial.label'}
            | {f'report.param{i}' for i in range(11, 18)}
            | {f'header.param{i}.label' for i in range(11, 18)}
            | {f'scheme.{scheme}.{suffix}' for scheme in WIDTHS for suffix in ('header', 'units')})


def sha256(content):
    return hashlib.sha256(content).hexdigest()


def read_bounded(file, limit):
    with file.open('rb') as source:
        raw = source.read(limit + 1)
    if len(raw) > limit:
        raise ValueError('Evidence input exceeds its bound')
    return raw


def json_object(raw):
    def unique(pairs):
        result = {}
        for key, value in pairs:
            if key in result:
                raise ValueError('Duplicate JSON property')
            result[key] = value
        return result

    data = json.loads(raw, object_pairs_hook=unique)
    if not isinstance(data, dict):
        raise ValueError('Expected a JSON object')
    return data


def matches(pattern, value):
    return isinstance(value, str) and pattern.fullmatch(value) is not None


def identifier(value):
    return type(value) is int and -(2**31) <= value < 2**31


def uuid_text(value):
    return isinstance(value, str) and str(UUID(value)) == value


def posix_path(value):
    if (not isinstance(value, str) or not value or '\\' in value or
            any(ord(char) < 32 or ord(char) == 127 for char in value) or
            any(part in ('', '.', '..') for part in value.split('/'))):
        raise ValueError('Invalid reference path')
    return PurePosixPath(value)


def indexed(items):
    if not isinstance(items, list) or not 1 <= len(items) <= MAX_ITEMS:
        raise ValueError('Expected one to 200 selection rows')
    result = {}
    for item in items:
        if not isinstance(item, dict):
            raise ValueError('Invalid selection record')
        key, device = item.get('selectionId'), item.get('externalDeviceId')
        if not identifier(key) or key in result or not identifier(device):
            raise ValueError('Invalid or duplicate selection ID')
        result[key] = item
    return result


def declared_inputs(manifest):
    if manifest.get('schemaVersion') != 1 or manifest.get('kind') != 'TGK01_CYCLE_INPUT':
        raise ValueError('Unknown cycle input format')
    context = manifest['context']
    if not isinstance(context, dict) or context.get('timeZone') != 'Europe/Moscow':
        raise ValueError('Expected the reviewed source time zone')
    dates = [context['periodFrom'], context['periodTo']]
    start, end = (date.fromisoformat(value) for value in dates)
    if dates != [start.isoformat(), end.isoformat()] or start > end:
        raise ValueError('Invalid inclusive reporting period')
    for field in ('sourceSnapshotSha256', 'referenceBuildSha256', 'referenceLogSha256', 'candidateZipSha256', 'candidateInputsSha256'):
        if not matches(SHA256, context.get(field)):
            raise ValueError(f'Invalid {field}')
    if not matches(COMMIT, context.get('referenceCommit')):
        raise ValueError('Invalid reference commit')
    for field in ('candidateRunId', 'candidateProfileId'):
        if not uuid_text(context.get(field)):
            raise ValueError(f'Invalid {field}')
    if ('scheduleId' in context) != ('scheduledFor' in context):
        raise ValueError('Incomplete declared schedule provenance')
    if 'scheduleId' in context:
        scheduled = context['scheduledFor']
        if not (uuid_text(context['scheduleId']) and isinstance(scheduled, str) and scheduled.endswith('Z')
                and datetime.fromisoformat(scheduled[:-1] + '+00:00').tzinfo == timezone.utc):
            raise ValueError('Invalid declared scheduled occurrence')
    settings = manifest['referenceSettings']
    if (not isinstance(settings, dict) or not settings.keys() <= SETTINGS or
            any(not isinstance(value, str) or len(value) > 4096 for value in settings.values())):
        raise ValueError('Expected only recognized effective output settings')

    records, paths = indexed(manifest['items']), set()
    for item in records.values():
        filename = posix_path(item['referenceFilename'])
        if len(filename.parts) != 1 or filename.suffix != '.txt' or item['scheme'] not in WIDTHS:
            raise ValueError('Invalid reference filename or scheme')
        outcome = item['referenceOutcome']
        if outcome == 'FILE':
            path = posix_path(item['referencePath'])
            normalized = unicodedata.normalize('NFC', str(path)).casefold()
            if path.name != str(filename) or normalized in paths or not matches(SHA256, item.get('referenceSha256')):
                raise ValueError('Ambiguous reference path or invalid reference digest')
            if 'candidateErrorCode' in item:
                raise ValueError('File expectations cannot declare an error')
            paths.add(normalized)
        elif outcome == 'ERROR':
            if not matches(ERROR_CODE, item.get('candidateErrorCode')) or 'referencePath' in item or 'referenceSha256' in item:
                raise ValueError('Invalid explicit reference error expectation')
        else:
            raise ValueError('Invalid reference outcome')
    if not paths:
        raise ValueError('Expected at least one independently retained reference report')
    return context, settings, records


def reference_inventory(directory):
    if directory.is_symlink() or not directory.is_dir():
        raise ValueError('Expected a real reference directory')
    files, directories, total, names = {}, 0, 0, set()

    def onerror(error):
        raise error

    for root, subdirectories, filenames in os.walk(directory, followlinks=False, onerror=onerror):
        root = Path(root)
        directories += len(subdirectories)
        if directories > MAX_ITEMS * 2 or any((root/name).is_symlink() for name in subdirectories):
            raise ValueError('Invalid reference directory layout')
        for name in filenames:
            path = root/name
            if path.is_symlink() or not path.is_file():
                raise ValueError('Reference inputs must be ordinary files')
            key = path.relative_to(directory).as_posix()
            normalized = unicodedata.normalize('NFC', str(posix_path(key))).casefold()
            size = path.stat().st_size
            total += size
            if len(files) >= MAX_ITEMS or size > MAX_ITEM or total > MAX_CONTENT or normalized in names:
                raise ValueError('Ambiguous or oversized reference directory')
            files[key] = path
            names.add(normalized)
    return files


def candidate_records(candidate, context, settings, members):
    expected_fields = {'runId': context['candidateRunId'], 'profileId': context['candidateProfileId'],
        'inputsSha256': context['candidateInputsSha256'], 'referenceCommit': context['referenceCommit'],
        'start': context['periodFrom'], 'endInclusive': context['periodTo'], 'mode': 'COMPARISON', 'settings': settings}
    if any(candidate.get(key) != value for key, value in expected_fields.items()):
        raise ValueError('Candidate identity, period or output settings differ from the declared cycle')
    for key in ('scheduleId', 'scheduledFor'):
        if (key in context) != (key in candidate) or candidate.get(key) != context.get(key):
            raise ValueError('Candidate schedule or occurrence differs from the declared cycle')

    records = indexed(candidate['items'])
    paths = {'manifest.json'}
    for key, item in records.items():
        name = posix_path(item['referenceFilename'])
        if len(name.parts) != 1 or name.suffix != '.txt':
            raise ValueError('Invalid candidate reference filename')
        if 'errorCode' in item:
            if not matches(ERROR_CODE, item['errorCode']) or {'archivePath', 'sha256', 'sizeBytes', 'rowCount'} & item.keys():
                raise ValueError('Contradictory candidate item outcome')
        else:
            path = f'items/{key}.txt'
            if (item.get('archivePath') != path or path not in members or
                    type(item.get('sizeBytes')) is not int or item['sizeBytes'] != members[path].file_size or
                    type(item.get('rowCount')) is not int or item['rowCount'] < 0 or not matches(SHA256, item.get('sha256'))):
                raise ValueError('Invalid candidate file metadata')
            paths.add(path)
    if paths != members.keys():
        raise ValueError('Candidate archive contains undeclared members')
    return records


def compare_item(selection, expected, actual, content, references):
    result = {'selectionId': selection}
    if expected is None:
        return dict(result, status='UNDECLARED_SELECTION')
    if actual is None:
        return dict(result, status='MISSING_SELECTION')
    if any(expected[field] != actual[field] for field in ('externalDeviceId', 'referenceFilename')):
        return dict(result, status='IDENTITY_MISMATCH')
    if expected['referenceOutcome'] == 'ERROR':
        return dict(result, status='EXPECTED_ERROR' if actual.get('errorCode') == expected['candidateErrorCode']
                    else 'OUTCOME_MISMATCH', candidateErrorCode=actual.get('errorCode'))
    path = references.get(expected['referencePath'])
    if path is None:
        return dict(result, status='MISSING_REFERENCE_FILE')
    raw = read_bounded(path, MAX_ITEM)
    if sha256(raw) != expected['referenceSha256']:
        raise ValueError('Reference file digest differs from the supplied cycle input')
    if content is None:
        return dict(result, status='OUTCOME_MISMATCH', candidateErrorCode=actual['errorCode'])
    comparison = compare(raw, content, expected['scheme'], expected['referenceFilename'], actual['referenceFilename'])
    if comparison['valid'] and comparison['rows']['actual'] != actual['rowCount']:
        raise ValueError('Candidate row count differs from the manifest')
    status = 'INVALID_REPORT' if not comparison['valid'] else 'MATCH' if comparison['exactFileMatch'] else 'DIFFERENT'
    return dict(result, status=status, comparison=comparison)


def compare_bundle(manifest, reference, candidate):
    context, settings, expected = declared_inputs(manifest)
    references = reference_inventory(reference)
    declared_paths = {item['referencePath'] for item in expected.values() if item['referenceOutcome'] == 'FILE'}
    if candidate.is_symlink() or not candidate.is_file():
        raise ValueError('Expected a real candidate ZIP')
    counts, items = Counter(), []
    with candidate.open('rb') as source:
        digest = hashlib.sha256()
        total = 0
        for chunk in iter(lambda: source.read(65536), b''):
            total += len(chunk)
            if total > MAX_ZIP:
                raise ValueError('Candidate ZIP exceeds its bound')
            digest.update(chunk)
        if digest.hexdigest() != context['candidateZipSha256']:
            raise ValueError('Candidate ZIP digest does not match its receipt')
        source.seek(0)
        with zipfile.ZipFile(source) as archive:
            members = inventory(archive)
            raw_manifest = read_member(archive, members['manifest.json'])
            embedded = json_object(raw_manifest)
            actual = candidate_records(embedded, context, settings, members)
            for selection in sorted(expected.keys() | actual.keys()):
                row = actual.get(selection)
                content = None
                if row is not None and 'archivePath' in row:
                    content = read_member(archive, members[row['archivePath']])
                    if sha256(content) != row['sha256']:
                        raise ValueError('Candidate file digest differs from the embedded manifest')
                item = compare_item(selection, expected.get(selection), row, content, references)
                items.append(item)
                counts[item['status']] += 1

    undeclared = sorted(references.keys() - declared_paths)
    valid = not counts['INVALID_REPORT']
    exact = valid and not undeclared and len(items) == counts['MATCH'] + counts['EXPECTED_ERROR']
    return {'kind': 'UNAPPROVED_TGK01_CYCLE_COMPARISON', 'approved': False, 'sourceTrustVerified': False,
        'valid': valid, 'exactCycleMatch': exact, 'declaredContext': context,
        'configurationSha256': sha256(json.dumps(settings, sort_keys=True, ensure_ascii=False,
                                                separators=(',', ':')).encode('utf-8')),
        'candidateManifestSha256': sha256(raw_manifest), 'statusCounts': dict(counts),
        'unexpectedReferenceFiles': undeclared, 'items': items}


def stream_evidence_hash(path):
    initial = path.lstat()
    if not stat.S_ISREG(initial.st_mode):
        raise ValueError('Expected a regular retained evidence file')
    flags = os.O_RDONLY | getattr(os, 'O_BINARY', 0) | getattr(os, 'O_NOFOLLOW', 0) | getattr(os, 'O_NONBLOCK', 0)
    with os.fdopen(os.open(path, flags), 'rb') as source:
        before = os.fstat(source.fileno())
        if not stat.S_ISREG(before.st_mode) or not os.path.samestat(initial, before):
            raise ValueError('Evidence file identity changed before verification')
        digest = hashlib.sha256()
        total = 0
        for chunk in iter(lambda: source.read(65536), b''):
            total += len(chunk)
            if total > before.st_size:
                raise ValueError('Evidence grew during verification')
            digest.update(chunk)
        after = os.fstat(source.fileno())
        if (total != before.st_size or (after.st_size, after.st_mtime_ns, after.st_ctime_ns)
                != (before.st_size, before.st_mtime_ns, before.st_ctime_ns)):
            raise ValueError('Evidence changed during verification')
    return digest.hexdigest()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('cycle', type=Path)
    parser.add_argument('reference', type=Path)
    parser.add_argument('candidate', type=Path)
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--source-snapshot', type=Path)
    parser.add_argument('--reference-build', type=Path)
    parser.add_argument('--reference-log', type=Path)
    args = parser.parse_args()
    evidence = {key: path for key, path in {
        'sourceSnapshotSha256': args.source_snapshot,
        'referenceBuildSha256': args.reference_build,
        'referenceLogSha256': args.reference_log,
    }.items() if path is not None}
    if evidence and len(evidence) != 3:
        parser.error('Supply --source-snapshot, --reference-build and --reference-log together.')
    try:
        output = args.output.resolve()
        input_paths = {path.resolve() for path in (args.cycle, args.candidate, *evidence.values())}
        if output.is_relative_to(args.reference.resolve()) or output in input_paths:
            parser.error('Output must be separate from the evidence inputs.')
        raw = read_bounded(args.cycle, MAX_MANIFEST)
        result = compare_bundle(json_object(raw), args.reference, args.candidate)
        result['cycleInputSha256'] = sha256(raw)
        if evidence:
            hashes = {key: stream_evidence_hash(path) for key, path in evidence.items()}
            if any(digest != result['declaredContext'][key] for key, digest in hashes.items()):
                raise ValueError('Retained evidence digest differs from its declaration')
            result['retainedEvidenceSha256'] = hashes
        payload = json.dumps(result, ensure_ascii=False, indent=2) + '\n'
        output.parent.mkdir(parents=True, exist_ok=True)
        # The comparison is a new evidence artifact. Do not overwrite another result.
        fd, temporary = tempfile.mkstemp(prefix='.tgk01-evidence-', dir=output.parent)
        try:
            with os.fdopen(fd, 'w', encoding='utf-8') as stream:
                stream.write(payload)
                stream.flush()
                os.fsync(stream.fileno())
            os.link(temporary, output)
        finally:
            os.unlink(temporary)
    except (OSError, ValueError, KeyError, TypeError, RuntimeError, zipfile.BadZipFile):
        parser.error('Invalid, unreadable or already recorded cycle inputs. No comparison was produced.')
    print(json.dumps({key: result[key] for key in ('valid', 'exactCycleMatch', 'statusCounts')}))
    return 2 if not result['valid'] else 0 if result['exactCycleMatch'] else 1


if __name__ == '__main__':
    raise SystemExit(main())
