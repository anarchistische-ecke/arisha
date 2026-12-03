#!/usr/bin/env python3
"""Linux-only representative inventory/UUTE/readings and concurrent XLSX exercise.

Uses the unmodified saved production image/profile with source calls disabled,
fresh migrations and generated confined Docker resources. Private source
captures remain on Linux; only validated counts and hashes enter the fixture.
The default exercises 31 days; explicit seven-day mode preserves historical
baseline reproduction and cannot prove the 31-day target.
"""
import argparse
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timedelta, timezone
import json
import os
from pathlib import Path
import secrets
import subprocess
import sys
import tempfile
import threading
import time
import uuid
from urllib.parse import urlencode

from inventory_production_release import ROOT, saved_release, sha
from inventory_handoff_review import capture, read
from host_monitoring_drill import HostDrill, prepare
from native_release_guard_drill import compose_fixture, write_environment
from native_full_rollback import require, identity_sql, test_password_hash, json_write
from isolated_upgrade import inspect, require_isolated
from owned_process import install_termination_handler
from restore_drill import PROXY_IMAGE
from representative_fixture import fixture, statistics, seed_sql, START, VERSION, FINGERPRINT, USERS, device_id
from representative_requests import Session, Oracle, exercise, summary, warm_and_admit, run_interactive, reconcile_exports
from export_claim_gate import hold_export_claims


def measured_source(root,directory):
    evidence=read(root/directory/'evidence.json')
    paths,rows,facts,summary=capture(root,directory,evidence['projectionFingerprint'])
    require(evidence.get('validationData')!='SYNTHETIC' and summary.get('validationData')!='SYNTHETIC',
            'Representative load must measure retained real-source volume')
    volume=statistics({k:list(v.values()) for k,v in rows.items()})
    require(volume['counts']==facts['counts'],'Source volume counts differ')
    return {**volume,'captureDirectory':str(directory),'captureCompletedAtUtc':facts['captureCompletedAtUtc'],
            'sourceSha256':{k:sha(v) for k,v in paths.items()},'projectionFingerprint':evidence['projectionFingerprint']}


def configure(private,drill,env,image):
    write_environment(private,env,image);compose_fixture(private,drill,env)
    value=json.loads((private/'compose.prod.yml').read_text())
    value['services']['proxy']={'image':PROXY_IMAGE,'container_name':drill.name+'-proxy'}
    (private/'compose.prod.yml').write_text(json.dumps(value))


def reading_limits(session,oracle,drill):
    path='/api/v1/devices/'+device_id(1)+'/readings?'
    query={'start':START.isoformat(),'end':oracle.end.isoformat(),'channels':'t1,t2','limit':37}
    items=[];pages=0;cursors=set()
    while True:
        value,_=session.request(path+urlencode(query));oracle.readings(value,1,len(items),min(37,oracle.hours-len(items)))
        items.extend(value['items']);pages+=1
        cursor=value.get('nextCursor')
        if not cursor:break
        require(cursor not in cursors and len(items)<oracle.hours,'Reading cursor repeated or exceeded the period')
        cursors.add(cursor);query['cursor']=cursor
    require(len(items)==oracle.hours and pages==(oracle.hours+36)//37,'Reading pagination lost/duplicated hours')
    probes=[]
    cases=[('shiftedOutsideSnapshot',START+timedelta(hours=1),oracle.end+timedelta(hours=1),422,'PILOT_PERIOD_OUTSIDE_SNAPSHOT'),
           ('screenOverThirtyOneDays',START,START+timedelta(days=32),413,'READING_RANGE_REQUIRES_EXPORT')]
    if oracle.days==7:cases.append(('thirtyOneDaysOutsideSevenDaySnapshot',START,START+timedelta(days=31),422,'PILOT_PERIOD_OUTSIDE_SNAPSHOT'))
    for label,start,end,status,code in cases:
        value,_=session.request(path+urlencode({'start':start.isoformat(),'end':end.isoformat()}),status=status)
        require(value['code']==code,'Reading period refusal differs');probes.append({'check':label,'httpStatus':status,'code':code})
    value,_=session.request('/api/v1/devices/'+device_id(1)+'/reading-exports','POST',{
        'start':START.isoformat(),'end':(START+timedelta(days=367)).isoformat(),'channels':['t1','t2'],
        'resolution':'RAW_HOURLY','format':'XLSX'},status=422,key='over-limit-probe')
    require(value['code']=='EXPORT_RANGE_TOO_LARGE','Export range limit differs')
    # Historical seven-day mode can run the saved V16 image. New V17 images
    # support 31 days even when this particular fixture selects seven days.
    expanded=drill.sql("SELECT EXISTS(SELECT 1 FROM flyway_schema_history WHERE version='17' AND success)")=='t'
    capacity=31 if expanded else 7
    require(oracle.days<=capacity,'Selected reading fixture exceeds actual migrated capacity')
    refused=drill.sql("""DO $$ BEGIN
      BEGIN
        INSERT INTO pilot_snapshot(version,installation_id,schema_fingerprint,period_start,period_end,captured_at)
        SELECT 'oversized-fixture-refused',installation_id,schema_fingerprint,period_start,period_start+interval '"""+str(capacity+1)+""" days',captured_at
        FROM pilot_snapshot WHERE version='"""+VERSION+"""';
        RAISE EXCEPTION 'Oversized pilot snapshot accepted';
      EXCEPTION WHEN check_violation THEN RAISE NOTICE 'EXPECTED period CHECK refusal'; END;
      END $$; SELECT count(*)=0 FROM pilot_snapshot WHERE version='oversized-fixture-refused';""")
    require(refused=='t','Database did not refuse oversized period')
    return {'supportedDays':oracle.days,'paginationPages':pages,'reconciledHours':oracle.hours,'probes':probes,
            'exportOver366DaysRefused':True,'databaseMaximumDays':capacity,'databasePeriodConstraintVerified':True,
            'thirtyOneDayTargetMet':oracle.days==31}


def observe_queues(drill,stop,samples):
    while not stop.is_set():
        value=json.loads(drill.sql("""SELECT json_build_object(
          'atEpoch',extract(epoch FROM clock_timestamp()),
          'inventoryRunning',(SELECT count(*) FROM inventory_export_job WHERE state='RUNNING'),
          'readingsRunning',(SELECT count(*) FROM reading_export_job WHERE state='RUNNING'),
          'inventoryQueued',(SELECT count(*) FROM inventory_export_job WHERE state='QUEUED'),
          'readingsQueued',(SELECT count(*) FROM reading_export_job WHERE state='QUEUED'),
          'runtimeConnections',(SELECT count(*) FROM pg_stat_activity WHERE usename='vzljot_runtime' AND backend_type='client backend'),
          'runtimeActiveQueries',(SELECT count(*) FROM pg_stat_activity WHERE usename='vzljot_runtime' AND state='active'))"""))
        samples.append(value)
        require(value['inventoryRunning']<=2 and value['readingsRunning']<=2,'Export worker concurrency cap exceeded')
        stop.wait(.5)


def issue_workload_for(schema, reading_days):
    require(schema in (16, 17, 18, 19, 20, 39), 'Representative load requires a reviewed schema')
    require(reading_days != 31 or schema != 16, 'Thirty-one-day load requires the extended reading schema')
    return schema in (20, 39)


def generation_overlap(sql,interactive):
    begin,end=interactive['startedEpoch'],interactive['finishedEpoch']
    result={}
    for key,table in [('inventory','inventory_export_job'),('readings','reading_export_job')]:
        result[key]=json.loads(sql("SELECT json_build_object('jobs',count(*),'succeeded',count(*) FILTER(WHERE state='SUCCEEDED'),"
            "'overlappedInteractive',count(*) FILTER(WHERE started_at<to_timestamp("+str(end)+") AND finished_at>to_timestamp("+str(begin)+")),"
            "'maxQueueToFinishSeconds',max(extract(epoch FROM finished_at-queued_at))) FROM "+table))
        require(result[key]['jobs']==USERS and result[key]['succeeded']==USERS and result[key]['overlappedInteractive']>0,
                'Real '+key+' generation did not overlap interactive load')
    return result


def execute(release,source_root,capture_directory,report_relative,reading_days=31,
            *, fixture_port=None, client_bridge_port=None, client_token_file=None, deployment_proxy=False):
    require(sys.platform.startswith('linux'),'Real image, capture and workbook evidence stays on Linux')
    offhost_options = (fixture_port, client_bridge_port, client_token_file)
    offhost = any(value is not None for value in offhost_options)
    token = None
    run_exercise = exercise
    if offhost:
        require(all(value is not None for value in offhost_options)
                and all(1024 <= port <= 65535 for port in (fixture_port, client_bridge_port))
                and fixture_port != client_bridge_port, 'Off-host load requires two distinct loopback ports and a token file')
        from representative_offhost import offhost_exercise, read_token, start_sessions
        token = read_token(client_token_file)
        run_exercise = offhost_exercise
    image=saved_release(ROOT,release);volume=measured_source(source_root,capture_directory);data=fixture(volume,reading_days)
    oracle=Oracle(data)
    require(data['devices']>=999 and data['nodes']>=772 and data['addresses']>=50 and data['uutes']>=816,
            'Measured corpus cannot support the fixed adverse route cases')
    report=ROOT/report_relative
    require(report.is_relative_to(ROOT/'artifacts/releases') and '..' not in report.parts,'Invalid representative report path')
    for part in (report,*report.parents):require(not part.is_symlink(),'Representative report uses a symlink')
    report.mkdir(mode=0o700);drill=None;started=time.monotonic();stop=threading.Event()
    proxy_configuration = (ROOT / 'deploy/Caddyfile').read_text() if deployment_proxy else None
    proxy_evidence = None
    try:
        with tempfile.TemporaryDirectory(prefix='private-load-',dir=report) as temporary:
            private=Path(temporary);drill=HostDrill(private,report);prefix=drill.name
            if offhost:
                drill.port = fixture_port
            sources,env=prepare(private,drill,image)
            env.update({'VZLJOT_PILOT_ENABLED':'true','VZLJOT_PILOT_DEVICE_IDS':'9401,9402,9403',
                'VZLJOT_PILOT_START':START.isoformat(),'VZLJOT_PILOT_END':oracle.end.isoformat(),
                'VZLJOT_PILOT_AUTO_REFRESH_ENABLED':'false','APP_EXPORTS_WORKER_ENABLED':'false'})
            configure(private,drill,env,image);drill.database(image)
            schema = drill.schema
            issues_enabled = issue_workload_for(schema, reading_days)
            password='Synthetic-Load-'+secrets.token_hex(16);password_hash=test_password_hash(password)
            drill.sql(identity_sql(str(uuid.uuid4()),password_hash));drill.sql(seed_sql(data,password_hash))
            if issues_enabled:
                from representative_issue_load import seed as seed_issues
                seed_issues(drill.sql)
            require(int(drill.sql('SELECT count(*) FROM vz_device_ref WHERE active'))==data['devices'],'Seeded device corpus differs')
            require(int(drill.sql('SELECT count(*) FROM vz_node_equip_ref WHERE active'))==len(data['links']),'Seeded relationship corpus differs')
            drill.app(image,env);drill.proxy(proxy_configuration);drill.login(password)
            if deployment_proxy:
                from representative_proxy import verify_detail_encoding
                proxy_evidence = {'configurationSha256': sha(private / 'Caddyfile'),
                                  'encoding': verify_detail_encoding(drill)}
                print(json.dumps({'check': 'deploymentProxyEncoding', **proxy_evidence}), flush=True)
            sessions = (start_sessions(drill, client_bridge_port, token, password, data) if offhost
                        else [Session(drill,private,i,password) for i in range(1,USERS+1)])
            limits=reading_limits(sessions[0],oracle,drill)
            print(json.dumps({'check':'readingLimits','result':'PASS','supportedDays':limits['supportedDays'],'thirtyOneDayTargetMet':limits['thirtyOneDayTargetMet']}),flush=True)
            jobs=warm_and_admit(sessions,oracle,run_exercise=run_exercise)
            require(int(drill.sql("SELECT count(*) FROM inventory_export_job WHERE state='QUEUED'"))==USERS
                    and int(drill.sql("SELECT count(*) FROM reading_export_job WHERE state='QUEUED'"))==USERS,'Concurrent queued admission cardinality differs')
            print(json.dumps({'check':'concurrentAdmission','queuedInventory':USERS,'queuedReadings':USERS,'result':'PASS'}),flush=True)
            with hold_export_claims(drill) as claim_gate:
                cold_start=time.monotonic()
                env['APP_EXPORTS_WORKER_ENABLED']='true';configure(private,drill,env,image);drill.app(image,env)
                drill.login(password)
                cold_start=round(time.monotonic()-cold_start,2)
                # The earlier warm-up belonged to the process with workers off.
                # Warm this exact measured process while both queues remain held.
                with ThreadPoolExecutor(max_workers=USERS) as pool:
                    warm=list(pool.map(lambda index:run_exercise(sessions[index],index,0,oracle),range(USERS)))
                warm_metrics={key:summary([value[key] for value in warm],5000 if key=='readings'+str(oracle.days)+'Days' else 2000) for key in warm[0]}
                require(int(drill.sql("SELECT count(*) FROM inventory_export_job WHERE state='QUEUED'"))==USERS
                        and int(drill.sql("SELECT count(*) FROM reading_export_job WHERE state='QUEUED'"))==USERS,
                        'Export started before measured-process warm-up completed')
                warmup={'measuredProcessRestartedAfterWarmup':False,'accounts':USERS,
                    'coldReadinessSeconds':cold_start,'routes':warm_metrics,'claimGate':claim_gate,
                    'bothQueuesHeldUntilWarmupComplete':True}
                print(json.dumps({'check':'measuredProcessWarmup','metrics':warmup}),flush=True)
            oracle.issues_enabled=issues_enabled
            samples=[]
            with ThreadPoolExecutor(max_workers=1) as pool:
                monitor=pool.submit(observe_queues,drill,stop,samples)
                try:
                    interactive=run_interactive(sessions,oracle,run_exercise=run_exercise)
                    print(json.dumps({'check':'interactiveLoad','metrics':interactive}),flush=True)
                    verified=reconcile_exports(sessions,jobs,oracle,drill.sql,report)
                finally:stop.set()
                monitor.result(timeout=20)
            overlaps=generation_overlap(drill.sql,interactive)
            require(samples and any(s['inventoryRunning'] or s['readingsRunning'] for s in samples),'No actual running export observation')
            require(max(s['runtimeConnections'] for s in samples)<=10,'Default interactive JDBC pool bound exceeded')
            json_write(report/'queue-samples.json',{'samples':samples})
            json_write(report/'verified-jobs.json',{'jobs':verified})
            app=inspect('container',drill.name+'-app')
            require_isolated(drill.name,drill.net,app=True,volume=True,image_id='sha256:'+image)
            require(all(app['Config']['Env'].count(k+'='+env[k])==1 for k in ('SPRING_PROFILES_ACTIVE','VZLJOT_SQL_ENABLED',
                'VZLJOT_INVENTORY_ENABLED','VZLJOT_PILOT_AUTO_REFRESH_ENABLED','APP_EXPORTS_WORKER_ENABLED')),'Runtime confinement/worker settings differ')
            require(saved_release(ROOT,release)==image,'Saved production image changed during load')
            issue_evidence=None
            if oracle.issues_enabled:
                from representative_issue_load import reconcile as reconcile_issues
                issue_evidence=reconcile_issues(drill.sql)
            drill.cleanup();drill=None
        result={'status':'VERIFIED' if interactive['passed'] else 'PERFORMANCE_TARGET_FAILED','validationData':'SYNTHETIC',
            'productionModified':False,'vendorSourceAccessed':False,'liveMappingApproved':False,
            'resourcesRemoved':True,'imageSha256':image,'release':str(release),'resourcePrefix':prefix,
            'schemaVersion':schema,
            'clientMode':'OFF_HOST_SSH_LOOPBACK' if offhost else 'SAME_HOST',
            'interactiveOracleHost':'CLIENT' if offhost else 'SERVICE',
            'sourceVolume':volume,'fixture':{k:v for k,v in data.items() if k!='links'},'activeAttachments':len(data['links']),
            'concurrentAuthenticatedAccounts':USERS,'interactive':interactive,'readingLimits':limits,
            'warmup':warmup,
            'generation':overlaps,'verifiedInventoryWorkbooks':USERS,'verifiedReadingWorkbooks':USERS,
            'reconciledInventoryRows':USERS*data['devices'],'reconciledReadingRows':USERS*oracle.hours,
            'queueSamples':len(samples),'maximumRuntimeConnections':max(s['runtimeConnections'] for s in samples),
            'sourceSha256':sources,'queueSamplesSha256':sha(report/'queue-samples.json'),
            'verifiedJobsSha256':sha(report/'verified-jobs.json'),'elapsedSeconds':round(time.monotonic()-started,2),
            'completedAtUtc':datetime.now(timezone.utc).isoformat()}
        if issue_evidence is not None:result['issues']=issue_evidence
        if proxy_evidence is not None:result['deploymentProxy']=proxy_evidence
        json_write(report/'representative-load.json',result);print(json.dumps(result),flush=True)
        require(interactive['passed'],'Representative load exceeded readiness performance targets')
        return result
    finally:
        stop.set()
        if drill is not None:
            # Preserve generated-container diagnostics on failed verification;
            # production container names never enter this path.
            for name in (drill.name,drill.name+'-app'):
                output=subprocess.run(['docker','logs',name],text=True,capture_output=True,timeout=15)
                (report/(name+'.log')).write_text(output.stdout+output.stderr)
            drill.cleanup()


def main():
    os.umask(0o077);install_termination_handler()
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--release',type=Path,required=True)
    parser.add_argument('--source-root',type=Path,required=True)
    parser.add_argument('--capture-directory',type=Path,required=True)
    parser.add_argument('--report-directory',type=Path,required=True)
    parser.add_argument('--reading-days',type=int,choices=(7,31),default=31,help='31-day readiness target; seven-day historical baseline')
    parser.add_argument('--fixture-port', type=int)
    parser.add_argument('--client-bridge-port', type=int)
    parser.add_argument('--client-token-file', type=Path)
    parser.add_argument('--deployment-proxy', action='store_true')
    args = parser.parse_args()
    execute(args.release, args.source_root, args.capture_directory, args.report_directory, args.reading_days,
            fixture_port=args.fixture_port, client_bridge_port=args.client_bridge_port,
            client_token_file=args.client_token_file, deployment_proxy=args.deployment_proxy)


if __name__=='__main__':main()
