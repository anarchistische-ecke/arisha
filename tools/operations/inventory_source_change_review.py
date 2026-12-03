#!/usr/bin/env python3
"""Prepare and verify private inventory review evidence for two retained releases."""
import argparse
from datetime import datetime, timezone
import json
import os
from pathlib import Path
import re
import subprocess

from inventory_image_upgrade import protected_sources
from recovery_bundle import linux, local_engine, regular
import release_preflight as preflight
from release_prepare import read, recovery_point, restored_evidence, timestamp
from release_source import confined, sha


DECISION_VERSION = 'inventory-protected-source-decision-v1'


def subject_sources(root, subject, *, legacy):
    directory = root / subject['directory']
    _, _, files = preflight.source(directory, legacy=legacy)
    for name in ('release.json', 'source-manifest.json', 'source.tar.gz'):
        if sha(regular(directory / name)) != subject['files'][name]:
            raise ValueError('Retained review source changed during inspection')
    return protected_sources(files)


def build_packet(root, candidate, fallback, report, point_name, *, now, approved_point=None):
    report = confined(root, report)
    if not report.is_relative_to(root / 'artifacts/releases'):
        raise ValueError('Expected retained compatibility evidence under artifacts/releases')
    report_hash = sha(regular(report))

    subjects = {'candidate': preflight.release(root, candidate, candidate=True),
                'fallback': preflight.release(root, fallback)}
    proposed, previous = subjects['candidate'], subjects['fallback']
    if proposed['imageId'] == previous['imageId'] or proposed['architecture'] != previous['architecture']:
        raise ValueError('Inventory review requires distinct releases of the same architecture')
    before = subject_sources(root, previous, legacy=True)
    after = subject_sources(root, proposed, legacy=False)
    changes = [{'path': name, 'beforeSha256': before.get(name), 'afterSha256': after.get(name)}
               for name in sorted(before.keys() | after.keys()) if before.get(name) != after.get(name)]
    if not changes:
        raise ValueError('The retained releases have no protected inventory source changes')

    point = recovery_point(root, point_name) if approved_point is None else approved_point
    proof = restored_evidence(root, report, point, {'releases': subjects}, upgrade=True, now=now())
    if proof['sha256'] != report_hash or sha(regular(report)) != report_hash:
        raise ValueError('Compatibility evidence changed during inventory review preparation')

    packet = {
        'version': 'inventory-protected-source-review-v1',
        'status': 'OWNER_REVIEW_REQUIRED',
        'candidate': proposed,
        'fallback': previous,
        'protectedChanges': changes,
        'isolatedCompatibility': {
            'scope': 'ISOLATED_UPGRADED_DATABASE',
            'evidencePath': proof['path'],
            'evidenceSha256': report_hash,
            'recoveryPoint': point,
            'baselineSchemaSha256': preflight.digest(proof['schemaBefore']),
            'upgradedSchemaSha256': preflight.digest(proof['schemaAfter']),
            'webCaRootSha256': proof['webCaRootSha256'],
            'finishedAtUtc': proof['finishedAtUtc'],
        },
        'nativeActivationAllowed': False,
        'productionModified': False,
    }
    return packet


def prepare(root, candidate, fallback, report, point_name, output,
            now=lambda: datetime.now(timezone.utc)):
    root = Path(root).resolve()
    releases_root = root / 'artifacts/releases'
    output = confined(root, output)
    if output == releases_root or not output.is_relative_to(releases_root) or output.exists():
        raise ValueError('Choose a fresh inventory review directory under artifacts/releases')
    packet = build_packet(root, candidate, fallback, report, point_name, now=now)
    output.mkdir(mode=0o700, parents=True)
    path = output / 'packet.json'
    try:
        flags = os.O_WRONLY | os.O_CREAT | os.O_EXCL
        with os.fdopen(os.open(path, flags, 0o600), 'w', encoding='utf-8') as stream:
            stream.write(json.dumps(packet, indent=2) + '\n')
            stream.flush()
            os.fsync(stream.fileno())
    except BaseException:
        path.unlink(missing_ok=True)
        output.rmdir()
        raise
    return {'status': packet['status'], 'packetSha256': sha(path),
            'changedProtectedFiles': len(packet['protectedChanges'])}


def verify_packet(root, candidate, fallback, packet_path, now, approved_hash=None):
    root = Path(root).resolve()
    packet_path = confined(root, packet_path)
    if not packet_path.is_relative_to(root / 'artifacts/releases'):
        raise ValueError('Expected a retained review packet under artifacts/releases')
    packet_hash = sha(regular(packet_path))
    if approved_hash is not None and packet_hash != approved_hash:
        raise ValueError('Owner decision binds a different protected source review packet')
    packet = read(packet_path)
    if packet.get('version') != 'inventory-protected-source-review-v1' or packet.get('status') != 'OWNER_REVIEW_REQUIRED':
        raise ValueError('Expected a pending protected source review packet')
    proof = packet['isolatedCompatibility']
    finished = timestamp(proof['finishedAtUtc'])
    if finished > now():
        raise ValueError('Review evidence claims a future completion time')
    point = proof['recoveryPoint']
    if (set(point) != {'archive', 'sha256'}
            or not re.fullmatch(r'\d{8}T\d{6}\.\d{6}Z\.tar\.gz\.age', point['archive'])
            or not re.fullmatch('[a-f0-9]{64}', point['sha256'])):
        raise ValueError('Invalid recovery identity in protected source review')
    # Revalidate historical technical evidence at its recorded completion.
    # A release still needs an independently fresh recovery exercise.
    rebuilt = build_packet(root, candidate, fallback, proof['evidencePath'],
                           point['archive'], now=lambda: finished,
                           approved_point=point if approved_hash is not None else None)
    if preflight.digest(rebuilt) != preflight.digest(packet):
        raise ValueError('Review packet differs from the recomputed evidence')
    if sha(regular(packet_path)) != packet_hash:
        raise ValueError('Review packet changed during verification')
    return packet_hash, rebuilt


def verify(root, candidate, fallback, packet_path, now=lambda: datetime.now(timezone.utc)):
    packet_hash, packet = verify_packet(root, candidate, fallback, packet_path, now)
    return {'status': 'OWNER_REVIEW_PACKET_VERIFIED', 'packetSha256': packet_hash,
            'changedProtectedFiles': len(packet['protectedChanges'])}


def verify_owner_decision(root, candidate, fallback, packet_path, decision_path, native_proof_path,
                          now=lambda: datetime.now(timezone.utc)):
    root = Path(root).resolve()
    decision_path = confined(root, decision_path)
    native_proof_path = confined(root, native_proof_path)
    if not all(path.is_relative_to(root / 'artifacts/releases') for path in (decision_path, native_proof_path)):
        raise ValueError('Expected retained review and compatibility inputs under artifacts/releases')
    decision_hash = sha(regular(decision_path))
    native_hash = sha(regular(native_proof_path))
    decision = read(decision_path)
    if (set(decision) != {'version', 'decision', 'packetSha256', 'nativeCompatibilitySha256',
                         'reviewer', 'reason', 'decidedAtUtc'}
            or decision['version'] != DECISION_VERSION
            or decision['decision'] != 'APPROVE_PROTECTED_SOURCE_CHANGES'
            or decision['nativeCompatibilitySha256'] != native_hash
            or not re.fullmatch('[a-f0-9]{64}', decision['packetSha256'])):
        raise ValueError('Expected an explicit protected source approval bound to both proofs')
    for key in ('reviewer', 'reason'):
        field = decision[key]
        if not isinstance(field, str) or not 0 < len(field.strip()) <= 1000 or any(ord(char) < 32 for char in field):
            raise ValueError('Protected source approval needs a reviewer and reason')
    decided = timestamp(decision['decidedAtUtc'])
    native_completed = timestamp(read(native_proof_path)['completedAtUtc'])
    current_time = now()
    if not native_completed <= decided <= current_time:
        raise ValueError('Protected source approval must follow completed compatibility evidence')
    # The decision pins the verified report and recovery identity through the
    # packet hash. Historical backup rotation must not erase owner authority.
    packet_hash, packet = verify_packet(root, candidate, fallback, packet_path, lambda: current_time,
                                        approved_hash=decision['packetSha256'])
    if decided < timestamp(packet['isolatedCompatibility']['finishedAtUtc']):
        raise ValueError('Protected source approval precedes the retained rehearsal')
    if sha(regular(decision_path)) != decision_hash or sha(regular(native_proof_path)) != native_hash:
        raise ValueError('Protected source approval inputs changed during verification')
    return {'decisionSha256': decision_hash, 'packetSha256': packet_hash,
            'nativeCompatibilitySha256': native_hash, 'changedProtectedFiles': len(packet['protectedChanges'])}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for argument in ('root', 'candidate', 'fallback'):
        parser.add_argument('--' + argument, type=Path, required=True)
    mode = parser.add_mutually_exclusive_group(required=True)
    mode.add_argument('--output', type=Path)
    mode.add_argument('--verify', type=Path)
    parser.add_argument('--report', type=Path)
    parser.add_argument('--recovery-point')
    parser.add_argument('--decision', type=Path)
    parser.add_argument('--native-compatibility', type=Path)
    args = parser.parse_args()
    if args.output is not None and (args.report is None or args.recovery_point is None):
        parser.error('--report and --recovery-point are required with --output')
    if args.verify is not None and (args.report is not None or args.recovery_point is not None):
        parser.error('--report and --recovery-point are only valid with --output')
    if (args.decision is None) != (args.native_compatibility is None) or args.decision is not None and args.verify is None:
        parser.error('--decision and --native-compatibility must be supplied together with --verify')
    os.umask(0o077)
    linux()
    local_engine()
    if args.output is not None:
        result = prepare(args.root, args.candidate, args.fallback, args.report,
                         args.recovery_point, args.output)
    elif args.decision is not None:
        result = verify_owner_decision(args.root, args.candidate, args.fallback, args.verify,
                                       args.decision, args.native_compatibility)
        result.update(status='OWNER_DECISION_RECORD_VERIFIED', reviewerAuthenticated=False)
    else:
        result = verify(args.root, args.candidate, args.fallback, args.verify)
    print(json.dumps(result))


if __name__ == '__main__':
    try:
        main()
    except (OSError, ValueError, KeyError, TypeError, AttributeError, RuntimeError, subprocess.SubprocessError):
        raise SystemExit('Inventory source review failed. Inspect the retained private evidence.') from None
