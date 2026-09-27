#!/usr/bin/env python3
"""Reconcile complete flat TGK01 output directories against an explicit file manifest."""
import argparse
from collections import Counter
from datetime import date
import hashlib
import json
from pathlib import Path
import unicodedata
from compare_reports import WIDTHS, compare


def collision_key(name):
    return unicodedata.normalize('NFC', name).casefold()


def validate_manifest(manifest):
    if manifest.get('schemaVersion') != 1:
        raise ValueError('Expected manifest schemaVersion 1')
    files = manifest.get('files')
    if not isinstance(files, list) or not files:
        raise ValueError('Manifest must declare at least one expected report')
    names, aliases = {}, set()
    for item in files:
        name = item.get('name')
        if (not isinstance(name, str) or not name or name in ('.', '..') or
                any(c in name for c in '/\\\x00') or any(ord(c) < 32 for c in name)):
            raise ValueError('Expected a plain filename without path or control characters')
        if collision_key(name) in aliases:
            raise ValueError('Duplicate or case/Unicode-equivalent manifest filename')
        if item.get('scheme') not in WIDTHS:
            raise ValueError('Unsupported report scheme in manifest')
        names[name] = item['scheme']
        aliases.add(collision_key(name))
    context = manifest.get('context', {})
    required = ('periodFrom', 'periodTo', 'timeZone', 'sourceSnapshotSha256',
                'referenceGeneratorVersion', 'candidateGeneratorVersion', 'configurationSha256')
    if any(not isinstance(context.get(k), str) or not context[k].strip() for k in required):
        raise ValueError('Incomplete declared run context')
    if date.fromisoformat(context['periodFrom']) > date.fromisoformat(context['periodTo']):
        raise ValueError('Reversed declared period')
    if context['timeZone'] != 'Europe/Moscow':
        raise ValueError('Expected owner-confirmed Europe/Moscow timezone')
    for key in ('sourceSnapshotSha256', 'configurationSha256'):
        value = context[key]
        if len(value) != 64 or any(c not in '0123456789abcdef' for c in value):
            raise ValueError('Expected lowercase SHA-256 in declared context')
    return names


def inventory(directory):
    if directory.is_symlink() or not directory.is_dir():
        raise ValueError('Expected a real report directory')
    files, aliases = {}, set()
    for path in sorted(directory.iterdir()):
        if path.is_symlink() or not path.is_file():
            raise ValueError('Report directories must contain regular files only')
        key = collision_key(path.name)
        if key in aliases:
            raise ValueError('Case/Unicode-equivalent filenames in report directory')
        files[path.name] = path
        aliases.add(key)
    return files


def compare_run(manifest, reference, candidate):
    declared = validate_manifest(manifest)
    sources = {'expected': inventory(reference), 'actual': inventory(candidate)}
    items, counts = [], Counter()
    for name in sorted(set(declared) | sources['expected'].keys() | sources['actual'].keys()):
        raw, hashes, read_errors = {}, {}, []
        for side, files in sources.items():
            if name in files:
                try:
                    raw[side] = files[name].read_bytes()
                    hashes[side] = hashlib.sha256(raw[side]).hexdigest()
                except OSError:
                    read_errors.append(side)
        item = {'name': name, 'sha256': hashes}
        if read_errors:
            item.update(status='READ_ERROR', sides=read_errors)
        elif name not in declared:
            item.update(status='UNDECLARED_FILE', sides=[side for side in sources if name in sources[side]])
        elif len(raw) != 2:
            item.update(status='MISSING_FILE', missingSides=[side for side in sources if side not in raw])
        else:
            detail = compare(raw['expected'], raw['actual'], declared[name], name, name)
            item.update(status='INVALID_REPORT' if not detail['valid'] else 'MATCH' if detail['exactFileMatch'] else 'DIFFERENT',
                        comparison=detail)
        counts[item['status']] += 1
        items.append(item)
    valid = not (counts['READ_ERROR'] or counts['INVALID_REPORT'])
    return {'kind': 'UNAPPROVED_REPORT_RUN_COMPARISON', 'approved': False, 'sourceTrustVerified': False,
            'declaredContext': manifest['context'], 'valid': valid,
            'exactRunMatch': valid and counts['MATCH'] == len(declared) and len(items) == len(declared),
            'declaredReports': len(declared), 'statusCounts': dict(counts), 'items': items}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('manifest', type=Path)
    parser.add_argument('reference', type=Path)
    parser.add_argument('candidate', type=Path)
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    output = args.output.resolve()
    if (output == args.manifest.resolve() or
            any(output.is_relative_to(p.resolve()) for p in (args.reference, args.candidate))):
        parser.error('Output must be outside both report directories and must not overwrite the manifest')
    try:
        manifest_bytes = args.manifest.read_bytes()
        result = compare_run(json.loads(manifest_bytes), args.reference, args.candidate)
    except (OSError, ValueError, TypeError, AttributeError):
        parser.error('Invalid or unreadable manifest/report directory; no comparison produced')
    result['manifestSha256'] = hashlib.sha256(manifest_bytes).hexdigest()
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(result, ensure_ascii=False, indent=2)+'\n')
    print(json.dumps({k: result[k] for k in ('valid', 'exactRunMatch', 'declaredReports', 'statusCounts')}))
    return 2 if not result['valid'] else 0 if result['exactRunMatch'] else 1


if __name__ == '__main__':
    raise SystemExit(main())
