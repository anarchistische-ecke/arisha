"""Trusted HTTPS clients and independent assertions for synthetic Linux load."""
from collections import Counter, defaultdict
from concurrent.futures import ThreadPoolExecutor
from datetime import timedelta, timezone
import hashlib
import json
import math
import subprocess
import threading
import time
from urllib.parse import urlencode, unquote

from native_full_rollback import HOSTNAME, require
from representative_fixture import START, reading_period, VERSION, USERS, device_id, topology_id, node_address, expected_device, reading
from durable_inventory_restore import workbook
from restore_drill import reading_workbook

ATTACHMENT_STATES=('UNATTACHED','SINGLE','MULTIPLE')

class Session:
    def __init__(self, drill, directory, number, password):
        self.drill,self.number=drill,number
        self.cookies,self.body=directory/f'cookies-{number}',directory/f'response-{number}'
        self.csrf=None
        self.request('/api/v1/session')
        self.token()
        value,_=self.request('/api/v1/session/login','POST',{'username':f'load-user-{number}','password':password})
        require(value['authenticated'] and value['username']==f'load-user-{number}', 'Distinct load account login differs')
        self.token()

    def token(self):
        self.csrf=next((unquote(line.split('\t')[6]) for line in self.cookies.read_text().splitlines()
                       if len(line.split('\t'))==7 and line.split('\t')[5]=='XSRF-TOKEN'),None)
        require(bool(self.csrf),'Load session has no CSRF cookie')

    def request(self,path,method='GET',payload=None,status=200,key=None,binary=False):
        d=self.drill
        args=['curl','--silent','--show-error','--compressed','--noproxy','*','--max-time','60',
              '--cacert',str(d.ca),'--connect-to',f'{HOSTNAME}:{d.port}:127.0.0.1:{d.port}',
              '--cookie',str(self.cookies),'--cookie-jar',str(self.cookies),'--output',str(self.body),
              '--write-out','%{http_code} %{time_total}','--request',method]
        if self.csrf:args+=['--header','X-XSRF-TOKEN: '+self.csrf]
        if key:args+=['--header','Idempotency-Key: '+key]
        if payload is not None:args+=['--header','Content-Type: application/json','--data-binary','@-']
        result=subprocess.run([*args,f'https://{HOSTNAME}:{d.port}{path}'],
            input=None if payload is None else json.dumps(payload),capture_output=True,text=True,timeout=65)
        require(result.returncode==0,'Load HTTPS failed: '+result.stderr[:200])
        code,elapsed=result.stdout.split();raw=self.body.read_bytes()
        require(int(code)==status,'Load '+method+' '+path+' returned '+code+': '+raw[:240].decode(errors='replace'))
        return (raw if binary else json.loads(raw)),float(elapsed)*1000


class Oracle:
    def __init__(self,data):
        self.data=data
        self.issues_enabled=False
        self.end,self.hours=reading_period(data)
        self.days=data["readingDays"]
        self.device_nodes=defaultdict(list);self.node_devices=defaultdict(list)
        for device,node in data['links']:
            self.device_nodes[device].append(node);self.node_devices[node].append(device)
        self.by_id={device_id(n):n for n in range(1,data['devices']+1)}
        self.expected={device_id(n):expected_device(n,data) for n in range(1,data['devices']+1)}
        self.uute_ids={topology_id('uute',n):n for n in range(1,data['uutes']+1)}
        self.address_nodes=defaultdict(list)
        for n in range(1,data['nodes']+1):self.address_nodes[node_address(n,data)].append(n)

    def device(self,value,primary=True):
        expected=self.expected.get(value.get('id'))
        require(expected is not None,'Load returned a device outside its fixture')
        require(all(value.get(k)==v for k,v in expected.items() if primary or k!='primaryAddress'),
                'Load device values differ from fixture: '+str(value.get('id')))

    def device_page(self,value,state=None):
        selected=[n for n in range(1,self.data['devices']+1) if state is None or
                  (len(self.device_nodes[n])==0 if state=='UNATTACHED' else len(self.device_nodes[n])==1 if state=='SINGLE' else len(self.device_nodes[n])>1)]
        require(value['totalEstimate']==len(selected) and len(value['items'])==min(50,len(selected)), 'Load device page count differs')
        for item in value['items']:
            self.device(item);require(self.by_id[item['id']] in selected,'Attachment filter returned an invalid member')

    def uute(self,value,detail=False):
        n=self.uute_ids.get(value.get('id'));require(n is not None,'Unknown UUTE fixture row')
        node=((n-1)%self.data['nodes'])+1
        require(value['reviewState']==('REVIEWED' if n<=366 else 'AMBIGUOUS') and value['mappingSource']=='SYNTHETIC_LOAD',
                'UUTE state/reference binding differs')
        require(value['reference']['contractNumber']=='=SYNTHETIC-'+str(n), 'UUTE reference profile differs')
        if detail:
            require(value['node']['id']==topology_id('node',node),'UUTE node binding differs')
            scheme=value.get('meteringScheme')
            require(scheme is None if n>self.data['schemes'] else scheme['id']==topology_id('scheme',n) and scheme['excluded']==(n%10==0),
                    'UUTE scheme/exclusion differs')
            self.uute_devices(value['devices'],node)
        else:require(value['deviceCount']==len(self.node_devices[node]),'UUTE attached-device count differs')

    def uute_devices(self,items,node):
        require({v['id'] for v in items}=={device_id(n) for n in self.node_devices[node]} and len(items)==len(self.node_devices[node]),
                'UUTE device membership differs')
        for v in items:self.device(v,False)

    def readings(self,value,number,start_hour=0,expected_rows=None):
        if expected_rows is None:expected_rows=min(200,self.hours-start_hour)
        require(value['totalEstimate']==self.hours and len(value['items'])==expected_rows,'Reading page row count differs')
        require(value['source']['mappingVersion']==VERSION and value['source']['kind']=='VZLJOT'
                and value['source']['table']=='dbo.Table_SPT940_Present_Hour' and value['source']['timeZone']=='Europe/Moscow',
                'Reading source binding differs')
        require(value['query']['deviceId']==device_id(number),'Reading query identity differs')
        for hour,row in enumerate(value['items'],start_hour):
            require(row['timestamp']==(START+timedelta(hours=hour)).isoformat().replace('+00:00','Z'), 'Reading timestamp differs')
            for channel in ('t1','t2'):
                actual=row['values'][channel];expected=reading(hour,channel)
                require(actual.get('value')==expected['value'] and actual['quality']==expected['quality'], 'Reading value/quality differs')


def summary(samples,target):
    require(bool(samples),'Load route has no samples')
    values=sorted(samples)
    return {'requests':len(values),'p95Ms':round(values[math.ceil(.95*len(values))-1],2),
            'maxMs':round(values[-1],2),'meanMs':round(sum(values)/len(values),2),'targetMs':target,
            'passed':values[math.ceil(.95*len(values))-1]<=target}


def exercise(session,index,repeat,oracle):
    """Each route must return the expected corpus, relationships and values."""
    data=oracle.data;timings={}
    def check(key,path,verify):
        value,elapsed=session.request(path);verify(value);timings[key]=elapsed
    state=(None,ATTACHMENT_STATES[1],ATTACHMENT_STATES[2],ATTACHMENT_STATES[0])[repeat%4]
    query={'limit':50,'direction':'desc' if repeat%2 else 'asc'}
    if state:query['attachmentState']=state
    check('devices','/api/v1/devices?'+urlencode(query),lambda v:oracle.device_page(v,state))
    device=(1,101,303,524,24,450,25,707,888,999)[repeat%10]
    def detail(v):
        oracle.device(v)
        require({a['nodeId'] for a in v['currentAttachments']}=={topology_id('node',n) for n in oracle.device_nodes[device]},
                'Device detail active attachment membership differs')
    check('deviceDetail','/api/v1/devices/'+device_id(device),detail)
    address=((index*7+repeat)%data['addresses'])+1
    def addresses(v):
        require(v['totalEstimate']==data['addresses'] and len(v['items'])==50,'Address list count differs')
        for a in v['items']:
            n=a['vzljotAddressId']-2000000
            require(a['id']==topology_id('address',n) and a['nodeCount']==len(oracle.address_nodes[n]), 'Address list relationship differs')
    check('addresses','/api/v1/addresses?limit=50&q=Synthetic',addresses)
    def address_detail(v):
        require(v['id']==topology_id('address',address) and v['nodeCount']==len(oracle.address_nodes[address]),'Address detail differs')
    check('addressDetail','/api/v1/addresses/'+topology_id('address',address),address_detail)
    def nodes(v):
        expected=set(oracle.address_nodes[address]);require(v['totalEstimate']==len(expected) and len(v['items'])==len(expected),'Nodes-for-address count differs')
        require({n['id'] for n in v['items']}=={topology_id('node',n) for n in expected},'Nodes-for-address membership differs')
        for n in v['items']:
            key=n['vzljotNodeId']-2100000
            require(n['hidden']==(key%10==0) and n['attachedDeviceCount']==len(oracle.node_devices[key]),'Node list hidden/device count differs')
    check('addressNodes','/api/v1/addresses/'+topology_id('address',address)+'/nodes?limit=50',nodes)
    node=(1,10,17,101,170,524,25,707,770,772)[repeat%10]
    def node_detail(v):
        require(v['id']==topology_id('node',node) and v['hidden']==(node%10==0)
                and v['attachedDeviceCount']==len(oracle.node_devices[node]),'Node detail hidden/dense relationship differs')
        require(v.get('addressId')==(None if node_address(node,data) is None else topology_id('address',node_address(node,data))), 'Node nullable address differs')
        for scheme in v['meteringSchemes']:require(scheme['excluded']==((scheme['vzljotMeasureSchemeId']-2200000)%10==0),'Excluded scheme differs')
    check('nodeDetail','/api/v1/nodes/'+topology_id('node',node),node_detail)
    state='REVIEWED' if repeat%2==0 else 'AMBIGUOUS'
    def uutes(v):
        require(v['totalEstimate']==(366 if state=='REVIEWED' else data['uutes']-366) and len(v['items'])==50,'UUTE filtered count differs')
        for u in v['items']:oracle.uute(u);require(u['reviewState']==state,'UUTE review filter differs')
    check('uutes','/api/v1/uutes?'+urlencode({'limit':50,'reviewState':state,'direction':'desc' if repeat%3 else 'asc'}),uutes)
    uute=(1,10,17,101,170,524,25,707,770,816)[repeat%10]
    check('uuteDetail','/api/v1/uutes/'+topology_id('uute',uute),lambda v:oracle.uute(v,True))
    node=((uute-1)%data['nodes'])+1
    def devices(v):
        require(v['totalEstimate']==len(oracle.node_devices[node]),'UUTE devices total differs');oracle.uute_devices(v['items'],node)
    check('uuteDevices','/api/v1/uutes/'+topology_id('uute',uute)+'/devices',devices)
    reading_number=(index%3)+1
    check('readings'+str(oracle.days)+'Days','/api/v1/devices/'+device_id(reading_number)+'/readings?'+urlencode({
        'start':START.isoformat(),'end':oracle.end.isoformat(),'limit':200,'channels':'t1,t2'}),lambda v:oracle.readings(v,reading_number))
    if oracle.issues_enabled:
        from representative_issue_load import exercise as issue_exercise
        timings.update(issue_exercise(session,index,repeat))
    return timings


def warm_and_admit(sessions, oracle, *, run_exercise=exercise):
    # Validate every concurrent warm-up before starting admission. A failed
    # warm-up must surface its real assertion/HTTP error, not strand peers at
    # a barrier and replace the cause with BrokenBarrierError.
    with ThreadPoolExecutor(max_workers=USERS) as pool:
        list(pool.map(lambda index:run_exercise(sessions[index],index,0,oracle),range(USERS)))
    barrier=threading.Barrier(USERS)
    def work(index):
        s=sessions[index];barrier.wait(timeout=60)
        inventory,inventory_ms=s.request('/api/v1/inventory-export-jobs','POST',{'mode':'FILTERED'},202,key=f'load-inventory-{index}')
        require(inventory['state']=='QUEUED' and inventory['progressTotal']==oracle.data['devices'],'Full inventory export was not queued')
        number=index%3+1
        readings,reading_ms=s.request('/api/v1/devices/'+device_id(number)+'/reading-exports','POST',{
            'start':START.isoformat(),'end':oracle.end.isoformat(),'channels':['t1','t2'],'resolution':'RAW_HOURLY','format':'XLSX'},202,key=f'load-readings-{index}')
        require(readings['state']=='QUEUED' and readings['progressTotal']==oracle.hours,'Reading export was not queued')
        return {'inventory':inventory,'readings':readings,'inventoryAdmissionMs':inventory_ms,'readingAdmissionMs':reading_ms,'readingDevice':number}
    with ThreadPoolExecutor(max_workers=USERS) as pool:return list(pool.map(work,range(USERS)))


def run_interactive(sessions, oracle, *, run_exercise=exercise):
    barrier=threading.Barrier(USERS)
    def work(index):
        barrier.wait(timeout=60);times=defaultdict(list)
        for repeat in range(10):
            for key,value in run_exercise(sessions[index],index,repeat,oracle).items():times[key].append(value)
        return times
    started=time.time()
    with ThreadPoolExecutor(max_workers=USERS) as pool:results=list(pool.map(work,range(USERS)))
    finished=time.time()
    metrics={key:summary([v for user in results for v in user[key]],5000 if key=='readings'+str(oracle.days)+'Days' else 2000) for key in results[0]}
    require(all(v['requests']==250 for v in metrics.values()),'Load sample cardinality differs')
    return {'startedEpoch':started,'finishedEpoch':finished,'elapsedSeconds':round(finished-started,2),'routes':metrics,
            'requestMix':'25 distinct TLS sessions; ten requests per route per account; new TLS connection per request',
            'passed':all(v['passed'] for v in metrics.values())}


def verify_reading_book(raw,job,number,oracle):
    rows=reading_workbook(raw);require(len(rows)==oracle.hours,'Reading workbook row count differs')
    for hour,row in enumerate(rows):
        instant=START+timedelta(hours=hour)
        require(row['A']==instant.isoformat().replace('+00:00','Z') and row['B']==instant.astimezone(timezone(timedelta(hours=3))).isoformat(),
                'Reading workbook UTC/Moscow timestamps differ')
        require(row['C']==device_id(number) and float(row['D'])==9400+number and row['E']=='VZLJOT'
                and row['F']=='dbo.Table_SPT940_Present_Hour' and row['G']==VERSION
                and row['H']==job['sourceSnapshot']['source']['sourceUpdatedAt'],'Reading workbook provenance differs')
        for column,channel in (('I','t1'),('K','t2')):
            expected=reading(hour,channel);value=row.get(column,'')
            require((value=='' if expected['value'] is None else float(value)==expected['value'])
                    and row[chr(ord(column)+1)]==expected['quality'],'Reading workbook value/quality differs')


def reconcile_exports(sessions,jobs,oracle,sql,report):
    deadline=time.monotonic()+600;remaining=set(range(USERS));verified=[]
    while remaining:
        for index in list(remaining):
            s=sessions[index];pair=jobs[index]
            inventory,_=s.request('/api/v1/inventory-export-jobs/'+pair['inventory']['id'])
            readings,_=s.request('/api/v1/jobs/'+pair['readings']['id'])
            require(all(j['state'] not in ('FAILED','CANCELLED') for j in (inventory,readings)), 'Concurrent export failed: '+str((inventory.get('errorCode'),readings.get('errorCode'))))
            if not all(j['state']=='SUCCEEDED' for j in (inventory,readings)):continue
            frozen=json.loads(sql("SELECT source_snapshot::text FROM inventory_export_job WHERE id='"+inventory['id']+"'"))
            require(len(frozen['devices'])==oracle.data['devices'] and {d['id'] for d in frozen['devices']}==set(oracle.expected),'Frozen inventory selection differs')
            for d in frozen['devices']:oracle.device(d)
            raw,_=s.request('/api/v1/inventory-export-artifacts/'+inventory['artifact']['id']+'/download',binary=True)
            require(hashlib.sha256(raw).hexdigest()==inventory['artifact']['sha256'],'Inventory download hash differs')
            workbook(raw,frozen,inventory['snapshotSha256'])
            (report/f'inventory-{index+1}.xlsx').write_bytes(raw)
            reading_raw,_=s.request('/api/v1/artifacts/'+readings['artifact']['id']+'/download',binary=True)
            require(hashlib.sha256(reading_raw).hexdigest()==readings['artifact']['sha256'],'Reading download hash differs')
            verify_reading_book(reading_raw,readings,pair['readingDevice'],oracle)
            (report/f'readings-{index+1}.xlsx').write_bytes(reading_raw)
            verified.append({'account':index+1,'inventory':inventory,'readings':readings,
                             'inventoryAdmissionMs':pair['inventoryAdmissionMs'],'readingAdmissionMs':pair['readingAdmissionMs']})
            remaining.remove(index)
            print(json.dumps({'check':'reconciledConcurrentWorkbooks','completedPairs':len(verified),'totalPairs':USERS}),flush=True)
        require(time.monotonic()<deadline,'Concurrent export generation exceeded ten minutes')
        if remaining:time.sleep(1)
    return verified
