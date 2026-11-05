#!/usr/bin/env python3
"""Exercise chained native permits with saved images and isolated synthetic data.

No production Compose command, source connection or real owner decision is used.
Actual authenticated native transitions must carry the original fixture approval
through old-image resume/pause, new-image preflight and saved fallback/return.
"""
import argparse
from datetime import datetime,timezone
import hashlib
import json
import os
from pathlib import Path
import secrets
import shutil
import subprocess
import sys
import tempfile
import time
import uuid

from inventory_production_release import ROOT,compatibility,canonical,sha,production_policy
from inventory_source_identity import source_identity_fields
from inventory_activation import audited_sql
from inventory_image_upgrade import VERSION,PINNED
from native_release_guard_drill import (CliDrill,Commands,copy_inputs,capture_fixture,
    synthetic_environment,write_environment,compose_fixture,packet,template)
from native_full_rollback import (require,json_write,identity_sql,retained_sql,test_password_hash,
    install_termination_handler,inspect)
from release_build import INPUTS


def data_hashes(drill):
    result={}
    for table in ('vz_address_ref','vz_node_ref','vz_device_ref','vz_node_equip_ref',
        'vz_measure_scheme_ref','device_attachment_interval','pilot_snapshot','pilot_reading','pilot_refresh_status'):
        result[table]=drill.sql("SELECT md5(coalesce(jsonb_agg(to_jsonb(t) ORDER BY to_jsonb(t)::text),'[]'::jsonb)::text) FROM "+table+' t')
    return result


def control(drill):
    return json.loads(drill.sql(audited_sql("""SELECT json_build_object(
      'owner',o.owner,'ownerEpoch',o.epoch,'state',c.state,'policyHash',c.policy_hash,'review',c.review,
      'auditValid',(__ACTIVATION_VALID__),'sourceValid',(__ACTIVATION_SOURCE_VALID__))
      FROM inventory_publication_owner o JOIN inventory_activation_control c USING(installation_id)
      JOIN vzljot_installation i ON i.id=o.installation_id JOIN change_event e ON e.id=c.last_event_id""")))


def execute(original_candidate,original_rollback,candidate,original_proof,proof_path,report_relative):
    require(sys.platform.startswith('linux'),'Native image-upgrade evidence stays on Linux')
    old=compatibility(ROOT,original_proof,original_candidate,original_rollback)
    new=compatibility(ROOT,proof_path,candidate,original_candidate)
    require(old['installationId']==new['installationId'] and old['projectionFingerprint']==new['projectionFingerprint'],
        'Upgrade proofs disagree about installation/projection')
    report=ROOT/report_relative
    require(report.is_relative_to(ROOT/'artifacts/releases') and '..' not in report.parts,'Invalid upgrade report path')
    for part in (report,*report.parents):require(not part.is_symlink(),'Upgrade report path uses a symlink')
    report.mkdir(mode=0o700);started=time.monotonic();drill=None
    try:
        with tempfile.TemporaryDirectory(prefix='private-image-upgrade-',dir=report) as temporary:
            private=Path(temporary)
            sources=copy_inputs(private,original_candidate,original_rollback,candidate,original_proof,old)
            proof_files=[proof_path,*new['stateFiles'].values()]
            if new.get('containerVolumeCleanup'):proof_files.append(Path(new['containerVolumeCleanup']['file']))
            for path in proof_files:
                target=private/path;target.parent.mkdir(parents=True,exist_ok=True);shutil.copy2(ROOT/path,target)
            # Actual full-gate source inputs are required for unchanged-machinery
            # checks. Hard links share immutable archives only; never chmod/write.
            for directory in (original_candidate,candidate):
                for name in ('source-manifest.json',*INPUTS):os.link(ROOT/directory/name,private/directory/name)
            for child in ('deploy/inventory-permit','deploy/certs'):(private/child).mkdir(parents=True,mode=0o755)
            trust=private/'deploy/certs/trust.fixture';trust.write_bytes(b'SYNTHETIC TRUST BYTES; NEVER VENDOR CERTIFICATE\n')
            drill=CliDrill(private,report,old['installationId'],old['projectionFingerprint'])
            env=synthetic_environment(drill)
            env.update(APP_OPERATIONS_SAMPLING_ENABLED='false',APP_EXPORTS_WORKER_ENABLED='false')
            identity=source_identity_fields(private,env)
            current=Path('artifacts/discovery/guard/current');previous=Path('artifacts/discovery/guard/previous')
            capture_fixture(private,previous,'2026-01-01T00:00:00Z',old,identity)
            capture_fixture(private,current,'2026-01-02T00:00:00Z',old,identity)
            packet_path=Path('artifacts/discovery/guard/packet.json');decision_path=packet_path.with_name('decision.json')
            retirement_path=packet_path.with_name('retirement.json')
            review=packet(private,current,previous,original_candidate,old['projectionFingerprint']);json_write(private/packet_path,review)
            decision=template(review,sha(private/packet_path));decision.update(decision='APPROVE_SCOPE_AND_DATE_PROJECTION',
                reviewer='SYNTHETIC original review fixture',reason='Technical fixture; no real source approval',decidedAtUtc='2026-01-03T00:00:00Z')
            json_write(private/decision_path,decision)
            json_write(private/retirement_path,{'version':'inventory-legacy-retirement-v1','installationId':old['installationId'],
                'sourceIdentitySha256':identity,'status':'RETIRED','reviewer':'SYNTHETIC fixture',
                'reason':'Technical fixture; no real process retirement','decidedAtUtc':'2026-01-03T00:00:00Z'})
            env.update(VZLJOT_INVENTORY_RUNNING_IMAGE_SHA256=old['candidateImageSha256'],VZLJOT_INVENTORY_PERMIT_SHA256='0'*64)
            write_environment(private,env,old['candidateImageSha256']);compose_fixture(private,drill,env)
            commands=Commands(private,report);original=Path('artifacts/releases/original-permit.json')
            original_args=['--packet',str(packet_path),'--decision',str(decision_path),'--retirement',str(retirement_path),
                '--compatibility',str(original_proof),'--candidate',str(original_candidate),'--rollback',str(original_rollback)]
            prepared=commands.cli('originalPermit',['prepare-permit',*original_args,'--output',str(original)],True)
            permit=private/'deploy/inventory-permit/permit.json';shutil.copy2(private/original,permit)
            env['VZLJOT_INVENTORY_PERMIT_SHA256']=sha(permit);write_environment(private,env,old['candidateImageSha256'])
            drill.database(new['candidateImageSha256'])
            drill.sql('CREATE ROLE vzljot_app LOGIN NOSUPERUSER; GRANT CONNECT ON DATABASE vzljot_operations TO vzljot_app; '
                'GRANT USAGE ON SCHEMA public TO vzljot_app; GRANT SELECT ON ALL TABLES IN SCHEMA public TO vzljot_app;')
            password='Synthetic-Upgrade-'+secrets.token_hex(16)
            drill.sql(identity_sql(str(uuid.uuid4()),test_password_hash(password),old['installationId'],old['projectionFingerprint']))
            drill.app(old['candidateImageSha256'],env);drill.proxy();drill.login(password)
            drill.transition('handoff',0,prepared['policySha256'],password)
            drill.transition('pause',1,prepared['policySha256'],password)
            drill.sql(retained_sql(old['installationId'],old['projectionFingerprint']));data_before=data_hashes(drill)
            upgrade_path=Path('artifacts/releases/upgrade.json')
            originals={'packet':str(packet_path),'decision':str(decision_path),'retirement':str(retirement_path),
                'compatibility':str(original_proof),'candidate':str(original_candidate),'rollback':str(original_rollback),'permit':str(original)}
            upgrade={'version':VERSION,'original':originals,'originalSha256':{k:sha(private/originals[k]) for k in PINNED},
                'candidateImageSha256':new['candidateImageSha256'],'rollbackImageSha256':new['rollbackImageSha256'],
                'compatibilityEvidenceSha256':sha(private/proof_path),'operator':'SYNTHETIC technical fixture',
                'recordedAtUtc':datetime.now(timezone.utc).isoformat(),'reason':'Same approved fixture scope; technical image binding',
                'scopeChanged':False}
            json_write(private/upgrade_path,upgrade)
            args=['--upgrade',str(upgrade_path),'--compatibility',str(proof_path),'--candidate',str(candidate),'--rollback',str(original_candidate)]
            upgraded=Path('artifacts/releases/upgraded-permit.json')
            result=commands.cli('upgradePermit',['prepare-permit',*args,'--output',str(upgraded)],True)
            commands.cli('unrelatedImageRefused',['prepare-permit',*args,'--candidate',str(original_rollback),
                '--output','artifacts/releases/refused.json'],False)
            before=json.loads((private/original).read_bytes());after=json.loads((private/upgraded).read_bytes())
            require({k for k in before if before[k]!=after[k]}=={'applicationImageSha256','compatibleRollbackImageSha256','compatibilityEvidenceSha256'},
                'Upgrade changed original approval/source/date fields')
            new_permit=permit.with_name('upgraded.json');shutil.copy2(private/upgraded,new_permit)
            env.update(VZLJOT_INVENTORY_PERMIT_FILE='/app/inventory-permit/upgraded.json',VZLJOT_INVENTORY_PERMIT_SHA256=sha(new_permit))
            write_environment(private,env,old['candidateImageSha256']);compose_fixture(private,drill,env)
            drill.app(old['candidateImageSha256'],env);drill.login(password)
            candidate_args=['preflight','--release',str(candidate),*args]
            commands.cli('oldPausedReviewRefused',candidate_args,False)
            drill.transition('resume',2,prepared['policySha256'],password)
            commands.cli('newActiveReviewRefused',candidate_args,False)
            drill.transition('pause',3,result['policySha256'],password)
            expected=control(drill)
            require(expected['owner']=='FULL' and expected['ownerEpoch']==4 and expected['state']=='PAUSED'
                and expected['auditValid'] and expected['sourceValid'] and expected['policyHash']==result['policySha256'],
                'Authenticated upgraded native control is invalid')
            phases={}
            for phase,image,directory in (('oldImageNewReview',old['candidateImageSha256'],original_candidate),
                    ('candidate',new['candidateImageSha256'],candidate),('rollback',old['candidateImageSha256'],original_candidate),
                    ('candidateReturn',new['candidateImageSha256'],candidate)):
                if phase!='oldImageNewReview':
                    env['VZLJOT_INVENTORY_RUNNING_IMAGE_SHA256']=image;write_environment(private,env,image)
                    drill.app(image,env);drill.login(password)
                commands.cli(phase,['preflight','--release',str(directory),*args],True)
                require(control(drill)==expected and data_hashes(drill)==data_before,'Upgrade lifecycle changed retained state/data')
                require(len(drill.checked('/api/v1/devices?limit=100')['items'])==2,'Retained native inventory API differs')
                phases[phase]={'image':image,'controlSha256':hashlib.sha256(canonical(expected)).hexdigest()}
            require(int(drill.sql("SELECT count(*) FROM change_event WHERE entity_type='INVENTORY_OWNERSHIP'"))==4,
                'Upgrade did not retain exactly four authenticated ownership transitions')
            drill.cleanup();drill=None
        final={'status':'VERIFIED','validationData':'SYNTHETIC','productionModified':False,'vendorSourceAccessed':False,
            'newOwnerDecisionRecorded':False,'resourcesRemoved':True,'originalApprovalFieldsPreserved':True,
            'sourceMachineryUnchanged':True,'authenticatedResumePauseRebinding':True,'phases':phases,
            'candidateImageSha256':new['candidateImageSha256'],'rollbackImageSha256':old['candidateImageSha256'],
            'commands':commands.results,'operatorSources':sources,'elapsedSeconds':round(time.monotonic()-started,2)}
        json_write(report/'upgrade-verification.json',final)
        print(json.dumps({k:final[k] for k in ('status','resourcesRemoved','elapsedSeconds')}),flush=True)
        return final
    finally:
        if drill is not None:
            try:
                logs=subprocess.run(['docker','logs','--tail','200',drill.name+'-app'],capture_output=True,text=True,timeout=15)
                (report/'failed-app.log').write_text(logs.stdout+logs.stderr)
            finally:drill.cleanup()


def main():
    p=argparse.ArgumentParser(description=__doc__)
    for name in ('original-candidate','original-rollback','candidate','original-proof','proof','report'):
        p.add_argument('--'+name,type=Path,required=True)
    a=p.parse_args();install_termination_handler()
    execute(a.original_candidate,a.original_rollback,a.candidate,a.original_proof,a.proof,a.report)


if __name__=='__main__':main()
