#!/usr/bin/env python3
"""Linux-only native inventory evidence using the exact deployed adapter/driver.

metadata reads five TOP(0) projections; capture additionally reads their bounded
SNAPSHOT projection into a private Linux file without publication or approval.
No original source values, credentials or driver messages reach stdout.
"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import zipfile
from inventory_source_identity import source_identity_fields

ROOT = Path(__file__).resolve().parents[2]
JDK = 'maven:3.9.11-eclipse-temurin-21@sha256:6fdc855a6ed81d288ca7ca37ac6ff5e9308b612485c0801d70b25a858c83d237'
JAVA = ROOT / 'tools/discovery/java/InventoryMappingEvidence.java'


def sha(path):
    digest = hashlib.sha256()
    with path.open('rb') as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b''):
            digest.update(block)
    return digest.hexdigest()


def public_summary(evidence):
    """Explicit allowlist: neither generic JSON forwarding nor captured rows."""
    result = {key: evidence[key] for key in (
        'capturedAtUtc', 'finishedAtUtc', 'databaseProduct', 'databaseVersion',
        'driverName', 'driverVersion', 'snapshotIsolationState',
        'readCommittedSnapshot', 'compatibilityLevel', 'projectionStatus',
        'projectionFingerprint') if key in evidence}
    result.update(capabilityApproved=False, mappingReviewed=False, published=False)
    result['projections'] = [{key: item[key] for key in (
        'index', 'status', 'expectedTypesMatched', 'sqlState', 'errorCode') if key in item}
        for item in evidence.get('projections', [])]
    capture = evidence.get('capture', {})
    result['capture'] = {key: capture[key] for key in (
        'status', 'reasonCode', 'sqlState', 'errorCode', 'consistentSnapshot',
        'snapshotSha256', 'startedAtUtc', 'completedAtUtc') if key in capture}
    if 'counts' in capture:
        result['capture']['counts'] = {key: value for key, value in capture['counts'].items()
            if key in ('addresses', 'nodes', 'devices', 'attachments', 'schemes')
            and type(value) is int and 0 <= value <= 10000}
    if 'dateConversions' in evidence:
        result['dateConversions'] = {}
        for table, fields in [('Equip', ('TimeLastChecking', 'TimeNextChecking')), ('MeasureScheme', ('TimeStart', 'TimeEnd'))]:
            group = evidence['dateConversions'].get(table, {})
            result['dateConversions'][table] = {
                'rows': group.get('rows') if type(group.get('rows')) is int and 0 <= group['rows'] <= 10000 else None,
                'fields': {field: {key: value for key, value in group.get('fields', {}).get(field, {}).items()
                    if key in ('nullCount', 'matchedLocalDateTimeCount', 'mismatchCount', 'nonMidnightCount')
                    and type(value) is int and 0 <= value <= 10000} for field in fields}}
    for field in ('connectionFailure', 'projectionFailure', 'dateConversionFailure'):
        if field in evidence:
            result[field] = {key: evidence[field][key] for key in (
                'status', 'reasonCode', 'sqlState', 'errorCode') if key in evidence[field]}
    return result


def private_environment(values):
    selected = [value for value in values if value.startswith('VZLJOT_SQL_')]
    if any(any(c in value for c in '\r\n\0') for value in selected):
        raise ValueError('Multiline SQL environment is not supported')
    return '\n'.join(selected) + '\n'


def extract_adapter(jar, target):
    """Only image classes/libs; never rely on operator classpaths or query files."""
    with zipfile.ZipFile(jar) as archive:
        for entry in archive.infolist():
            prefix = next((p for p in ('BOOT-INF/classes/', 'BOOT-INF/lib/')
                           if entry.filename.startswith(p)), None)
            if not prefix or entry.is_dir():
                continue
            relative = Path(entry.filename[len(prefix):])
            if relative.is_absolute() or '..' in relative.parts:
                raise ValueError('Invalid image archive member')
            if prefix.endswith('lib/') and (len(relative.parts) != 1 or relative.suffix != '.jar'):
                raise ValueError('Invalid image dependency member')
            destination = target / ('classes' if prefix.endswith('classes/') else 'lib') / relative
            destination.parent.mkdir(parents=True, exist_ok=True)
            destination.write_bytes(archive.read(entry))
    if not (target / 'classes/ru/vzljot/platform/inventory/MssqlInventoryGateway.class').is_file():
        raise ValueError('Deployed image has no inventory adapter')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('output', type=Path)
    parser.add_argument('--container', required=True)
    parser.add_argument('--mode', choices=('metadata', 'capture'), default='metadata')
    args = parser.parse_args()
    if sys.platform != 'linux':
        raise ValueError('Native source evidence must remain on Linux')
    os.umask(0o077)
    output = args.output.resolve()
    if not output.is_relative_to(ROOT / 'artifacts/discovery'):
        raise ValueError('Use a new private discovery evidence directory')
    output.mkdir(parents=True, mode=0o700)  # Existing evidence is immutable.
    app = json.loads(subprocess.check_output(['docker', 'inspect', args.container]))[0]
    if 'SPRING_PROFILES_ACTIVE=production' not in app['Config']['Env'] or app['State'].get('Health', {}).get('Status') != 'healthy':
        raise ValueError('Select the healthy deployed production image')
    if not re.fullmatch(r'sha256:[a-f0-9]{64}', app['Image']):
        raise ValueError('Expected immutable deployed image identity')
    source_fields = {}
    for value in app['Config']['Env']:
        key, separator, content = value.partition('=')
        if separator and key.startswith('VZLJOT_SQL_'):
            if key in source_fields:
                raise ValueError('Duplicate source configuration')
            source_fields[key] = content
    configured_source_hash = source_identity_fields(ROOT, source_fields)
    with tempfile.TemporaryDirectory(prefix='.native-adapter-', dir=output) as temporary:
        probe = Path(temporary)
        jar = probe / 'release.jar'
        subprocess.run(['docker', 'cp', args.container + ':/app/app.jar', str(jar)], check=True, stdout=subprocess.DEVNULL)
        extract_adapter(jar, probe)
        jar.unlink()
        (probe / 'InventoryMappingEvidence.java').write_bytes(JAVA.read_bytes())
        private = probe / 'sql.env'
        private.write_text(private_environment(app['Config']['Env']))
        private.chmod(0o600)
        with (output / 'compile.log').open('w') as log:
            compiled = subprocess.run(['docker', 'run', '--rm', '--network', 'none', '--user', f'{os.getuid()}:{os.getgid()}',
                '-v', str(probe) + ':/probe', '--entrypoint', 'javac', JDK,
                '--release', '21', '-cp', '/probe/lib/*', '-d', '/probe', '/probe/InventoryMappingEvidence.java'],
                stdout=log, stderr=subprocess.STDOUT, timeout=120)
        if compiled.returncode:
            raise RuntimeError('Native probe compilation failed; private compile.log retained')
        command = ['docker', 'run', '--rm', '--user', f'{os.getuid()}:{os.getgid()}', '--env-file', str(private),
            '--network', 'vzljot-operations_default', '-v', str(ROOT / 'deploy/certs') + ':/app/certs:ro',
            '-v', str(probe) + ':/probe:ro', '-v', str(output) + ':/evidence', '--entrypoint', 'java']
        for host in app['HostConfig'].get('ExtraHosts') or []:
            command += ['--add-host', host]
        command += [app['Image'], '-cp', '/probe:/probe/classes:/probe/lib/*', 'InventoryMappingEvidence', '/evidence', args.mode]
        with (output / 'probe.log').open('w') as log:
            executed = subprocess.run(command, stdout=log, stderr=subprocess.STDOUT, timeout=120)
        if executed.returncode:
            raise RuntimeError('Native inventory probe failed; private probe.log retained')
        for name in ('evidence.json', 'snapshot.json', 'compile.log', 'probe.log'):
            path = output / name
            if path.is_file():
                path.chmod(0o600)
        evidence = json.loads((output / 'evidence.json').read_text())
        summary = public_summary(evidence)
        summary.update(imageId=app['Image'], collectorSha256=sha(Path(__file__)), probeSha256=sha(JAVA),
                       mode=args.mode, evidenceSha256=sha(output / 'evidence.json'),
                       sourceIdentitySha256=configured_source_hash)
        (output / 'public-summary.json').write_text(json.dumps(summary, indent=2) + '\n')
        print(json.dumps(summary), flush=True)


if __name__ == '__main__':
    try:
        main()
    except (OSError, ValueError, RuntimeError, subprocess.SubprocessError):
        # Driver/container exceptions may include secrets; their private logs stay on Linux.
        raise SystemExit('Native inventory evidence failed; inspect private Linux evidence')
