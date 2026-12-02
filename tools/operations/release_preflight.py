#!/usr/bin/env python3
"""Bind retained candidate/fallback inputs to a healthy Linux deployment without deploying."""
import argparse
import copy
from datetime import datetime, timezone
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile

from backup import ROOT
from recovery_bundle import linux, local_engine, regular
from recovery_preflight import environment_values
from release_build import (INPUTS, archive_hashes, inspect_application, runtime_identity,
                           validate as validate_source)
from release_source import confined, hash_map, sha
from restore_image import inspect_image, verify_image
from inventory_production_release import (full_controls, native_configuration,
    preflight as native_preflight, prepare as native_permit)
from inventory_image_upgrade import authorized_permit, dependencies as upgrade_dependencies
from runtime_images import immutable_image
from compose_runtime import PROJECT, compose



def require_reassignment_disabled(environment):
    for key in ('VZLJOT_REASSIGN_WRITE_ENABLED', 'VZLJOT_REASSIGN_CONFIRMATION_ENABLED'):
        if environment.get(key, 'false') != 'false':
            raise ValueError('Production release lane requires reassignment writes and confirmations disabled')


def canonical(value):
    return json.dumps(value, sort_keys=True, separators=(',', ':'), ensure_ascii=False).encode()


def digest(value):
    return hashlib.sha256(canonical(value)).hexdigest()


def render(root, override=None):
    command = compose(root)
    if override is not None: command += ['-f', str(override)]
    raw = subprocess.check_output([*command, '--profile', 'maintenance', 'config', '--format', 'json'],
                                  text=True, stderr=subprocess.DEVNULL, timeout=30)
    if len(raw) > 2 * 1024 * 1024: raise ValueError('Release configuration exceeds bounds')
    return json.loads(raw)


def source(directory, legacy=False):
    manifest = json.loads(regular(directory / 'source-manifest.json', 16 * 1024 * 1024).read_bytes())
    if manifest.get('version') == 'release-source-v1': return validate_source(directory)
    if not legacy or 'version' in manifest or manifest.get('nativeActivationAllowed') is not False:
        raise ValueError('Unrecognized retained source preparation')
    # Old retained builds precede release-source-v1. Derive only its missing
    # bookkeeping; the same independent Git/gate/content validator still runs.
    for name in INPUTS: regular(directory / name)
    normalized = manifest | {'version': 'release-source-v1',
        'verifiedSourceFiles': len(archive_hashes(directory / 'source.tar.gz')),
        'verifiedStaticFiles': len(hash_map(directory / 'expected-static.json'))}
    with tempfile.TemporaryDirectory(prefix='.legacy-release-proof-', dir=directory) as temporary:
        location = Path(temporary)
        for name in INPUTS: shutil.copyfile(directory / name, location / name)
        (location / 'source-manifest.json').write_text(json.dumps(normalized))
        return validate_source(location)


def release(root, relative, candidate=False):
    directory = confined(root, relative)
    if not directory.is_relative_to(root / 'artifacts/releases'):
        raise ValueError('Expected a retained Linux release directory')
    names = ('release.json', 'source-manifest.json', *INPUTS, 'image.tar')
    initial = {name: sha(regular(directory / name)) for name in names}
    metadata = json.loads(regular(directory / 'release.json', 16 * 1024 * 1024).read_bytes())
    if (metadata.get('status') not in ('BUILT', 'BUILT_VERIFIED_NOT_DEPLOYED', 'DEPLOYED_VERIFIED')
            or metadata.get('nativeActivationAllowed') is not False
            or candidate and metadata.get('buildVersion') != 'release-build-v1'):
        raise ValueError('Retained release build/status/activation contract differs')
    manifest, static, files = source(directory, legacy=not candidate)
    for key in ('source_commit', 'verification', *[name.replace('.', '_') + '_sha256' for name in INPUTS]):
        if metadata.get(key) != manifest[key]: raise ValueError('Release/source evidence binding differs')
    image = metadata.get('image', '')
    if not re.fullmatch(r'vzljot-operations:[a-z0-9][a-z0-9._-]{1,120}', image):
        raise ValueError('Invalid retained release image tag')
    record = inspect_image(image);identity = record.get('Id')
    if identity != metadata.get('image_id'): raise ValueError('Retained image tag differs from saved identity')
    archive = regular(directory / 'image.tar')
    if sha(archive) != metadata.get('image_archive_sha256'): raise ValueError('Retained image archive changed')
    verify_image(identity, identity, archive, inspect=lambda reference: inspect_image(reference))
    if candidate or metadata.get('buildVersion') == 'release-build-v1':
        runtime_identity(record, manifest['source_commit'])
    elif (record.get('Os') != 'linux' or record.get('Config', {}).get('User') != '10001'
          or record['Config'].get('Entrypoint') != ['java', '-jar', '/app/app.jar']):
        raise ValueError('Legacy fallback runtime user/entrypoint differs')
    with tempfile.TemporaryDirectory(prefix='.preflight-jar-', dir=directory) as temporary:
        jar_hash = inspect_application(identity, Path(temporary) / 'app.jar', static,
                                       files)
    if candidate and jar_hash != metadata.get('applicationJarSha256'):
        raise ValueError('Retained application JAR differs from verified build')
    if any(sha(regular(directory / name)) != value for name, value in initial.items()):
        raise ValueError('Retained release changed during inspection')
    return {'directory': str(directory.relative_to(root)), 'image': image, 'imageId': identity,
            'sourceCommit': manifest['source_commit'], 'verification': manifest['verification'],
            'architecture': record.get('Architecture'), 'jarSha256': jar_hash,
            'files': initial}


def configuration_files(root):
    names = [root / '.env.production', root / 'compose.prod.yml']
    deploy = confined(root, root / 'deploy')
    if deploy.exists():
        for path in deploy.rglob('*'):
            if path.is_symlink(): raise ValueError('Deployment configuration contains a link')
            if path.is_file(): names.append(path)
    if len(names) > 10_000: raise ValueError('Deployment configuration exceeds member bounds')
    return {str(path.relative_to(root)): sha(regular(path, 64 * 1024 * 1024)) for path in names}


def running(root, expected_environment=None):
    raw = subprocess.check_output([*compose(root), 'ps', '--format', 'json'],
                                  text=True, stderr=subprocess.DEVNULL, timeout=15)
    rows = json.loads(raw) if raw.strip().startswith('[') else [json.loads(line) for line in raw.splitlines() if line.strip()]
    if not isinstance(rows, list) or len(rows) != 3 or {row.get('Service') for row in rows} != {'postgres', 'app', 'proxy'}:
        raise ValueError('Unexpected current deployment service set')
    result = {}
    for row in rows:
        name = row['Service']
        if row.get('State') != 'running' or name != 'proxy' and row.get('Health') != 'healthy':
            raise ValueError('Current deployment is not healthy')
        if not re.fullmatch(r'[a-f0-9]{12,64}', row.get('ID', '')): raise ValueError('Invalid deployment container identity')
        container = json.loads(subprocess.check_output(['docker', 'inspect', row['ID']],
                               text=True, stderr=subprocess.DEVNULL, timeout=15))[0]
        labels = container.get('Config', {}).get('Labels', {})
        if (labels.get('com.docker.compose.project') != PROJECT
                or labels.get('com.docker.compose.service') != name):
            raise ValueError('Current container belongs to a different project/service')
        identity = container.get('Id', '')
        if not isinstance(identity, str) or not re.fullmatch(r'[a-f0-9]{64}', identity) or not identity.startswith(row['ID']):
            raise ValueError('Inspected container identity differs from Compose')
        immutable_image(container['Image'])
        result[name] = {'containerId': identity, 'imageId': container['Image']}
        if name == 'app' and expected_environment is not None:
            config = container['Config'];values = {}
            for entry in config.get('Env', []):
                key, separator, value = entry.partition('=')
                if not separator or key in values: raise ValueError('Unexpected application container environment')
                values[key] = value
            require_reassignment_disabled(values)
            if any(key in values if value is None else values.get(key) != str(value)
                   for key, value in expected_environment.items()):
                raise ValueError('Rendered application environment differs from running container')
            if (config.get('User') != '10001' or config.get('Entrypoint') != ['java', '-jar', '/app/app.jar']
                    or config.get('Cmd') not in (None, [])):
                raise ValueError('Running application user/entrypoint/arguments differ')
            result[name]['configuredEnvironmentSha256'] = digest({key: values.get(key) for key in expected_environment})
    return result


def target_graph(current, images, native):
    expected = copy.deepcopy(current)
    for name in ('postgres', 'app', 'migrate', 'proxy'):
        expected['services'][name].update(image=images['app' if name == 'migrate' else name], pull_policy='never')
    if native:
        expected['services']['app']['environment']['VZLJOT_INVENTORY_RUNNING_IMAGE_SHA256'] = images['app'][7:]
    return expected


def override_values(images, native=False):
    result = {'services': {name: {'image': images['app' if name == 'migrate' else name], 'pull_policy': 'never'}
                          for name in ('postgres', 'app', 'migrate', 'proxy')}}
    if native: result['services']['app']['environment'] = {'VZLJOT_INVENTORY_RUNNING_IMAGE_SHA256': images['app'][7:]}
    return result


def prepare(root, candidate, fallback, output, decisions=None):
    linux();local_engine();root = Path(root).resolve()
    output = confined(root, output)
    if not output.is_relative_to(root / 'artifacts/releases') or output.exists():
        raise ValueError('Choose a fresh retained Linux preflight directory')
    envfile = regular(root / '.env.production')
    if envfile.stat().st_mode & 0o077: raise ValueError('Deployment environment must remain private')
    environment_values(envfile)
    decisions = {key: confined(root, value).relative_to(root) if value is not None else None
                 for key, value in (decisions or {}).items()}
    decision_files = {str(confined(root, value).relative_to(root)): sha(regular(confined(root, value)))
                      for value in decisions.values() if value is not None}
    if decisions.get('upgrade'):
        if not decisions.get('compatibility'):raise ValueError('Image upgrade requires its verified compatibility proof')
        decision_files.update(upgrade_dependencies(root,decisions['upgrade'],decisions['compatibility']))
    initial_files = configuration_files(root);initial_graph = render(root)
    if initial_graph.get('name') != PROJECT or set(initial_graph.get('services', {})) != {'postgres', 'app', 'migrate', 'proxy'}:
        raise ValueError('Unexpected current Compose graph')
    current_environment = initial_graph['services']['app']['environment']
    require_reassignment_disabled(current_environment)
    initial_runtime = running(root, current_environment)
    retained = {'candidate': release(root, candidate, candidate=True), 'fallback': release(root, fallback)}
    candidate = Path(retained['candidate']['directory']);fallback = Path(retained['fallback']['directory'])
    if retained['candidate']['imageId'] == retained['fallback']['imageId']:
        raise ValueError('Candidate and fallback images must be distinct')
    if initial_runtime['app']['imageId'] != retained['fallback']['imageId']:
        raise ValueError('Fallback is not the current running application')
    if inspect_image(initial_graph['services']['app']['image'])['Id'] != retained['fallback']['imageId']:
        raise ValueError('Configured application differs from running fallback')
    env = initial_graph['services']['app']['environment']
    if any(str(env.get(key, '')).lower() != 'false' for key in ('BOOTSTRAP_ADMIN_ENABLED', 'OUTBOX_DISPATCH_ENABLED')):
        raise ValueError('Release preflight requires bootstrap administration and external outbox delivery disabled')
    if (env.get('POSTGRES_USER') != 'vzljot_runtime' or env.get('POSTGRES_URL') != 'jdbc:postgresql://postgres:5432/vzljot_operations'
            or env.get('SPRING_PROFILES_ACTIVE') != 'production' or str(env.get('SECURE_COOKIE')).lower() != 'true'):
        raise ValueError('Deployment runtime role/profile/cookie contract differs')
    if (initial_graph['services']['app'].get('user') not in (None, '10001')
            or any(service.get('privileged') or service.get('network_mode') for service in initial_graph['services'].values())):
        raise ValueError('Deployment runtime user/privilege/network contract differs')
    if any(initial_graph['services'][name].get('ports') for name in ('postgres', 'app', 'migrate')):
        raise ValueError('Deployment publishes an internal application/database port')
    native = env.get('VZLJOT_INVENTORY_ENABLED', 'false')
    if native not in ('true', 'false'): raise ValueError('Unknown native registration state')
    if any(env.get(key) not in ('true', 'false') for key in ('VZLJOT_SQL_ENABLED', 'VZLJOT_INVENTORY_SCHEDULE_ENABLED',
               'VZLJOT_PILOT_ENABLED', 'VZLJOT_PILOT_AUTO_REFRESH_ENABLED')):
        raise ValueError('Deployment source/pilot scheduling flags must be explicit')
    images = {'app': retained['candidate']['imageId']}
    for name in ('postgres', 'proxy'):
        reference = immutable_image(initial_graph['services'][name]['image']);record = inspect_image(reference)
        if (record['Id'] != initial_runtime[name]['imageId'] or record.get('Os') != 'linux'
                or record.get('Architecture') != retained['candidate']['architecture']):
            raise ValueError('Dependency runtime/architecture differs')
        images[name] = record['Id']
    if retained['candidate']['architecture'] != retained['fallback']['architecture']:
        raise ValueError('Candidate/fallback CPU architecture differs')
    controls = sorted(full_controls(), key=lambda item: item['installationId']);compat = decisions.get('compatibility')
    inspect_identity = lambda reference: inspect_image(reference)['Id'][7:]
    for item in (candidate, fallback): native_preflight(root, item, controls, compat, inspect=inspect_identity)
    permit = None
    if native == 'true':
        if decisions.get('upgrade'):
            permit = authorized_permit(root,decisions,candidate,fallback,root/'.env.production',inspect_identity)
        else:
            if not all(decisions.get(key) for key in ('packet','decision','retirement','compatibility')):
                raise ValueError('Enabled native registration requires its independently reviewed decision inputs')
            permit = native_permit(root,decisions['packet'],decisions['decision'],compat,
                decisions['retirement'],candidate,fallback,root/'.env.production',inspect=inspect_identity)
    expected = target_graph(initial_graph, images, native == 'true')
    native_configuration(root, expected, retained['candidate']['imageId'][7:], permit, inspect=inspect_identity)
    rollback_graph = target_graph(initial_graph, images | {'app': retained['fallback']['imageId']}, native == 'true')
    native_configuration(root, rollback_graph, retained['fallback']['imageId'][7:], permit, inspect=inspect_identity)
    output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix='.release-preflight-', dir=output.parent) as temporary:
        override = Path(temporary) / 'target.json'
        override.write_text(json.dumps(override_values(images, native == 'true')));override.chmod(0o600)
        if render(root, override) != expected: raise ValueError('Candidate rendering changes unreviewed deployment settings')
    if (configuration_files(root) != initial_files or render(root) != initial_graph or running(root, current_environment) != initial_runtime
            or sorted(full_controls(), key=lambda item: item['installationId']) != controls):
        raise ValueError('Deployment changed during preflight')
    for item in retained.values():
        directory = root / item['directory']
        if (any(sha(regular(directory / name)) != value for name, value in item['files'].items())
                or inspect_image(item['image'])['Id'] != item['imageId']):
            raise ValueError('Retained release changed during preflight')
    if any(sha(regular(root / name)) != value for name, value in decision_files.items()): raise ValueError('Native decisions changed during preflight')
    plan = {'version': 'release-preflight-v1', 'status': 'INPUTS_VERIFIED_NOT_DEPLOYED', 'project': PROJECT,
            'createdAtUtc': datetime.now(timezone.utc).isoformat(), 'releases': retained, 'runtime': initial_runtime,
            'configurationFiles': initial_files, 'currentGraphSha256': digest(initial_graph),
            'candidateGraphSha256': digest(expected), 'fallbackGraphSha256': digest(rollback_graph),
            'nativeControlSha256': digest(controls), 'nativeDecisionFiles': decision_files,
            'fullInstallationsChecked': len(controls), 'nativeRegistrationEnabled': native == 'true',
            'sourceAccessChanged': False, 'ownershipChanged': False, 'deploymentPerformed': False,
            'remainingEvidence': ['fresh-encrypted-backup-and-exact-restore',
                                  'candidate-upgrade-and-fallback-on-restored-database',
                                  'post-deployment-trusted-https-and-static-assets']}
    output.mkdir(mode=0o700)
    path = output / 'preflight.json';path.write_text(json.dumps(plan, indent=2) + '\n');path.chmod(0o600)
    return {'status': plan['status'], 'candidateImageId': images['app'], 'fallbackImageId': retained['fallback']['imageId'],
            'fullInstallationsChecked': len(controls), 'sourceAccessChanged': False, 'deploymentPerformed': False}


def main():
    linux();os.umask(0o077)
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('candidate', 'fallback', 'output'): parser.add_argument('--' + name, required=True, type=Path)
    for name in ('packet', 'decision', 'retirement', 'compatibility', 'upgrade'): parser.add_argument('--' + name, type=Path)
    args = parser.parse_args()
    decisions = {key: getattr(args, key) for key in ('packet', 'decision', 'retirement', 'compatibility', 'upgrade')}
    print(json.dumps(prepare(ROOT, args.candidate, args.fallback, args.output, decisions)))


if __name__ == '__main__': main()
