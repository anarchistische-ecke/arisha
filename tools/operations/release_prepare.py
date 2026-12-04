#!/usr/bin/env python3
"""Collect retained Linux release prerequisites without migrating/deploying production."""
import argparse
from datetime import datetime, timedelta, timezone
import fcntl
import json
import math
import os
from pathlib import Path
import re
import subprocess
import sys

from backup import ROOT
from owned_process import install_termination_handler, run_owned
from recovery_bootstrap import unique_object
from recovery_bundle import age_architecture, identity_file, linux, local_engine, regular
from release_source import confined, sha
from run_encrypted_restore import write_report
import release_preflight as preflight
import release_schema as schema

# Readiness-plan targets: 24-hour RPO and four-hour RTO. Preparation still
# captures a new exact-recovery point after the longer compatibility exercise.
MAX_RECOVERY_AGE_SECONDS = 86400
MAX_EXACT_RESTORE_SECONDS = 14400
MAX_COMPATIBILITY_AGE_SECONDS = 86400
MAX_UPGRADE_EXERCISE_SECONDS = 3900
STABLE_PREFLIGHT = {'version', 'status', 'project', 'releases', 'runtime', 'configurationFiles',
    'currentGraphSha256', 'candidateGraphSha256', 'fallbackGraphSha256', 'nativeControlSha256',
    'nativeDecisionFiles', 'fullInstallationsChecked', 'nativeRegistrationEnabled',
    'sourceAccessChanged', 'ownershipChanged', 'deploymentPerformed', 'remainingEvidence'}


def require(condition, message):
    if not condition: raise ValueError(message)


def read(path):
    return json.loads(regular(path, 16 * 1024 * 1024).read_bytes(), object_pairs_hook=unique_object)


def timestamp(value):
    parsed = datetime.fromisoformat(value.replace('Z', '+00:00'))
    require(parsed.tzinfo is not None, 'Release evidence timestamp needs an offset')
    return parsed


def finite(value):
    require(type(value) in (int, float) and math.isfinite(value), 'Invalid release evidence duration')
    return value


def recovery_point(root, name=None):
    location = root / 'backups/encrypted'
    latest = read(location / 'latest.json') if name is None else None
    if latest is not None:
        require(latest.get('status') == 'VERIFIED_LOCAL', 'Backup job did not publish a verified recovery point')
        name = latest.get('archive')
    require(isinstance(name, str) and re.fullmatch(r'\d{8}T\d{6}\.\d{6}Z\.tar\.gz\.age', name),
            'Invalid retained release recovery point')
    archive = regular(location / name)
    checksum = regular(location / (name + '.sha256'), 1024).read_text().strip()
    checksum_value = sha(archive)
    require(archive.stat().st_size > 0 and checksum == checksum_value + '  ' + name,
            'Encrypted release recovery point checksum differs')
    return {'archive': name, 'sha256': checksum_value}


def current_schema(root):
    def sql(statement):
        return subprocess.check_output([*preflight.compose(root), 'exec', '-T', 'postgres',
            'psql', '-X', '-At', '-v', 'ON_ERROR_STOP=1', '-U', 'vzljot_app', '-d',
            'vzljot_operations', '-c', statement], text=True, stderr=subprocess.DEVNULL, timeout=15).strip()
    return schema.capture(sql)


def tested_tools(root, candidate):
    _, _, files = preflight.source(root / candidate['directory'])
    expected = {name: value for name, value in files.items() if name.startswith('tools/operations/')
                and name.endswith('.py') and not Path(name).name.startswith('test_')}
    actual = {str(path.relative_to(root)): sha(regular(path, 64 * 1024 * 1024))
              for path in (root / 'tools/operations').glob('*.py') if not path.name.startswith('test_')}
    require(expected and expected == actual, 'Release preparation tools differ from the candidate full-gate source')
    role_sql = 'deploy/sql/postgres-roles.sql'
    require(role_sql in files, 'Candidate full-gate source is missing role SQL')
    role_sql_path = confined(root, role_sql)
    require(sha(regular(role_sql_path, 64 * 1024 * 1024)) == files[role_sql],
            'Live role SQL differs from the candidate full-gate source')
    actual[role_sql] = files[role_sql]
    return actual


def stable(plan):
    require(plan.get('version') == 'release-preflight-v1' and plan.get('status') == 'INPUTS_VERIFIED_NOT_DEPLOYED'
            and plan.get('project') == preflight.PROJECT and plan.get('deploymentPerformed') is False
            and plan.get('sourceAccessChanged') is False and plan.get('ownershipChanged') is False
            and STABLE_PREFLIGHT <= plan.keys(), 'Unrecognized retained release preflight')
    return {key: plan[key] for key in STABLE_PREFLIGHT}


def durable(value, restored_source=False):
    require(isinstance(value, dict) and value.get('result') == 'PASS' and value.get('verifiedWorkbooks') == 2
            and value.get('simulatedReceipts') == 2 and value.get('productionModified') is False
            and value.get('vendorSourceAccessed') is False and all(value.get(key) is True for key in (
                'queuedRestart', 'immutableRetry', 'liveChangeExcludedFromFrozenWorkbook', 'databaseArtifactRecovery',
                'restoredPendingGeneration', 'operationalHistoryRecovery', 'operationalReceiptDeduplication'))
            and (not restored_source or value.get('sourceFixtureRestored') is True),
            'Incomplete durable inventory/operational recovery evidence')


def fingerprint(value, counts):
    require(isinstance(value, dict) and set(value) == {'sha256', *counts}
            and isinstance(value['sha256'], str) and re.fullmatch(r'[a-f0-9]{64}', value['sha256'])
            and all(type(value[key]) is int and value[key] >= 0 for key in counts),
            'Missing or invalid rollback state fingerprint')
    if 'tables' in counts:
        require(0 < value['tables'] <= 128 and 0 < value['rows'] <= 2_000_000,
                'Rollback database fingerprint counts are outside exercise bounds')


def restored_evidence(root, path, point, initial, upgrade, now):
    report = read(path)
    require(report.get('result') == 'PASS' and report.get('resources_removed') is True
            and report.get('production_modified') is False and report.get('role_boundary_checks') == 'PASS'
            and isinstance(report.get('application'), str) and report['application'].startswith('UP;')
            and isinstance(report.get('trusted_https_workflow'), str)
            and report['trusted_https_workflow'] not in ('', 'NOT_REQUESTED')
            and report.get('recovery_point') == point['archive'] and report.get('encrypted_archive_sha256') == point['sha256'],
            'Restore result, cleanup, role, HTTPS or encrypted point binding differs')
    require(report.get('restore_checks') == {'trustedHttps': True, 'administratorMetrics': True,
        'durableInventory': True, 'candidateUpgrade': upgrade, 'applicationRollback': upgrade},
        'Restore did not execute the required release workflows')
    before = schema.validate(report.get('migration_history_before'))
    after = schema.validate(report.get('migration_history_after'))
    image = report.get('image_validation', {})
    candidate = initial['releases']['candidate'];fallback = initial['releases']['fallback']
    require(image.get('backupImageId') == fallback['imageId'] and image.get('loadedImageId') ==
            (candidate['imageId'] if upgrade else fallback['imageId']) and image.get('scope') ==
            ('CANDIDATE_UPGRADE' if upgrade else 'EXACT_BACKUP_IMAGE'), 'Restore image scope/identity differs')
    require(report.get('recovery_preflight', {}).get('status') == 'VERIFIED_CONTENTS'
            and report['recovery_preflight'].get('image') == fallback['imageId'], 'Recovery content/image preflight differs')
    ca = report['recovery_preflight'].get('webCaRootSha256')
    require(report['recovery_preflight'].get('certificateKeyPairsChecked') == 2
            and isinstance(ca, str) and re.fullmatch(r'[a-f0-9]{64}', ca), 'Recovery HTTPS trust binding is missing')
    durable(report.get('durable_inventory'), restored_source=upgrade)
    finished = timestamp(report['exercise_finished_at_utc'])
    elapsed_since = (now - finished).total_seconds()
    require(-30 <= elapsed_since, 'Restore evidence completion is in the future')
    age = finite(report['backup_age_at_exercise_finish_seconds']) + max(0, elapsed_since)
    require(-30 <= age <= (MAX_COMPATIBILITY_AGE_SECONDS if upgrade else MAX_RECOVERY_AGE_SECONDS),
            'Release recovery/compatibility evidence has expired')
    elapsed = finite(report['encrypted_exercise_elapsed_seconds'])
    require(0 <= elapsed <= (MAX_UPGRADE_EXERCISE_SECONDS if upgrade else MAX_EXACT_RESTORE_SECONDS),
            'Invalid or excessive encrypted recovery exercise duration')
    if not upgrade:
        require(before == after and report.get('migration_validation') is None and report.get('release_rollback') is None,
                'Exact recovery performed or lost migrations')
    else:
        require(image.get('sourceCommit') == candidate['sourceCommit'] and image.get('imageArchiveSha256') ==
                candidate['files']['image.tar'], 'Candidate restore source/archive differs')
        migration = report.get('migration_validation', {})
        require(migration.get('result') == 'PASS' and migration.get('imageId') == candidate['imageId']
                and migration.get('role') == 'vzljot_migrator' and migration.get('productionModified') is False,
                'Candidate migration role/identity evidence differs')
        before_version = max(int(row['version']) for row in before['migrations'] if row['version'].isdigit())
        after_version = max(int(row['version']) for row in after['migrations'] if row['version'].isdigit())
        require(migration.get('beforeVersion') == before_version and migration.get('afterVersion') == after_version
                and after_version >= before_version, 'Candidate migration versions differ from retained contracts')
        pair = report.get('release_rollback', {})
        require(pair.get('version') == 'release-rollback-v1' and pair.get('result') == 'PASS'
                and pair.get('scope') == 'ISOLATED_UPGRADED_DATABASE'
                and pair.get('candidate') == candidate and pair.get('fallback') == fallback
                and pair.get('finalImageId') == candidate['imageId'] and pair.get('applicationStopped') is True
                and pair.get('productionModified') is False and pair.get('vendorSourceAccessed') is False,
                'Saved application fallback/return evidence differs')
        binding = pair.get('fallbackBackupBinding', {})
        require(binding.get('scope') == 'EXACT_BACKUP_IMAGE' and binding.get('backupImageId') == fallback['imageId']
                and binding.get('loadedImageId') == fallback['imageId']
                and binding.get('imageArchiveSha256') == fallback['files']['image.tar'],
                'Fallback archive/backup binding differs')
        phases = pair.get('phases', [])
        require(len(phases) == 3, 'Incomplete application rollback phases')
        for phase, label, identity in zip(phases, ('candidate-restart', 'fallback', 'candidate-return'),
                                         (candidate['imageId'], fallback['imageId'], candidate['imageId'])):
            require(phase.get('phase') == label and phase.get('imageId') == identity
                    and phase.get('quiescentRetention') == 'PASS' and phase.get('activeRetention') == 'PASS',
                    'Application rollback phase order/identity/retention differs')
            durable(phase.get('activeDurableWorkflow'), restored_source=True)
            fingerprint(phase.get('quiescentDatabase'), ('tables', 'rows'))
            fingerprint(phase.get('quiescentArtifacts'), ('files',))
            fingerprint(phase.get('retainedInputs'), ('tables', 'rows'))
    return {'path': str(path.relative_to(root)), 'sha256': sha(regular(path)), 'point': point,
            'schemaBefore': before, 'schemaAfter': after,
            'webCaRootSha256': ca,
            'finishedAtUtc': finished.isoformat(), 'ageAtValidationSeconds': round(age, 2)}


def recheck_files(root, plan):
    inputs = plan.get('recoveryInputs', {})
    require(set(inputs) == {'age', 'recipient', 'identity'} and len(set(inputs.values())) == 3
            and set(plan['cryptoFiles']) == set(inputs.values()), 'Prepared recovery input roles/files differ')
    identity_file(inputs['identity'])
    require(os.access(regular(inputs['age']), os.X_OK), 'Prepared recovery executable is not executable')
    for name, checksum in plan['toolFiles'].items():
        require(sha(regular(root / name)) == checksum, 'Release execution tool changed')
    for record in plan['proofs'].values():
        require(sha(regular(root / record['path'])) == record['sha256'], 'Retained release proof changed')
        require(recovery_point(root, record['point']['archive']) == record['point'], 'Retained encrypted release point changed')
    for name, checksum in plan['cryptoFiles'].items():
        require(sha(regular(Path(name))) == checksum, 'Release recovery executable/key inputs changed')


def validate_prepared(root, output, collect_schema=current_schema, now=lambda: datetime.now(timezone.utc)):
    """Revalidate a retained preparation immediately before any future image switch."""
    linux();local_engine();root = Path(root).resolve();output = confined(root, output)
    require(output.is_relative_to(root / 'artifacts/releases'), 'Preparation is outside retained releases')
    plan = read(output / 'preparation.json')
    require(plan.get('version') == 'release-prepare-v1' and plan.get('status') == 'PREPARED_NOT_DEPLOYED'
            and plan.get('root') == str(root) and plan.get('project') == preflight.PROJECT
            and plan.get('deploymentPerformed') is False and plan.get('sourceAccessChanged') is False
            and plan.get('ownershipChanged') is False and set(plan.get('proofs', {})) == {'exact', 'upgrade'},
            'Unrecognized or incomplete release preparation')
    require(now() <= timestamp(plan['validUntilUtc']), 'Prepared release recovery evidence has expired')
    initial = plan['preflight'];stable(initial);recheck_files(root, plan)
    require(tested_tools(root, initial['releases']['candidate']) == plan['toolFiles'], 'Prepared tool provenance changed')
    for name in ('candidate', 'fallback'):
        expected = initial['releases'][name]
        require(preflight.release(root, expected['directory'], candidate=name == 'candidate') == expected,
                'Prepared retained application release changed')
    for label, upgrade in (('upgrade', True), ('exact', False)):
        record = plan['proofs'][label]
        evidence = restored_evidence(root, confined(root, record['path']), record['point'], initial, upgrade, now())
        require(evidence['schemaBefore'] == plan['productionSchema'] and evidence['schemaAfter'] ==
                (plan['candidateSchema'] if upgrade else plan['productionSchema']), 'Prepared migration contract changed')
        require(evidence['webCaRootSha256'] == plan['webCaRootSha256'], 'Prepared HTTPS trust binding changed')
    require(schema.validate(plan['productionSchema']) == collect_schema(root), 'Production schema changed after release preparation')
    require(schema.validate(plan['candidateSchema']) == plan['proofs']['upgrade']['schemaAfter'], 'Prepared candidate contract changed')
    graph = preflight.render(root)
    preflight.require_reassignment_disabled(graph['services']['app']['environment'])
    require(preflight.configuration_files(root) == initial['configurationFiles']
            and preflight.digest(graph) == initial['currentGraphSha256']
            and preflight.running(root, graph['services']['app']['environment']) == initial['runtime']
            and preflight.digest(sorted(preflight.full_controls(), key=lambda item: item['installationId'])) == initial['nativeControlSha256'],
            'Production configuration/runtime/native controls changed after preparation')
    for name, checksum in initial['nativeDecisionFiles'].items():
        require(sha(regular(confined(root, name))) == checksum, 'Native release decisions changed')
    return plan


def prepare(root, candidate, fallback, output, age, recipient, identity, decisions=None,
            execute=run_owned, collect_schema=current_schema, now=lambda: datetime.now(timezone.utc)):
    linux();local_engine();root = Path(root).resolve()
    output = confined(root, output)
    require(output.is_relative_to(root / 'artifacts/releases') and not output.exists(), 'Choose a fresh retained release preparation directory')
    crypto = {'age': regular(age), 'recipient': regular(recipient, 64 * 1024), 'identity': identity_file(identity)}
    require(os.access(crypto['age'], os.X_OK), 'Recovery executable is not executable')
    output.parent.mkdir(parents=True, exist_ok=True)
    lock_path = confined(root, root / 'artifacts/releases/.release.lock')
    with lock_path.open('a') as lock:
        fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        output.mkdir(mode=0o700)
        target = output / 'preparation.json'
        plan = {'version': 'release-prepare-v1', 'status': 'PREPARING_NOT_DEPLOYED', 'project': preflight.PROJECT, 'root': str(root),
                'createdAtUtc': now().isoformat(), 'stage': 'PREFLIGHT', 'deploymentPerformed': False,
                'sourceAccessChanged': False, 'ownershipChanged': False, 'proofs': {},
                'recoveryInputs': {key: str(path) for key, path in crypto.items()},
                'cryptoFiles': {str(path): sha(path) for path in crypto.values()}}
        def save(): write_report(target, plan)
        def command(arguments, stage, timeout):
            plan['stage'] = stage;save()
            with (output / (stage.lower() + '.log')).open('wb') as log:
                os.chmod(log.name, 0o600)
                execute(arguments, timeout=timeout, cleanup_timeout=240 if stage.endswith('BACKUP') else 120,
                        stdout=log, stderr=subprocess.STDOUT)
        def backup(stage):
            previous = recovery_point(root) if (root / 'backups/encrypted/latest.json').exists() else None
            command([sys.executable, str(root / 'tools/operations/encrypted_backup.py'), '--age', str(crypto['age']),
                '--recipient-file', str(crypto['recipient']), '--identity-file', str(crypto['identity'])], stage, 1200)
            point = recovery_point(root)
            require(previous is None or point['archive'] != previous['archive'],
                    'Backup command did not publish a new verified recovery point')
            return point
        def exercise(point, upgrade):
            release_record = initial['releases']['candidate' if upgrade else 'fallback']
            path = output / ('upgrade' if upgrade else 'exact')
            arguments = [sys.executable, str(root / 'tools/operations/run_encrypted_restore.py'),
                '--age', str(crypto['age']), '--identity-file', str(crypto['identity']),
                '--recovery-point', point['archive'], '--output', str(path),
                '--app-image', release_record['image'], '--image-archive', str(root / release_record['directory'] / 'image.tar'),
                '--postgres-image', initial['runtime']['postgres']['imageId'], '--proxy-image', initial['runtime']['proxy']['imageId'],
                '--https-workflow', '--metrics', '--durable-inventory']
            if upgrade: arguments += ['--candidate-release', str(candidate), '--rollback-release', str(fallback)]
            command(arguments, 'UPGRADE_ROUND_TRIP' if upgrade else 'EXACT_RECOVERY', MAX_UPGRADE_EXERCISE_SECONDS if upgrade else 1500)
            return restored_evidence(root, path / 'restore-verification.json', point, initial, upgrade, now())
        try:
            save()
            preflight.prepare(root, candidate, fallback, output / 'initial', decisions)
            initial = read(output / 'initial/preflight.json');stable(initial)
            age_architecture(crypto['age'], initial['releases']['candidate']['architecture'])
            plan['preflight'] = initial
            plan['toolFiles'] = tested_tools(root, initial['releases']['candidate'])
            baseline = schema.validate(collect_schema(root))
            point = backup('COMPATIBILITY_BACKUP')
            plan['proofs']['upgrade'] = exercise(point, True);save()
            require(plan['proofs']['upgrade']['schemaBefore'] == baseline, 'Compatibility backup schema differs from current production')
            # The long compatibility drill cannot make the release recovery point stale.
            point = backup('FRESH_RECOVERY_BACKUP')
            plan['proofs']['exact'] = exercise(point, False);save()
            require(plan['proofs']['exact']['schemaBefore'] == baseline and collect_schema(root) == baseline,
                    'Production migration contract changed during release preparation')
            require(plan['proofs']['exact']['webCaRootSha256'] == plan['proofs']['upgrade']['webCaRootSha256'],
                    'Production HTTPS trust root changed between recovery points')
            plan['stage'] = 'FINAL_PREFLIGHT';save()
            preflight.prepare(root, candidate, fallback, output / 'final', decisions)
            final = read(output / 'final/preflight.json')
            require(stable(final) == stable(initial), 'Production configuration, native control or retained release changed during preparation')
            recheck_files(root, plan)
            require(collect_schema(root) == baseline, 'Production migration contract changed during final preflight')
            for label, upgrade in (('upgrade', True), ('exact', False)):
                record = plan['proofs'][label]
                require(restored_evidence(root, root / record['path'], record['point'], initial, upgrade, now())['sha256'] == record['sha256'],
                        'Release proof changed during final validation')
            fresh = plan['proofs']['exact']
            expiry = timestamp(fresh['finishedAtUtc']) + timedelta(seconds=MAX_RECOVERY_AGE_SECONDS-fresh['ageAtValidationSeconds'])
            plan.update(status='PREPARED_NOT_DEPLOYED', stage='COMPLETE', completedAtUtc=now().isoformat(),
                validUntilUtc=expiry.isoformat(), productionSchema=baseline,
                candidateSchema=plan['proofs']['upgrade']['schemaAfter'],
                webCaRootSha256=plan['proofs']['exact']['webCaRootSha256'],
                requiredNextEvidence=['production-migration-and-image-switch', 'trusted-https-and-all-static-assets',
                                      'verified-application-fallback-on-failed-health'])
            save();return plan
        except BaseException:
            plan['status'] = 'FAILED_NOT_DEPLOYED';plan['failedAtUtc'] = now().isoformat();save();raise


def main():
    linux();os.umask(0o077);install_termination_handler()
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('candidate', 'fallback', 'output', 'age', 'recipient', 'identity'):
        parser.add_argument('--' + name, required=True, type=Path)
    for name in ('packet', 'decision', 'retirement', 'compatibility', 'upgrade'): parser.add_argument('--' + name, type=Path)
    args = parser.parse_args()
    decisions = {name: getattr(args, name) for name in ('packet', 'decision', 'retirement', 'compatibility', 'upgrade')}
    result = prepare(ROOT, args.candidate, args.fallback, args.output, args.age, args.recipient, args.identity, decisions)
    print(json.dumps({'status': result['status'], 'candidateImageId': result['preflight']['releases']['candidate']['imageId'],
        'validUntilUtc': result['validUntilUtc'], 'deploymentPerformed': False}))


if __name__ == '__main__': main()
