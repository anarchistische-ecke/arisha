#!/usr/bin/env python3
"""Linux-only native permit preparation and read-only image deployment preflight.

Operator-installed decision records are trusted deployment inputs, not signatures.
This tool neither authenticates a reviewer nor changes application ownership.
"""
import argparse
from datetime import datetime, timezone
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import uuid

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / 'tools/discovery'))
sys.path.insert(0, str(ROOT / 'tools/operations'))
from inventory_handoff_review import (POLICY, canonical, hash_value, instant,
    local_file, read, require, sha, validate_decision)
from inventory_activation import audited_sql
from inventory_source_identity import source_identity_fields

PERMIT_VERSION = 'inventory-production-permit-v1'
REVIEW_VERSION = 'inventory-production-handoff-v1'
COMPATIBILITY_VERSION = 'inventory-full-image-compatibility-v1'
CHECKS = {'nativeAuditValid', 'fullOwnerRetained', 'pausedControlRetained',
          'topologyRetained', 'attachmentHistoryRetained', 'historyOutboxRetained',
          'durableCountersRetained', 'pilotReadingPointerRetained',
          'authenticatedInventoryVerified', 'authenticatedHistoryVerified',
          'selectedWorkbookVerified', 'obsoleteImageRefused'}
STATES = {'before', 'candidateRestart', 'rollback', 'candidateReturn'}


def docker_identity(image):
    value = subprocess.check_output(['docker', 'image', 'inspect', '--format', '{{.Id}}', image],
                                    text=True, stderr=subprocess.DEVNULL, timeout=30).strip()
    require(re.fullmatch(r'sha256:[a-f0-9]{64}', value) is not None)
    return value[7:]


def saved_release(root, directory, inspect=docker_identity):
    metadata = read(local_file(root, Path(directory) / 'release.json'))
    require(metadata.get('status') in ('BUILT', 'BUILT_VERIFIED_NOT_DEPLOYED', 'DEPLOYED_VERIFIED'))
    identity = metadata.get('image_id', '')
    require(isinstance(identity, str) and re.fullmatch(r'sha256:[a-f0-9]{64}', identity) is not None)
    require(sha(local_file(root, Path(directory) / 'image.tar')) == hash_value(metadata.get('image_archive_sha256')))
    image = metadata.get('image')
    require(isinstance(image, str) and re.fullmatch(r'[a-z0-9][a-z0-9._/:-]{1,200}', image) is not None)
    require(inspect(image) == identity[7:])
    return identity[7:]


def compatibility(root, path, candidate, rollback, inspect=docker_identity):
    value = read(local_file(root, path))
    require(value.get('version') == COMPATIBILITY_VERSION and value.get('status') == 'VERIFIED')
    require(value.get('scope') == 'FULL' and value.get('validationData') == 'SYNTHETIC')
    require(value.get('productionModified') is False and value.get('vendorSourceAccessed') is False)
    require(value.get('resourcesRemoved') is True and value.get('fixtureCanApproveSource') is False)
    if 'containerVolumeCleanup' in value:
        cleanup=value['containerVolumeCleanup']
        require(isinstance(cleanup,dict) and set(cleanup)=={'file','sha256'})
        cleanup_file=local_file(root,cleanup['file'])
        require(sha(cleanup_file)==hash_value(cleanup['sha256']))
        audit=read(cleanup_file)
        require(set(audit)=={'status','containerVolumesRemoved','dockerReachabilityVerified','globalVolumePruneUsed'}
            and audit['status']=='VERIFIED' and audit['dockerReachabilityVerified'] is True
            and audit['globalVolumePruneUsed'] is False)
        volumes=audit['containerVolumesRemoved']
        require(isinstance(volumes,list) and 1<=len(volumes)<=128
            and all(isinstance(v,str) and re.fullmatch(r'[A-Za-z0-9][A-Za-z0-9_.-]{0,254}',v) for v in volumes)
            and len(set(volumes))==len(volumes))
    identity = saved_release(root, candidate, inspect)
    fallback = saved_release(root, rollback, inspect)
    require(identity != fallback)
    require(value.get('candidateImageSha256') == identity and value.get('rollbackImageSha256') == fallback)
    require(value.get('candidateRelease') == str(candidate) and value.get('rollbackRelease') == str(rollback))
    require(value.get('policy') == POLICY)
    hash_value(value.get('projectionFingerprint'))
    require(str(uuid.UUID(value['installationId'])) == value['installationId'])
    checks = value.get('checks')
    require(isinstance(checks, dict) and set(checks) == CHECKS and all(v is True for v in checks.values()))
    states = value.get('stateSha256')
    require(isinstance(states, dict) and set(states) == STATES)
    require(len({hash_value(v) for v in states.values()}) == 1)
    files = value.get('stateFiles')
    images = value.get('stateImages')
    require(isinstance(files, dict) and set(files) == STATES)
    require(isinstance(images, dict) and set(images) == STATES)
    require(len(set(files.values())) == len(STATES))
    issue_retention=value.get('issueRetention')
    if issue_retention is not None:
        require(isinstance(issue_retention,dict) and set(issue_retention)=={
            'counts','sha256','allFourPhasesIdentical','authenticatedCreateEditWorkLogResolveReopen',
            'originalResponseReplayAfterCandidateReturn','staleWriteRefused'})
        hash_value(issue_retention['sha256'])
        expected_counts={'issue':1,'issue_comment':1,'issue_transition':3,'issue_command':6,
                         'change_event':6,'outbox_event':6}
        require(issue_retention['counts']==expected_counts
                and all(type(v) is int for v in issue_retention['counts'].values()))
        require(all(issue_retention[k] is True for k in (
            'allFourPhasesIdentical','authenticatedCreateEditWorkLogResolveReopen',
            'originalResponseReplayAfterCandidateReturn','staleWriteRefused')))
    for phase in STATES:
        state_file = local_file(root, files[phase])
        require(sha(state_file) == states[phase])
        require(images[phase] == (fallback if phase == 'rollback' else identity))
        state = read(state_file)
        require(set(state) == {'installationId', 'owner', 'ownerEpoch', 'controlState', 'policySha256',
                              'nativeAuditValid', 'topologySha256', 'attachmentHistorySha256',
                              'historyOutboxSha256', 'durableCountersSha256', 'pilotReadingPointer'}
                              | ({'issues'} if issue_retention is not None else set()))
        if issue_retention is not None:
            require(state['issues']=={k:issue_retention[k] for k in ('counts','sha256')})
        require(state['installationId'] == value['installationId'] and state['owner'] == 'FULL'
                and state['controlState'] == 'PAUSED' and state['nativeAuditValid'] is True
                and type(state['ownerEpoch']) is int and state['ownerEpoch'] > 0)
        for key in ('policySha256', 'topologySha256', 'attachmentHistorySha256',
                    'historyOutboxSha256', 'durableCountersSha256'):
            hash_value(state[key])
        require(isinstance(state['pilotReadingPointer'], str) and 0 < len(state['pilotReadingPointer']) <= 100)
    instant(value.get('completedAtUtc'))
    require(type(value.get('elapsedSeconds')) in (int, float) and 0 < value['elapsedSeconds'] < 3600)
    return value


def source_identity(root, env_file):
    # Read only the literal source fields. Never expand/print environment or passwords.
    path = Path(env_file)
    require(path.is_absolute() and '..' not in path.parts and path.is_relative_to(root))
    for part in [path, *path.parents]:
        require(not part.is_symlink())
    require(path.is_file() and path.stat().st_size <= 65536)
    wanted = {'VZLJOT_SQL_ENABLED', 'VZLJOT_SQL_HOST', 'VZLJOT_SQL_PORT',
              'VZLJOT_SQL_DATABASE', 'VZLJOT_SQL_USER', 'VZLJOT_SQL_TRUST_STORE'}
    fields = {}
    for line in path.read_text().splitlines():
        key, separator, value = line.partition('=')
        key = key.strip()
        if not separator or key not in wanted:
            continue
        require(key not in fields)
        value = value.strip()
        if value.startswith(('"', "'")):
            require(len(value) >= 2 and value[-1] == value[0])
            value = value[1:-1]
        require(value and not any(ord(c) < 32 or c in '|$#' for c in value))
        fields[key] = value
    require(set(fields) == wanted)
    return source_identity_fields(root, fields)


def production_policy(permit, permit_hash):
    return hashlib.sha256('|'.join([REVIEW_VERSION, permit['installationId'],
        permit['mapping'], permit['scope'], permit['dates'], permit['rollback'], str(permit['maxRowsPerGroup']),
        *[permit[k] for k in ('projectionFingerprint', 'evidenceSha256', 'applicationImageSha256',
        'compatibleRollbackImageSha256', 'compatibilityEvidenceSha256', 'sourceIdentitySha256',
        'scopeDateDecisionSha256', 'legacyRetirementEvidenceSha256')], permit_hash]).encode()).hexdigest()


def prepare(root, packet_path, decision_path, compatibility_path, retirement_path,
            candidate, rollback, env_file, inspect=docker_identity):
    packet_file, decision_file = local_file(root, packet_path), local_file(root, decision_path)
    packet, decision = read(packet_file), read(decision_file)
    outcome = validate_decision(root, packet, sha(packet_file), decision)
    require(outcome['decision'] == 'APPROVE_SCOPE_AND_DATE_PROJECTION')
    proof = compatibility(root, compatibility_path, candidate, rollback, inspect)
    require(proof['candidateImageSha256'] == packet['policy']['applicationImageSha256'])
    require(proof['projectionFingerprint'] == packet['policy']['projectionFingerprint'])
    source_hash = source_identity(root, env_file)
    require(packet['policy'].get('sourceIdentitySha256') == source_hash)
    retired = read(local_file(root, retirement_path))
    require(set(retired) == {'version', 'installationId', 'sourceIdentitySha256', 'status', 'reviewer', 'reason', 'decidedAtUtc'})
    require(retired['version'] == 'inventory-legacy-retirement-v1' and retired['status'] == 'RETIRED')
    require(retired['installationId'] == proof['installationId'] and retired['sourceIdentitySha256'] == source_hash)
    for key in ('reviewer', 'reason'):
        require(isinstance(retired[key], str) and 0 < len(retired[key].strip()) <= 1000
                and not any(ord(c) < 32 for c in retired[key]))
    instant(retired['decidedAtUtc'])
    current_evidence = local_file(root, Path(packet['sources']['current']) / 'evidence.json')
    permit = {'version': PERMIT_VERSION, **POLICY, 'installationId': proof['installationId'],
        'projectionFingerprint': proof['projectionFingerprint'], 'evidenceSha256': sha(current_evidence),
        'applicationImageSha256': proof['candidateImageSha256'], 'compatibleRollbackImageSha256': proof['rollbackImageSha256'],
        'compatibilityEvidenceSha256': sha(local_file(root, compatibility_path)), 'sourceIdentitySha256': source_hash,
        'scopeDateDecisionSha256': sha(decision_file), 'legacyRetirementEvidenceSha256': sha(local_file(root, retirement_path)),
        'scopeDateDecision': 'APPROVE_SCOPE_AND_DATE_PROJECTION', 'compatibilityScope': 'FULL',
        'legacyProcessStatus': 'RETIRED', 'fixtureOnly': False}
    return permit


def write_permit(root, path, permit):
    path = Path(path)
    require(path.is_absolute() and '..' not in path.parts and path.is_relative_to(root / 'artifacts/releases'))
    for part in [path, *path.parents]:
        require(not part.is_symlink())
    require(path.parent.is_dir() and not path.exists())
    with path.open('xb') as stream:
        stream.write(canonical(permit) + b'\n')
        stream.flush(); os.fsync(stream.fileno())
    path.chmod(0o444)
    pinned = sha(path)
    return {'status': 'PERMIT_PREPARED_REQUIRES_AUTHENTICATED_HANDOFF', 'permitSha256': pinned,
        'policySha256': production_policy(permit, pinned), 'reviewerAuthenticatedByTool': False,
        'ownershipChanged': False, 'runtimeActivationAllowed': False}


def full_controls():
    from backup import COMPOSE
    sql = audited_sql("""SELECT coalesce(json_agg(json_build_object(
      'installationId',o.installation_id,'ownerEpoch',o.epoch,'controlEpoch',c.owner_epoch,
      'state',c.state,'review',c.review,'reviewedFingerprint',c.reviewed_fingerprint,'auditValid',(__ACTIVATION_VALID__),
      'sourceValid',(__ACTIVATION_SOURCE_VALID__))), '[]'::json)
      FROM inventory_publication_owner o LEFT JOIN inventory_activation_control c ON c.installation_id=o.installation_id
      LEFT JOIN change_event e ON e.id=c.last_event_id JOIN vzljot_installation i ON i.id=o.installation_id
      WHERE o.owner='FULL'""")
    output = subprocess.check_output([*COMPOSE, 'exec', '-T', 'postgres', 'psql', '-X', '-At',
        '-v', 'ON_ERROR_STOP=1', '-U', 'vzljot_app', '-d', 'vzljot_operations', '-c', sql],
        text=True, stderr=subprocess.DEVNULL, timeout=30)
    controls = json.loads(output)
    require(isinstance(controls, list) and len(controls) <= 256)
    return controls


def compose_configuration():
    from backup import COMPOSE
    output = subprocess.check_output([*COMPOSE, 'config', '--format', 'json'],
        text=True, stderr=subprocess.DEVNULL, timeout=30)
    require(len(output) <= 1024 * 1024)
    return json.loads(output)


def native_configuration(root, configuration, target, expected_permit=None, inspect=docker_identity):
    app = configuration.get('services', {}).get('app', {})
    env = app.get('environment', {})
    require(inspect(app.get('image')) == target)
    enabled = env.get('VZLJOT_INVENTORY_ENABLED', 'false')
    require(enabled in ('true', 'false'))
    if enabled == 'false':
        return {'nativeRegistrationEnabled': False, 'permitVerified': False}
    require(expected_permit is not None)
    require(env.get('VZLJOT_INVENTORY_RUNNING_IMAGE_SHA256') == target)
    require(target in (expected_permit['applicationImageSha256'], expected_permit['compatibleRollbackImageSha256']))
    require(source_identity_fields(root, env) == expected_permit['sourceIdentitySha256'])
    container_file = Path(env.get('VZLJOT_INVENTORY_PERMIT_FILE', ''))
    require(container_file.is_absolute() and container_file.parent == Path('/app/inventory-permit'))
    path = root / 'deploy/inventory-permit' / container_file.name
    for part in [path, *path.parents]:
        require(not part.is_symlink())
    require(path.is_file() and path.stat().st_size <= 65536 and path.stat().st_mode & 0o222 == 0)
    require(sha(path) == hash_value(env.get('VZLJOT_INVENTORY_PERMIT_SHA256')))
    require(read(path) == expected_permit)
    volumes = app.get('volumes', [])
    for directory, target_directory in [('deploy/inventory-permit', '/app/inventory-permit'), ('deploy/certs', '/app/certs')]:
        matches = [v for v in volumes if v.get('target') == target_directory]
        require(len(matches) == 1 and matches[0].get('type') == 'bind' and matches[0].get('read_only') is True)
        require(matches[0].get('source') == str(root / directory))
    return {'nativeRegistrationEnabled': True, 'permitVerified': True}


def preflight(root, release, controls, compatibility_path=None, inspect=docker_identity):
    target = saved_release(root, release, inspect)
    require(isinstance(controls, list) and len(controls) <= 256)
    for control in controls:
        require(control.get('auditValid') is True and control.get('sourceValid') is True)
        require(control.get('state') == 'PAUSED' and type(control.get('ownerEpoch')) is int
                and type(control.get('controlEpoch')) is int
                and control['ownerEpoch'] == control.get('controlEpoch'))
        review = control.get('review', {})
        require(review.get('version') == REVIEW_VERSION)
        require(target in (review.get('applicationImageSha256'), review.get('compatibleRollbackImageSha256')))
        require(compatibility_path is not None)
        proof_file = local_file(root, compatibility_path)
        require(sha(proof_file) == review.get('compatibilityEvidenceSha256'))
        proof = read(proof_file)
        verified = compatibility(root, compatibility_path, proof.get('candidateRelease'), proof.get('rollbackRelease'), inspect)
        require(verified['installationId'] == control.get('installationId'))
        require(verified['projectionFingerprint'] == control.get('reviewedFingerprint'))
        require(verified['candidateImageSha256'] == review['applicationImageSha256']
                and verified['rollbackImageSha256'] == review['compatibleRollbackImageSha256'])
    return {'status': 'IMAGE_PREFLIGHT_VERIFIED', 'targetImageSha256': target,
            'fullInstallationsChecked': len(controls), 'ownershipChanged': False, 'sourceAccessed': False}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest='command', required=True)
    build = commands.add_parser('prepare-permit')
    for name in ('compatibility', 'candidate', 'rollback', 'output'):
        build.add_argument('--' + name, required=True)
    for name in ('packet','decision','retirement','upgrade'):
        build.add_argument('--'+name)
    build.add_argument('--env-file', default=str(ROOT / '.env.production'))
    check = commands.add_parser('preflight')
    check.add_argument('--release', required=True)
    check.add_argument('--compatibility')
    for name in ('packet', 'decision', 'retirement', 'candidate', 'rollback', 'upgrade'):
        check.add_argument('--' + name)
    check.add_argument('--env-file', default=str(ROOT / '.env.production'))
    args = parser.parse_args()
    require(sys.platform == 'linux')
    os.umask(0o077)
    from inventory_image_upgrade import authorized_permit
    decisions={key:getattr(args,key) for key in ('packet','decision','compatibility','retirement','upgrade')}
    if args.command == 'prepare-permit':
        value = authorized_permit(ROOT,decisions,args.candidate,args.rollback,args.env_file,docker_identity)
        result = write_permit(ROOT, ROOT / args.output, value)
    else:
        result = preflight(ROOT, args.release, full_controls(), args.compatibility)
        configuration = compose_configuration()
        expected = None
        if configuration.get('services', {}).get('app', {}).get('environment', {}).get('VZLJOT_INVENTORY_ENABLED') == 'true':
            require(all((args.compatibility,args.candidate,args.rollback)))
            expected = authorized_permit(ROOT,decisions,args.candidate,args.rollback,args.env_file,docker_identity)
        result.update(native_configuration(ROOT, configuration, result['targetImageSha256'], expected))
    print(json.dumps(result, sort_keys=True))


if __name__ == '__main__':
    try:
        main()
    except (OSError, ValueError, KeyError, TypeError, RecursionError, OverflowError, subprocess.SubprocessError):
        raise SystemExit('Production inventory release check failed; inspect private Linux evidence. No activation performed.')
