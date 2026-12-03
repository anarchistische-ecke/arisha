#!/usr/bin/env python3
"""Prepare a private inventory review packet for two retained releases."""
import argparse
from datetime import datetime, timezone
import json
import os
from pathlib import Path

from inventory_image_upgrade import protected_sources
from recovery_bundle import linux, local_engine, regular
import release_preflight as preflight
from release_prepare import recovery_point, restored_evidence
from release_source import confined, sha


def subject_sources(root, subject, *, legacy):
    directory = root / subject['directory']
    _, _, files = preflight.source(directory, legacy=legacy)
    for name in ('release.json', 'source-manifest.json', 'source.tar.gz'):
        if sha(regular(directory / name)) != subject['files'][name]:
            raise ValueError('Retained review source changed during inspection')
    return protected_sources(files)


def prepare(root, candidate, fallback, report, point_name, output,
            now=lambda: datetime.now(timezone.utc)):
    root = Path(root).resolve()
    releases_root = root / 'artifacts/releases'
    output = confined(root, output)
    report = confined(root, report)
    if output == releases_root or not output.is_relative_to(releases_root) or output.exists():
        raise ValueError('Choose a fresh inventory review directory under artifacts/releases')
    if not report.is_relative_to(releases_root):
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

    point = recovery_point(root, point_name)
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
    return {'status': packet['status'], 'packetSha256': sha(path), 'changedProtectedFiles': len(changes)}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for argument in ('root', 'candidate', 'fallback', 'report', 'output'):
        parser.add_argument('--' + argument, type=Path, required=True)
    parser.add_argument('--recovery-point', required=True)
    args = parser.parse_args()
    os.umask(0o077)
    linux()
    local_engine()
    print(json.dumps(prepare(args.root, args.candidate, args.fallback, args.report,
                             args.recovery_point, args.output)))


if __name__ == '__main__':
    main()
