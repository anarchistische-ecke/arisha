#!/usr/bin/env python3
"""Preserve reviewed baseline inputs on Linux in the encrypted-backup-covered deploy tree.

Does not activate inventory, approve mappings, call an API or apply an import.
The preview is retained operator evidence, not a signature or fresh authorization.
"""
import argparse
from datetime import datetime, timezone
import fcntl
import json
import os
from pathlib import Path
import re
import shutil
import sys
import tempfile
from types import SimpleNamespace

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / 'discovery'))
from discovery_bundle import read, sha
from prepare_uute_import import INPUT_ROLES, prepare

ROOT = Path(__file__).resolve().parents[2]
NAMES = {role: role + ('.xlsx' if role == 'workbook' else '.md' if role == 'field_map' else '.json')
         for role in INPUT_ROLES}
NAMES.update(plan='plan.json', preview='preview.json', inputs='inputs.json')


def require(condition, message='Invalid or changed baseline preservation evidence'):
    if not condition:
        raise ValueError(message)


def regular(root, value, prefix, limit=32 * 1024 * 1024):
    path = Path(value)
    if not path.is_absolute():
        path = root / path
    require('..' not in path.parts and path.is_relative_to(root / prefix), 'Input path is outside its permitted private directory')
    for part in [path, *path.parents]:
        require(not part.is_symlink(), 'Symlinks are not preserved baseline evidence')
        if part == root:
            break
    require(path.is_file() and path.stat().st_size <= limit, 'Missing or oversized baseline input')
    return path


def preview_valid(value, plan):
    require(isinstance(value, dict) and value.get('canApply') is True and value.get('blockers') == [])
    for name in ('planSha256', 'previewSha256'):
        require(isinstance(value.get(name), str) and re.fullmatch('[a-f0-9]{64}', value[name]))
    entries = {row['sourceRow'] for row in plan['entries']}
    rows = value.get('rows')
    require(isinstance(rows, list) and len(rows) == len(entries)
            and value.get('totalRows') == len(entries) and value.get('readyRows') == len(entries))
    require({row.get('sourceRow') for row in rows} == entries
            and all(row.get('state') == 'READY' and row.get('reasons') == [] for row in rows))


def reproduce(files, plan):
    # Reuse the actual continuity/hash/header validator; a manifest alone cannot
    # turn unrelated source files into evidence for this exact private plan.
    with tempfile.TemporaryDirectory(prefix='uute-preservation-check-') as directory:
        args = SimpleNamespace(**{role: files[role] for role in INPUT_ROLES}, output=Path(directory) / 'prepared')
        prepare(args)
        require(read(args.output / 'plan.json') == plan, 'Preserved inputs do not reproduce the reviewed plan')


def verify(directory):
    require(directory.is_dir() and not directory.is_symlink())
    require(directory.stat().st_mode & 0o077 == 0, 'Preserved baseline directory must be private')
    record=directory/'manifest.json'
    require(record.is_file() and not record.is_symlink() and record.stat().st_size<=1024*1024
            and record.stat().st_mode & 0o077 == 0)
    manifest = read(record)
    require(manifest.get('version') == 'uute-baseline-preserved-v1'
            and manifest.get('planSha256') == directory.name and set(manifest.get('files', {})) == set(NAMES.values()))
    require({p.name for p in directory.iterdir()} == set(NAMES.values()) | {'manifest.json'})
    files = {}
    for role, name in NAMES.items():
        path = directory / name
        require(path.is_file() and not path.is_symlink() and path.stat().st_mode & 0o077 == 0)
        require(sha(path) == manifest['files'][name], 'Preserved baseline bytes changed')
        files[role] = path
    plan, preview = read(files['plan']), read(files['preview'])
    require(sha(files['plan']) == manifest.get('planFileSha256'))
    require(preview.get('planSha256') == manifest['planSha256'])
    preview_valid(preview, plan)
    inputs = read(files['inputs'])
    require(inputs.get('version') == 'uute-baseline-inputs-v1' and set(inputs.get('files', {})) == set(INPUT_ROLES)
            and inputs.get('planFileSha256') == sha(files['plan']))
    for role in INPUT_ROLES:
        require(inputs['files'][role].get('sha256') == sha(files[role]))
    reproduce(files, plan)
    return {'status': 'PRESERVED_VERIFIED', 'planSha256': manifest['planSha256'],
            'preservedFiles': len(files), 'manifestSha256': sha(directory / 'manifest.json'),
            'productionImportPerformed': False, 'backupVerified': False}


def stage(root, prepared, preview_file):
    root = root.resolve()
    prepared = Path(prepared)
    if not prepared.is_absolute():
        prepared = root / prepared
    plan_file = regular(root, prepared / 'plan.json', 'artifacts')
    inputs_file = regular(root, prepared / 'inputs.json', 'artifacts')
    preview_file = regular(root, preview_file, 'artifacts')
    plan, preview, inputs = read(plan_file), read(preview_file), read(inputs_file)
    preview_valid(preview, plan)
    require(inputs.get('version') == 'uute-baseline-inputs-v1' and set(inputs.get('files', {})) == set(INPUT_ROLES)
            and inputs.get('planFileSha256') == sha(plan_file))
    files = {'plan': plan_file, 'preview': preview_file, 'inputs': inputs_file}
    for role in INPUT_ROLES:
        item = inputs['files'][role]
        prefix = 'docs' if role == 'field_map' else 'artifacts' if role == 'inventory' else 'artifacts/discovery'
        limit = 256 * 1024 * 1024 if role == 'workbook' else 32 * 1024 * 1024
        files[role] = regular(root, item['path'], prefix, limit)
        if role == 'field_map':
            require(files[role] == root / 'docs/11-uute-sheet-field-map.md')
        require(sha(files[role]) == item.get('sha256'), 'Prepared baseline input bytes changed')
    reproduce(files, plan)
    parent = root / 'deploy/private-baselines'
    for part in [parent, *parent.parents]:
        require(not part.is_symlink())
        if part == root:
            break
    parent.mkdir(mode=0o700, exist_ok=True)
    require(parent.stat().st_mode & 0o077 == 0, 'Baseline preservation parent must be private')
    target = parent / preview['planSha256']
    lock = parent / '.stage.lock'
    require(not lock.is_symlink())
    with lock.open('a') as stream:
        lock.chmod(0o600)
        fcntl.flock(stream, fcntl.LOCK_EX | fcntl.LOCK_NB)
        if target.exists():
            result = verify(target)
            require(sha(target / 'plan.json') == sha(plan_file) and sha(target / 'preview.json') == sha(preview_file),
                    'Existing preservation belongs to different plan/preview bytes')
            return result | {'reused': True}
        with tempfile.TemporaryDirectory(prefix='.stage-', dir=parent) as temporary:
            temporary = Path(temporary)
            staged = temporary / target.name
            staged.mkdir(mode=0o700)
            expected = {}
            for role, source in files.items():
                before = sha(source)
                destination = staged / NAMES[role]
                with source.open('rb') as incoming, destination.open('xb') as outgoing:
                    shutil.copyfileobj(incoming, outgoing)
                    outgoing.flush()
                    os.fsync(outgoing.fileno())
                destination.chmod(0o600)
                require(sha(destination) == before == sha(source), 'Input changed during baseline preservation')
                expected[destination.name] = before
            manifest = {'version': 'uute-baseline-preserved-v1', 'planSha256': preview['planSha256'],
                        'planFileSha256': sha(plan_file), 'files': expected,
                        'preservedAtUtc': datetime.now(timezone.utc).isoformat()}
            record = staged / 'manifest.json'
            with record.open('x') as outgoing:
                json.dump(manifest, outgoing, ensure_ascii=False, indent=2)
                outgoing.write('\n')
                outgoing.flush()
                os.fsync(outgoing.fileno())
            record.chmod(0o600)
            result = verify(staged)
            descriptor = os.open(staged, os.O_RDONLY)
            try:
                os.fsync(descriptor)
            finally:
                os.close(descriptor)
            require(not target.exists() and not target.is_symlink(), 'Preservation target already exists')
            os.rename(staged, target)
            descriptor = os.open(parent, os.O_RDONLY)
            try:
                os.fsync(descriptor)
            finally:
                os.close(descriptor)
            return result | {'reused': False}


def verify_imported(configuration, sql):
    """Fail recovery when a committed import lacks its preserved original inputs."""
    if sql("SELECT to_regclass('public.uute_baseline_import') IS NOT NULL") not in ('t','true'):
        return {'status':'NOT_APPLICABLE','verifiedImports':0}
    batches=json.loads(sql("""
        SELECT coalesce(jsonb_agg(to_jsonb(b)),'[]'::jsonb)::text FROM (
          SELECT plan_sha256,preview_sha256,installation_id,inventory_generation,owner_epoch,source_evidence,row_count
          FROM uute_baseline_import ORDER BY created_at,id LIMIT 10001
        ) b
        """))
    require(isinstance(batches,list) and len(batches)<=10000,'Too many baseline imports for bounded recovery verification')
    for batch in batches:
        digest=batch['plan_sha256']
        require(isinstance(digest,str) and re.fullmatch('[a-f0-9]{64}',digest))
        directory=configuration/'deploy/private-baselines'/digest
        for part in (configuration/'deploy',configuration/'deploy/private-baselines'):
            require(not part.is_symlink())
        verify(directory)
        plan,preview=read(directory/'plan.json'),read(directory/'preview.json')
        require(batch['preview_sha256']==preview['previewSha256']
                and batch['installation_id']==plan['installationId']
                and batch['inventory_generation']==plan['inventory']['generation']
                and batch['owner_epoch']==plan['inventory']['ownerEpoch']
                and batch['source_evidence']==plan['evidence'] and batch['row_count']==len(plan['entries']),
                'Preserved baseline does not match its committed import receipt')
    return {'status':'PRESERVED_VERIFIED','verifiedImports':len(batches)}


def main():
    require(sys.platform.startswith('linux'), 'Production baseline evidence must stay on Linux')
    os.umask(0o077)
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--prepared', type=Path, required=True)
    parser.add_argument('--preview', type=Path, required=True)
    args = parser.parse_args()
    print(json.dumps(stage(ROOT, args.prepared, args.preview)))


if __name__ == '__main__':
    main()
