#!/usr/bin/env python3
"""Local restored-database preview. Never calls the Linux deployment tools.

Private settings, generated TLS material, captures, jobs and logs stay under
ignored artifacts/local-preview. The SQL source account is SELECT-only; imports
write only to the separately named local PostgreSQL preview database.
"""
import argparse
from datetime import datetime, timezone
import hashlib
import http.cookiejar
import json
import os
from pathlib import Path
import secrets
import signal
import shutil
import socket
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid

ROOT=Path(__file__).resolve().parents[2]
STATE=ROOT/'artifacts/local-preview'
SOURCE='vzljot-sql-local-20261020'
PG='vzljot-preview-postgres-1'
INSTALLATION='25dddb59-781d-48c4-9c2d-8f090b5b5df1'
BASE='http://127.0.0.1:8080'
TABLES=('Address','Node','Equip','EquipType','EquipTypeModification','NodeEquip','MeasureScheme','Scheme','Table_SPT940_Present_Hour','TableField','MeasureUnit')

def private(path,value):
    path.parent.mkdir(parents=True,exist_ok=True,mode=0o700)
    path.write_text(value);path.chmod(0o600)

def settings():return json.loads((STATE/'settings.json').read_text())
def save(value):private(STATE/'settings.json',json.dumps(value,indent=2)+'\n')
def run(args,**kw):return subprocess.run([str(x) for x in args],check=True,stdout=kw.pop('stdout',subprocess.PIPE),timeout=kw.pop('timeout',60),**kw).stdout
def compose(s,*args):
    env=os.environ.copy();env['PREVIEW_POSTGRES_PASSWORD']=s['postgresPassword']
    return run(['docker','compose','-f',ROOT/'compose.preview.yml',*args],env=env,stderr=subprocess.PIPE)
def sql_source(query,s=None,admin=False):
    env=os.environ.copy()
    if admin:
        c=json.loads(run(['docker','inspect',SOURCE],text=True))[0]
        env['SQLCMDPASSWORD']=next(x.partition('=')[2] for x in c['Config']['Env'] if x.startswith('MSSQL_SA_PASSWORD='));user='sa'
    else:env['SQLCMDPASSWORD']=s['sourcePassword'];user='vzljot_preview_reader'
    return run(['docker','exec','-i','-e','SQLCMDPASSWORD',SOURCE,'/opt/mssql-tools18/bin/sqlcmd','-S','localhost','-U',user,'-C','-b','-d','VzljotSp','-h','-1','-W','-w','65535'],env=env,input='SET NOCOUNT ON;\n'+query+'\nGO\n',text=True,stderr=subprocess.PIPE)
def pg(query):
    return run(['docker','exec','-i',PG,'psql','-X','-q','-A','-t','-v','ON_ERROR_STOP=1','-U','vzljot_preview','-d','vzljot_preview'],input=query,text=True,stderr=subprocess.PIPE)
def quote(value):
    if value is None:return 'NULL'
    if isinstance(value,bool):return str(value).lower()
    if isinstance(value,(int,float)):return str(value)
    return "'"+str(value).replace("'","''")+"'"
def ident(kind,number):return str(uuid.UUID(bytes=hashlib.md5((INSTALLATION+'/'+kind+'/'+str(number)).encode()).digest(),version=3))
def sha(value):return hashlib.sha256(json.dumps(value,ensure_ascii=False,sort_keys=True).encode()).hexdigest()
def live_pid():
    path=STATE/'process.json'
    if not path.exists():return None
    record=json.loads(path.read_text());pid=record['pid']
    result=subprocess.run(['ps','-p',str(pid),'-o','command='],text=True,capture_output=True)
    return pid if result.returncode==0 and str(ROOT/'backend/target/operations-platform-0.1.0-SNAPSHOT.jar') in result.stdout and '--spring.application.name=vzljot-local-preview' in result.stdout else None

def stop():
    pid=live_pid()
    if pid:
        os.killpg(pid,signal.SIGTERM)
        for _ in range(150):
            if not live_pid():break
            time.sleep(.2)
        else:raise RuntimeError('Local Java process has not stopped; inspect app.log')
    (STATE/'process.json').unlink(missing_ok=True)
    print('Local application stopped. Both database volumes are preserved.')

def application_environment(s):
    env={k:v for k,v in os.environ.items() if not k.startswith(('SPRING_','APP_','SERVER_','MANAGEMENT_','VZLJOT_','POSTGRES_','BOOTSTRAP_','OUTBOX_','GOOGLE_','ARTIFACT_','SECURE_','OPERATIONS_'))}
    env.update(SPRING_PROFILES_ACTIVE='local-preview',POSTGRES_URL='jdbc:postgresql://127.0.0.1:55432/vzljot_preview',POSTGRES_USER='vzljot_preview',POSTGRES_PASSWORD=s['postgresPassword'],SECURE_COOKIE='false',BOOTSTRAP_ADMIN_ENABLED=str(not s.get('accountReady',False)).lower(),BOOTSTRAP_ADMIN_USERNAME='admin',BOOTSTRAP_ADMIN_PASSWORD=s['bootstrapPassword'],BOOTSTRAP_ADMIN_DISPLAY_NAME='Локальный администратор',VZLJOT_SQL_ENABLED='true',VZLJOT_READ_ENABLED='true',VZLJOT_SQL_HOST='localhost',VZLJOT_SQL_PORT='1433',VZLJOT_SQL_DATABASE='VzljotSp',VZLJOT_SQL_USER='vzljot_preview_reader',VZLJOT_SQL_PASSWORD=s['sourcePassword'],VZLJOT_SQL_TRUST_STORE=str(STATE/'tls/source-trust.p12'),VZLJOT_SQL_TRUST_STORE_PASSWORD=s['trustPassword'],VZLJOT_PILOT_ENABLED='true',VZLJOT_PILOT_DEVICE_IDS='413,460,453',VZLJOT_PILOT_START='2026-05-16T21:00:00Z',VZLJOT_PILOT_END='2026-06-16T21:00:00Z',VZLJOT_PILOT_AUTO_REFRESH_ENABLED='false',VZLJOT_INVENTORY_ENABLED='false',OUTBOX_DISPATCH_ENABLED='false',GOOGLE_SHEETS_ENABLED='false',OPERATIONS_ALERT_DESTINATION='DISABLED',ARTIFACT_DIRECTORY=str(STATE/'exports'))
    return env

def start():
    s=settings();compose(s,'up','-d','--wait','postgres')
    if live_pid():print('Already running: '+BASE);return
    with socket.socket() as port:
        if port.connect_ex(('127.0.0.1',8080))==0:raise RuntimeError('Port 8080 is occupied by another service')
    jar=ROOT/'backend/target/operations-platform-0.1.0-SNAPSHOT.jar'
    if not jar.is_file() or not (ROOT/'frontend/dist/index.html').is_file():raise RuntimeError('Build backend and frontend first; see tools/local/README.md')
    log=(STATE/'app.log').open('a');log.write('\nLOCAL PREVIEW START '+datetime.now(timezone.utc).isoformat()+'\n');log.flush()
    process=subprocess.Popen(['java','-jar',str(jar),'--spring.application.name=vzljot-local-preview','--server.address=127.0.0.1','--server.port=8080','--spring.web.resources.static-locations='+(ROOT/'frontend/dist').as_uri()+'/'],cwd=ROOT,env=application_environment(s),stdout=log,stderr=subprocess.STDOUT,start_new_session=True)
    private(STATE/'process.json',json.dumps({'pid':process.pid,'url':BASE})+'\n');log.close()
    for _ in range(180):
        if process.poll() is not None:raise RuntimeError('Local Java process stopped; inspect artifacts/local-preview/app.log')
        try:
            with urllib.request.urlopen(BASE+'/actuator/health/readiness',timeout=2) as response:
                if response.status==200:print('Running: '+BASE);return
        except OSError:pass
        time.sleep(.5)
    raise RuntimeError('Local readiness timed out; inspect app.log')

class Client:
    def __init__(self):
        self.cookies=http.cookiejar.CookieJar();self.opener=urllib.request.build_opener(urllib.request.HTTPCookieProcessor(self.cookies))
    def request(self,path,method='GET',payload=None,key=None,binary=False):
        headers={};token=next((urllib.parse.unquote(c.value) for c in self.cookies if c.name=='XSRF-TOKEN'),None)
        if token:headers['X-XSRF-TOKEN']=token
        if key:headers['Idempotency-Key']=key
        if payload is not None:headers['Content-Type']='application/json'
        req=urllib.request.Request(BASE+path,data=None if payload is None else json.dumps(payload).encode(),headers=headers,method=method)
        try:
            with self.opener.open(req,timeout=70) as response:
                data=response.read();return data if binary else json.loads(data) if data else None
        except urllib.error.HTTPError as error:
            # API responses can contain source details; retain them privately.
            private(STATE/'last-api-error.json',error.read().decode(errors='replace'))
            raise RuntimeError(f'Local API {method} {path} returned {error.code}; see last-api-error.json') from None
    def login(self,s):
        self.request('/api/v1/session');value=self.request('/api/v1/session/login','POST',{'username':'admin','password':s['loginPassword'] if s.get('accountReady') else s['bootstrapPassword']})
        if value['forcePasswordChange']:
            self.request('/api/v1/session/change-password','POST',{'currentPassword':s['bootstrapPassword'],'newPassword':s['loginPassword']})
            s['accountReady']=True;save(s)
            private(STATE/'LOGIN.txt','Local test instance: '+BASE+'\nUsername: admin\nPassword: '+s['loginPassword']+'\n\nHistorical reading period: 17 May–17 June 2026 (Moscow).\nLocal restored copy only; not production.\n')
        return self

def configure_source(s):
    tls=STATE/'tls';tls.mkdir(exist_ok=True,mode=0o700)
    if not (tls/'source-trust.p12').exists():
        for args in [
            ['openssl','req','-x509','-newkey','rsa:2048','-sha256','-nodes','-days','365','-subj','/CN=localhost','-addext','subjectAltName=DNS:localhost,IP:127.0.0.1','-keyout',tls/'server.key','-out',tls/'server.crt'],
            ['keytool','-importcert','-noprompt','-alias','vzljot-local-preview','-file',tls/'server.crt','-keystore',tls/'source-trust.p12','-storetype','PKCS12','-storepass',s['trustPassword']]]:
            run(args,stdout=subprocess.DEVNULL,stderr=subprocess.PIPE)
        for file in tls.iterdir():file.chmod(0o600)
        target='/var/opt/mssql/secrets/vzljot-preview-tls'
        run(['docker','exec','-u','0',SOURCE,'mkdir','-p',target])
        for file in ('server.key','server.crt'):run(['docker','cp',tls/file,SOURCE+':'+target+'/'+file],stdout=subprocess.DEVNULL)
        run(['docker','exec','-u','0',SOURCE,'chown','-R','10001:0',target])
        run(['docker','exec','-u','0',SOURCE,'chmod','600',target+'/server.key',target+'/server.crt'])
        for option,value in [('network.tlscert',target+'/server.crt'),('network.tlskey',target+'/server.key')]:
            run(['docker','exec','-u','0',SOURCE,'/opt/mssql/bin/mssql-conf','set',option,value],stdout=subprocess.DEVNULL,stderr=subprocess.PIPE)
        run(['docker','restart',SOURCE],stdout=subprocess.DEVNULL,timeout=90)
        for _ in range(180):
            try:
                sql_source('SELECT 1;',admin=True);break
            except subprocess.CalledProcessError:time.sleep(1)
        else:raise RuntimeError('Local SQL Server did not return after TLS configuration')
    sql_source("IF NOT EXISTS(SELECT 1 FROM sys.server_principals WHERE name='vzljot_preview_reader') EXEC('CREATE LOGIN [vzljot_preview_reader] WITH PASSWORD = ''"+s['sourcePassword']+"'', CHECK_POLICY=ON');\nIF NOT EXISTS(SELECT 1 FROM sys.database_principals WHERE name='vzljot_preview_reader') CREATE USER [vzljot_preview_reader] FOR LOGIN [vzljot_preview_reader];\n"+'\n'.join('GRANT SELECT ON OBJECT::dbo.['+t+'] TO [vzljot_preview_reader];' for t in TABLES)+'\nDENY INSERT,UPDATE,DELETE,EXECUTE,CREATE TABLE,CREATE VIEW,CREATE PROCEDURE TO [vzljot_preview_reader];',admin=True)
    result=sql_source("SELECT IS_SRVROLEMEMBER('sysadmin'),HAS_PERMS_BY_NAME('dbo.Equip','OBJECT','SELECT'),HAS_PERMS_BY_NAME('dbo.Equip','OBJECT','UPDATE'),HAS_PERMS_BY_NAME('dbo.Equip','OBJECT','DELETE'),HAS_PERMS_BY_NAME('dbo.Equip','OBJECT','INSERT');",s)
    if '0 1 0 0 0' not in ' '.join(result.split()):raise RuntimeError('Source read-only privilege check failed')
    print('Local SQL Server: TLS trust and SELECT-only application account verified.')

def capture(s):
    target=STATE/'captures'/datetime.now(timezone.utc).strftime('%Y%m%dT%H%M%SZ');target.mkdir(parents=True,mode=0o700)
    sys.path.insert(0,str(ROOT/'tools/discovery'))
    from capture_inventory_evidence import extract_adapter
    build=STATE/'adapter';build.mkdir(exist_ok=True)
    jar=ROOT/'backend/target/operations-platform-0.1.0-SNAPSHOT.jar';digest=hashlib.sha256(jar.read_bytes()).hexdigest()
    if not (build/'jar.sha256').exists() or (build/'jar.sha256').read_text()!=digest:
        shutil.rmtree(build);build.mkdir(mode=0o700);extract_adapter(jar,build);(build/'jar.sha256').write_text(digest)
    cp=str(build/'classes')+os.pathsep+str(build/'lib/*')
    run(['javac','--release','21','-cp',cp,'-d',build,ROOT/'tools/discovery/java/InventoryMappingEvidence.java'],stderr=subprocess.PIPE)
    run(['java','-cp',str(build)+os.pathsep+cp,'InventoryMappingEvidence',target,'capture'],env=application_environment(s),stderr=subprocess.PIPE,timeout=120)
    evidence=json.loads((target/'evidence.json').read_text())
    if evidence.get('capture',{}).get('status')!='VALIDATED_READ_ONLY':raise RuntimeError('Native source validation failed; inspect private capture/evidence.json')
    print('Read-only native snapshot:',json.dumps(evidence['capture']['counts']))
    return json.loads((target/'snapshot.json').read_text())

def import_snapshot(snapshot):
    # This is a local cache initializer, not a production handoff/approval. It
    # never creates production permits, activation controls or review records.
    if pg("SELECT current_database();").strip()!='vzljot_preview':raise RuntimeError('Refusing a non-preview application database')
    stamp=snapshot['captureCompletedAt'];fingerprint=snapshot['schemaFingerprint'];q=['BEGIN;']
    q.append("INSERT INTO vzljot_installation(id,installation_code,database_product,schema_fingerprint,recognized_mapping_version,read_enabled,write_enabled,write_disabled_reason,created_at,updated_at) VALUES ("+','.join(map(quote,[INSTALLATION,'LOCAL-RESTORED-PREVIEW','Microsoft SQL Server',fingerprint,'inventory-topology-v1',True,False,'Local restored-copy preview; no production approval or source writes',stamp,stamp]))+") ON CONFLICT(id) DO NOTHING;")
    def insert(table,columns,values,updates=None):
        columns=list(columns);rows=','.join('('+','.join(map(quote,r))+')' for r in values)
        if not rows:return
        change=updates or [n for n in columns if n!='id']
        q.append('INSERT INTO '+table+'('+','.join(columns)+') VALUES '+rows+' ON CONFLICT(id) DO UPDATE SET '+','.join(n+'=excluded.'+n for n in change)+';')
    for table in ('vz_node_equip_ref','vz_measure_scheme_ref','vz_device_ref','vz_node_ref','vz_address_ref'):q.append('UPDATE '+table+' SET active=false WHERE installation_id='+quote(INSTALLATION)+';')
    addresses={a['id']:a for a in snapshot['addresses']}
    def address_path(a):
        parts=[]
        while a is not None:parts.insert(0,a['name']);a=addresses.get(a['parentId'])
        return ' / '.join(parts)
    common=['source_hash','source_payload','observed_at','last_seen_at','active']
    tail=lambda row:[sha(row),json.dumps(row,ensure_ascii=False),stamp,stamp,True]
    insert('vz_address_ref',['id','installation_id','external_address_id','parent_external_address_id','name','canonical_full_path']+common,[[ident('address',a['id']),INSTALLATION,a['id'],a['parentId'],a['name'],address_path(a)]+tail(a) for a in snapshot['addresses']])
    for a in snapshot['addresses']:q.append('UPDATE vz_address_ref SET parent_id='+quote(ident('address',a['parentId']) if a['parentId'] is not None else None)+' WHERE id='+quote(ident('address',a['id']))+';')
    insert('vz_node_ref',['id','installation_id','external_node_id','address_id','name','hidden']+common,[[ident('node',a['id']),INSTALLATION,a['id'],ident('address',a['addressId']) if a['addressId'] is not None else None,a['name'],a['hidden']]+tail(a) for a in snapshot['nodes']])
    normalize=lambda x:''.join(x.split()).upper() if x is not None else None
    insert('vz_device_ref',['id','installation_id','external_device_id','name','normalized_name','serial','normalized_serial','external_type_id','type_name','external_modification_id','modification_name','last_verification_date','next_verification_date']+common,[[ident('device',a['id']),INSTALLATION,a['id'],a['name'],normalize(a['name']),a['serial'],normalize(a['serial']),a['typeId'],a['typeName'],a['modificationId'],a['modificationName'],a['lastVerification'][:10] if a['lastVerification'] else None,a['nextVerification'][:10] if a['nextVerification'] else None]+tail(a) for a in snapshot['devices']])
    insert('vz_node_equip_ref',['id','installation_id','external_node_equip_id','node_id','device_id']+common,[[ident('attachment',a['id']),INSTALLATION,a['id'],ident('node',a['nodeId']),ident('device',a['deviceId'])]+tail(a) for a in snapshot['attachments']])
    insert('vz_measure_scheme_ref',['id','installation_id','external_measure_scheme_id','node_id','external_scheme_definition_id','external_node_equip_id','name','active_from','active_to','excluded']+common,[[ident('scheme',a['id']),INSTALLATION,a['id'],ident('node',a['nodeId']),a['definitionId'],a['attachmentId'],a['name'],a['start'][:10] if a['start'] else None,a['end'][:10] if a['end'] else None,a['excluded']]+tail(a) for a in snapshot['schemes']])
    q.append("INSERT INTO inventory_publication_owner(installation_id,owner,epoch,updated_at) VALUES ("+quote(INSTALLATION)+",'FULL',0,now()) ON CONFLICT(installation_id) DO NOTHING;")
    q.append('INSERT INTO inventory_snapshot_state(installation_id,attempt_id,generation,last_attempt_at,last_success_at,content_hash,schema_fingerprint,capture_started_at,capture_completed_at,owner_epoch) VALUES ('+','.join(map(quote,[INSTALLATION,str(uuid.uuid4()),1,stamp,stamp,sha(snapshot),fingerprint,snapshot['captureStartedAt'],stamp,0]))+') ON CONFLICT(installation_id) DO UPDATE SET generation=inventory_snapshot_state.generation+1,last_attempt_at=excluded.last_attempt_at,last_success_at=excluded.last_success_at,content_hash=excluded.content_hash,schema_fingerprint=excluded.schema_fingerprint,capture_started_at=excluded.capture_started_at,capture_completed_at=excluded.capture_completed_at;')
    q.append('COMMIT;');pg('\n'.join(q))
    print('Imported topology into local PostgreSQL only. Business UUTE bindings remain unassigned.')

def refresh():
    s=settings();snapshot=capture(s);import_snapshot(snapshot)
    client=Client().login(s)
    result=client.request('/api/v1/administration/pilot/refresh','POST',{})
    private(STATE/'last-refresh.json',json.dumps(result,indent=2)+'\n')
    print('Historical readings refreshed:',result['devices'],'devices,',result['readings'],'stored hours.')

def setup():
    STATE.mkdir(parents=True,exist_ok=True,mode=0o700);STATE.chmod(0o700)
    if not (STATE/'settings.json').exists():save({'postgresPassword':secrets.token_urlsafe(32),'sourcePassword':secrets.token_urlsafe(32),'trustPassword':secrets.token_urlsafe(24),'bootstrapPassword':'Initial-Local-'+secrets.token_hex(20),'loginPassword':'Preview-Local-'+secrets.token_hex(20)})
    s=settings();configure_source(s);start();Client().login(s);refresh()
    print('Ready: '+BASE+' — credentials: '+str(STATE/'LOGIN.txt'))

def status():
    print(json.dumps({'url':BASE,'applicationPid':live_pid(),'settingsExist':(STATE/'settings.json').exists(),'loginFile':str(STATE/'LOGIN.txt'),'sourceContainer':SOURCE},indent=2))

if __name__=='__main__':
    os.umask(0o077)
    parser=argparse.ArgumentParser(description=__doc__);parser.add_argument('command',choices=('setup','start','stop','restart','status','refresh-data'));args=parser.parse_args()
    try:
        if args.command=='setup':setup()
        elif args.command=='start':start()
        elif args.command=='stop':stop()
        elif args.command=='restart':stop();start()
        elif args.command=='refresh-data':refresh()
        else:status()
    except (RuntimeError,subprocess.CalledProcessError) as error:
        # Do not echo subprocess arguments: generated credentials may be present.
        private(STATE/'last-command-error.txt',type(error).__name__+'\n'+(error.stderr.decode(errors='replace') if isinstance(getattr(error,'stderr',None),bytes) else str(getattr(error,'stderr','') or error))+'\n')
        print('Preview setup failed; see artifacts/local-preview/last-command-error.txt',file=sys.stderr);raise SystemExit(1)
