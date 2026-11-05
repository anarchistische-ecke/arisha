#!/usr/bin/env python3
"""Exercise actual Linux permit/preflight CLI with isolated native controls.

Synthetic review records are technical input fixtures. The complete-packet check
must run against actual saved images and native application audit, never mocked
Docker IDs, Compose output or SQL. No fixture is copied to production config.
"""
import argparse
import copy
from datetime import datetime, timezone
import hashlib
import json
import os
import re
from pathlib import Path
import secrets
import shutil
import subprocess
import sys
import tempfile
import time
import uuid

from inventory_production_release import ROOT, compatibility, saved_release, canonical, sha
from inventory_handoff_review import packet, template
from inventory_source_identity import source_identity_fields
from native_full_rollback import (Drill, SQL_HOST, require, json_write, test_password_hash,
    frozen_state, identity_sql, retained_sql, inspect, install_termination_handler, INSTALLATION, FINGERPRINT)


class CliDrill(Drill):
    """Label generated containers so real Compose exec resolves only this project."""
    def create(self, kind, name, args):
        if kind == 'container' and name in (self.name, self.name+'-app'):
            service = 'postgres' if name == self.name else 'app'
            rendered=subprocess.check_output(['docker','compose','--env-file',str(self.root/'.env.production'),
                '-f',str(self.root/'compose.prod.yml'),'config','--hash',service],text=True,timeout=30).split()
            require(len(rendered)==2 and rendered[0]==service and len(rendered[1])==64,
                    'Generated Compose service hash differs')
            args = [*args[:-1], '--label', 'com.docker.compose.project='+self.name,
                    '--label', 'com.docker.compose.service='+service,
                    '--label', 'com.docker.compose.container-number=1',
                    '--label', 'com.docker.compose.oneoff=False',
                    '--label', 'com.docker.compose.config-hash='+rendered[1],args[-1]]
        return super().create(kind, name, args)


def copy_inputs(private, candidate, rollback, obsolete, proof_path, proof):
    # Copy the exact CLI dependencies. Each process derives ROOT from these files;
    # it therefore cannot load the production environment or Compose project.
    sources = {}
    for directory in ('tools/operations', 'tools/discovery'):
        for path in (ROOT/directory).glob('*.py'):
            target = private/path.relative_to(ROOT);target.parent.mkdir(parents=True,exist_ok=True)
            shutil.copy2(path,target);sources[str(path.relative_to(ROOT))]=sha(path)
    for relative in ('backend/src/main/resources/inventory/activation-audit.sql',
                     'backend/src/main/resources/inventory/activation-source.sql'):
        target=private/relative;target.parent.mkdir(parents=True,exist_ok=True);shutil.copy2(ROOT/relative,target)
        sources[relative]=sha(ROOT/relative)
    for release in (candidate,rollback,obsolete):
        target=private/release;target.mkdir(parents=True)
        shutil.copy2(ROOT/release/'release.json',target/'release.json')
        # Same-filesystem hard link shares only immutable saved archive bytes.
        # No fixture ever writes/chmods the archive. Removing this link leaves the
        # saved production archive unchanged and avoids duplicating real images.
        os.link(ROOT/release/'image.tar',target/'image.tar')
    proof_files=[str(proof_path),*proof['stateFiles'].values()]
    if proof.get('containerVolumeCleanup'):proof_files.append(proof['containerVolumeCleanup']['file'])
    for relative in proof_files:
        target=private/relative;target.parent.mkdir(parents=True,exist_ok=True)
        shutil.copy2(ROOT/relative,target)
    return sources


def capture_fixture(root, relative, started, proof, source_identity):
    """Complete packet-shaped technical data, explicitly unrelated to vendor data."""
    directory=root/relative;directory.mkdir(parents=True)
    snapshot={'captureStartedAt':started,'captureCompletedAt':started,
        'schemaFingerprint':proof['projectionFingerprint'],
        'addresses':[{'id':20,'name':'SYNTHETIC','parentId':None}],
        'nodes':[{'id':11,'name':'SYNTHETIC','addressId':20,'hidden':False},
                 {'id':12,'name':'SYNTHETIC','addressId':None,'hidden':True}],
        'devices':[{'id':9401,'serial':'SYNTHETIC-1'},{'id':9402,'serial':None}],
        'attachments':[{'id':31,'nodeId':11,'deviceId':9401},{'id':32,'nodeId':12,'deviceId':9401}],
        'schemes':[{'id':41,'excluded':True}]}
    json_write(directory/'snapshot.json',snapshot)
    field={'nullCount':1,'matchedLocalDateTimeCount':1,'mismatchCount':0,'nonMidnightCount':1}
    evidence={'validationData':'SYNTHETIC','fixtureCanApproveSource':False,
        'capabilityApproved':False,'mappingReviewed':False,'published':False,'projectionStatus':'MATCHED',
        'projectionFingerprint':proof['projectionFingerprint'],'snapshotIsolationState':1,
        'projections':[{'index':i,'status':'COLLECTED','expectedTypesMatched':True,'query':'SYNTHETIC NO SQL EXECUTED'} for i in range(5)],
        'capture':{'status':'VALIDATED_READ_ONLY','consistentSnapshot':True,'snapshotSha256':sha(directory/'snapshot.json'),
                   'startedAtUtc':started,'completedAtUtc':started,
                   'counts':{group:len(snapshot[group]) for group in ('addresses','nodes','devices','attachments','schemes')}},
        'dateConversions':{table:{'rows':2,'fields':{name:copy.deepcopy(field) for name in names}}
             for table,names in [('Equip',('TimeLastChecking','TimeNextChecking')),('MeasureScheme',('TimeStart','TimeEnd'))]}}
    json_write(directory/'evidence.json',evidence)
    json_write(directory/'public-summary.json',{'mode':'capture','validationData':'SYNTHETIC',
        'capabilityApproved':False,'mappingReviewed':False,'published':False,
        'imageId':'sha256:'+proof['candidateImageSha256'],'evidenceSha256':sha(directory/'evidence.json'),
        'projectionFingerprint':proof['projectionFingerprint'],'sourceIdentitySha256':source_identity})


def synthetic_environment(drill):
    return {'SPRING_PROFILES_ACTIVE':'production','POSTGRES_URL':'jdbc:postgresql://'+drill.name+':5432/vzljot_operations',
        'POSTGRES_USER':'vzljot_runtime','POSTGRES_PASSWORD':'synthetic-only','ARTIFACT_DIRECTORY':'/app/artifacts',
        'BOOTSTRAP_ADMIN_ENABLED':'false','VZLJOT_PILOT_ENABLED':'false','OUTBOX_DISPATCH_ENABLED':'false',
        'OPERATIONS_ALERT_DESTINATION':'DISABLED','VZLJOT_SQL_ENABLED':'true','VZLJOT_SQL_HOST':SQL_HOST,
        'VZLJOT_SQL_PORT':'1433','VZLJOT_SQL_DATABASE':'SYNTHETIC_ONLY','VZLJOT_SQL_USER':'synthetic-only',
        'VZLJOT_SQL_PASSWORD':'synthetic-only','VZLJOT_SQL_TRUST_STORE':'/app/certs/trust.fixture',
        'VZLJOT_SQL_TRUST_STORE_PASSWORD':'synthetic-only','VZLJOT_INVENTORY_ENABLED':'true',
        'VZLJOT_INVENTORY_SCHEDULE_ENABLED':'false','VZLJOT_INVENTORY_PERMIT_FILE':'/app/inventory-permit/permit.json'}


def write_environment(root, env, image):
    # Only generated literal values; never merge/read production .env files.
    values={**env,'APP_IMAGE':'sha256:'+image}
    require(all(isinstance(v,str) and not any(c in v for c in '\n\r$|#') for v in values.values()),'Unsafe synthetic environment')
    (root/'.env.production').write_text(''.join(k+'='+v+'\n' for k,v in values.items()))
    (root/'.env.production').chmod(0o600)


def compose_fixture(root, drill, env):
    # JSON is also valid YAML. Config/exec are the real Docker Compose commands;
    # the labeled running containers have these generated names and mounts.
    config={'name':drill.name,'services':{
        'postgres':{'image':'postgres:18.6-alpine3.23','container_name':drill.name,'networks':['private'],
                    'environment':{'POSTGRES_HOST_AUTH_METHOD':'trust','POSTGRES_DB':'vzljot_operations'}},
        'app':{'image':'${APP_IMAGE:?Required}','container_name':drill.name+'-app',
            'environment':{k:'${'+k+':?Required}' for k in env},
            'extra_hosts':[SQL_HOST+':127.0.0.1'],'networks':{'private':{'aliases':['app']}},
            'volumes':[{'type':'volume','source':'artifacts','target':'/app/artifacts'},
                {'type':'bind','source':str(root/'deploy/certs'),'target':'/app/certs','read_only':True},
                {'type':'bind','source':str(root/'deploy/inventory-permit'),'target':'/app/inventory-permit','read_only':True}]}},
        'networks':{'private':{'external':True,'name':drill.net}},
        'volumes':{'artifacts':{'external':True,'name':drill.name+'-artifacts'}}}
    (root/'compose.prod.yml').write_bytes(canonical(config)+b'\n')


def isolated_cli(root, module, *arguments):
    """Bind an unchanged CLI to its generated fixture before backup.COMPOSE imports."""
    root = Path(root)
    require(root.is_absolute() and root == root.resolve() and root.is_relative_to(ROOT / 'artifacts/releases')
            and all(not part.is_symlink() for part in (root, *root.parents)),
            'CLI root is outside generated release fixtures')
    require((root / 'compose.prod.yml').is_file() and not (root / 'compose.prod.yml').is_symlink(),
            'Fixture Compose configuration is missing or linked')
    config = json.loads((root / 'compose.prod.yml').read_text())
    project = config.get('name')
    require(isinstance(project, str) and re.fullmatch(r'vzljot-restore-[a-f0-9]{12}', project),
            'CLI project is not a generated restore fixture')
    require(isinstance(module, str) and re.fullmatch(r'[a-z_]+\.py', module)
            and all(isinstance(value, str) for value in arguments), 'Invalid isolated CLI arguments')
    script = root / 'tools/operations' / module
    require(script.is_file() and all(not part.is_symlink() for part in (script, *script.parents)),
            'Isolated CLI source is missing or linked')
    # The production resolver deliberately fixes its project name. Change only
    # this child interpreter's fixture binding, before any operational import.
    launch = ("import sys,runpy;sys.path.insert(0,sys.argv[1]);import compose_runtime;"
              "compose_runtime.PROJECT=sys.argv[2];target=sys.argv[3];"
              "sys.argv=[target,*sys.argv[4:]];runpy.run_path(target,run_name='__main__')")
    return [sys.executable, '-c', launch, str(root / 'tools/operations'), project, str(script), *arguments]


class Commands:
    def __init__(self, root, report):
        self.root,self.report,self.results=root,report,{}
    def cli(self, name, arguments, success):
        result=subprocess.run(isolated_cli(self.root, 'inventory_production_release.py', *arguments),
            cwd=self.root,text=True,capture_output=True,timeout=120)
        log=self.report/(name+'.log');log.write_text(result.stdout+result.stderr);log.chmod(0o600)
        require((result.returncode==0)==success,'Native CLI outcome differs: '+name+': '+result.stderr[:400])
        value=json.loads(result.stdout) if success else None
        self.results[name]={'expected':'PASS' if success else 'REFUSED','exitCode':result.returncode,
                            'output':value,'logSha256':sha(log)}
        print(json.dumps({'check':name,'result':'PASS' if success else 'REFUSED'}),flush=True)
        return value
    def file_probe(self, name, path, changed, arguments, success=False):
        original=path.read_bytes();mode=path.stat().st_mode & 0o777
        try:
            path.chmod(0o600);path.write_bytes(changed);path.chmod(mode)
            return self.cli(name,arguments,success)
        finally:
            path.chmod(0o600);path.write_bytes(original);path.chmod(mode)


def execute(candidate,rollback,obsolete,proof_path,report_relative):
    require(sys.platform.startswith('linux'),'Native CLI integration evidence stays on Linux')
    proof=compatibility(ROOT,proof_path,candidate,rollback)
    obsolete_id=saved_release(ROOT,obsolete)
    require(obsolete_id not in (proof['candidateImageSha256'],proof['rollbackImageSha256']), 'Obsolete image must be distinct')
    report=ROOT/report_relative
    require(report.is_relative_to(ROOT/'artifacts/releases') and '..' not in report.parts,'Invalid report directory')
    for part in [report,*report.parents]:require(not part.is_symlink(),'Report directory uses a symlink')
    report.mkdir(mode=0o700);started=time.monotonic();drill=None
    try:
        with tempfile.TemporaryDirectory(prefix='private-cli-',dir=report) as temporary:
            private=Path(temporary)
            sources=copy_inputs(private,candidate,rollback,obsolete,proof_path,proof)
            for child in ('deploy/inventory-permit','deploy/certs'):(private/child).mkdir(parents=True,mode=0o755)
            trust=private/'deploy/certs/trust.fixture';trust.write_bytes(b'SYNTHETIC TRUST BYTES; NEVER VENDOR CERTIFICATE\n')
            drill=CliDrill(private,report,proof['installationId'],proof['projectionFingerprint']);env=synthetic_environment(drill)
            identity=source_identity_fields(private,env)
            current=Path('artifacts/discovery/guard/current');previous=Path('artifacts/discovery/guard/previous')
            capture_fixture(private,previous,'2026-01-01T00:00:00Z',proof,identity)
            capture_fixture(private,current,'2026-01-02T00:00:00Z',proof,identity)
            review=packet(private,current,previous,candidate,proof['projectionFingerprint'])
            packet_path=Path('artifacts/discovery/guard/packet.json');json_write(private/packet_path,review)
            decision_path=Path('artifacts/discovery/guard/decision.json')
            decision=template(review,sha(private/packet_path))
            decision.update(decision='APPROVE_SCOPE_AND_DATE_PROJECTION',reviewer='SYNTHETIC CLI integration fixture',
                reason='Technical fixture only; no real source owner decision',decidedAtUtc='2026-01-03T00:00:00Z')
            json_write(private/decision_path,decision)
            retirement_path=Path('artifacts/discovery/guard/retirement.json')
            json_write(private/retirement_path,{'version':'inventory-legacy-retirement-v1',
                'installationId':proof['installationId'],'sourceIdentitySha256':identity,'status':'RETIRED',
                'reviewer':'SYNTHETIC CLI fixture','reason':'Synthetic process only; no real retirement',
                'decidedAtUtc':'2026-01-03T00:00:00Z'})
            env['VZLJOT_INVENTORY_RUNNING_IMAGE_SHA256']=proof['candidateImageSha256']
            env['VZLJOT_INVENTORY_PERMIT_SHA256']='0'*64
            write_environment(private,env,proof['candidateImageSha256']);compose_fixture(private,drill,env)
            common=['--packet',str(packet_path),'--decision',str(decision_path),'--compatibility',str(proof_path),
                '--retirement',str(retirement_path),'--candidate',str(candidate),'--rollback',str(rollback)]
            commands=Commands(private,report)
            output=Path('artifacts/releases/prepared-permit.json')
            prepared=commands.cli('prepare',['prepare-permit',*common,'--output',str(output)],True)
            require(prepared['ownershipChanged'] is False and prepared['runtimeActivationAllowed'] is False,
                    'CLI prepare claimed activation or ownership change')
            permit=private/'deploy/inventory-permit/permit.json';shutil.copy2(private/output,permit)
            env['VZLJOT_INVENTORY_PERMIT_SHA256']=sha(permit)
            write_environment(private,env,proof['candidateImageSha256'])
            candidate_args=['preflight','--release',str(candidate),*common]
            rollback_args=['preflight','--release',str(rollback),*common]
            drill.database(proof['candidateImageSha256'])
            # The production CLI uses this local administrator/backup role for a
            # SELECT-only audit query. No fake full_controls or Compose adapter.
            drill.sql('CREATE ROLE vzljot_app LOGIN NOSUPERUSER; GRANT CONNECT ON DATABASE vzljot_operations TO vzljot_app; '
                'GRANT USAGE ON SCHEMA public TO vzljot_app; GRANT SELECT ON ALL TABLES IN SCHEMA public TO vzljot_app;')
            password='Synthetic-CLI-'+secrets.token_hex(16)
            drill.sql(identity_sql(str(uuid.uuid4()),test_password_hash(password),proof['installationId'],proof['projectionFingerprint']))
            drill.app(proof['candidateImageSha256'],env);drill.proxy();drill.login(password)
            drill.transition('handoff',0,prepared['policySha256'],password)
            commands.cli('activeControlRefused',candidate_args,False)
            drill.transition('pause',1,prepared['policySha256'],password)
            drill.sql(retained_sql(proof['installationId'],proof['projectionFingerprint']))
            before=frozen_state(drill.sql,proof['installationId'])
            value=commands.cli('candidatePaused',candidate_args,True)
            require(value['fullInstallationsChecked']==1 and value['nativeRegistrationEnabled'] is True
                and value['permitVerified'] is True,'Enabled CLI did not verify actual native FULL controls')
            deferred=copy.deepcopy(decision);deferred['decision']='DEFER'
            rejected=private/'artifacts/releases/rejected-permit.json'
            commands.file_probe('deferredDecisionRefused',private/decision_path,canonical(deferred)+b'\n',
                ['prepare-permit',*common,'--output',str(rejected.relative_to(private))])
            require(not rejected.exists(),'Refused decision wrote a permit')
            commands.file_probe('captureDriftRefused',private/current/'evidence.json',
                (private/current/'evidence.json').read_bytes()+b' ',candidate_args)
            commands.file_probe('proofDriftRefused',private/proof_path,(private/proof_path).read_bytes()+b' ',candidate_args)
            commands.file_probe('sourceIdentityDriftRefused',private/'.env.production',
                (private/'.env.production').read_bytes().replace(SQL_HOST.encode(),b'wrong.fixture.invalid'),candidate_args)
            commands.file_probe('trustBytesDriftRefused',trust,b'ALTERED SYNTHETIC TRUST',candidate_args)
            config=json.loads((private/'compose.prod.yml').read_text())
            changed=copy.deepcopy(config);changed['services']['app']['volumes'][1]['read_only']=False
            commands.file_probe('writableMountRefused',private/'compose.prod.yml',canonical(changed)+b'\n',candidate_args)
            permit.chmod(0o644)
            try:commands.cli('writablePermitRefused',candidate_args,False)
            finally:permit.chmod(0o444)
            permit.rename(permit.with_suffix('.saved'));permit.symlink_to(permit.with_suffix('.saved'))
            try:commands.cli('symlinkPermitRefused',candidate_args,False)
            finally:permit.unlink();permit.with_suffix('.saved').rename(permit)
            last_event=drill.sql('SELECT last_event_id FROM inventory_activation_control')
            drill.sql('UPDATE inventory_activation_control SET owner_epoch=1')
            try:commands.cli('staleControlEpochRefused',candidate_args,False)
            finally:drill.sql('UPDATE inventory_activation_control SET owner_epoch=2')
            wrong_event=drill.sql("SELECT id FROM change_event WHERE entity_type='DEVICE' ORDER BY id LIMIT 1")
            drill.sql("UPDATE inventory_activation_control SET last_event_id='"+str(uuid.UUID(wrong_event))+"'")
            try:commands.cli('invalidAuditLinkRefused',candidate_args,False)
            finally:drill.sql("UPDATE inventory_activation_control SET last_event_id='"+str(uuid.UUID(last_event))+"'")
            commands.cli('obsoleteImageRefused',['preflight','--release',str(obsolete),*common],False)
            commands.cli('candidateAfterRefusals',candidate_args,True)
            require(before==frozen_state(drill.sql,proof['installationId']),'Read-only CLI probes changed retained native/source state')
            phases={'before':drill.verify_phase('before',proof['candidateImageSha256'],password)}
            for phase,image,args in [('rollback',proof['rollbackImageSha256'],rollback_args),
                                     ('candidateReturn',proof['candidateImageSha256'],candidate_args)]:
                env['VZLJOT_INVENTORY_RUNNING_IMAGE_SHA256']=image;write_environment(private,env,image)
                result=commands.cli(phase+'Preflight',args,True)
                require(result['targetImageSha256']==image and result['fullInstallationsChecked']==1,
                        'CLI image target or actual FULL count differs')
                drill.app(image,env);phases[phase]=drill.verify_phase(phase,image,password)
            require(len({x['stateSha256'] for x in phases.values()})==1,'CLI rollback changed retained state')
            drill.transition('resume',2,prepared['policySha256'],password)
            commands.cli('resumedControlRefused',candidate_args,False)
            drill.transition('pause',3,prepared['policySha256'],password)
            result=commands.cli('repausedEpochFour',candidate_args,True)
            require(int(drill.sql('SELECT epoch FROM inventory_publication_owner'))==4,'Resume/pause native epochs differ')
            prefix=drill.name;drill.cleanup();drill=None
        value={'version':'inventory-native-cli-integration-v1','status':'VERIFIED','validationData':'SYNTHETIC',
            'fixtureCanApproveSource':False,'productionModified':False,'vendorSourceAccessed':False,
            'resourcesRemoved':True,'temporaryFixturesRemoved':True,'resourcePrefix':prefix,
            'originalCompatibilitySha256':sha(ROOT/proof_path),'checks':commands.results,'retainedPhases':phases,
            'commandSourceSha256':sources,'nativeControlCreatedBy':'AUTHENTICATED_NATIVE_API',
            'resumePauseFinalEpoch':4,'completedAtUtc':datetime.now(timezone.utc).isoformat(),
            'elapsedSeconds':round(time.monotonic()-started,2)}
        result_file=report/'integration.json';json_write(result_file,value)
        return {'status':'VERIFIED','report':str(result_file),'sha256':sha(result_file),
                'checks':len(commands.results),'elapsedSeconds':value['elapsedSeconds'],'resourcesRemoved':True}
    finally:
        if drill is not None:
            try:
                for suffix in ('','-app','-migrate','-proxy'):
                    logs=subprocess.run(['docker','logs','--tail','300',drill.name+suffix],text=True,capture_output=True,timeout=15)
                    file=report/('failed'+suffix+'.log');file.write_text((logs.stdout+logs.stderr)[-128*1024:]);file.chmod(0o600)
            finally:drill.cleanup()


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    for name in ('candidate','rollback','obsolete','compatibility','report-directory'):
        parser.add_argument('--'+name,type=Path,required=True)
    args=parser.parse_args();install_termination_handler()
    print(json.dumps(execute(args.candidate,args.rollback,args.obsolete,args.compatibility,args.report_directory)))


if __name__=='__main__':main()
