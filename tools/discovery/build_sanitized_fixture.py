#!/usr/bin/env python3
"""Build schema-shaped, non-golden test data; preserve relationships, not identities/measurements."""
from collections import Counter, defaultdict
from datetime import datetime, timedelta
import argparse
import json
from pathlib import Path


def build(identity, profiles, catalog):
    sql_types={(c["tableName"],c["channel"]):c["sqlType"] for c in catalog}
    entities={name:{row['Id']:row for row in identity[name]} for name in ['devices','nodes','addresses','schemes','types','schemeCatalog']}
    links=defaultdict(list)
    for row in identity['attachments']:
        links[row['EquipId']].append(row)
    chosen={r['EquipId'] for p in profiles for r in p['samples']}
    for predicate in [lambda d:len(links[d])==0,lambda d:len(links[d])>1]:
        chosen.add(next(d for d in sorted(entities['devices']) if predicate(d)))
    # Include complete attachment sets and all scheme dependencies for selected nodes.
    while True:
        attachments=[a for a in identity['attachments'] if a['EquipId'] in chosen]
        node_ids={a['NodeId'] for a in attachments}
        schemes=[s for s in identity['schemes'] if s['NodeId'] in node_ids]
        dependencies={s['NodeEquipId'] for s in schemes if s['NodeEquipId'] is not None}
        extra={a['EquipId'] for a in identity['attachments'] if a['Id'] in dependencies}
        if extra<=chosen:
            break
        chosen|=extra
    address_ids={entities['nodes'][n]['AddressId'] for n in node_ids}-{None}
    while True:
        parents={entities['addresses'][a]['AddressId'] for a in address_ids}-{None}
        if parents<=address_ids:
            break
        address_ids|=parents
    def remap(ids):
        return {old:new for new,old in enumerate(sorted(ids),1)}
    maps={'devices':remap(chosen),'nodes':remap(node_ids),'addresses':remap(address_ids),
          'attachments':remap(a['Id'] for a in attachments),'schemes':remap(s['Id'] for s in schemes)}
    serial_keys={d:''.join(str(entities['devices'][d]['SerialNumber'] or '').casefold().split()) for d in chosen}
    serial_tokens={v:f'SERIAL-{n:04d}' for n,v in enumerate(sorted(set(serial_keys.values())-{''}),1)}
    fixture={'kind':'SANITIZED_STRUCTURE_NOT_GOLDEN','mappingApproved':False,
             'sanitization':'IDs renumbered; labels and serials replaced; times shifted per archive; floats replaced retaining null/zero/sign; integer status codes retained without interpretation.',
             'devices':[{'id':maps['devices'][d],'name':f'Device {maps["devices"][d]}','serial':serial_tokens.get(serial_keys[d]),'type':entities['types'][entities['devices'][d]['EquipTypeId']]['Name']} for d in sorted(chosen)],
             'addresses':[{'id':maps['addresses'][a],'name':f'Address {maps["addresses"][a]}','parentId':maps['addresses'].get(entities['addresses'][a]['AddressId'])} for a in sorted(address_ids)],
             'nodes':[{'id':maps['nodes'][n],'name':f'Node {maps["nodes"][n]}','addressId':maps['addresses'].get(entities['nodes'][n]['AddressId'])} for n in sorted(node_ids)],
             'attachments':[{'id':maps['attachments'][a['Id']],'deviceId':maps['devices'][a['EquipId']],'nodeId':maps['nodes'][a['NodeId']]} for a in attachments],
             'schemes':[{'id':maps['schemes'][s['Id']],'name':f'Scheme {maps["schemes"][s["Id"]]}','nodeId':maps['nodes'][s['NodeId']],'attachmentId':maps['attachments'].get(s['NodeEquipId']),'definitionGuid':entities['schemeCatalog'][s['SchemeId']]['Guid']} for s in schemes], 'archives':[]}
    metadata={'EquipId','TimeStamp','SourceTime','Time','Property','SourceRowVersion','RowVersion'}
    for p in profiles:
        # Retain up to 12 rows for each sampled device/time pattern, keeping fixture size bounded.
        source=[]; seen=Counter()
        for candidate in p['samples']:
            key=(candidate['EquipId'],candidate['SourceTime'][14:19])
            if seen[key]<12:
                source.append(candidate);seen[key]+=1
        if not source:
            continue
        first=min(datetime.fromisoformat(r['SourceTime']) for r in source)
        shift=first.replace(hour=0,minute=0,second=0,microsecond=0)-datetime(2000,1,1)
        base_stamp=min(r['TimeStamp'] for r in source)
        rows=[]
        for index,r in enumerate(source):
            row={'deviceId':maps['devices'][r['EquipId']],
                 'relativeTimeStamp':r['TimeStamp']-base_stamp,
                 'sourceTime':(datetime.fromisoformat(r['SourceTime'])-shift).isoformat(),
                 'time':(datetime.fromisoformat(r['Time'])-shift).isoformat() if r['Time'] else None,
                 'property':r['Property'],'channels':{}}
            for key,value in r.items():
                if key in metadata:
                    continue
                if value is None or value==0 or (isinstance(value,int) and sql_types.get((p["table"],key))=="int"):
                    masked=value
                elif isinstance(value,str):
                    masked="" if not value else "REDACTED"
                else:
                    masked=round((1 if value>0 else -1)*(index+1)/10,1)
                row['channels'][key]=masked
            rows.append(row)
        fixture['archives'].append({'table':p['table'],'timeZone':'Europe/Moscow','qualitySemantics':None,'rows':rows})
    return fixture


if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__);p.add_argument('input',type=Path);p.add_argument('output',type=Path)
    a=p.parse_args();fixture=build(json.loads((a.input/'identity.json').read_text()),json.loads((a.input/'archive-profiles.json').read_text()),json.loads((a.input/'channel-catalog.json').read_text()))
    a.output.parent.mkdir(parents=True,exist_ok=True)
    a.output.write_text(json.dumps(fixture,ensure_ascii=False,indent=2)+'\n')
    print({k:len(v) for k,v in fixture.items() if isinstance(v,list)})
