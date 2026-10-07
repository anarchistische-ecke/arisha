"""Validate private recovery contents before extraction or Docker operations."""
import hashlib
from datetime import datetime, timezone
import json
import math
import os
from pathlib import Path, PurePosixPath
import re
import stat
import subprocess
import tarfile

from backup import file_sha256

MAX_METADATA_BYTES = 16 * 1024 * 1024
MAX_RECOVERY_BYTES = 64 * 1024**3
MAX_MEMBERS = 200_000
REQUIRED = {'postgres.dump', 'configuration/.env.production',
            'configuration/compose.prod.yml', 'configuration/deploy/sql/postgres-roles.sql'}
CA_ROOT = 'caddy-data/caddy/pki/authorities/local/'
HTTPS_REQUIRED = {'configuration/deploy/Caddyfile',
                  *(CA_ROOT + name + suffix for name in ('root', 'intermediate') for suffix in ('.crt', '.key'))}


def relative_name(name):
    if not isinstance(name, str) or not name or '\\' in name:
        raise ValueError('Invalid recovery member path')
    path = PurePosixPath(name)
    if path.is_absolute() or name == '.' or '..' in path.parts or str(path) != name or len(path.parts) > 64:
        raise ValueError('Invalid recovery member path')
    return name


def unique_object(pairs):
    result = {}
    for key, value in pairs:
        if key in result:
            raise ValueError('Duplicate recovery metadata key')
        result[key] = value
    return result


def manifest_bytes(raw):
    if len(raw) > MAX_METADATA_BYTES:
        raise ValueError('Recovery metadata exceeds bounds')
    value = json.loads(raw, object_pairs_hook=unique_object)
    if not isinstance(value, dict) or type(value.get('format')) is not int or value['format'] != 1:
        raise ValueError('Unsupported recovery format')
    if not isinstance(value.get('image'), str) or not re.fullmatch(r'sha256:[a-f0-9]{64}', value['image']):
        raise ValueError('Invalid recovery image identity')
    files = value.get('files')
    if not isinstance(files, dict) or not REQUIRED <= files.keys() or 'manifest.json' in files:
        raise ValueError('Recovery manifest is incomplete')
    for name, digest in files.items():
        relative_name(name)
        if not isinstance(digest, str) or not re.fullmatch(r'[a-f0-9]{64}', digest):
            raise ValueError('Invalid recovery member digest')
    return value


def environment_values(path):
    if path.stat().st_size > MAX_METADATA_BYTES:
        raise ValueError('Recovery environment exceeds bounds')
    values = {}
    for line in path.read_text().splitlines():
        line = line.strip()
        if not line or line.startswith('#'):
            continue
        key, separator, value = line.partition('=')
        if not separator or not re.fullmatch(r'[A-Z][A-Z0-9_]*', key):
            raise ValueError('Invalid recovery environment entry')
        if key in values:
            raise ValueError('Duplicate recovery environment key: ' + key)
        values[key] = value.strip().strip('\"\'')
    return values


def environment(path):
    values = environment_values(path)
    hostname = values.get('APP_HOSTNAME', '')
    if not re.fullmatch(r'[A-Za-z0-9][A-Za-z0-9.-]{0,252}', hostname):
        raise ValueError('Recovery hostname is missing or invalid')
    if not values.get('POSTGRES_PASSWORD'):
        raise ValueError('Recovery database credential is missing')
    roles = [values.get(key, '') for key in ('POSTGRES_RUNTIME_PASSWORD', 'POSTGRES_MIGRATION_PASSWORD')]
    if any(not re.fullmatch(r'[a-f0-9]{64}', password) for password in roles) or roles[0] == roles[1]:
        raise ValueError('Recovery runtime/migration credentials are missing or not separate')
    return hostname


def openssl(*arguments, input=None):
    # Capture diagnostics privately: OpenSSL or malformed input must not leak key/configuration bytes.
    result = subprocess.run(['openssl', *map(str, arguments)], input=input,
                            stdout=subprocess.PIPE, stderr=subprocess.PIPE, timeout=15)
    if result.returncode or len(result.stdout) > MAX_METADATA_BYTES:
        raise ValueError('Recovery certificate/key validation failed')
    return result.stdout


def certificates(directory):
    root = directory / CA_ROOT
    for name in ('root', 'intermediate'):
        certificate = root / (name + '.crt');key = root / (name + '.key')
        if not certificate.is_file() or not key.is_file():
            raise ValueError('Recovery HTTPS CA material is incomplete')
        if name == 'root':
            openssl('x509', '-in', certificate, '-checkend', '0', '-noout')
        public = openssl('x509', '-in', certificate, '-pubkey', '-noout')
        cert_public = openssl('pkey', '-pubin', '-outform', 'DER', input=public)
        key_public = openssl('pkey', '-in', key, '-passin', 'pass:', '-pubout', '-outform', 'DER')
        if cert_public != key_public:
            raise ValueError('Recovery certificate/key pair differs')
    openssl('verify', '-CAfile', root / 'root.crt', root / 'root.crt')
    dates = openssl('x509', '-in', root / 'intermediate.crt', '-noout', '-startdate', '-enddate').decode().splitlines()
    if len(dates) != 2 or not dates[0].startswith('notBefore=') or not dates[1].startswith('notAfter='):
        raise ValueError('Invalid recovery intermediate validity')
    start, end = [datetime.strptime(line.partition('=')[2], '%b %d %H:%M:%S %Y GMT').replace(tzinfo=timezone.utc)
                  for line in dates]
    now = datetime.now(timezone.utc)
    if start > now or end <= start:
        raise ValueError('Invalid recovery intermediate validity')
    # Caddy can renew an expired intermediate using the retained valid root/key.
    # Validate its original chain at issuance rather than rejecting an older backup.
    openssl('verify', '-attime', str(int(start.timestamp()) + 1), '-CAfile', root / 'root.crt', root / 'intermediate.crt')
    return {'certificateKeyPairsChecked': 2, 'intermediateRenewalRequired': end <= now,
            'webCaRootSha256': file_sha256(root / 'root.crt')}


def verify_backup(directory, require_https=False):
    directory = Path(directory).absolute()
    if any(path.is_symlink() for path in (directory, *directory.parents)) or not directory.is_dir():
        raise ValueError('Unsafe recovery directory')
    files = {};total = 0
    for count, path in enumerate(directory.rglob('*'), 1):
        if count > MAX_MEMBERS:
            raise ValueError('Recovery member count exceeds bounds')
        mode = path.lstat().st_mode
        if not (stat.S_ISDIR(mode) or stat.S_ISREG(mode)):
            raise ValueError('Recovery contains a link or special member')
        if stat.S_ISREG(mode):
            total += path.stat().st_size
            if total > MAX_RECOVERY_BYTES:
                raise ValueError('Recovery size exceeds bounds')
            files[relative_name(path.relative_to(directory).as_posix())] = path
    metadata = files.get('manifest.json')
    if metadata is None or metadata.stat().st_size > MAX_METADATA_BYTES:
        raise ValueError('Recovery manifest is missing or exceeds bounds')
    manifest = manifest_bytes(metadata.read_bytes())
    if set(files) != set(manifest['files']) | {'manifest.json'}:
        raise ValueError('Recovery members differ from manifest')
    for name, expected in manifest['files'].items():
        if file_sha256(files[name]) != expected:
            raise ValueError('Recovery checksum mismatch: ' + name)
    with files['postgres.dump'].open('rb') as dump:
        if dump.read(5) != b'PGDMP':
            raise ValueError('Recovery database dump is not PostgreSQL custom format')
    environment(files['configuration/.env.production'])
    if require_https and not HTTPS_REQUIRED <= files.keys():
        raise ValueError('Recovery HTTPS CA material/configuration is incomplete')
    checked = certificates(directory) if require_https else {'certificateKeyPairsChecked': 0, 'intermediateRenewalRequired': False}
    return {'status': 'VERIFIED_CONTENTS', 'image': manifest['image'],
            'verifiedFiles': len(manifest['files']), 'verifiedBytes': total,
            'databaseCredentialsChecked': True, **checked}


def extract_backup(archive_path, destination, require_https=False):
    """Reject unsafe/mismatched archives before writing any recovered members."""
    destination = Path(destination).absolute()
    if (not destination.is_dir() or any(path.is_symlink() for path in (destination, *destination.parents))
            or any(destination.iterdir())):
        raise ValueError('Recovery extraction requires an empty private directory')
    destination.chmod(0o700)
    with tarfile.open(archive_path, 'r:gz') as archive:
        seen = set();files = {};total = 0;members = []
        for member in archive:
            name = relative_name(member.name.rstrip('/') if member.isdir() else member.name)
            if name in seen or (name != 'backup' and not name.startswith('backup/')):
                raise ValueError('Duplicate or unexpected recovery archive member')
            seen.add(name)
            if not (member.isdir() or member.isfile()) or (name == 'backup' and not member.isdir()):
                raise ValueError('Recovery archive contains a link or special member')
            if member.size < 0 or (member.isdir() and member.size != 0) or not math.isfinite(member.mtime):
                raise ValueError('Invalid recovery member timestamp')
            members.append((name, member))
            total += member.size
            if len(members) > MAX_MEMBERS or total > MAX_RECOVERY_BYTES:
                raise ValueError('Recovery archive exceeds bounds')
            if member.isfile():
                files[name.removeprefix('backup/')] = member
        metadata = files.get('manifest.json')
        if metadata is None or metadata.size > MAX_METADATA_BYTES:
            raise ValueError('Recovery manifest is missing or exceeds bounds')
        manifest = manifest_bytes(archive.extractfile(metadata).read())
        if set(files) != set(manifest['files']) | {'manifest.json'}:
            raise ValueError('Recovery archive members differ from manifest')
        file_paths = {'backup/' + name for name in files}
        if any(str(parent) in file_paths for name, _ in members for parent in PurePosixPath(name).parents):
            raise ValueError('Recovery archive file conflicts with a directory')
        for name, expected in manifest['files'].items():
            digest = hashlib.sha256()
            with archive.extractfile(files[name]) as stream:
                for block in iter(lambda: stream.read(1024 * 1024), b''):
                    digest.update(block)
            if digest.hexdigest() != expected:
                raise ValueError('Recovery archive checksum mismatch: ' + name)
        # No archive-controlled permissions, links or ownership are restored.
        def private_directory(path):
            if path != destination:
                private_directory(path.parent)
                path.mkdir(exist_ok=True, mode=0o700)
                path.chmod(0o700)
        for name, member in members:
            target = destination / name
            if member.isdir():
                private_directory(target)
            else:
                private_directory(target.parent)
                with archive.extractfile(member) as source, target.open('xb') as output:
                    for block in iter(lambda: source.read(1024 * 1024), b''):
                        output.write(block)
                target.chmod(0o600)
                # RPO evidence uses the original dump age, not extraction time.
                os.utime(target, (member.mtime, member.mtime))
    restored = destination / 'backup'
    report = verify_backup(restored, require_https=require_https)
    return restored, report
