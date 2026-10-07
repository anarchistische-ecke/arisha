#!/usr/bin/env python3
"""Build/save/inspect a verified source release on the local Linux Docker host."""
import argparse
import fcntl
from datetime import datetime, timezone
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import tarfile
import tempfile
import uuid
import zipfile
from release_source import ROOT, confined, hash_map, sha
from restore_image import verify_image

INPUTS = ('source.tar.gz', 'source.bundle', 'verification.tar.gz', 'expected-static.json')


def archive_hashes(path):
    result = {};total = 0
    with tarfile.open(path) as archive:
        seen = set()
        for member in archive:
            name = Path(member.name)
            if name.is_absolute() or '..' in name.parts or member.name in seen or not (member.isfile() or member.isdir()):
                raise ValueError('Unsafe or duplicate archive member')
            seen.add(member.name)
            if member.isfile():
                total += member.size
                if member.size > 256 * 1024 * 1024 or total > 2 * 1024**3:
                    raise ValueError('Archive exceeds release bounds')
                digest = hashlib.sha256()
                with archive.extractfile(member) as stream:
                    for block in iter(lambda: stream.read(1024 * 1024), b''):
                        digest.update(block)
                result[member.name] = digest.hexdigest()
    return result


def archive_layout(path):
    result = {}
    with tarfile.open(path) as archive:
        for member in archive:
            name = str(Path(member.name))
            if name in result:
                raise ValueError('Duplicate normalized archive member')
            result[name] = ('directory', False) if member.isdir() else ('file', bool(member.mode & 0o111))
    return result


def validate(directory):
    directory = Path(directory).absolute()
    for name in ('source-manifest.json', *INPUTS):
        path = directory / name
        if any(part.is_symlink() for part in (path, *path.parents)) or not path.is_file():
            raise ValueError('Unsafe or missing source release input')
    manifest = json.loads((directory / 'source-manifest.json').read_text())
    if manifest.get('version') != 'release-source-v1' or manifest.get('nativeActivationAllowed') is not False:
        raise ValueError('Unverified source release version/activation scope')
    commit = manifest.get('source_commit', '')
    gate = manifest.get('verification', '')
    if not re.fullmatch(r'[a-f0-9]{40}', commit) or not re.fullmatch(r'[A-Za-z0-9._-]{1,120}', gate):
        raise ValueError('Invalid source/gate identity')
    for name in INPUTS:
        if sha(directory / name) != manifest.get(name.replace('.', '_') + '_sha256'):
            raise ValueError('Source release input hash differs: ' + name)
    evidence = archive_hashes(directory / 'verification.tar.gz')
    if not evidence or any(not name.startswith(gate + '/') for name in evidence):
        raise ValueError('Verification archive identity differs')
    with tarfile.open(directory / 'verification.tar.gz') as archive:
        def read(name):
            member = archive.getmember(gate + '/' + name)
            if not member.isfile() or member.size > 16 * 1024 * 1024:
                raise ValueError('Invalid gate metadata')
            return archive.extractfile(member).read()
        if not re.fullmatch(rb'Backend: [1-9][0-9]* tests, zero skips\. All verification stages passed\.\n', read('SUCCESS.txt')):
            raise ValueError('Full gate did not pass')
        if json.loads(read('workspace-comparison.json')) != {'status': 'MATCH', 'changedDuringGate': []}:
            raise ValueError('Full gate source did not match')
        tested = json.loads(read('tested-source-hashes.json'))
        if read('expected-static.json') != (directory / 'expected-static.json').read_bytes():
            raise ValueError('Frontend evidence differs from full gate')
    source = archive_hashes(directory / 'source.tar.gz')
    if source != tested or len(source) != manifest.get('verifiedSourceFiles'):
        raise ValueError('Archived source differs from full gate')
    static = hash_map(directory / 'expected-static.json')
    if 'index.html' not in static or len(static) != manifest.get('verifiedStaticFiles'):
        raise ValueError('Invalid frontend evidence')
    # Independently reconcile the archive against the actual pinned Git commit,
    # rather than trusting a rewritten manifest plus rewritten source tar.
    with tempfile.TemporaryDirectory(prefix='.release-bundle-', dir=directory) as temporary:
        git = Path(temporary) / 'git';git.mkdir()
        subprocess.run(['git', 'init', '--bare', '--quiet', str(git)], check=True)
        subprocess.run(['git', 'bundle', 'unbundle', str(directory / 'source.bundle')], cwd=git,
                       check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        bundle_source = Path(temporary) / 'source.tar'
        subprocess.run(['git', 'archive', '--format=tar', '-o', str(bundle_source), commit], cwd=git, check=True)
        if archive_hashes(bundle_source) != source or archive_layout(bundle_source) != archive_layout(directory / 'source.tar.gz'):
            raise ValueError('Git bundle/commit differs from source archive')
    return manifest, static, source


def runtime_contract(source):
    if not isinstance(source,dict) or not source:
        raise ValueError('Missing tested runtime source contract')
    resources={};classes=set()
    for name,digest in source.items():
        if not isinstance(name,str): raise ValueError('Invalid tested runtime source member')
        path=Path(name)
        if (path.is_absolute() or '..' in path.parts
                or str(path)!=name or '\\' in name or not re.fullmatch(r'[a-f0-9]{64}',str(digest))):
            raise ValueError('Invalid tested runtime source member')
        resource='backend/src/main/resources/'
        java='backend/src/main/java/'
        if name.startswith(resource):
            relative=name[len(resource):]
            if not relative or relative.endswith('.class') or relative.startswith('static/'):
                raise ValueError('Unsupported tracked runtime resource')
            resources[relative]=digest
        elif name.startswith(java) and name.endswith('.java'):
            classes.add(name[len(java):-5]+'.class')
    if 'application.yml' not in resources or not classes:
        raise ValueError('Missing tested runtime configuration/classes')
    return resources,classes


def inspect_jar(path, expected, source):
    resources,classes=runtime_contract(source)
    prefix='BOOT-INF/classes/'
    with zipfile.ZipFile(path) as jar:
        names=jar.namelist()
        if len(names)!=len(set(names)):
            raise ValueError('Duplicate packaged application member')
        total=0
        for member in jar.infolist():
            relative=Path(member.filename)
            if (relative.is_absolute() or '..' in relative.parts or '\\' in member.filename
                    or str(relative)!=member.filename.rstrip('/')):
                raise ValueError('Unsafe packaged application member')
            total+=member.file_size
            if member.file_size>256*1024*1024 or total>2*1024**3:
                raise ValueError('Packaged application exceeds bounds')
        static={name[len(prefix+'static/'):]:hashlib.sha256(jar.read(name)).hexdigest()
                for name in names if name.startswith(prefix+'static/') and not name.endswith('/')}
        if static!=expected:
            raise ValueError('Packaged frontend differs from full gate')
        actual_resources={name[len(prefix):]:hashlib.sha256(jar.read(name)).hexdigest()
            for name in names if name.startswith(prefix) and not name.endswith(('/','.class'))
            and not name.startswith(prefix+'static/')}
        if actual_resources.get('application.yml')!=resources['application.yml']:
            raise ValueError('Packaged configuration differs from tested source')
        if actual_resources!=resources:
            raise ValueError('Packaged runtime resources differ from tested source')
        packaged_classes={name[len(prefix):] for name in names if name.startswith(prefix) and name.endswith('.class')}
        outer_classes={name.split('$',1)[0]+'.class' if '$' in name else name for name in packaged_classes}
        if outer_classes!=classes or not classes<=packaged_classes:
            raise ValueError('Packaged application classes differ from tested source membership')
        config=jar.read(prefix+'application.yml')
        for value in (b'enabled: ${VZLJOT_INVENTORY_ENABLED:false}', b'enabled: ${OUTBOX_DISPATCH_ENABLED:false}',
                      b'enabled: ${VZLJOT_SQL_ENABLED:false}', b'vzljot-write-enabled: false'):
            if value not in config:
                raise ValueError('Default-off source/delivery contract differs')
    return sha(path)


def runtime_identity(value, commit):
    if not re.fullmatch(r'sha256:[a-f0-9]{64}', value.get('Id', '')) or value.get('Os') != 'linux':
        raise ValueError('Invalid built Linux image identity')
    config = value['Config']
    if config.get('User') != '10001' or config.get('Entrypoint') != ['java', '-jar', '/app/app.jar']:
        raise ValueError('Runtime user/entrypoint differs')
    if (config.get('Labels') or {}).get('org.opencontainers.image.revision') != commit:
        raise ValueError('Image revision differs from verified source')
    return value['Id']


def inspect_application(image, jar, static, source):
    if not sys.platform.startswith('linux'):
        raise ValueError('Runtime image inspection must remain on Linux')
    name = 'vzljot-release-inspect-' + uuid.uuid4().hex[:12]
    container = subprocess.check_output(['docker', 'create', '--pull=never', '--network', 'none', '--name', name,
                                        '--label', 'vzljot.release.inspection=true', image], text=True).strip()
    try:
        subprocess.run(['docker', 'cp', container + ':/app/app.jar', str(jar)],
                       check=True, stdout=subprocess.DEVNULL, timeout=60)
        return inspect_jar(jar, static, source)
    finally:
        subprocess.run(['docker', 'rm', '--volumes', container], check=True, stdout=subprocess.DEVNULL, timeout=30)


def build(directory, image):
    if not sys.platform.startswith('linux'):
        raise ValueError('Saved runtime images must remain on Linux')
    if not re.fullmatch(r'vzljot-operations:[a-z0-9][a-z0-9._-]{1,120}', image):
        raise ValueError('Expected a versioned application image tag')
    directory = confined(ROOT, directory)
    if not directory.is_relative_to(ROOT / 'artifacts/releases'):
        raise ValueError('Expected Linux release directory')
    lock_path = confined(ROOT, ROOT / 'artifacts/releases/.release-build.lock')
    with lock_path.open('a') as lock:
        fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        return _build_locked(directory, image)


def _build_locked(directory, image):
    if not sys.platform.startswith('linux'):
        raise ValueError('Saved runtime images must remain on Linux')
    if any((directory / name).exists() for name in ('release.json', 'image.tar', 'image.tar.partial', 'build.log')):
        raise ValueError('Build attempt already retained; use a fresh prepared release')
    host = os.environ.get('DOCKER_HOST') or subprocess.check_output(
        ['docker', 'context', 'inspect', '--format', '{{.Endpoints.docker.Host}}'], text=True).strip()
    if not host.startswith('unix:///'):
        raise ValueError('Build requires the local Linux Docker socket')
    if subprocess.check_output(['docker', 'info', '--format', '{{.OSType}}'], text=True).strip() != 'linux':
        raise ValueError('Build requires a Linux Docker engine')
    if subprocess.run(['docker', 'image', 'inspect', image], stdout=subprocess.DEVNULL,
                      stderr=subprocess.DEVNULL).returncode == 0:
        raise ValueError('Image tag already exists; never overwrite a saved release')
    manifest, static, source_hashes = validate(directory)
    with tempfile.TemporaryDirectory(prefix='.release-build-', dir=directory) as temporary:
        private = Path(temporary);source = private / 'source';source.mkdir()
        with tarfile.open(directory / 'source.tar.gz') as archive:
            archive.extractall(source, filter='data')
        with (directory / 'build.log').open('x') as log:
            subprocess.run(['docker', 'build', '--label', 'org.opencontainers.image.revision=' + manifest['source_commit'],
                            '-t', image, '.'], cwd=source, check=True, stdout=log, stderr=subprocess.STDOUT, timeout=1200)
        inspected = json.loads(subprocess.check_output(['docker', 'image', 'inspect', image], text=True))[0]
        identity = runtime_identity(inspected, manifest['source_commit'])
        jar_sha = inspect_application(image, private / 'app.jar', static,
                                     source_hashes)
        # Revalidate retained inputs before publishing any successful release record.
        if validate(directory)[0] != manifest:
            raise ValueError('Source release changed during build')
        subprocess.run(['docker', 'save', '-o', str(directory / 'image.tar.partial'), image], check=True, timeout=300)
        verify_image(image, identity, directory / 'image.tar.partial')
        if validate(directory)[0] != manifest:
            raise ValueError('Source release changed during image save')
        os.rename(directory / 'image.tar.partial', directory / 'image.tar')
        result = manifest | {'buildVersion': 'release-build-v1', 'image': image, 'image_id': identity,
                             'image_archive_sha256': sha(directory / 'image.tar'), 'applicationJarSha256': jar_sha,
                             'status': 'BUILT_VERIFIED_NOT_DEPLOYED', 'static_files_verified': len(static),
                             'builtAtUtc': datetime.now(timezone.utc).isoformat()}
        with (directory / 'release.json').open('x') as stream:
            stream.write(json.dumps(result, indent=2) + '\n');stream.flush();os.fsync(stream.fileno())
    return result


def main():
    os.umask(0o077)
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--release', type=Path, required=True)
    parser.add_argument('--image', required=True)
    args = parser.parse_args()
    print(json.dumps(build(args.release, args.image)))


if __name__ == '__main__':
    main()
