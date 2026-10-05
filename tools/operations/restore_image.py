"""Separate exact backup recovery from explicitly pinned candidate upgrade validation."""
import hashlib
import json
from pathlib import Path
import re
import subprocess
import tarfile

from backup import ROOT, file_sha256
from inventory_production_release import saved_release
from inventory_handoff_review import local_file, read


def inspect_image(image):
    return json.loads(subprocess.check_output(['docker', 'image', 'inspect', image],
                                             timeout=30, stderr=subprocess.DEVNULL))[0]


def archive_config(path):
    with tarfile.open(path) as archive:
        def member(name):
            relative = Path(name)
            if relative.is_absolute() or '..' in relative.parts:
                raise ValueError('Invalid saved image member')
            entry = archive.getmember(name)
            if not entry.isfile() or entry.size > 2 * 1024 * 1024:
                raise ValueError('Invalid saved image metadata')
            return archive.extractfile(entry).read()
        entries = json.loads(member('manifest.json'))
        if not isinstance(entries, list) or len(entries) != 1:
            raise ValueError('Expected one saved release image')
        raw = member(entries[0]['Config'])
        return json.loads(raw), 'sha256:' + hashlib.sha256(raw).hexdigest()


def normalized_config(value):
    # Docker inspect projects these empty container defaults even when absent in saved OCI config.
    defaults = {'AttachStderr': False, 'AttachStdin': False, 'AttachStdout': False,
                'OpenStdin': False, 'StdinOnce': False, 'Tty': False,
                'Domainname': '', 'Hostname': '', 'Image': '',
                'Cmd': None, 'Labels': None, 'OnBuild': None, 'Volumes': None}
    return {key: item for key, item in value.items()
            if key not in defaults or type(item) is not type(defaults[key]) or item != defaults[key]}


def verify_image(image, backup_identity, image_archive=None, candidate_release=None,
                 root=ROOT, inspect=inspect_image):
    if not isinstance(backup_identity, str) or not re.fullmatch(r'sha256:[a-f0-9]{64}', backup_identity):
        raise ValueError('Invalid backup image identity')
    inspected = inspect(image)
    actual = inspected['Id']
    if not re.fullmatch(r'sha256:[a-f0-9]{64}', actual):
        raise ValueError('Invalid loaded image identity')
    result = {'scope': 'EXACT_BACKUP_IMAGE', 'backupImageId': backup_identity,
              'loadedImageId': actual}
    if candidate_release is not None:
        root = Path(root).resolve()
        relative = Path(candidate_release)
        if relative.is_absolute():
            relative = relative.relative_to(root)
        directory = root / relative
        # saved_release checks root containment, symlinks, bounded metadata, archive hash and Docker ID.
        candidate = saved_release(root, relative, inspect=lambda tag: inspect(tag)['Id'][7:])
        metadata = read(local_file(root, relative / 'release.json'))
        if actual != 'sha256:' + candidate or image != metadata['image']:
            raise ValueError('Candidate image differs from retained release')
        expected_archive = directory / 'image.tar'
        if image_archive is not None and Path(image_archive).resolve() != expected_archive:
            raise ValueError('Candidate archive differs from retained release')
        image_archive = expected_archive
        # The source/evidence bytes are part of the candidate identity, not merely an image tag.
        if not isinstance(metadata.get('source_commit'), str) or not re.fullmatch(r'[a-f0-9]{40}', metadata['source_commit']):
            raise ValueError('Candidate source identity missing')
        for name in ('source.tar.gz', 'source.bundle', 'verification.tar.gz', 'expected-static.json'):
            path = local_file(root, relative / name)
            expected = metadata.get(name.replace('.', '_') + '_sha256')
            if not isinstance(expected, str) or not re.fullmatch(r'[a-f0-9]{64}', expected) or file_sha256(path) != expected:
                raise ValueError('Candidate source evidence differs')
        result.update(scope='CANDIDATE_UPGRADE', sourceCommit=metadata['source_commit'],
                      releaseMetadataSha256=file_sha256(directory / 'release.json'))
    elif actual != backup_identity and image_archive is None:
        raise ValueError('Image ID differs; supply its saved archive to verify the config digest')

    if image_archive is not None:
        archived, config_identity = archive_config(image_archive)
        # The exact saved config digest is authoritative on classic Docker; inspect adds container defaults.
        config_matches = config_identity == actual or normalized_config(archived['config']) == normalized_config(inspected['Config'])
        if (not config_matches or archived['rootfs']['diff_ids'] != inspected['RootFS']['Layers']
                or archived['architecture'] != inspected['Architecture'] or archived['os'] != inspected['Os']):
            raise ValueError('Saved/loaded release content differs')
        if candidate_release is None and actual != backup_identity and config_identity != backup_identity:
            raise ValueError('Saved/loaded release content differs from backup image identity')
        result.update(imageArchiveSha256=file_sha256(image_archive), savedConfigImageId=config_identity)
    return result
