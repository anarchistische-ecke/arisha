"""Technical image binding for an existing owner-approved native source policy.

An upgrade record is operator evidence, never a new owner decision. It may only
carry the original approved source/date scope onto unchanged source machinery,
with the original candidate as the newly verified rollback image. It cannot
activate or change database ownership/control.
"""
from pathlib import Path

from inventory_production_release import (prepare, compatibility, saved_release,
    local_file, read, require, sha, instant, hash_value)
from release_build import validate as validate_source, INPUTS

VERSION='inventory-production-image-upgrade-v1'
ORIGINAL={'packet','decision','compatibility','retirement','candidate','rollback','permit'}
PINNED=ORIGINAL-{'candidate','rollback'}
PREFIX='backend/src/main/java/ru/vzljot/platform/'
ANCHORS={PREFIX+'inventory/'+name+'.java' for name in (
    'InventoryProductionSource','InventoryProductionPermit','InventoryProductionReview',
    'InventoryProductionOwnership','InventoryProductionRefresh','InventorySnapshot',
    'InventorySnapshotPublisher','InventorySourceGateway','InventoryPublicationOwnership')}
ANCHORS |= {PREFIX+'integration/VzljotSqlConnection.java',PREFIX+'integration/VzljotSqlProperties.java',
    'backend/src/main/resources/inventory/activation-audit.sql',
    'backend/src/main/resources/inventory/activation-source.sql'}


def protected_sources(files):
    require(ANCHORS <= files.keys())
    stems=('InventoryProduction','InventorySnapshot','InventoryCapture','InventoryPublication',
           'InventorySource','InventoryRuntime','InventoryRefresh','InventoryHandoff','InventoryOperatorAuthorization')
    return {name:value for name,value in files.items() if name in ANCHORS
        or name.startswith('backend/src/main/resources/inventory/')
        or name.startswith(PREFIX+'integration/VzljotSql')
        or name.startswith(PREFIX+'inventory/') and Path(name).name.startswith(stems)}


def record(root,path):
    value=read(local_file(root,path))
    require(set(value)=={'version','original','originalSha256','candidateImageSha256',
        'rollbackImageSha256','compatibilityEvidenceSha256','operator','recordedAtUtc','reason','scopeChanged'})
    require(value['version']==VERSION and value['scopeChanged'] is False)
    for key in ('operator','reason'):
        require(isinstance(value[key],str) and 0<len(value[key].strip())<=1000
                and not any(ord(c)<32 for c in value[key]))
    instant(value['recordedAtUtc'])
    require(isinstance(value['original'],dict) and set(value['original'])==ORIGINAL)
    require(isinstance(value['originalSha256'],dict) and set(value['originalSha256'])==PINNED)
    for key,path in value['original'].items():
        require(isinstance(path,str) and 0<len(path)<=512 and not Path(path).is_absolute()
                and Path(path).as_posix()==path and '..' not in Path(path).parts)
        if key in PINNED:
            require(sha(local_file(root,path))==hash_value(value['originalSha256'][key]))
    for key in ('candidateImageSha256','rollbackImageSha256','compatibilityEvidenceSha256'):
        hash_value(value[key])
    return value


def prepare_upgrade(root,upgrade_path,compatibility_path,candidate,rollback,env_file,inspect):
    value=record(root,upgrade_path);old=value['original']
    original=prepare(root,old['packet'],old['decision'],old['compatibility'],old['retirement'],
                     old['candidate'],old['rollback'],env_file,inspect)
    original_file=local_file(root,old['permit'])
    require(original_file.stat().st_mode & 0o222 == 0 and read(original_file)==original)
    proof=compatibility(root,compatibility_path,candidate,rollback,inspect)
    require(proof['candidateImageSha256']==value['candidateImageSha256']
        and proof['rollbackImageSha256']==value['rollbackImageSha256']
        and sha(local_file(root,compatibility_path))==value['compatibilityEvidenceSha256'])
    require(proof['rollbackImageSha256']==original['applicationImageSha256']
        and saved_release(root,rollback,inspect)==saved_release(root,old['candidate'],inspect))
    require(proof['candidateImageSha256'] not in (
        original['applicationImageSha256'],original['compatibleRollbackImageSha256']))
    require(proof['installationId']==original['installationId']
        and proof['projectionFingerprint']==original['projectionFingerprint'])
    protected=[]
    for directory in (old['candidate'],str(candidate)):
        # Reconcile full-gate source with its pinned Git commit and source bundle;
        # deployment preflight independently inspects the actual image/JAR.
        manifest,_,files=validate_source(root/directory)
        metadata=read(local_file(root,Path(directory)/'release.json'))
        require(manifest['source_commit']==metadata['source_commit']
            and manifest['source_tar_gz_sha256']==metadata['source_tar_gz_sha256'])
        protected.append(protected_sources(files))
    require(protected[0]==protected[1])
    # All original approval/source/retirement fields remain byte-for-byte values.
    return original | {'applicationImageSha256':proof['candidateImageSha256'],
        'compatibleRollbackImageSha256':proof['rollbackImageSha256'],
        'compatibilityEvidenceSha256':value['compatibilityEvidenceSha256']}


def dependencies(root,upgrade_path,compatibility_path):
    """Pin original decision/source/archive inputs throughout prepare and apply."""
    value=record(root,upgrade_path);old=value['original'];paths={str(upgrade_path),str(compatibility_path)}
    paths.update(old[k] for k in PINNED)
    for proof_path in (old['compatibility'],compatibility_path):
        proof=read(local_file(root,proof_path));paths.update(proof['stateFiles'].values())
        if proof.get('containerVolumeCleanup'):paths.add(proof['containerVolumeCleanup']['file'])
    for directory in (old['candidate'],old['rollback']):
        paths.update(str(Path(directory)/name) for name in ('release.json','image.tar'))
    paths.update(str(Path(old['candidate'])/name) for name in ('source-manifest.json',*INPUTS))
    packet=read(local_file(root,old['packet']))
    for key in ('current','previous'):
        folder=root/packet['sources'][key]
        require(folder.is_dir() and folder.is_relative_to(root) and '..' not in folder.parts)
        for part in (folder,*folder.parents):require(not part.is_symlink())
        children=list(folder.rglob('*'));require(len(children)<=1000)
        for child in children:
            require(not child.is_symlink())
            if child.is_file():paths.add(str(child.relative_to(root)))
    return {name:sha(local_file(root,name)) for name in sorted(paths)}


def authorized_permit(root,decisions,candidate,rollback,env_file,inspect):
    require(bool(decisions.get('compatibility')))
    if decisions.get('upgrade'):
        require(not any(decisions.get(k) for k in ('packet','decision','retirement')))
        return prepare_upgrade(root,decisions['upgrade'],decisions['compatibility'],candidate,rollback,env_file,inspect)
    require(all(decisions.get(k) for k in ('packet','decision','retirement')))
    return prepare(root,decisions['packet'],decisions['decision'],decisions['compatibility'],
                   decisions['retirement'],candidate,rollback,env_file,inspect)
