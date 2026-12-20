"""Unload old, archived Arisha images and their private BuildKit layers. Dry run by default."""
import argparse
from contextlib import ExitStack
from datetime import datetime, timezone
import fcntl
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tarfile
import time

import host
from host import ROOT, QUEUE, RELEASES, read, require, sha
from monitor import assess_backup
from recovery_bundle import local_engine
from restore_image import archive_config, verify_image

BACKUPS = Path('backups/encrypted')
IMAGE = re.compile(r'sha256:[a-f0-9]{64}')
COPY = '[stage-2 4/5] COPY --from=backend-build /workspace/backend/target/operations-platform-*.jar app.jar'
CHOWN = 'mount / from exec /bin/sh -c mkdir -p /app/tmp /app/artifacts && chown -R vzljot:vzljot /app'
MIN_AGE = 14 * 86400


def docker(*args):
    return subprocess.check_output(['docker', *args], text=True, timeout=90).strip()


def regular(path):
    require(path.is_file() and path.resolve() == ROOT / path, 'Expected an ordinary retained file')
    return path


def backup_image(path, config):
    checksum = regular(path.with_name(path.name + '.sha256')).read_text().strip()
    require(checksum == sha(regular(path)) + '  ' + path.name, 'Encrypted backup checksum mismatch')
    # Stream only. Never extract plaintext or print backup contents.
    command = [config['age'], '--decrypt', '--identity', config['identity'], str(path)]
    with subprocess.Popen(command, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL) as process:
        try:
            identity = None
            with tarfile.open(fileobj=process.stdout, mode='r|gz') as archive:
                for member in archive:
                    if member.name == 'backup/manifest.json':
                        require(identity is None and member.isfile() and member.size <= 16 * 1024**2,
                                'Unexpected backup manifest')
                        identity = json.load(archive.extractfile(member))['image']
            while process.stdout.read(1024**2):
                pass
            require(process.wait(timeout=30) == 0 and IMAGE.fullmatch(identity or ''),
                    'Could not verify backup image')
            return identity
        finally:
            if process.poll() is None:
                process.kill()


def protected_images(record):
    protected = {host.release_id(Path(record[key])) for key in ('candidate', 'rollback')}
    for directory in ('deploy/inventory-permit', 'backups/recovery-bundles', 'backups/encrypted'):
        require(Path(directory).is_dir() and Path(directory).resolve() == ROOT / directory,
                'Missing recovery directory')
    for path in Path('deploy/inventory-permit').glob('*.json'):
        permit = read(regular(path))
        for key in ('applicationImageSha256', 'compatibleRollbackImageSha256'):
            if key in permit:
                protected.add('sha256:' + permit[key])
    for path in Path('backups/recovery-bundles').glob('*/bundle.json'):
        bundle = read(regular(path))
        protected.add(bundle['backupImageId'])
        for item in bundle['images'].values():
            protected.update((item['capturedImageId'], item['configImageId']))
    require(all(IMAGE.fullmatch(item) for item in protected), 'Invalid protected image')
    require(assess_backup(BACKUPS, datetime.now(timezone.utc)) is None, 'Latest backup unavailable')
    points = sorted(BACKUPS.glob('*.tar.gz.age'))
    latest = read(regular(BACKUPS / 'latest.json'))
    require(latest['archive'] in {point.name for point in points}
            and latest['retained'] == len(points), 'Incomplete retained backup set')
    config = read(host.CONFIG)
    protected.update(backup_image(path, config) for path in points)
    return protected


def runtime():
    containers = docker('ps', '-aq', '--no-trunc').splitlines()
    require(containers, 'Cannot identify active containers')
    fmt = '{{.Id}} {{.Image}} {{json .Mounts}}'
    rows = docker('container', 'inspect', '--format', fmt, *containers).splitlines()
    return {identity: (image, sorted(json.loads(mounts), key=lambda m: m['Destination']))
            for identity, image, mounts in (row.split(' ', 2) for row in rows)}


def image_ids():
    return set(docker('image', 'ls', '-aq', '--no-trunc').splitlines())


def eligible(data, available):
    return (data.get('image_id') in available and IMAGE.fullmatch(data['image_id'])
            and data.get('status') in ('BUILT', 'BUILT_VERIFIED_NOT_DEPLOYED', 'DEPLOYED_VERIFIED')
            and re.fullmatch(r'vzljot-operations:[a-z0-9][a-z0-9._-]{1,120}', data.get('image', ''))
            and re.fullmatch(r'[0-9a-f]{64}', data.get('image_archive_sha256', '')) is not None)


def check_image(path, data):
    identity, tag = data['image_id'], data['image']
    archive = regular(path.parent / 'image.tar')
    require(read(regular(path)) == data and sha(archive) == data['image_archive_sha256'],
            'Saved release has changed')
    require(archive_config(archive)[1] == identity, 'Saved image identity mismatch')
    with tarfile.open(archive) as saved:
        entry, = json.load(saved.extractfile('manifest.json'))
        require(entry.get('RepoTags') == [tag] and entry['Layers']
                and all(saved.getmember(layer).isfile() for layer in entry['Layers']),
                'Unexpected saved image tags or layers')
    verified = verify_image(tag, identity, archive)
    require(verified['loadedImageId'] == identity, 'Loaded image changed')
    return json.loads(docker('image', 'inspect', '--format', '{{json .RepoTags}}', identity)) == [tag]


def plan(available, now):
    selected = {}
    for path in sorted(RELEASES.rglob('release.json')):
        data = read(regular(path))
        if not eligible(data, available) or now - path.stat().st_mtime < MIN_AGE:
            continue
        if not (path.parent / 'image.tar').exists():
            continue
        if check_image(path, data):
            selected[data['image_id']] = path, data
    return selected


def cache(*args):
    records = {}
    for block in docker('buildx', 'du', '--verbose', *args).split('\n\n'):
        fields = {k.strip(): v.strip() for k, sep, v in (line.partition(':') for line in block.splitlines()) if sep}
        if 'ID' in fields:
            key = fields['ID']
            require(re.fullmatch('[a-z0-9]{25}', key) and key not in records, 'Invalid cache ID')
            records[key] = fields
    require(records, 'Unrecognized build cache output')
    return records


def private(row):
    return all(row.get(k) == v for k, v in
               {'Mutable': 'false', 'Reclaimable': 'true', 'Shared': 'false', 'Type': 'regular'}.items())


def released_layers(before, after):
    # Only entries that lost their last image reference during this operation.
    require(before.keys() == after.keys(), 'Concurrent build cache change')
    children = {}
    for key, row in after.items():
        children.setdefault(row.get('Parent'), []).append(key)
    result = []
    for key, row in after.items():
        if row.get('Description') != COPY or len(children.get(key, [])) != 1:
            continue
        child, = children[key]
        if (after[child].get('Description') != CHOWN or child in children
                or after.get(row.get('Parent'), {}).get('Description') != '[stage-2 3/5] WORKDIR /app'):
            continue
        if all(before[k].get('Shared') == 'true' and private(after[k]) for k in (child, key)):
            result.extend((child, key))
    return result


def maintain(apply, report, save):
    record = host.active_baseline()
    initial = runtime()
    volumes = set(docker('volume', 'ls', '-q').splitlines())
    images = image_ids()
    protected = protected_images(record) | {row[0] for row in initial.values()}
    selected = plan(images - protected, time.time())
    report.update(candidates=list(selected), freeBeforeBytes=shutil.disk_usage(ROOT).free)
    if not apply or not selected:
        return
    before = cache()
    save()

    def unchanged():
        require(runtime() == initial and volumes == set(docker('volume', 'ls', '-q').splitlines())
                and images == image_ids() and read(host.CURRENT) == record, 'Runtime changed during cleanup')

    for identity, (path, data) in selected.items():
        unchanged()
        require(check_image(path, data), 'Image tag set changed')
        report['pending'] = identity
        save()
        docker('image', 'rm', '--no-prune', identity)
        images.remove(identity)
        unchanged()
        report['removedImages'].append(report.pop('pending'))
        save()

    current = cache()
    layers = released_layers(before, current)
    require(len(layers) <= len(selected) * 2, 'Unexpected number of released layers')
    for key in layers:
        unchanged()
        observed = cache()
        require(current.keys() == observed.keys() and private(observed[key])
                and all(observed[key].get(field) == current[key].get(field)
                        for field in ('Parent', 'Created at', 'Description'))
                and not any(row.get('Parent') == key for row in observed.values()),
                'Build cache changed during cleanup')
        selector = ('--filter', 'id=' + key)
        require(set(cache(*selector)) == {key}, 'BuildKit filter is not exact')
        require(not any(row.get('Parent') == key for row in cache().values()), 'Cache entry still has descendants')
        report['pending'] = key
        save()
        docker('buildx', 'prune', '--force', *selector)
        del current[key]
        require(cache().keys() == current.keys(), 'Unexpected cache removal set')
        report['removedLayers'].append(report.pop('pending'))
        save()
    unchanged()
    require(host.active_baseline() == record, 'Release changed during cleanup')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--apply', action='store_true', help='remove verified unused cache entries')
    args = parser.parse_args()
    os.umask(0o077)
    os.chdir(ROOT)
    require(not any(os.environ.get(k) for k in ('DOCKER_HOST', 'DOCKER_CONTEXT', 'BUILDX_BUILDER'))
            and docker('context', 'show') == 'default', 'Expected the local default Docker context')
    os.environ['BUILDX_BUILDER'] = 'default'
    local_engine()
    report = {'status': 'STARTED', 'started': datetime.now(timezone.utc).isoformat(),
              'removedImages': [], 'removedLayers': []}

    def save():
        if args.apply:
            host.write(QUEUE / 'cache-maintenance.json', report)

    with ExitStack() as locks:
        for path in (QUEUE / '.poll.lock', QUEUE / '.lock', RELEASES / '.release.lock', Path('backups/.backup.lock')):
            lock = locks.enter_context(path.open('a'))
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        try:
            # The monitor uses lock mtime to distinguish maintenance from a stalled job.
            os.utime('backups/.backup.lock', None)
            maintain(args.apply, report, save)
            report.update(status='VERIFIED' if args.apply else 'DRY_RUN',
                          freeAfterBytes=shutil.disk_usage(ROOT).free)
        except BaseException:
            report['status'] = 'STOPPED'
            raise
        finally:
            save()
    print(json.dumps(report))


if __name__ == '__main__':
    try:
        main()
    except BlockingIOError:
        sys.exit(75)
    except (RuntimeError, ValueError, KeyError, OSError, tarfile.TarError, subprocess.SubprocessError) as error:
        sys.exit(str(error))
