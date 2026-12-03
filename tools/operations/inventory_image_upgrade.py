"""Technical image binding for an existing owner-approved native source policy.

An upgrade record is operator evidence, never a new owner decision. It may only
carry the original approved source/date scope onto unchanged source machinery,
with the preceding candidate as the newly verified rollback image. It cannot
activate or change database ownership/control.
"""
from pathlib import Path

from inventory_production_release import (prepare, compatibility,
    local_file, read, require, sha, instant, hash_value)
from release_build import validate as validate_source, INPUTS

VERSION='inventory-production-image-upgrade-v1'
CHAIN_VERSION='inventory-production-image-upgrade-v2'
REVIEWED_VERSION='inventory-production-image-upgrade-v3'
ORIGINAL={'packet','decision','compatibility','retirement','candidate','rollback','permit'}
PINNED=ORIGINAL-{'candidate','rollback'}
PREVIOUS={'upgrade','compatibility','permit'}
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
    version=value.get('version')
    require(version in (VERSION,CHAIN_VERSION,REVIEWED_VERSION))
    reference='original' if version==VERSION or version==REVIEWED_VERSION and 'original' in value else 'previous'
    keys,pinned=(ORIGINAL,PINNED) if reference=='original' else (PREVIOUS,PREVIOUS)
    hashes=reference+'Sha256'
    fields={'version',reference,hashes,'candidateImageSha256','rollbackImageSha256',
            'compatibilityEvidenceSha256','operator','recordedAtUtc','reason','scopeChanged'}
    if version==REVIEWED_VERSION:
        fields.add('protectedReview')
    require(set(value)==fields)
    require(value['scopeChanged'] is False)
    for key in ('operator','reason'):
        require(isinstance(value[key],str) and 0<len(value[key].strip())<=1000
                and not any(ord(c)<32 for c in value[key]))
    instant(value['recordedAtUtc'])
    require(isinstance(value[reference],dict) and set(value[reference])==keys)
    require(isinstance(value[hashes],dict) and set(value[hashes])==pinned)
    for key,path in value[reference].items():
        require(isinstance(path,str) and 0<len(path)<=512 and not Path(path).is_absolute()
                and Path(path).as_posix()==path and '..' not in Path(path).parts)
        if key in pinned:
            require(sha(local_file(root,path))==hash_value(value[hashes][key]))
    for key in ('candidateImageSha256','rollbackImageSha256','compatibilityEvidenceSha256'):
        hash_value(value[key])
    if version==REVIEWED_VERSION:
        review=value['protectedReview']
        require(isinstance(review,dict) and set(review)=={'packet','packetSha256','decision','decisionSha256'})
        require(len({local_file(root,review[key]) for key in ('packet','decision')})==2)
        for key in ('packet','decision'):
            require(sha(local_file(root,review[key]))==hash_value(review[key+'Sha256']))
    return value


def upgrade_steps(root,upgrade_path,compatibility_path):
    """Follow digest-bound records from the proposed upgrade to the original approval."""
    seen=set()
    while True:
        path=local_file(root,upgrade_path)
        require(path not in seen)
        seen.add(path)
        value=record(root,upgrade_path)
        proof_file=local_file(root,compatibility_path)
        require(sha(proof_file)==value['compatibilityEvidenceSha256'])
        yield upgrade_path,compatibility_path,value,read(proof_file)
        if 'original' in value:
            return
        upgrade_path=value['previous']['upgrade']
        compatibility_path=value['previous']['compatibility']


def prepare_upgrade(root,upgrade_path,compatibility_path,candidate,rollback,env_file,inspect):
    steps=list(upgrade_steps(root,upgrade_path,compatibility_path))
    latest=steps[0][3]
    require(latest.get('candidateRelease')==str(candidate) and latest.get('rollbackRelease')==str(rollback))
    old=steps[-1][2]['original']
    original=prepare(root,old['packet'],old['decision'],old['compatibility'],old['retirement'],
                     old['candidate'],old['rollback'],env_file,inspect)

    def verified_sources(directory):
        # Reconcile full-gate source with its pinned Git commit and source bundle;
        # deployment preflight independently inspects the actual image/JAR.
        manifest,_,files=validate_source(root/directory)
        metadata=read(local_file(root,Path(directory)/'release.json'))
        require(manifest['source_commit']==metadata['source_commit']
            and manifest['source_tar_gz_sha256']==metadata['source_tar_gz_sha256'])
        return protected_sources(files)

    baseline=verified_sources(old['candidate'])
    permit=original
    previous_candidate=old['candidate']
    for _,proof_path,value,evidence in reversed(steps):
        reference=value['original'] if 'original' in value else value['previous']
        retained=local_file(root,reference['permit'])
        require(retained.stat().st_mode & 0o222 == 0 and read(retained)==permit)
        next_candidate=evidence['candidateRelease']
        proof=compatibility(root,proof_path,next_candidate,previous_candidate,inspect)
        require(proof['candidateImageSha256']==value['candidateImageSha256']
            and proof['rollbackImageSha256']==value['rollbackImageSha256']==permit['applicationImageSha256']
            and sha(local_file(root,proof_path))==value['compatibilityEvidenceSha256'])
        require(proof['candidateImageSha256'] not in (
            permit['applicationImageSha256'],permit['compatibleRollbackImageSha256']))
        require(proof['installationId']==permit['installationId']
            and proof['projectionFingerprint']==permit['projectionFingerprint'])
        proposed=verified_sources(next_candidate)
        require((proposed!=baseline)==(value['version']==REVIEWED_VERSION))
        if value['version']==REVIEWED_VERSION:
            # Imported here because packet preparation also uses the release preflight.
            from inventory_source_change_review import verify_owner_decision

            review=value['protectedReview']
            checked=verify_owner_decision(root,next_candidate,previous_candidate,
                                          review['packet'],review['decision'],proof_path)
            difference_count=sum(baseline.get(name)!=proposed.get(name) for name in baseline.keys() | proposed.keys())
            require(checked=={'packetSha256':review['packetSha256'],
                              'decisionSha256':review['decisionSha256'],
                              'nativeCompatibilitySha256':value['compatibilityEvidenceSha256'],
                              'changedProtectedFiles':difference_count})
        baseline=proposed
        permit=permit | {'applicationImageSha256':proof['candidateImageSha256'],
            'compatibleRollbackImageSha256':proof['rollbackImageSha256'],
            'compatibilityEvidenceSha256':value['compatibilityEvidenceSha256']}
        previous_candidate=next_candidate
    return permit


def dependencies(root,upgrade_path,compatibility_path):
    """Pin original decision/source/archive inputs throughout prepare and apply."""
    steps=list(upgrade_steps(root,upgrade_path,compatibility_path))
    old=steps[-1][2]['original']
    paths=set()
    paths.update(old[k] for k in PINNED)
    proofs=[read(local_file(root,old['compatibility']))]
    for index,(step_path,proof_path,value,proof) in enumerate(steps):
        paths.update((str(step_path),str(proof_path)))
        proofs.append(proof)
        if 'previous' in value:
            paths.add(value['previous']['permit'])
        if value['version']==REVIEWED_VERSION:
            review=value['protectedReview']
            packet=read(local_file(root,review['packet']))
            paths.update((review['packet'],review['decision'],packet['isolatedCompatibility']['evidencePath']))
        if index:
            paths.update(str(Path(proof['candidateRelease'])/name)
                for name in ('release.json','image.tar','source-manifest.json',*INPUTS))
    for proof in proofs:
        paths.update(proof['stateFiles'].values())
        if proof.get('containerVolumeCleanup'):paths.add(proof['containerVolumeCleanup']['file'])
    for directory in (old['candidate'],old['rollback']):
        paths.update(str(Path(directory)/name) for name in ('release.json','image.tar'))
    paths.update(str(Path(old['candidate'])/name) for name in ('source-manifest.json',*INPUTS))
    packet=read(local_file(root,old['packet']))
    paths.update(packet['inputHashes'])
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
