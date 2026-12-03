#!/usr/bin/env python3
"""Linux-only four-image-phase native FULL rollback using synthetic retained data.

Uses unmodified saved application images and authenticated handoff/pause. No
vendor connection is reachable: app/DB use an internal bridge, and the synthetic
SQL hostname resolves to app loopback. A generated permit exercises the native
format only; it never approves the real source. No production Compose operation.
"""
import argparse
import copy
from datetime import datetime, timezone
import hashlib
import json
import os
from pathlib import Path
import re
import secrets
import subprocess
import sys
import tempfile
import time
import uuid

from inventory_production_release import (ROOT, POLICY, COMPATIBILITY_VERSION, CHECKS,
    canonical, sha, saved_release, compatibility, native_configuration, production_policy)
from inventory_source_identity import source_identity_fields
from inventory_activation import audited_sql
from native_full_fixture import (INSTALLATION, DEVICE, NODE, HIDDEN_NODE, EVENT, CHANGED,
    POINTER, FINGERPRINT, EXPECTED_DEVICE, identity_sql, retained_sql, fixture_binding)
from durable_inventory_restore import workbook
from isolated_upgrade import inspect, require_isolated
from restore_drill import PROXY_IMAGE, local_port, test_password_hash
from owned_process import install_termination_handler
from runtime_images import POSTGRES_IMAGE
from issue_retention_fixture import seed_issues, verify_issues, frozen_issues

HOSTNAME = 'native-full.fixture.invalid'
SQL_HOST = 'native-source.fixture.invalid'
PHASES = ('before', 'candidateRestart', 'rollback', 'candidateReturn')


def require(condition, message):
    if not condition:
        raise RuntimeError(message)


def digest(value):
    return hashlib.sha256(canonical(value)).hexdigest()


def wait(check, seconds=90):
    deadline = time.monotonic() + seconds
    while True:
        value = check()
        if value:
            return value
        require(time.monotonic() < deadline, 'Isolated native observation timed out')
        time.sleep(.5)


def run(args, data=None, seconds=30):
    result = subprocess.run(args, input=data, capture_output=True, text=True, timeout=seconds)
    require(result.returncode == 0, 'Isolated command failed: ' + result.stderr[-1000:])
    return result.stdout.strip()


def maybe_inspect(kind,name):
    """An inspection failure alone does not prove a resource was removed."""
    try:return inspect(kind,name)
    except subprocess.CalledProcessError:
        lists={'container':['docker','ps','--all','--format','{{.Names}}'],
               'volume':['docker','volume','ls','--format','{{.Name}}'],
               'network':['docker','network','ls','--format','{{.Name}}']}
        require(kind in lists,'Unknown isolated resource kind')
        require(name not in run(lists[kind]).splitlines(),'Existing isolated resource could not be inspected')
        return None


def json_write(path, value):
    with path.open('xb') as stream:
        stream.write(canonical(value) + b'\n')
        stream.flush()
        os.fsync(stream.fileno())
    path.chmod(0o444)


def synthetic_trust_file(temporary):
    # Docker runs the application as UID 10001. A private operator umask must
    # not make this non-secret fixture unreadable through the read-only mount.
    for child in ('deploy/inventory-permit','deploy/certs'):
        directory=temporary/child
        directory.mkdir(parents=True,exist_ok=True,mode=0o755)
        directory.chmod(0o755)
    path=temporary/'deploy/certs/trust.fixture'
    path.write_bytes(b'SYNTHETIC TRUST BYTES; NEVER A VENDOR CERTIFICATE\n')
    path.chmod(0o644)
    return path


def frozen_state(sql, installation=INSTALLATION):
    """Hash complete rows, including inactive links and every native audit event.

    User logins/downloads are new personal operations, not source history. Hash
    native ownership plus source-device events and their complete outbox rows;
    verify their exact expected cardinalities instead of ignoring empty state.
    """
    control = json.loads(sql(audited_sql("""SELECT json_build_object(
      'installationId',o.installation_id,'owner',o.owner,'ownerEpoch',o.epoch,
      'controlState',c.state,'policySha256',c.policy_hash,
      'nativeAuditValid',(__ACTIVATION_VALID__) AND (__ACTIVATION_SOURCE_VALID__))
      FROM inventory_publication_owner o JOIN inventory_activation_control c USING(installation_id)
      JOIN vzljot_installation i ON i.id=o.installation_id JOIN change_event e ON e.id=c.last_event_id""")))
    require(control['installationId'] == installation and control['owner'] == 'FULL'
            and control['ownerEpoch'] == 2 and control['controlState'] == 'PAUSED'
            and control['nativeAuditValid'] is True, 'Native FULL PAUSED audit is invalid')
    def rows(table, condition='true'):
        return json.loads(sql('SELECT coalesce(json_agg(t ORDER BY t.id),\'[]\'::json) FROM '
                              + table + ' t WHERE ' + condition))
    topology = {t: rows(t) for t in ('vz_address_ref', 'vz_node_ref', 'vz_device_ref',
                                    'vz_node_equip_ref', 'vz_measure_scheme_ref')}
    require([len(x) for x in topology.values()] == [1, 2, 2, 3, 1], 'Retained FULL topology is incomplete')
    require(any(x['hidden'] for x in topology['vz_node_ref'])
            and topology['vz_measure_scheme_ref'][0]['excluded']
            and sum(x['active'] for x in topology['vz_node_equip_ref']) == 2,
            'Hidden/excluded/multiple topology is missing')
    attachments = rows('device_attachment_interval')
    require(len(attachments) == 3 and sum(x['valid_to'] is None for x in attachments) == 2,
            'Historical attachment intervals are missing')
    events = rows('change_event', "entity_type='INVENTORY_OWNERSHIP' OR (entity_type='DEVICE' AND source='VZLJOT_EXTERNAL')")
    outbox = rows('outbox_event', "aggregate_type IN ('INVENTORY_OWNERSHIP','DEVICE')")
    require(len(events) == 4 and len(outbox) == 3, 'Native/source history or outbox rows are missing')
    runtime = json.loads(sql('SELECT row_to_json(t) FROM inventory_refresh_runtime t'))
    snapshot = json.loads(sql('SELECT row_to_json(t) FROM inventory_snapshot_state t'))
    require([runtime[k] for k in ('started_count', 'success_count', 'failure_count', 'expired_count')] == [3, 2, 1, 1]
            and snapshot['generation'] == 2, 'Durable counters or published generation differ')
    pointer = sql('SELECT current_snapshot_version FROM pilot_refresh_status WHERE id=1')
    require(pointer == POINTER and int(sql('SELECT count(*) FROM pilot_reading')) == 1,
            'Independent pilot reading pointer differs')
    # Include full pilot rows in the counter/state hash as well as its pointer.
    readings = json.loads(sql('SELECT json_agg(t ORDER BY source_key) FROM pilot_reading t'))
    control.update(topologySha256=digest(topology), attachmentHistorySha256=digest(attachments),
        historyOutboxSha256=digest({'events': events, 'outbox': outbox}),
        durableCountersSha256=digest({'runtime': runtime, 'snapshot': snapshot, 'readings': readings}),
        pilotReadingPointer=pointer)
    return control


def configuration(root, image, env):
    return {'services': {'app': {'image': image, 'environment': env, 'volumes': [
        {'type': 'bind', 'source': str(root/'deploy/inventory-permit'),
         'target': '/app/inventory-permit', 'read_only': True},
        {'type': 'bind', 'source': str(root/'deploy/certs'), 'target': '/app/certs', 'read_only': True}]}}}


def guard_probes(root, config, candidate, permit, obsolete):
    native_configuration(root, config, candidate, permit)
    mutations = {}
    for name, key, value in [('sourceMismatch','VZLJOT_SQL_HOST','different.fixture.invalid'),
                             ('runningImageMismatch','VZLJOT_INVENTORY_RUNNING_IMAGE_SHA256',obsolete)]:
        changed = copy.deepcopy(config)
        changed['services']['app']['environment'][key] = value
        mutations[name] = changed
    changed = copy.deepcopy(config)
    changed['services']['app']['image'] = 'sha256:' + obsolete
    changed['services']['app']['environment']['VZLJOT_INVENTORY_RUNNING_IMAGE_SHA256'] = obsolete
    mutations['obsoleteImageRefused'] = changed
    results = {}
    for name, changed in mutations.items():
        try:
            native_configuration(root, changed, obsolete if name == 'obsoleteImageRefused' else candidate, permit)
        except ValueError:
            results[name] = True
        else:
            raise RuntimeError('Native configuration accepted ' + name)
    file = root/'deploy/inventory-permit/permit.json'
    original = file.read_bytes()
    try:
        file.chmod(0o644)
        try:
            native_configuration(root, config, candidate, permit)
        except ValueError:
            results['writablePermitRefused'] = True
        else:
            raise RuntimeError('Writable permit accepted')
        file.chmod(0o444)
        file.rename(file.with_suffix('.saved'))
        file.symlink_to(file.with_suffix('.saved'))
        try:
            native_configuration(root, config, candidate, permit)
        except ValueError:
            results['symlinkPermitRefused'] = True
        else:
            raise RuntimeError('Symlink permit accepted')
    finally:
        if file.is_symlink():
            file.unlink()
        if file.with_suffix('.saved').exists():
            file.with_suffix('.saved').rename(file)
        require(file.read_bytes() == original, 'Guard probe changed permit bytes')
        file.chmod(0o444)
    return results


class Drill:
    def __init__(self, temporary, report, installation=INSTALLATION, fingerprint=FINGERPRINT):
        self.root, self.report = temporary, report
        self.installation,self.fingerprint=fixture_binding(installation,fingerprint)
        self.name = 'vzljot-restore-' + secrets.token_hex(6)
        self.net = self.name + '-net'
        self.port = local_port()
        self.ca = temporary/'ca.crt'
        self.cookies = temporary/'cookies'
        self.body = temporary/'response'
        self.csrf = None
        # Record intended ownership before each Docker create: cleanup also handles
        # timeout/interrupt between daemon creation and command acknowledgement.
        self.owned = []
        self.container_volumes = set()

    def remember_volumes(self,data):
        for mount in data.get('Mounts',[]):
            if mount.get('Type')=='volume':
                name=mount.get('Name','')
                require(isinstance(name,str) and re.fullmatch(r'[A-Za-z0-9][A-Za-z0-9_.-]{0,254}',name),
                        'Unexpected isolated container volume name')
                self.container_volumes.add(name)

    def create(self, kind, name, args):
        self.owned.append((kind, name))
        return run(['docker', kind, 'create', *args] if kind != 'container'
                   else ['docker', 'create', '--pull=never', '--name', name, *args])

    def sql(self, text):
        require_isolated(self.name, self.net)
        return run(['docker', 'exec', '-i', self.name, 'psql', '-X', '-qAt', '-v', 'ON_ERROR_STOP=1',
                    '-U', 'postgres', '-d', 'vzljot_operations'], text)

    def database(self, candidate):
        self.create('network', self.net, ['--internal', self.net])
        self.create('container', self.name, ['--network', self.net, '-e', 'POSTGRES_HOST_AUTH_METHOD=trust',
            '-e', 'POSTGRES_DB=vzljot_operations', POSTGRES_IMAGE])
        run(['docker','start',self.name])
        def ready():
            # The image's initdb temporary server accepts only Unix sockets, then
            # shuts down. Wait for TCP so a fresh bootstrap cannot mistake that
            # transient server for the final database process.
            result = subprocess.run(['docker','exec',self.name,'pg_isready','-h','127.0.0.1','-U','postgres',
                '-d','vzljot_operations'], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, timeout=10)
            return result.returncode == 0
        wait(ready)
        self.sql('CREATE ROLE vzljot_migrator LOGIN NOSUPERUSER; CREATE ROLE vzljot_runtime LOGIN NOSUPERUSER; '
                 'ALTER SCHEMA public OWNER TO vzljot_migrator;')
        migration = self.name + '-migrate'
        self.create('container', migration, ['--network', self.net, '-e','MIGRATION_ONLY=true',
            '-e','POSTGRES_URL=jdbc:postgresql://'+self.name+':5432/vzljot_operations',
            '-e','POSTGRES_USER=vzljot_migrator','-e','POSTGRES_PASSWORD=synthetic-only','sha256:'+candidate])
        run(['docker','start','-a',migration], seconds=180)
        migrated=inspect('container',migration);self.remember_volumes(migrated)
        state = migrated['State']
        require(state['Running'] is False and state['ExitCode'] == 0, 'Fresh native migration failed')
        run(['docker','rm','-v',migration])
        self.sql((ROOT/'deploy/sql/postgres-roles.sql').read_text())
        # V17 extends the reading period CHECK; V18/V19 add import/OPS evidence.
        # V20 and V39 retain the structured issue APIs and their source references.
        # Keep this fixture bounded to reviewed schema versions.
        self.schema = int(self.sql("SELECT max(version::int) FROM flyway_schema_history WHERE success"))
        require(self.schema in (16,17,18,19,20,39),
                'Fresh candidate did not reach a reviewed native fixture schema')
        # V20 adds issue data/evidence; seed via actual API and verify all rows
        # even while the older image has no issue endpoints.
        self.issue_fixture = None
        self.create('volume',self.name+'-artifacts',[self.name+'-artifacts'])

    def app(self, image, env):
        # Guard deletion with actual name/network/image; no unscoped stop/remove.
        try:
            previous = inspect('container', self.name+'-app')
        except subprocess.CalledProcessError:
            previous = None
        if previous:
            require_isolated(self.name, self.net, app=True, volume=True, image_id=previous['Image'])
            self.remember_volumes(previous)
            run(['docker','rm','-f','-v',self.name+'-app'])
        args = ['--network',self.net,'--network-alias','app','--add-host',SQL_HOST+':127.0.0.1',
                '--mount','type=volume,source='+self.name+'-artifacts,target=/app/artifacts',
                '--mount','type=bind,source='+str(self.root/'deploy/inventory-permit')+',target=/app/inventory-permit,readonly',
                '--mount','type=bind,source='+str(self.root/'deploy/certs')+',target=/app/certs,readonly']
        for key,value in env.items():
            args += ['-e',key+'='+value]
        self.create('container',self.name+'-app',[*args,'sha256:'+image])
        require_isolated(self.name,self.net,app=True,volume=True,image_id='sha256:'+image)
        data=inspect('container',self.name+'-app')
        require(data['Config']['User']=='10001' and data['Config']['Entrypoint']==['java','-jar','/app/app.jar']
                and data['HostConfig']['ExtraHosts']==[SQL_HOST+':127.0.0.1'],
                'Native image entrypoint/UID or synthetic loopback confinement differs')
        run(['docker','start',self.name+'-app'])

    def proxy(self, configuration=None):
        config=self.root/'Caddyfile'
        config.write_text(configuration if configuration is not None
                          else HOSTNAME+' {\n tls internal\n reverse_proxy app:8080\n}\n')
        config.chmod(0o644)
        network=self.name+'-https'; volume=self.name+'-caddy'; proxy=self.name+'-proxy'
        self.create('network',network,[network]); self.create('volume',volume,[volume])
        self.create('container',proxy,['--network',network,'-p',f'127.0.0.1:{self.port}:443','-e',f'APP_HOSTNAME={HOSTNAME}',
            '-v',volume+':/data','-v',str(config)+':/etc/caddy/Caddyfile:ro',PROXY_IMAGE])
        run(['docker','network','connect',self.net,proxy]);run(['docker','start',proxy])
        def ca_ready():
            result=subprocess.run(['docker','cp',proxy+':/data/caddy/pki/authorities/local/root.crt',str(self.ca)],
                stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL,timeout=10)
            return result.returncode==0
        wait(ca_ready,30)

    def request(self,path,method='GET',payload=None,key=None):
        args=['curl','--silent','--show-error','--noproxy','*','--max-time','15',
              '--cacert',str(self.ca),'--connect-to',f'{HOSTNAME}:{self.port}:127.0.0.1:{self.port}',
              '--cookie',str(self.cookies),'--cookie-jar',str(self.cookies),'--output',str(self.body),
              '--write-out','%{http_code}','--request',method]
        if self.csrf:args+=['--header','X-XSRF-TOKEN: '+self.csrf]
        if key:args+=['--header','Idempotency-Key: '+key]
        if payload is not None:args+=['--header','Content-Type: application/json','--data-binary','@-']
        result=subprocess.run([*args,f'https://{HOSTNAME}:{self.port}{path}'],
            input=json.dumps(payload) if payload is not None else None,text=True,capture_output=True,timeout=20)
        require(result.returncode==0,'Isolated trusted HTTPS failed: '+result.stderr[:200])
        return int(result.stdout),self.body.read_bytes()

    def checked(self,path,method='GET',payload=None,status=200,binary=False,key=None):
        actual,raw=self.request(path,method,payload,key=key)
        require(actual==status, 'Isolated native API '+path+' returned '+str(actual)+': '+raw[:240].decode(errors='replace'))
        return raw if binary else json.loads(raw)

    def login(self,password):
        self.cookies.unlink(missing_ok=True);self.csrf=None
        def ready():
            try:
                code,body=self.request('/actuator/health/readiness')
                return code==200 and json.loads(body)['status']=='UP'
            except (RuntimeError,KeyError,ValueError):return False
        wait(ready,100)
        for path in ('/api/v1/devices?limit=1','/api/v1/history',
                     '/api/v1/administration/inventory/'+self.installation):
            require(self.request(path)[0]==401,'Isolated native anonymous request was not denied')
        require(self.checked('/api/v1/session')['authenticated'] is False,'Anonymous session differs')
        self.csrf=next((line.split('\t')[6] for line in self.cookies.read_text().splitlines()
            if len(line.split('\t'))==7 and line.split('\t')[5]=='XSRF-TOKEN'),None)
        require(bool(self.csrf),'Synthetic HTTPS has no CSRF token')
        result=self.checked('/api/v1/session/login','POST',{'username':'full-drill','password':password})
        require(result['authenticated'] and result['username']=='full-drill','Synthetic admin login failed')

    def transition(self,action,epoch,policy,password):
        proof=self.checked('/api/v1/session/reauthenticate','POST',{'password':password,'action':'inventory.'+action})
        value=self.checked('/api/v1/administration/inventory/'+self.installation+'/'+action,'POST',
            {'expectedEpoch':epoch,'expectedPolicyHash':policy,'reauthenticationProof':proof['proof'],
             'reason':'Synthetic isolated FULL rollback exercise; no source approval'})
        require(value['ownerEpoch']==epoch+1,'Authenticated native transition epoch differs')

    def verify_phase(self,phase,image,password):
        self.login(password)
        status=self.checked('/api/v1/administration/inventory/'+self.installation)
        require(status['status']['state']=='PAUSED' and status['status']['owner']=='FULL'
                and status['status']['ownerEpoch']==2 and status['status']['generation']==2
                and status['projectionFingerprint']==self.fingerprint,
                'Actual native runtime did not retain paused FULL state')
        result=self.checked('/api/v1/devices?limit=100')
        require(len(result['items'])==2,'Authenticated retained inventory row count differs')
        selected=[x for x in result['items'] if x['id']==DEVICE]
        require(len(selected)==1 and all(selected[0].get(k)==v for k,v in EXPECTED_DEVICE.items()),
                'Authenticated inventory differs from synthetic source values')
        detail=self.checked('/api/v1/devices/'+DEVICE)
        require({x['nodeId'] for x in detail['currentAttachments']}=={NODE,HIDDEN_NODE},
                'Multiple/hidden attachment identities differ')
        history=self.checked('/api/v1/history?entityType=DEVICE&entityId='+DEVICE)
        require({x['id'] for x in history['items']}=={EVENT,CHANGED},'Authenticated device history lost source events')
        raw=self.checked('/api/v1/devices/export.xlsx','POST',{'deviceIds':[DEVICE]},binary=True)
        workbook(raw,{'devices':[EXPECTED_DEVICE]},None)
        if self.issue_fixture is not None and phase != 'rollback':
            verify_issues(self,self.issue_fixture)
        before=frozen_state(self.sql,self.installation)
        if self.issue_fixture is not None:before['issues']=frozen_issues(self.sql)
        time.sleep(2.5)  # Native scheduler interval is one second; PAUSED must prevent any capture/attempt.
        after=frozen_state(self.sql,self.installation)
        if self.issue_fixture is not None:after['issues']=frozen_issues(self.sql)
        require(before==after,'Native paused scheduler changed retained state')
        require_isolated(self.name,self.net,app=True,volume=True,image_id='sha256:'+image)
        file=self.report/(phase+'.json');json_write(file,after)
        return {'stateFile':str(file.relative_to(ROOT)), 'stateSha256':sha(file),'image':image,
                'selectedWorkbookSha256':hashlib.sha256(raw).hexdigest()}

    def cleanup(self):
        errors=[]
        for kind,name in reversed(list(dict.fromkeys(self.owned))):
            try:
                data=maybe_inspect(kind,name)
                if data is None:continue
                if kind=='container':
                    require(data['Name']=='/'+name and set(data['NetworkSettings']['Networks']) <=
                        {self.net,self.name+'-https'},'Cleanup container ownership differs')
                    self.remember_volumes(data)
                    # -v removes Docker-created anonymous DB/Caddy volumes.
                    # Explicit named volumes are removed by their owned records.
                    run(['docker','rm','-f','-v',name])
                else:
                    require(data['Name']==name,'Cleanup resource ownership differs')
                    run(['docker',kind,'rm',name])
                require(maybe_inspect(kind,name) is None,'Owned resource survived cleanup')
            except Exception as error:errors.append(str(error))
        for name in sorted(self.container_volumes):
            try:require(maybe_inspect('volume',name) is None,'Isolated container volume survived cleanup')
            except Exception as error:errors.append(str(error))
        require(not errors,'Isolated cleanup failed: '+'; '.join(errors))
        audit={'status':'VERIFIED','containerVolumesRemoved':sorted(self.container_volumes),
               'dockerReachabilityVerified':True,'globalVolumePruneUsed':False}
        path=self.report/'container-volume-cleanup.json'
        if path.exists():require(json.loads(path.read_bytes())==audit,'Cleanup audit changed')
        else:json_write(path,audit)


def execute(candidate_release,rollback_release,obsolete_release,report_directory,
            installation=INSTALLATION,fingerprint=FINGERPRINT):
    require(sys.platform.startswith('linux'),'Native FULL image evidence must stay on Linux')
    installation,fingerprint=fixture_binding(installation,fingerprint)
    # Validate archive bytes and actual daemon identities before any resource mutation.
    candidate=saved_release(ROOT,candidate_release);rollback=saved_release(ROOT,rollback_release)
    obsolete=saved_release(ROOT,obsolete_release)
    require(len({candidate,rollback,obsolete})==3,'Native image pair/obsolete control must be distinct')
    report=ROOT/Path(report_directory)
    require(report.is_relative_to(ROOT/'artifacts/releases') and '..' not in report.parts,'Invalid private report directory')
    for part in [report,*report.parents]:require(not part.is_symlink(),'Report path must not use symlinks')
    report.mkdir(mode=0o700)
    started=time.monotonic();drill=None
    try:
        with tempfile.TemporaryDirectory(prefix='native-full-',dir=report) as directory:
            temporary=Path(directory)
            synthetic_trust_file(temporary)
            env={'SPRING_PROFILES_ACTIVE':'production','POSTGRES_USER':'vzljot_runtime',
                'POSTGRES_PASSWORD':'synthetic-only','ARTIFACT_DIRECTORY':'/app/artifacts',
                'BOOTSTRAP_ADMIN_ENABLED':'false','VZLJOT_PILOT_ENABLED':'false','OUTBOX_DISPATCH_ENABLED':'false',
                'OPERATIONS_ALERT_DESTINATION':'DISABLED','VZLJOT_SQL_ENABLED':'true','VZLJOT_SQL_HOST':SQL_HOST,
                'VZLJOT_SQL_PORT':'1433','VZLJOT_SQL_DATABASE':'SYNTHETIC_ONLY','VZLJOT_SQL_USER':'synthetic-only',
                'VZLJOT_SQL_PASSWORD':'synthetic-only','VZLJOT_SQL_TRUST_STORE':'/app/certs/trust.fixture',
                'VZLJOT_SQL_TRUST_STORE_PASSWORD':'synthetic-only','VZLJOT_INVENTORY_ENABLED':'true',
                'VZLJOT_INVENTORY_SCHEDULE_ENABLED':'false','VZLJOT_INVENTORY_PERMIT_FILE':'/app/inventory-permit/permit.json'}
            permit={'version':'inventory-production-permit-v1',**POLICY,'installationId':installation,
                'projectionFingerprint':fingerprint,'applicationImageSha256':candidate,
                'compatibleRollbackImageSha256':rollback,'sourceIdentitySha256':source_identity_fields(temporary,env),
                'scopeDateDecision':'APPROVE_SCOPE_AND_DATE_PROJECTION','compatibilityScope':'FULL',
                'legacyProcessStatus':'RETIRED','fixtureOnly':False,
                **{k:digest({'syntheticDrillOnly':k}) for k in ('evidenceSha256','compatibilityEvidenceSha256',
                    'scopeDateDecisionSha256','legacyRetirementEvidenceSha256')}}
            permit_file=temporary/'deploy/inventory-permit/permit.json';json_write(permit_file,permit)
            env['VZLJOT_INVENTORY_PERMIT_SHA256']=sha(permit_file)
            env['VZLJOT_INVENTORY_RUNNING_IMAGE_SHA256']=candidate
            policy=production_policy(permit,sha(permit_file))
            probes=guard_probes(temporary,configuration(temporary,'sha256:'+candidate,env),candidate,permit,obsolete)
            drill=Drill(temporary,report,installation,fingerprint);drill.database(candidate)
            env['POSTGRES_URL']='jdbc:postgresql://'+drill.name+':5432/vzljot_operations'
            password='Synthetic-FULL-'+secrets.token_hex(16)
            drill.sql(identity_sql(str(uuid.uuid4()),test_password_hash(password),installation,fingerprint))
            drill.app(candidate,env);drill.proxy();drill.login(password)
            initial=drill.checked('/api/v1/administration/inventory/'+installation)
            require(initial['policyHash']==policy,'Actual native policy hash differs from host guard')
            drill.transition('handoff',0,policy,password);drill.transition('pause',1,policy,password)
            drill.sql(retained_sql(installation,fingerprint))
            if drill.schema >= 20:
                drill.issue_fixture=seed_issues(drill,NODE,DEVICE)
            # File replacement must be rejected by the actual running native permit guard.
            original=permit_file.read_bytes()
            try:
                permit_file.chmod(0o644);permit_file.write_bytes(original+b' ');permit_file.chmod(0o444)
                code,body=drill.request('/api/v1/administration/inventory/'+installation)
                require(code==503 and b'INVENTORY_PRODUCTION_PERMIT_INVALID' in body,
                        'Actual native runtime accepted changed permit bytes')
                probes['runtimeChangedPermitRefused']=True
            finally:
                permit_file.chmod(0o644);permit_file.write_bytes(original);permit_file.chmod(0o444)
            phases={}
            for phase in PHASES:
                image=rollback if phase=='rollback' else candidate
                if phase!='before':
                    env['VZLJOT_INVENTORY_RUNNING_IMAGE_SHA256']=image
                    env['VZLJOT_INVENTORY_SCHEDULE_ENABLED']='true'
                    native_configuration(temporary,configuration(temporary,'sha256:'+image,env),image,permit)
                    drill.app(image,env)
                phases[phase]=drill.verify_phase(phase,image,password)
                print(json.dumps({'phase':phase,'result':'PASS','image':image}),flush=True)
            require(len({x['stateSha256'] for x in phases.values()})==1,'Image rollback changed FULL state bytes')
            issue_retention=frozen_issues(drill.sql) if drill.issue_fixture is not None else None
            drill.cleanup();drill=None
        proof={'version':COMPATIBILITY_VERSION,'status':'VERIFIED','scope':'FULL','validationData':'SYNTHETIC',
            'productionModified':False,'vendorSourceAccessed':False,'resourcesRemoved':True,'fixtureCanApproveSource':False,
            'candidateImageSha256':candidate,'rollbackImageSha256':rollback,'candidateRelease':str(candidate_release),
            'rollbackRelease':str(rollback_release),'installationId':installation,'projectionFingerprint':fingerprint,
            'policy':POLICY,'checks':{key:True for key in CHECKS},'guardProbes':probes,
            'stateFiles':{k:v['stateFile'] for k,v in phases.items()},
            'stateSha256':{k:v['stateSha256'] for k,v in phases.items()},
            'stateImages':{k:v['image'] for k,v in phases.items()},
            'selectedWorkbookSha256':{k:v['selectedWorkbookSha256'] for k,v in phases.items()},
            'completedAtUtc':datetime.now(timezone.utc).isoformat(),'elapsedSeconds':round(time.monotonic()-started,2),
            'nativeSourceCallsPermitted':False,'ownershipCreatedBy':'AUTHENTICATED_NATIVE_API',
            'topologyCreatedBy':'SYNTHETIC_DATABASE_FIXTURE','nativeSchedulerPausedChecks':3,
            'productionOwnerDecision':False}
        cleanup_file=report/'container-volume-cleanup.json'
        proof['containerVolumeCleanup']={'file':str(cleanup_file.relative_to(ROOT)),'sha256':sha(cleanup_file)}
        if issue_retention is not None:
            proof['issueRetention']={**issue_retention,'allFourPhasesIdentical':True,
                'authenticatedCreateEditWorkLogResolveReopen':True,
                'originalResponseReplayAfterCandidateReturn':True,'staleWriteRefused':True}
        path=report/'compatibility.json';json_write(path,proof)
        compatibility(ROOT,path.relative_to(ROOT),candidate_release,rollback_release)
        return {'status':'VERIFIED','report':str(path),'reportSha256':sha(path),
                'elapsedSeconds':proof['elapsedSeconds'],'resourcesRemoved':True}
    finally:
        if drill is not None:
            # Retain bounded diagnostic logs on Linux before deleting only owned
            # resources. They contain synthetic credentials/data, never production.
            try:
                for suffix in ('','-app','-migrate','-proxy'):
                    logs=subprocess.run(['docker','logs','--tail','300',drill.name+suffix],
                        text=True,capture_output=True,timeout=15)
                    log=report/('failed'+suffix+'.log')
                    log.write_text((logs.stdout+logs.stderr)[-128*1024:]);log.chmod(0o600)
            finally:
                drill.cleanup()


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--candidate-release',required=True,type=Path)
    parser.add_argument('--rollback-release',required=True,type=Path)
    parser.add_argument('--obsolete-release',required=True,type=Path)
    parser.add_argument('--report-directory',required=True,type=Path)
    parser.add_argument('--installation-id',default=INSTALLATION,
                        help='Canonical installation UUID from the independently reviewed packet; synthetic data stays isolated')
    parser.add_argument('--projection-fingerprint',default=FINGERPRINT,
                        help='Lowercase SHA-256 metadata binding; setting it does not approve source mapping')
    args=parser.parse_args()
    install_termination_handler()
    print(json.dumps(execute(args.candidate_release,args.rollback_release,args.obsolete_release,args.report_directory,
                            args.installation_id,args.projection_fingerprint)))


if __name__=='__main__':main()
