"""Deterministic synthetic topology/reading oracle; never approves a source mapping."""
from collections import Counter
from datetime import datetime, timedelta, timezone
import hashlib
import uuid

from native_full_fixture import INSTALLATION, fixture_binding

START = datetime(2026, 9, 1, tzinfo=timezone.utc)
END = START + timedelta(days=31)
VERSION = 'synthetic-representative-spt940-v1'
FINGERPRINT = 'b' * 64
USERS = 25
UUTES = 816  # Twice the retained 408 content rows; no actual binding is imported.


def device_id(number):
    # Exactly Java UUID.nameUUIDFromBytes used by the deployed pilot adapter.
    return str(uuid.UUID(bytes=hashlib.md5((INSTALLATION+'/device/'+str(9400+number)).encode()).digest(), version=3))


def statistics(snapshot):
    groups=('addresses','nodes','devices','attachments','schemes')
    if not isinstance(snapshot,dict) or any(not isinstance(snapshot.get(k),list) for k in groups):
        raise ValueError('Invalid source-volume snapshot')
    counts={key:len(snapshot[key]) for key in groups}
    if any(not 1<=counts[key]<=100000 for key in groups):
        raise ValueError('Unsupported source-volume bounds')
    identities={group:{row.get('id') for row in snapshot[group]} for group in groups}
    if any(len(identities[group])!=counts[group] or any(type(i) is not int or i<=0 for i in identities[group]) for group in groups):
        raise ValueError('Source identities are invalid or duplicated')
    if any(row.get('deviceId') not in identities['devices'] or row.get('nodeId') not in identities['nodes']
           for row in snapshot['attachments']):
        raise ValueError('Source attachment references are outside the corpus')
    links=Counter(row['deviceId'] for row in snapshot['attachments'])
    histogram=Counter(links[row['id']] for row in snapshot['devices'])
    if sum(k*v for k,v in histogram.items())!=counts['attachments']:
        raise ValueError('Source links do not reconcile to devices')
    return {'counts':counts,'attachmentHistogram':{str(k):v for k,v in sorted(histogram.items())},
            'maximumDevicesPerNode':max(Counter(row['nodeId'] for row in snapshot['attachments']).values())}


def fixture(source, reading_days=31):
    if type(reading_days) is not int or reading_days not in (7,31):
        raise ValueError("Reading fixture must select seven or thirty-one days")
    counts=source['counts']
    if any(type(counts.get(key)) is not int or not 1<=counts[key]<=100000
           for key in ('addresses','nodes','devices','attachments','schemes')):
        raise ValueError('Invalid measured source counts')
    if any(not isinstance(k,str) or not k.isdecimal() or str(int(k))!=k for k in source['attachmentHistogram']):
        raise ValueError('Noncanonical attachment histogram')
    histogram={int(k):v for k,v in source['attachmentHistogram'].items()}
    if any(k<0 or type(v) is not int or v<0 for k,v in histogram.items()) or sum(histogram.values())!=counts['devices']:
        raise ValueError('Invalid measured attachment distribution')
    if sum(k*v for k,v in histogram.items())!=counts['attachments']:
        raise ValueError('Measured links do not reconcile')
    devices, nodes, addresses, schemes=(2*counts[k] for k in ('devices','nodes','addresses','schemes'))
    if not 25<=devices<=10000 or not 25<=nodes<=10000 or not 2<=addresses<=10000 or not 25<=schemes<=10000 or max(0,UUTES-schemes)>nodes:
        raise ValueError('Unsupported representative fixture capacity')
    degrees=[degree for degree,count in sorted(histogram.items()) for _ in range(2*count)]
    if any(degree>nodes for degree in degrees):
        raise ValueError('Measured attachment fanout exceeds nodes')
    # Retain the measured base histogram, then add an explicitly adverse dense
    # shared node and high-degree devices. Hidden/excluded/inactive cases are
    # additional synthetic stress, not inferred real-source facts.
    links=[]
    for number,degree in enumerate(degrees,1):
        selected=[((number*7+j)%nodes)+1 for j in range(degree)]
        if number>24 and number<=min(devices,524) and 1 not in selected:selected.append(1)
        if number%101==0:
            selected=list(dict.fromkeys([*selected,*range(1,min(nodes,12)+1)]))
        links.extend((number,node) for node in selected)
    links.sort()
    if len(links)<2*counts['attachments']:
        raise ValueError('Fixture fell below twice measured attachments')
    return {'devices':devices,'nodes':nodes,'addresses':addresses,'schemes':schemes,
        'uutes':max(UUTES,schemes),'links':links,'baseAttachmentHistogram':{str(k):2*v for k,v in histogram.items()},
        'readingDays':reading_days,'readingHours':reading_days*24,
        'sourceCounts':counts,'validationData':'SYNTHETIC','fixtureCanApproveSource':False}


def node_address(node, data):
    return None if node%17==0 else ((node-1)%data['addresses'])+1


def expected_device(number, data):
    nodes=[node for device,node in data['links'] if device==number]
    paths=['Synthetic city / address '+str(node_address(node,data)).zfill(5)
           for node in nodes if node_address(node,data) is not None]
    return {'id':device_id(number),'vzljotDeviceId':9400+number,'name':'=LOAD прибор '+str(number).zfill(5),
        'serial':'PERF-'+str(number).zfill(5),'type':'Синтетический тип '+str(number%4),
        'modification':'Synthetic load fixture','lastVerificationDate':'2026-09-01',
        'nextVerificationDate':None if number%4==0 else '2026-10-'+str(number%28+1).zfill(2),
        'attachmentCount':len(nodes),'primaryAddress':min(paths) if paths else None,'sourceUpdatedAt':None}


def reading(hour, channel):
    if hour%29==3:return {'value':None,'quality':'MISSING_TIMESTAMP'}
    if channel=='t1' and hour%17==5:return {'value':None,'quality':'NULL_VALUE'}
    value=0 if channel=='t1' and hour%23==7 else (hour%40)/4 if channel=='t1' else (hour%30)/2
    return {'value':value,'quality':'UNKNOWN'}


def reading_period(data):
    days=data.get("readingDays")
    if type(days) is not int or days not in (7,31) or type(data.get("readingHours")) is not int or data["readingHours"]!=days*24:
        raise ValueError("Invalid reading fixture period")
    return START+timedelta(days=days),days*24


def seed_sql(data, password_hash):
    end,hours=reading_period(data)
    fixture_binding(INSTALLATION,FINGERPRINT)
    if not isinstance(password_hash,str) or not password_hash.startswith('$argon2id$') or "'" in password_hash:
        raise ValueError('Invalid synthetic account hash')
    addresses,nodes,devices,schemes,uutes=(data[k] for k in ('addresses','nodes','devices','schemes','uutes'))
    def ident(kind, column='i'):
        # md5-to-UUID here need not be nameUUID v3; source identity keys remain
        # deterministic across SQL and the Python oracle by using raw md5 UUIDs.
        return "md5('representative/"+kind+"/'||("+column+")::text)::uuid"
    def raw_identity(kind,number):return str(uuid.UUID(hashlib.md5(('representative/'+kind+'/'+str(number)).encode()).hexdigest()))
    # Keep topology keys exactly aligned with the SQL expression.
    statements=[f"""
    INSERT INTO vz_address_ref(id,installation_id,external_address_id,name,canonical_full_path,source_hash,observed_at,last_seen_at)
    SELECT {ident('address')},'{INSTALLATION}',2000000+i,'Synthetic address '||i,
      'Synthetic city / address '||lpad(i::text,5,'0'),repeat('a',64),now(),now() FROM generate_series(1,{addresses}) i;
    INSERT INTO vz_node_ref(id,installation_id,external_node_id,address_id,name,hidden,source_hash,observed_at,last_seen_at)
    SELECT {ident('node')},'{INSTALLATION}',2100000+i,CASE WHEN i%17=0 THEN NULL
      ELSE {ident('address','((i-1)%'+str(addresses)+')+1')} END,
      'Synthetic node '||i,i%10=0,repeat('b',64),now(),now() FROM generate_series(1,{nodes}) i;
    INSERT INTO vz_measure_scheme_ref(id,installation_id,external_measure_scheme_id,node_id,external_scheme_definition_id,name,excluded,source_hash,observed_at,last_seen_at)
    SELECT {ident('scheme')},'{INSTALLATION}',2200000+i,{ident('node','((i-1)%'+str(nodes)+')+1')},2300000+i,
      'Synthetic scheme '||i,i%10=0,repeat('c',64),now(),now() FROM generate_series(1,{schemes}) i;
    """]
    # Java's pilot identity uses MD5 with explicit version/variant bits. Generate
    # these UUID literals independently, keeping allowlisted reading IDs exact.
    values=[]
    for number in range(1,devices+1):
        date='NULL' if number%4==0 else "'2026-10-"+str(number%28+1).zfill(2)+"'"
        values.append(f"('{device_id(number)}','{INSTALLATION}',{9400+number},'=LOAD прибор {number:05d}',"
            f"'=load прибор {number:05d}','PERF-{number:05d}','PERF-{number:05d}','Синтетический тип {number%4}',"
            f"'Synthetic load fixture','2026-09-01',{date},'{FINGERPRINT}',now(),now())")
    statements.append('INSERT INTO vz_device_ref(id,installation_id,external_device_id,name,normalized_name,serial,normalized_serial,type_name,modification_name,last_verification_date,next_verification_date,source_hash,observed_at,last_seen_at) VALUES '+','.join(values)+';')
    values=[f"('{raw_identity('link',index)}','{INSTALLATION}',{2400000+index},'{raw_identity('node',node)}','{device_id(device)}','{FINGERPRINT}',now(),now())"
            for index,(device,node) in enumerate(data['links'],1)]
    statements.append('INSERT INTO vz_node_equip_ref(id,installation_id,external_node_equip_id,node_id,device_id,source_hash,observed_at,last_seen_at) VALUES '+','.join(values)+';')
    statements.append(f"""
    INSERT INTO vz_node_equip_ref(id,installation_id,external_node_equip_id,node_id,device_id,source_hash,observed_at,last_seen_at,active)
    SELECT {ident('inactive-link')},'{INSTALLATION}',2600000+i,{ident('node')},
      (SELECT id FROM vz_device_ref WHERE external_device_id=9400+i),repeat('d',64),now(),now(),false
      FROM generate_series(1,24) i;
    INSERT INTO uute_binding(id,node_id,measure_scheme_id,review_state,mapping_source,created_at,updated_at)
    SELECT {ident('uute')},{ident('node','((i-1)%'+str(nodes)+')+1')},
      CASE WHEN i<={schemes} THEN {ident('scheme')} ELSE NULL END,
      CASE WHEN i<=366 THEN 'REVIEWED' ELSE 'AMBIGUOUS' END,'SYNTHETIC_LOAD',now(),now()
      FROM generate_series(1,{uutes}) i;
    INSERT INTO uute_reference_profile(uute_binding_id,legacy_display_ordinal,contract_number,zhes,rso,source_sheet_name,created_at,updated_at)
    SELECT {ident('uute')},i,'=SYNTHETIC-'||i,'ЖЭС '||(i%20),'РСО '||(i%3),'SYNTHETIC fixture',now(),now()
      FROM generate_series(1,{uutes}) i;
    INSERT INTO app_user(id,username,display_name,password_hash,force_password_change,password_changed_at,created_at,updated_at)
    SELECT {ident('user')},'load-user-'||i,'Synthetic load account {USERS}',
      '{password_hash}',false,now(),now(),now() FROM generate_series(1,{USERS}) i;
    INSERT INTO user_role(user_id,role_code,granted_at)
    SELECT {ident('user')},'REPORT_MANAGER',now() FROM generate_series(1,{USERS}) i;
    INSERT INTO pilot_snapshot(version,installation_id,schema_fingerprint,period_start,period_end,captured_at)
    VALUES ('{VERSION}','{INSTALLATION}','{FINGERPRINT}','{START.isoformat()}','{end.isoformat()}',now());
    INSERT INTO pilot_reading(snapshot_version,device_id,source_key,source_time,t1,t2)
    SELECT '{VERSION}',d.id,h+1,'{START.isoformat()}'::timestamptz+h*interval '1 hour',
      CASE WHEN h%17=5 THEN NULL WHEN h%23=7 THEN 0 ELSE (h%40)::numeric/4 END,(h%30)::numeric/2
    FROM vz_device_ref d CROSS JOIN generate_series(0,{hours-1}) h
    WHERE d.external_device_id IN (9401,9402,9403) AND h%29<>3;
    INSERT INTO pilot_refresh_status(id,last_attempt_at,last_success_at,current_snapshot_version)
    VALUES (1,now(),now(),'{VERSION}');
    ANALYZE;
    """)
    return '\n'.join(statements)


def topology_id(kind,number):
    return str(uuid.UUID(hashlib.md5(('representative/'+kind+'/'+str(number)).encode()).hexdigest()))
