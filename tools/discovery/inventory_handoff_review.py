#!/usr/bin/env python3
"""Prepare/revalidate Linux-only, hash-bound native scope/date review. Never activates."""
import argparse
from collections import Counter
from datetime import datetime, timezone
import hashlib
import json
import os
from pathlib import Path
import re
import sys

ROOT = Path(__file__).resolve().parents[2]
VERSION = 'inventory-native-mapping-review-v1'
GROUPS = ('addresses', 'nodes', 'devices', 'attachments', 'schemes')
POLICY = {
    'mapping': 'inventory-topology-v1',
    'scope': 'COMPLETE_TOPOLOGY_INCLUDING_HIDDEN_EXCLUDED_AND_MULTIPLE_ATTACHMENTS',
    'dates': 'PRESERVE_LOCAL_TIMESTAMP_AND_PROJECT_LOCAL_DATE_WITHOUT_ZONE_CONVERSION',
    'rollback': 'PAUSE_REFRESH_RETAIN_FULL_OWNER_REQUIRE_COMPATIBLE_IMAGE',
    'maxRowsPerGroup': 10000,
}
OPEN_GATES = ['GOVERNED_PRODUCTION_DRIVER', 'FULL_IMAGE_ROLLBACK_EVIDENCE',
              'LEGACY_PROCESS_RETIREMENT', 'SOURCE_INSTALLATION_BINDING', 'LIVE_OUTAGE_RECONCILIATION_LOAD', 'OPERATOR_AUTHORIZATION']
MAX_JSON = 16 * 1024 * 1024


def sha(path):
    result = hashlib.sha256()
    with path.open('rb') as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b''):
            result.update(block)
    return result.hexdigest()


def canonical(value):
    return json.dumps(value, sort_keys=True, separators=(',', ':'), ensure_ascii=False).encode()


def digest(value):
    return hashlib.sha256(canonical(value)).hexdigest()


def require(condition):
    if not condition:
        raise ValueError('Invalid or changed handoff review evidence')


def hash_value(value):
    require(isinstance(value, str) and re.fullmatch('[a-f0-9]{64}', value) is not None)
    return value


def instant(value):
    require(isinstance(value, str))
    parsed = datetime.fromisoformat(value.replace('Z', '+00:00'))
    require(parsed.tzinfo is not None and parsed.utcoffset() is not None)
    require(parsed <= datetime.now(timezone.utc))
    return parsed.astimezone(timezone.utc).isoformat()


def local_file(root, relative):
    # Check lexical paths and every ancestor: resolution alone would accept a
    # symlink pointing to another supposedly immutable evidence file inside root.
    relative = Path(relative)
    require(not relative.is_absolute() and '..' not in relative.parts)
    require(relative.parts and relative.parts[0] == 'artifacts')
    path = root / relative
    for part in [path, *path.parents]:
        if part == root:
            break
        require(not part.is_symlink())
    require(path.is_file() and path.resolve().is_relative_to(root.resolve()))
    return path


def read(path):
    def pairs(items):
        result = {}
        for key, value in items:
            require(key not in result)
            result[key] = value
        return result
    def invalid_constant(value):
        raise ValueError('Nonfinite review input')
    with path.open('rb') as stream:
        data = stream.read(MAX_JSON + 1)
    require(len(data) <= MAX_JSON)
    result = json.loads(data, object_pairs_hook=pairs, parse_constant=invalid_constant)
    require(isinstance(result, dict))
    return result


def number(value):
    require(type(value) is int and 0 <= value <= POLICY['maxRowsPerGroup'])
    return value


def capture(root, directory, expected_fingerprint):
    paths = {name: local_file(root, Path(directory) / name)
             for name in ('evidence.json', 'snapshot.json', 'public-summary.json')}
    evidence, snapshot, summary = [read(paths[name]) for name in paths]
    require(all(evidence.get(key) is False for key in ('capabilityApproved', 'mappingReviewed', 'published')))
    require(all(summary.get(key) is False for key in ('capabilityApproved', 'mappingReviewed', 'published')))
    require(summary.get('mode') == 'capture' and summary.get('evidenceSha256') == sha(paths['evidence.json']))
    require(evidence.get('projectionStatus') == 'MATCHED' and type(evidence.get('snapshotIsolationState')) is int and evidence['snapshotIsolationState'] == 1)
    require(hash_value(evidence.get('projectionFingerprint')) == expected_fingerprint)
    require(snapshot.get('schemaFingerprint') == expected_fingerprint == summary.get('projectionFingerprint'))
    projections = evidence.get('projections')
    require(isinstance(projections, list) and len(projections) == 5)
    require([p.get('index') for p in projections] == list(range(5)))
    require(all(p.get('status') == 'COLLECTED' and p.get('expectedTypesMatched') is True for p in projections))
    require(not any(key in evidence for key in ('connectionFailure', 'projectionFailure', 'dateConversionFailure')))
    observed = evidence.get('capture', {})
    require(observed.get('status') == 'VALIDATED_READ_ONLY' and observed.get('consistentSnapshot') is True)
    require(observed.get('snapshotSha256') == sha(paths['snapshot.json']))
    started, completed = instant(snapshot.get('captureStartedAt')), instant(snapshot.get('captureCompletedAt'))
    require(started <= completed and instant(observed.get('startedAtUtc')) == started
            and instant(observed.get('completedAtUtc')) == completed)
    rows = {}
    counts = {}
    for group in GROUPS:
        values = snapshot.get(group)
        require(isinstance(values, list))
        counts[group] = number(len(values))
        require(type(observed.get('counts', {}).get(group)) is int and observed['counts'][group] == counts[group])
        require(all(isinstance(row, dict) and type(row.get('id')) is int and row['id'] > 0 for row in values))
        rows[group] = {row['id']: row for row in values}
        require(len(rows[group]) == len(values))
    links = Counter()
    for row in rows['attachments'].values():
        require(type(row.get('deviceId')) is int and row['deviceId'] in rows['devices'])
        require(type(row.get('nodeId')) is int and row['nodeId'] in rows['nodes'])
        links[row['deviceId']] += 1
    for group, flag in [('nodes', 'hidden'), ('schemes', 'excluded')]:
        require(all(type(row.get(flag)) is bool for row in rows[group].values()))
    dates = {}
    for table, fields in [('Equip', ('TimeLastChecking', 'TimeNextChecking')),
                          ('MeasureScheme', ('TimeStart', 'TimeEnd'))]:
        source = evidence.get('dateConversions', {}).get(table, {})
        count = number(source.get('rows'))
        dates[table] = {'rows': count, 'fields': {}}
        for field in fields:
            values = source.get('fields', {}).get(field, {})
            checked = {key: number(values.get(key)) for key in
                       ('nullCount', 'matchedLocalDateTimeCount', 'mismatchCount', 'nonMidnightCount')}
            require(checked['mismatchCount'] == 0 and checked['nullCount'] + checked['matchedLocalDateTimeCount'] == count
                    and checked['nonMidnightCount'] <= checked['matchedLocalDateTimeCount'])
            dates[table]['fields'][field] = checked
    # Date checks are a distinct snapshot transaction; never claim atomicity with
    # the topology capture or infer timezone/quality/verification approval.
    facts = {'captureStartedAtUtc': started, 'captureCompletedAtUtc': completed, 'counts': counts,
             'scope': {'unattachedDevices': sum(links[identity] == 0 for identity in rows['devices']),
                       'multipleAttachmentDevices': sum(links[identity] > 1 for identity in rows['devices']),
                       'hiddenNodes': sum(row['hidden'] for row in rows['nodes'].values()),
                       'excludedSchemes': sum(row['excluded'] for row in rows['schemes'].values())},
             'dateConversions': dates}
    return paths, rows, facts, summary


def check_deployment_receipt(receipt, release, image, release_hashes):
    require(receipt.get('version') == 'release-apply-v1'
            and receipt.get('project') == 'vzljot-operations'
            and receipt.get('status') == 'DEPLOYED_VERIFIED'
            and receipt.get('stage') == 'COMPLETE'
            and receipt.get('productionModified') is True
            and receipt.get('migrationContractVerified') is True)
    candidate = receipt.get('candidate')
    runtime = receipt.get('runtime')
    require(isinstance(candidate, dict) and isinstance(runtime, dict))
    app = runtime.get('app')
    files = candidate.get('files')
    source = image.get('source_commit')
    require(isinstance(source, str) and re.fullmatch('[a-f0-9]{40}', source) is not None
            and candidate.get('directory') == str(release) and candidate.get('sourceCommit') == source
            and isinstance(app, dict) and isinstance(files, dict))
    require(receipt.get('finalImageId') == candidate.get('imageId') == app.get('imageId') == image['image_id']
            and all(files.get(name) == value for name, value in release_hashes.items()))


def packet(root, current, previous, release, fingerprint, deployment_receipt=None):
    hash_value(fingerprint)
    require(current != previous)
    paths, rows, facts, summary = capture(root, current, fingerprint)
    before_paths, before, before_facts, before_summary = capture(root, previous, fingerprint)
    require(before_facts['captureCompletedAtUtc'] <= facts['captureStartedAtUtc'])
    release_path = local_file(root, Path(release) / 'release.json')
    image_path = local_file(root, Path(release) / 'image.tar')
    release_hash = sha(release_path)
    image = read(release_path)
    require(sha(release_path) == release_hash)
    require(isinstance(image.get('image_id'), str) and re.fullmatch('sha256:[a-f0-9]{64}', image['image_id']) is not None)
    require(summary.get('imageId') == image['image_id'])
    image_hash = sha(image_path)
    require(image_hash == hash_value(image.get('image_archive_sha256')))
    # A successful PILOT restore and a saved archive establish identity/recovery
    # for PILOT only. They can never prove FULL ownership image compatibility.
    changes = {group: {'added': len(rows[group].keys() - before[group].keys()),
                       'noLongerObserved': len(before[group].keys() - rows[group].keys()),
                       'changed': sum(rows[group][key] != before[group][key] for key in rows[group].keys() & before[group].keys())}
               for group in GROUPS}
    files = list(paths.values()) + list(before_paths.values())
    inputs = {str(path.relative_to(root)): sha(path) for path in files}
    inputs[str(release_path.relative_to(root))] = release_hash
    inputs[str(image_path.relative_to(root))] = image_hash
    sources = {'current': str(current), 'previous': str(previous), 'release': str(release)}
    if deployment_receipt is None:
        require(image.get('status') == 'DEPLOYED_VERIFIED')
    else:
        require(image.get('status') in ('BUILT_VERIFIED_NOT_DEPLOYED', 'DEPLOYED_VERIFIED'))
        receipt_path = local_file(root, deployment_receipt)
        receipt_hash = sha(receipt_path)
        receipt = read(receipt_path)
        require(sha(receipt_path) == receipt_hash)
        check_deployment_receipt(receipt, release, image, {'release.json': release_hash, 'image.tar': image_hash})
        inputs[str(receipt_path.relative_to(root))] = receipt_hash
        sources['deploymentReceipt'] = str(deployment_receipt)
    policy = {**POLICY, 'projectionFingerprint': fingerprint, 'applicationImageSha256': image['image_id'][7:]}
    if 'sourceIdentitySha256' in summary:
        source_identity = hash_value(summary['sourceIdentitySha256'])
        require(before_summary.get('sourceIdentitySha256') == source_identity)
        policy['sourceIdentitySha256'] = source_identity
    require(len(inputs) == (8 if deployment_receipt is None else 9))
    return {'version': VERSION, 'sources': sources,
            'inputHashes': inputs, 'policy': policy, 'policySha256': digest(policy),
            'current': facts, 'previousCaptureCompletedAtUtc': before_facts['captureCompletedAtUtc'],
            'changes': changes, 'imageRecoveryScope': 'PILOT_ONLY_FULL_COMPATIBILITY_UNPROVEN',
            'openGates': list(OPEN_GATES), 'sourceAccessedByReviewTool': False,
            'capabilityApproved': False, 'published': False, 'runtimeActivationAllowed': False}


def revalidate(root, value):
    require(value.get('version') == VERSION)
    sources = value.get('sources')
    base_sources = {'current', 'previous', 'release'}
    require(isinstance(sources, dict) and set(sources) in (base_sources, base_sources | {'deploymentReceipt'}))
    # Recompute the whole packet, rather than accepting operator-edited policy,
    # aggregate facts or open-gate claims with unchanged input hashes.
    expected = packet(root, sources['current'], sources['previous'], sources['release'],
                      value.get('policy', {}).get('projectionFingerprint'), sources.get('deploymentReceipt'))
    require(value == expected)


def template(value, packet_hash):
    return {'version': VERSION, 'packetSha256': packet_hash, 'policySha256': value['policySha256'],
            'decision': 'DEFER', 'reviewer': '', 'reason': '', 'decidedAtUtc': ''}


def validate_decision(root, value, packet_hash, decision):
    revalidate(root, value)
    require(set(decision) == {'version', 'packetSha256', 'policySha256', 'decision', 'reviewer', 'reason', 'decidedAtUtc'})
    require(decision.get('version') == VERSION and decision.get('packetSha256') == packet_hash
            and decision.get('policySha256') == value['policySha256'])
    require(decision.get('decision') in ('APPROVE_SCOPE_AND_DATE_PROJECTION', 'DEFER'))
    for key in ('reviewer', 'reason'):
        require(isinstance(decision.get(key), str) and 0 < len(decision[key].strip()) <= 1000
                and not any(ord(c) < 32 for c in decision[key]))
    instant(decision.get('decidedAtUtc'))
    return {'status': 'REVIEW_RECORD_VALIDATED', 'packetSha256': packet_hash,
            'policySha256': value['policySha256'], 'decision': decision['decision'],
            'reviewerAuthenticated': False, 'openGates': list(OPEN_GATES),
            'capabilityApproved': False, 'published': False, 'runtimeActivationAllowed': False}


def prepare(root, current, previous, release, fingerprint, output, deployment_receipt=None):
    value = packet(root, current, previous, release, fingerprint, deployment_receipt)
    revalidate(root, value)
    require(not output.exists() and not output.is_symlink())
    require(output.resolve().is_relative_to((root / 'artifacts/discovery').resolve()))
    for path in [output.parent, *output.parent.parents]:
        if path == root:
            break
        require(not path.is_symlink())
    output.mkdir(mode=0o700)
    path = output / 'packet.json'
    path.write_bytes(canonical(value) + b'\n')
    path.chmod(0o600)
    decision = template(value, sha(path))
    (output / 'decision-template.json').write_bytes(canonical(decision) + b'\n')
    (output / 'decision-template.json').chmod(0o600)
    return public(value, sha(path))


def public(value, packet_hash):
    return {'status': 'REVIEW_REQUIRED', 'packetSha256': packet_hash, 'policySha256': value['policySha256'],
            'projectionFingerprint': value['policy']['projectionFingerprint'],
            'applicationImageSha256': value['policy']['applicationImageSha256'],
            'current': value['current'], 'changes': value['changes'], 'openGates': ['SCOPE_AND_DATE_REVIEW', *OPEN_GATES],
            'capabilityApproved': False, 'published': False, 'runtimeActivationAllowed': False}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest='command', required=True)
    build = commands.add_parser('prepare')
    for name in ('current', 'previous', 'release', 'fingerprint', 'output'):
        build.add_argument('--' + name, required=True)
    build.add_argument('--deployment-receipt')
    check = commands.add_parser('validate-review')
    check.add_argument('--packet', required=True)
    check.add_argument('--decision', required=True)
    args = parser.parse_args()
    require(sys.platform == 'linux')
    os.umask(0o077)
    if args.command == 'prepare':
        report = prepare(ROOT, args.current, args.previous, args.release, args.fingerprint, ROOT / args.output,
                         args.deployment_receipt)
    else:
        path = local_file(ROOT, args.packet)
        report = validate_decision(ROOT, read(path), sha(path), read(local_file(ROOT, args.decision)))
    print(json.dumps(report, sort_keys=True))


if __name__ == '__main__':
    try:
        main()
    except (OSError, ValueError, KeyError, TypeError, RecursionError, OverflowError):
        raise SystemExit('Handoff review failed; inspect private Linux evidence. No activation performed.')
