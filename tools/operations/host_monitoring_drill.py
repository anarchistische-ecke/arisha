#!/usr/bin/env python3
"""Linux-only host collector/monitor integration against an isolated saved V16 image.

All configuration, synthetic queue data and private history belong to generated
resources. Never stop, pause, reconfigure or query the production Compose project.
"""
import argparse
from datetime import datetime, timezone
import fcntl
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

from inventory_production_release import ROOT, saved_release, sha
from native_full_rollback import Drill, require, run, wait, identity_sql, test_password_hash, json_write
from native_release_guard_drill import CliDrill, compose_fixture, write_environment
from isolated_upgrade import require_isolated, inspect
from restore_drill import PROXY_IMAGE
from owned_process import install_termination_handler


class HostDrill(CliDrill):
    def create(self, kind, name, args):
        if kind == 'container' and name == self.name:
            args=[*args[:-1], '--health-cmd','pg_isready -h 127.0.0.1 -U postgres -d vzljot_operations',
                  '--health-interval','2s','--health-timeout','2s','--health-retries','10',args[-1]]
        if kind == 'container' and name == self.name+'-app':
            # The saved image has no HEALTHCHECK; production supplies this in
            # Compose. Give this generated container the same real HTTP probe.
            args=[*args[:-1], '--health-cmd','wget -q -O /dev/null http://127.0.0.1:8080/actuator/health/readiness',
                  '--health-interval','15s','--health-timeout','5s','--health-start-period','60s',
                  '--health-retries','5',args[-1]]
        if kind == 'container' and name == self.name+'-proxy':
            output=run(['docker','compose','--env-file',str(self.root/'.env.production'),
                '-f',str(self.root/'compose.prod.yml'),'config','--hash','proxy']).split()
            require(len(output)==2 and output[0]=='proxy' and len(output[1])==64, 'Proxy configuration hash differs')
            args=[*args[:-1], '--label','com.docker.compose.project='+self.name,
                '--label','com.docker.compose.service=proxy','--label','com.docker.compose.container-number=1',
                '--label','com.docker.compose.oneoff=False','--label','com.docker.compose.config-hash='+output[1],args[-1]]
        return super().create(kind,name,args)


class Evidence:
    def __init__(self, private, report):
        self.private,self.report,self.commands=private,report,[]

    def cli(self, module, success=True):
        result=subprocess.run([sys.executable,str(self.private/'tools/operations'/module)],
                              cwd=self.private,text=True,capture_output=True,timeout=60)
        name=f'{len(self.commands)+1:03d}-{module.removesuffix(".py")}.log'
        path=self.report/name;path.write_text(result.stdout+result.stderr);path.chmod(0o600)
        require((result.returncode==0)==success, 'Host command outcome differs: '+name+': '+result.stderr[-400:])
        output=json.loads(result.stdout)
        self.commands.append({'log':name,'logSha256':sha(path),'exitCode':result.returncode,'output':output})
        return output

    def observe(self, label, expected=(), unavailable=False):
        capture=self.cli('metrics_collector.py',not unavailable)
        require(capture['state']==('UNAVAILABLE' if unavailable else 'OK'), 'Unexpected host capture state')
        status=self.cli('monitor.py',not bool(expected))
        require(set(status['failures'])==set(expected), 'Host failures differ at '+label+': '+repr(status))
        print(json.dumps({'check':label,'result':'PASS','failures':status['failures']}),flush=True)
        return status


def prepare(private, drill, image):
    sources={}
    for path in (ROOT/'tools/operations').glob('*.py'):
        target=private/path.relative_to(ROOT);target.parent.mkdir(parents=True,exist_ok=True)
        shutil.copy2(path,target);sources[str(path.relative_to(ROOT))]=sha(path)
    for path in [ROOT/'tools/operations/inventory_metrics.sql',
                 ROOT/'deploy/sql/postgres-roles.sql',
                 ROOT/'backend/src/main/resources/inventory/activation-audit.sql',
                 ROOT/'backend/src/main/resources/inventory/activation-source.sql']:
        target=private/path.relative_to(ROOT);target.parent.mkdir(parents=True,exist_ok=True)
        shutil.copy2(path,target);sources[str(path.relative_to(ROOT))]=sha(path)
    for child in ('deploy/inventory-permit','deploy/certs'):
        (private/child).mkdir(parents=True,mode=0o755)
    env={'SPRING_PROFILES_ACTIVE':'production','POSTGRES_USER':'vzljot_runtime',
        'POSTGRES_PASSWORD':'synthetic-only','POSTGRES_URL':'jdbc:postgresql://'+drill.name+':5432/vzljot_operations',
        'BOOTSTRAP_ADMIN_ENABLED':'false','VZLJOT_PILOT_ENABLED':'false','VZLJOT_SQL_ENABLED':'false',
        'VZLJOT_INVENTORY_ENABLED':'false','OUTBOX_DISPATCH_ENABLED':'false','ARTIFACT_DIRECTORY':'/app/artifacts',
        'OPERATIONS_ALERT_DESTINATION':'DISABLED','APP_EXPORTS_WORKER_ENABLED':'false',
        'APP_OPERATIONS_SAMPLE_DELAY_MS':'1000','METRICS_COLLECTOR_ENABLED':'true'}
    write_environment(private,env,image);compose_fixture(private,drill,env)
    config=json.loads((private/'compose.prod.yml').read_text())
    config['services']['proxy']={'image':PROXY_IMAGE,'container_name':drill.name+'-proxy'}
    # Hash is used solely by Compose ps/exec to locate these generated services.
    (private/'compose.prod.yml').write_text(json.dumps(config))
    backup=private/'backups/encrypted';backup.mkdir(parents=True,mode=0o700)
    name='synthetic.tar.gz.age';(backup/name).write_bytes(b'SYNTHETIC MONITOR METADATA; NOT AN ENCRYPTED RECOVERY POINT')
    (backup/(name+'.sha256')).write_text(sha(backup/name)+'  '+name+'\n')
    (backup/'latest.json').write_text(json.dumps({'status':'VERIFIED_LOCAL','archive':name,
        'finishedAtUtc':datetime.now(timezone.utc).isoformat()}))
    return sources,env


def execute(release, report_relative):
    require(sys.platform.startswith('linux'), 'Real image and host monitoring evidence stays on Linux')
    image=saved_release(ROOT,release)
    report=ROOT/report_relative
    require(report.is_relative_to(ROOT/'artifacts/releases') and '..' not in report.parts, 'Invalid report directory')
    for path in [report,*report.parents]:require(not path.is_symlink(), 'Report uses symlink')
    report.mkdir(mode=0o700);started=time.monotonic();drill=None;checks={}
    try:
        with tempfile.TemporaryDirectory(prefix='private-monitor-',dir=report) as temporary:
            private=Path(temporary);drill=HostDrill(private,report)
            prefix=drill.name;sources,env=prepare(private,drill,image);drill.database(image)
            drill.sql('CREATE ROLE vzljot_app LOGIN NOSUPERUSER; GRANT vzljot_runtime TO vzljot_app; '
                      'GRANT CONNECT ON DATABASE vzljot_operations TO vzljot_app;')
            password='Synthetic-Monitor-'+secrets.token_hex(16)
            user=str(uuid.uuid4());drill.sql(identity_sql(user,test_password_hash(password)))
            drill.app(image,env);drill.proxy();drill.login(password)
            wait(lambda:int(drill.sql('SELECT count(*) FROM operational_telemetry'))>0,30)
            wait(lambda:all(inspect('container',name)['State'].get('Health',{}).get('Status')=='healthy'
                            for name in (drill.name,drill.name+'-app')),60)
            wait(lambda:drill.sql("SELECT payload->'reasonCodes'='[]'::jsonb FROM operational_telemetry ORDER BY sampled_at DESC LIMIT 1")=='t',30)
            evidence=Evidence(private,report)
            evidence.observe('healthyNativeAggregates');checks['healthyNativeAggregates']=True
            # Exercise actual PostgreSQL name resolution when older recovery
            # databases lack V16 tables. Preserve the tables and restore names;
            # no existing telemetry rows are deleted or rewritten.
            drill.sql('ALTER TABLE operational_telemetry RENAME TO operational_telemetry_hold; '
                      'ALTER TABLE operational_alert RENAME TO operational_alert_hold;')
            try:
                evidence.observe('missingV16SchemaKeepsInventoryPilot', ['APP_TELEMETRY_UNAVAILABLE'])
            finally:
                drill.sql('ALTER TABLE operational_telemetry_hold RENAME TO operational_telemetry; '
                          'ALTER TABLE operational_alert_hold RENAME TO operational_alert;')
            wait(lambda:drill.sql('SELECT extract(epoch FROM now()-max(sampled_at))<5 FROM operational_telemetry')=='t',30)
            evidence.observe('telemetrySchemaRecovery')
            checks['missingV16SchemaKeepsInventoryPilot']=checks['telemetrySchemaRecovery']=True
            # Actual native V16 sampler reads a valid empty frozen queue fixture.
            job=str(uuid.uuid4())
            drill.sql("INSERT INTO inventory_export_job(id,requested_by,idempotency_key,request_hash,parameters,source_snapshot,source_metadata,snapshot_sha256,state,progress_total,queued_at,input_retain_until) VALUES ('"+job+"','"+user+"','synthetic-host-queue','"+'a'*64+"','{}','{\"devices\":[],\"sources\":[]}','{}','"+'b'*64+"','QUEUED',0,now()-interval '6 minutes',now()+interval '1 day')")
            wait(lambda:drill.sql("SELECT payload->'reasonCodes' ? 'EXPORT_QUEUE_STALE' FROM operational_telemetry ORDER BY sampled_at DESC LIMIT 1")=='t',30)
            evidence.observe('staleQueueTransition', ['APP_EXPORT_QUEUE_STALE'])
            evidence.observe('repeatedQueueDoesNotDuplicate', ['APP_EXPORT_QUEUE_STALE'])
            checks['staleQueueTransition']=checks['repeatedQueueDoesNotDuplicate']=True
            events=private/'artifacts/operations/monitor-events.jsonl'
            require(sum(json.loads(line)['code']=='APP_EXPORT_QUEUE_STALE' for line in events.read_text().splitlines())==1,
                    'Host duplicated queue incident')
            # Real database process pause; physical collector commands must fail
            # within their timeout and preserve the known queue incident.
            require_isolated(drill.name,drill.net,app=True,volume=True,image_id='sha256:'+image)
            outage=time.monotonic();run(['docker','pause',drill.name])
            try:
                evidence.observe('databaseOutage', ['POSTGRES_DOWN','APP_EXPORT_QUEUE_STALE',
                    'METRICS_COLLECTOR_FAILED','APP_TELEMETRY_UNAVAILABLE'],unavailable=True)
                database_detection=time.monotonic()-outage
                require(database_detection<300,'Database detection exceeded five minutes')
            finally:run(['docker','unpause',drill.name])
            wait(lambda:inspect('container',drill.name)['State'].get('Health',{}).get('Status')=='healthy',30)
            wait(lambda:drill.sql("SELECT extract(epoch FROM now()-max(sampled_at))<5 FROM operational_telemetry")=='t',45)
            wait(lambda:drill.sql("SELECT payload->'reasonCodes'='[\"EXPORT_QUEUE_STALE\"]'::jsonb FROM operational_telemetry ORDER BY sampled_at DESC LIMIT 1")=='t',45)
            evidence.observe('databaseRecovery', ['APP_EXPORT_QUEUE_STALE'])
            checks['databaseOutage']=checks['databaseRecovery']=True
            # Real app stop. Keep the database and host collector alive, using
            # sixty-second observations until the three-minute sample watchdog.
            require_isolated(drill.name,drill.net,app=True,volume=True,image_id='sha256:'+image)
            outage=time.monotonic();run(['docker','stop','--time','10',drill.name+'-app'])
            evidence.observe('applicationStopped', ['APP_DOWN','APP_EXPORT_QUEUE_STALE'])
            while True:
                age=float(drill.sql('SELECT extract(epoch FROM now()-max(sampled_at)) FROM operational_telemetry'))
                if age>=180:break
                print(json.dumps({'check':'applicationOutageWatchdog','sampleAgeSeconds':round(age,2)}),flush=True)
                time.sleep(min(60,max(.5,180-age)))
            evidence.observe('applicationSampleStale', ['APP_DOWN','APP_EXPORT_QUEUE_STALE','APP_TELEMETRY_STALE'])
            application_detection=time.monotonic()-outage
            require(application_detection<300,'Application sample detection exceeded five minutes')
            run(['docker','start',drill.name+'-app']);drill.login(password)
            wait(lambda:inspect('container',drill.name+'-app')['State'].get('Health',{}).get('Status')=='healthy',60)
            wait(lambda:drill.sql('SELECT extract(epoch FROM now()-max(sampled_at))<5 FROM operational_telemetry')=='t',30)
            wait(lambda:drill.sql("SELECT payload->'reasonCodes'='[\"EXPORT_QUEUE_STALE\"]'::jsonb FROM operational_telemetry ORDER BY sampled_at DESC LIMIT 1")=='t',30)
            evidence.observe('applicationRecovery', ['APP_EXPORT_QUEUE_STALE'])
            checks['applicationOutage']=checks['applicationSampleStale']=checks['applicationRecovery']=True
            # Hold the actual private backup lock across both physical commands.
            with (private/'backups/.backup.lock').open('a') as lock:
                fcntl.flock(lock,fcntl.LOCK_EX)
                require(evidence.cli('metrics_collector.py')['state']=='DEFERRED', 'Backup did not defer collector')
                state=evidence.cli('monitor.py',False)
                require(state['failures']==['APP_EXPORT_QUEUE_STALE'] and state['deferredChecks'], 'Backup cleared application incident')
            checks['backupDeferral']=True
            drill.sql("UPDATE inventory_export_job SET state='CANCELLED',finished_at=now() WHERE id='"+job+"'")
            wait(lambda:drill.sql("SELECT NOT(payload->'reasonCodes' ? 'EXPORT_QUEUE_STALE') FROM operational_telemetry ORDER BY sampled_at DESC LIMIT 1")=='t',30)
            evidence.observe('observedQueueRecovery');evidence.observe('repeatedRecoveryDoesNotDuplicate')
            transitions=[json.loads(line) for line in events.read_text().splitlines()]
            queue=[t['kind'] for t in transitions if t['code']=='APP_EXPORT_QUEUE_STALE']
            require(queue==['RAISED','CLEARED'],'Queue recovery/deduplication differs')
            checks['observedQueueRecovery']=checks['repeatedRecoveryDoesNotDuplicate']=True
            history=private/'artifacts/operations/metrics/metrics.sqlite3'
            import sqlite3
            with sqlite3.connect(history) as db:
                rows=db.execute('SELECT state,payload FROM samples ORDER BY at').fetchall()
            require({'OK','UNAVAILABLE','DEFERRED'} <= {r[0] for r in rows},'Host history lost failure/deferral')
            require(all(r[1] is None for r in rows if r[0]!='OK'),'Failed host samples retained old values')
            require(all(user not in (r[1] or '') and job not in (r[1] or '') for r in rows),'Host aggregates leaked identity')
            shutil.copy2(history,report/'history.sqlite3');shutil.copy2(events,report/'transitions.jsonl')
            checks['retainedPrivateHistory']=True
            drill.cleanup();drill=None
        result={'status':'VERIFIED','validationData':'SYNTHETIC','productionModified':False,
            'vendorSourceAccessed':False,'externalDeliveryConfigured':False,'resourcesRemoved':True,
            'imageSha256':image,'release':str(release),'resourcePrefix':prefix,'checks':checks,
            'databaseDetectionSeconds':round(database_detection,2),
            'applicationSampleDetectionSeconds':round(application_detection,2),
            'elapsedSeconds':round(time.monotonic()-started,2),'commands':evidence.commands,'sourceSha256':sources,
            'historySha256':sha(report/'history.sqlite3'),'transitionsSha256':sha(report/'transitions.jsonl'),
            'completedAtUtc':datetime.now(timezone.utc).isoformat()}
        json_write(report/'integration.json',result);print(json.dumps(result),flush=True)
        return result
    finally:
        if drill is not None:drill.cleanup()


def main():
    os.umask(0o077);install_termination_handler()
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--release',type=Path,required=True)
    parser.add_argument('--report-directory',type=Path,required=True)
    args=parser.parse_args();execute(args.release,args.report_directory)


if __name__=='__main__':main()
