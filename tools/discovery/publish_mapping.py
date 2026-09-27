#!/usr/bin/env python3
"""Publish metadata-only mapping candidates. Source rows and identity labels stay private."""
import argparse
import json
from pathlib import Path

METADATA = {'EquipId','TimeStamp','SourceTime','Time','Property','SourceRowVersion','RowVersion'}


def candidate_document(catalog, profiles, identity, backup_sha):
    if len(backup_sha)!=64 or any(c not in '0123456789abcdef' for c in backup_sha):
        raise ValueError('Expected source backup SHA-256')
    devices={d['Id']:d for d in identity['devices']}
    types={t['Id']:t['Name'] for t in identity['types']}
    mappings=[]
    for profile in profiles:
        channels=[c for c in catalog if c['tableName']==profile['table'] and c['channel'] not in METADATA]
        if len({c['channel'] for c in channels})!=len(channels):
            raise ValueError('Duplicate channel/unit metadata; review join cardinality')
        sampled_types=sorted({types[devices[r['EquipId']]['EquipTypeId']] for r in profile['samples'] if r['EquipId'] in devices})
        missing_owners=any(r['EquipId'] not in devices for r in profile['samples'])
        mappings.append({'archive':profile['table'],'status':'DISCOVERED_NOT_APPROVED',
          'coverage':profile.get('coverage'), 'sampledDeviceTypes':sampled_types,'sampleContainsMissingDevice':missing_owners,
          'ownershipKey':['EquipId','TimeStamp'],'timestampCandidates':['SourceTime','Time','TimeStamp'],
          'timeZone':'Europe/Moscow','timeZoneEvidence':'Owner confirmation, 22 September 2026',
          'intervalMeaning':None,'qualityDecoding':None,'qualityReviewStatus':'DEFERRED_BY_OWNER',
          'sourceTimeOffsets':profile['sourceTimeOffsets'],'sourceToTimeSeconds':profile['sourceToTimeSeconds'],
          'duplicateDeviceSourceTimes':profile['duplicateDeviceSourceTimes'],
          'channels':[{'column':c['channel'],'sqlType':c['sqlType'],'nullable':c['nullable'],
                       'unitCode':c['unitCode'],'unitLabel':c['unitLabel'],'unitGroup':c['unitGroup'],
                       'unitEvidence':'TableField.MeasureUnit -> MeasureUnit.Id (restored snapshot)',
                       'semanticApproved':False} for c in channels]})
    return {'sourceBackupSha256':backup_sha,'approved':False,
            'scope':'Eleven fixed device Present_Hour archives; no daily/monthly or dynamic scheme reading policy approved.',
            'mappings':mappings}


if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('input',type=Path);p.add_argument('manifest',type=Path);p.add_argument('output',type=Path)
    a=p.parse_args();read=lambda name:json.loads((a.input/name).read_text())
    result=candidate_document(read('channel-catalog.json'),read('archive-profiles.json'),read('identity.json'),json.loads(a.manifest.read_text())['sha256'])
    a.output.write_text(json.dumps(result,ensure_ascii=False,indent=2)+'\n')
    print('Published',len(result['mappings']),'unapproved candidates')
