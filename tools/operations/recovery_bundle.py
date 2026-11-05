#!/usr/bin/env python3
"""Package/verify/exercise an exact Linux recovery without registry or checkout dependencies."""
import argparse
from datetime import datetime, timezone
import fcntl
import json
import os
from pathlib import Path
import platform
import re
import shutil
import stat
import struct
import subprocess
import sys
import tarfile
import tempfile
from time import monotonic

from backup import ROOT
from owned_process import install_termination_handler, run_owned
from recovery_bootstrap import extract_source, private_path, sha, verify_files
from recovery_preflight import extract_backup
from release_build import archive_hashes, validate as validate_source
from release_source import confined
from restore_image import archive_config, inspect_image, verify_image
from runtime_images import POSTGRES_IMAGE, PROXY_IMAGE

SOURCE_INPUTS = ('source-manifest.json', 'source.tar.gz', 'source.bundle', 'verification.tar.gz', 'expected-static.json')
TOOLS = {'tools/operations/recovery_bundle.py', 'tools/operations/recovery_bootstrap.py',
         'tools/operations/runtime_images.py', 'tools/operations/restore_drill.py',
         'tools/operations/pilot_reading_restore.py',
         'tools/operations/owned_process.py', 'tools/operations/recovery_preflight.py',
         'tools/operations/isolated_upgrade.py',
         'tools/operations/release_rollback.py', 'tools/operations/release_preflight.py',
         'tools/operations/inventory_image_upgrade.py', 'tools/operations/inventory_production_release.py',
         'tools/operations/release_schema.py',
         'tools/operations/stage_uute_baseline.py', 'tools/discovery/prepare_uute_import.py',
         'tools/operations/compose_runtime.py',
         'tools/operations/recovery_install.py', 'tools/operations/recovery_jobs.py',
         'tools/operations/provision_roles.py', 'tools/operations/encrypted_backup.py',
         'tools/operations/backup.py', 'tools/operations/metrics_collector.py', 'tools/operations/public_status.py',
         'tools/operations/monitor.py', 'compose.prod.yml', 'deploy/sql/postgres-roles.sql'}
DEPENDENCIES = {'postgres': POSTGRES_IMAGE, 'proxy': PROXY_IMAGE}
ARCHITECTURES = {'amd64': ('x86_64', 62), 'arm64': ('aarch64', 183)}


def linux():
    if not sys.platform.startswith('linux'):
        raise ValueError('Recovery bundles and runtime images must remain on Linux')


def local_engine():
    linux()
    host = os.environ.get('DOCKER_HOST') or subprocess.check_output(
        ['docker', 'context', 'inspect', '--format', '{{.Endpoints.docker.Host}}'], text=True).strip()
    if not host.startswith('unix:///'):
        raise ValueError('Recovery requires the local Linux Docker socket')
    if subprocess.check_output(['docker', 'info', '--format', '{{.OSType}}'], text=True).strip() != 'linux':
        raise ValueError('Recovery requires a Linux Docker engine')


def host_tools():
    for command in ('git', 'docker', 'openssl', 'curl'):
        if shutil.which(command) is None:
            raise ValueError('Missing recovery host prerequisite: ' + command)
    probe = subprocess.run(['openssl', 'kdf', '-keylen', '32', '-kdfopt', 'pass:SYNTHETIC_HOST_CHECK',
                            '-kdfopt', 'salt:SYNTHETIC_HOST_SALT', '-kdfopt', 'iter:2', '-kdfopt', 'lanes:1',
                            '-kdfopt', 'memcost:16384', 'ARGON2ID'], stdout=subprocess.PIPE,
                           stderr=subprocess.PIPE, text=True, timeout=15)
    if probe.returncode or not re.fullmatch(r'[a-fA-F0-9]{64}', probe.stdout.replace(':', '').strip()):
        raise ValueError('Recovery requires working OpenSSL ARGON2ID support')


def regular(path, max_bytes=32 * 1024**3):
    path = private_path(path)
    if not path.is_file() or not stat.S_ISREG(path.stat().st_mode) or path.stat().st_size > max_bytes:
        raise ValueError('Recovery input is missing or exceeds bounds')
    return path


def identity_file(path):
    path = regular(path, 64 * 1024)
    if path.stat().st_mode & 0o077:
        raise ValueError('Recovery identity must have private owner-only permissions')
    return path


def age_architecture(path, architecture):
    with regular(path, 128 * 1024 * 1024).open('rb') as stream:
        header = stream.read(20)
    if (architecture not in ARCHITECTURES or len(header) != 20 or header[:6] != b'\x7fELF\x02\x01'
            or struct.unpack('<H', header[18:20])[0] != ARCHITECTURES[architecture][1]):
        raise ValueError('Recovery age binary does not match the Linux image architecture')


def copy_private(source, target, executable=False):
    regular(source)
    target.parent.mkdir(parents=True, exist_ok=True, mode=0o700)
    shutil.copyfile(source, target)
    target.chmod(0o700 if executable else 0o600)


def source_contract(directory):
    manifest, _, files = validate_source(directory)
    if not TOOLS <= files.keys():
        raise ValueError('Tested source does not contain the standalone recovery tools')
    if any(sha(ROOT / name) != files[name] for name in TOOLS):
        raise ValueError('Recovery runner differs from tested tools; use that source checkout or its bundle launcher')
    return manifest


def point_inputs(backups):
    latest_path = regular(backups / 'latest.json', 16 * 1024 * 1024)
    latest = json.loads(latest_path.read_bytes())
    name = latest.get('archive', '')
    if (latest.get('status') != 'VERIFIED_LOCAL' or not isinstance(name, str)
            or not re.fullmatch(r'[A-Za-z0-9._-]+\.tar\.gz\.age', name)):
        raise ValueError('Expected a verified encrypted recovery point')
    archive = regular(backups / name, 15_000_000_000)
    checksum = regular(backups / (name + '.sha256'), 1024)
    if checksum.read_text().strip() != sha(archive) + '  ' + name:
        raise ValueError('Encrypted recovery point checksum differs')
    return latest, archive, checksum


def image_record(path, reference, expected_identity):
    tag_free_archive(path)
    checked = verify_image(reference, expected_identity, path)
    config, config_id = archive_config(path)
    if config.get('os') != 'linux' or config.get('architecture') not in ARCHITECTURES:
        raise ValueError('Unsupported recovery image operating system/architecture')
    return {'reference': reference, 'capturedImageId': checked['loadedImageId'],
            'configImageId': config_id, 'architecture': config['architecture']}


def tag_free_archive(path):
    with tarfile.open(path) as archive:
        member = archive.getmember('manifest.json')
        if not member.isfile() or member.size > 2 * 1024 * 1024:
            raise ValueError('Invalid saved recovery image metadata')
        entries = json.loads(archive.extractfile(member).read())
    if not isinstance(entries, list) or len(entries) != 1 or entries[0].get('RepoTags') not in (None, []):
        raise ValueError('Recovery images must be saved without repository tags')


def save_dependency(name, stage):
    reference = DEPENDENCIES[name]
    inspected = inspect_image(reference)
    repository, digest = reference.split('@')
    repository = repository.split(':')[0]
    allowed = {repository + '@' + digest, 'docker.io/library/' + repository + '@' + digest}
    if not allowed.intersection(inspected.get('RepoDigests', [])):
        raise ValueError('Recovery dependency does not match the pinned repository digest')
    target = stage / ('images/' + name + '.tar')
    target.parent.mkdir(parents=True, exist_ok=True, mode=0o700)
    run_owned(['docker', 'save', '-o', str(target), inspected['Id']], timeout=300, stdout=subprocess.DEVNULL)
    target.chmod(0o600)
    return image_record(target, inspected['Id'], inspected['Id']) | {'reference': reference}


def validate(directory):
    directory = private_path(directory)
    manifest = verify_files(directory)
    source = source_contract(directory / 'source')
    if (source['source_commit'] != manifest.get('toolsSourceCommit')
            or source['verification'] != manifest.get('verification')):
        raise ValueError('Recovery tools source/gate identity differs')
    latest, _, _ = point_inputs(directory / 'backup')
    if latest['archive'] != manifest.get('recoveryPoint'):
        raise ValueError('Recovery point identity differs')
    images = manifest.get('images')
    if not isinstance(images, dict) or set(images) != {'application', 'postgres', 'proxy'}:
        raise ValueError('Recovery dependency set is incomplete')
    expected_files = {'bootstrap.py', 'bin/age', 'backup/latest.json',
                      'backup/' + latest['archive'], 'backup/' + latest['archive'] + '.sha256',
                      *('source/' + name for name in SOURCE_INPUTS),
                      *('images/' + name + '.tar' for name in images)}
    if set(manifest['files']) != expected_files:
        raise ValueError('Recovery bundle payload set differs')
    if sha(directory / 'bootstrap.py') != archive_hashes(directory / 'source/source.tar.gz')['tools/operations/recovery_bootstrap.py']:
        raise ValueError('Standalone launcher differs from tested source')
    architectures = set()
    for name, value in images.items():
        if not isinstance(value, dict) or any(not re.fullmatch(r'sha256:[a-f0-9]{64}', str(value.get(key, '')))
                                            for key in ('capturedImageId', 'configImageId')):
            raise ValueError('Invalid recovery image identity')
        config, config_id = archive_config(directory / ('images/' + name + '.tar'))
        tag_free_archive(directory / ('images/' + name + '.tar'))
        if config_id != value['configImageId'] or config.get('os') != 'linux' or config.get('architecture') != value.get('architecture'):
            raise ValueError('Recovery image archive configuration differs')
        architectures.add(value['architecture'])
        if name in DEPENDENCIES and value.get('reference') != DEPENDENCIES[name]:
            raise ValueError('Recovery dependency pin differs')
    if len(architectures) != 1:
        raise ValueError('Recovery images use different architectures')
    architecture = architectures.pop()
    age_architecture(directory / 'bin/age', architecture)
    backup_id = manifest.get('backupImageId')
    if not re.fullmatch(r'sha256:[a-f0-9]{64}', str(backup_id)) or backup_id not in (
            images['application']['capturedImageId'], images['application']['configImageId']):
        raise ValueError('Saved application is not the exact backup image')
    if manifest['files']['bin/age']['executable'] is not True:
        raise ValueError('Recovery age binary is not executable')
    return manifest


def pack(source, image, image_archive, age, identity, output):
    linux()
    output = confined(ROOT, output)
    if not output.is_relative_to(ROOT / 'backups/recovery-bundles') or output.exists():
        raise ValueError('Use a fresh private Linux recovery-bundle directory')
    source = confined(ROOT, source);source_contract(source)
    identity = identity_file(identity)
    regular(age, 128 * 1024 * 1024);regular(image_archive)
    host_tools();local_engine()
    backups = ROOT / 'backups/encrypted'
    latest, encrypted, checksum = point_inputs(backups)
    output.parent.mkdir(parents=True, exist_ok=True, mode=0o700)
    with (ROOT / 'backups/.recovery-bundle.lock').open('a') as lock:
        fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        # Includes both dependency image saves plus copying the retained app image/backup.
        if shutil.disk_usage(output.parent).free < encrypted.stat().st_size + Path(image_archive).stat().st_size + 4 * 1024**3:
            raise ValueError('Insufficient disk reserve for recovery packaging')
        with tempfile.TemporaryDirectory(prefix='.recovery-package-', dir=output.parent) as temporary:
            stage = Path(temporary)
            for name in SOURCE_INPUTS: copy_private(source / name, stage / 'source' / name)
            tested = source_contract(stage / 'source')
            for path in (encrypted, checksum, backups / 'latest.json'):
                copy_private(path, stage / 'backup' / path.name)
            copy_private(age, stage / 'bin/age', executable=True)
            original_config, _ = archive_config(Path(image_archive))
            architecture = original_config.get('architecture')
            age_architecture(stage / 'bin/age', architecture)
            if platform.machine() != ARCHITECTURES[architecture][0]:
                raise ValueError('Recovery packaging architecture differs from this host')
            version = subprocess.check_output([str(stage / 'bin/age'), '--version'], text=True,
                                              stderr=subprocess.DEVNULL, timeout=15).strip()
            if not version or len(version) > 200:
                raise ValueError('Invalid packaged age version')
            with tempfile.TemporaryDirectory(prefix='.recovery-contents-', dir=stage) as plaintext:
                private = Path(plaintext);decrypted = private / 'backup.tar.gz'
                run_owned([str(stage / 'bin/age'), '--decrypt', '--identity', str(identity), '--output',
                           str(decrypted), str(stage / 'backup' / encrypted.name)], timeout=120,
                          stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
                contents = private / 'contents';contents.mkdir(mode=0o700)
                _, preflight = extract_backup(decrypted, contents, require_https=True)
            original = verify_image(image, preflight['image'], Path(image_archive))
            application = stage / 'images/application.tar';application.parent.mkdir(mode=0o700)
            run_owned(['docker', 'save', '-o', str(application), original['loadedImageId']],
                      timeout=300, stdout=subprocess.DEVNULL)
            application.chmod(0o600)
            images = {'application': image_record(application, original['loadedImageId'], preflight['image'])}
            for name in DEPENDENCIES: images[name] = save_dependency(name, stage)
            with tempfile.TemporaryDirectory(prefix='.recovery-launcher-', dir=stage) as code:
                extracted = Path(code);extract_source(stage / 'source/source.tar.gz', extracted)
                copy_private(extracted / 'tools/operations/recovery_bootstrap.py', stage / 'bootstrap.py')
            files = {path.relative_to(stage).as_posix(): {'sha256': sha(path), 'bytes': path.stat().st_size,
                     'executable': bool(path.stat().st_mode & 0o100)} for path in sorted(stage.rglob('*')) if path.is_file()}
            manifest = {'version': 'recovery-bundle-v1', 'status': 'PACKAGED_VERIFIED_NOT_EXERCISED',
                        'nativeActivationAllowed': False, 'toolsSourceCommit': tested['source_commit'],
                        'verification': tested['verification'], 'recoveryPoint': encrypted.name,
                        'backupImageId': preflight['image'], 'images': images, 'ageVersion': version,
                        'preflightAtPackaging': preflight, 'backupFinishedAtUtc': latest.get('finishedAtUtc'),
                        'createdAtUtc': datetime.now(timezone.utc).isoformat(), 'files': files}
            (stage / 'bundle.json').write_text(json.dumps(manifest, indent=2) + '\n')
            (stage / 'bundle.json').chmod(0o600)
            validate(stage)
            output.mkdir(mode=0o700)
            try:
                for path in stage.iterdir(): os.rename(path, output / path.name)
            except BaseException:
                shutil.rmtree(output);raise
    return {'status': manifest['status'], 'toolsSourceCommit': manifest['toolsSourceCommit'],
            'recoveryPoint': manifest['recoveryPoint'], 'files': len(files)}


def load_image(path, record):
    tag_free_archive(path)
    result = subprocess.run(['docker', 'load', '-i', str(path)], check=True, stdout=subprocess.PIPE,
                            stderr=subprocess.PIPE, text=True, timeout=300)
    references = re.findall(r'^Loaded image(?: ID)?: (\S+)\s*$', result.stdout, re.MULTILINE)
    if len(references) != 1:
        raise ValueError('Expected exactly one loaded recovery image')
    checked = verify_image(references[0], record['configImageId'], path)
    return checked['loadedImageId']


def exercise(directory, identity, output):
    linux()
    directory = private_path(directory);output = private_path(output)
    if output.exists() or output.is_relative_to(directory):
        raise ValueError('Use a fresh report directory outside the immutable bundle')
    manifest = validate(directory);identity = identity_file(identity)
    architecture = manifest['images']['application']['architecture']
    if platform.machine() != ARCHITECTURES[architecture][0]:
        raise ValueError('Recovery bundle architecture differs from this host')
    host_tools();local_engine()
    output.parent.mkdir(parents=True, exist_ok=True, mode=0o700);output.mkdir(mode=0o700)
    started = monotonic()
    report = {'result': 'FAIL', 'scope': 'ISOLATED_BUNDLE_BOOTSTRAP', 'productionModified': False,
              'toolsSourceCommit': manifest['toolsSourceCommit'], 'recoveryPoint': manifest['recoveryPoint'],
              'stage': 'PREPARED'}
    try:
        with tempfile.TemporaryDirectory(prefix='.recovery-exercise-', dir=output) as temporary:
            private = Path(temporary);decrypted = private / 'backup.tar.gz'
            run_owned([str(directory / 'bin/age'), '--decrypt', '--identity', str(identity), '--output', str(decrypted),
                       str(directory / 'backup' / manifest['recoveryPoint'])], timeout=120,
                      stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
            contents = private / 'contents';contents.mkdir(mode=0o700)
            restored, preflight = extract_backup(decrypted, contents, require_https=True)
            if preflight['image'] != manifest['backupImageId']:
                raise ValueError('Decrypted backup image differs from packaged recovery point')
            report['stage'] = 'DECRYPTED_PREFLIGHT'
            loaded = {name: load_image(directory / ('images/' + name + '.tar'), value)
                      for name, value in manifest['images'].items()}
            report['stage'] = 'DEPENDENCIES_LOADED'
            source = private / 'source';source.mkdir(mode=0o700)
            extract_source(directory / 'source/source.tar.gz', source)
            command = [sys.executable, str(source / 'tools/operations/restore_drill.py'), str(restored),
                       '--app-image', loaded['application'], '--image-archive', str(directory / 'images/application.tar'),
                       '--postgres-image', loaded['postgres'], '--proxy-image', loaded['proxy'],
                       '--https-workflow', '--xlsx-export', '--selected-xlsx-export', '--metrics',
                       '--inventory-metrics', '--durable-inventory', '--reading-xlsx', '--history',
                       '--jobs', '--users', '--login-source', '--password-policy', '--search', '--events']
            with (output / 'restore.log').open('x') as log:
                os.fchmod(log.fileno(), 0o600)
                run_owned(command, timeout=1200, stdout=log, stderr=subprocess.STDOUT)
            restored_report = json.loads((restored / 'restore-verification.json').read_bytes())
            if restored_report.get('result') != 'PASS':
                raise ValueError('Packaged isolated restore did not pass')
            if validate(directory) != manifest:
                raise ValueError('Recovery bundle changed during exercise')
            report.update(result='PASS', stage='COMPLETE', recoveryPreflight=preflight, loadedImages=loaded, restore=restored_report)
    except BaseException as error:
        report['failureType'] = type(error).__name__
        raise
    finally:
        report['elapsedSeconds'] = round(monotonic() - started, 2)
        (output / 'exercise.json').write_text(json.dumps(report, indent=2) + '\n')
        (output / 'exercise.json').chmod(0o600)
    return report


def main():
    linux();os.umask(0o077);install_termination_handler()
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest='command', required=True)
    package = commands.add_parser('pack')
    package.add_argument('--source', type=Path, required=True)
    package.add_argument('--image', required=True)
    package.add_argument('--image-archive', type=Path, required=True)
    package.add_argument('--age', type=Path, required=True)
    package.add_argument('--identity-file', type=Path, required=True)
    package.add_argument('--output', type=Path, required=True)
    verify = commands.add_parser('verify');verify.add_argument('--bundle', type=Path, required=True)
    run = commands.add_parser('exercise');run.add_argument('--bundle', type=Path, required=True)
    run.add_argument('--identity-file', type=Path, required=True);run.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    if args.command == 'pack':
        result = pack(args.source, args.image, args.image_archive, args.age, args.identity_file, args.output)
    elif args.command == 'verify':
        result = {'status': validate(args.bundle)['status'], 'scope': 'CONTENTS_ONLY_NOT_EXERCISED'}
    else:
        result = exercise(args.bundle, args.identity_file, args.output)
    print(json.dumps(result))


if __name__ == '__main__':
    main()
