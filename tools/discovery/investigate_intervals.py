#!/usr/bin/env python3
"""Read-only TV7 timestamp regime evidence; no interval normalization or approval."""
import argparse
import json
from datetime import datetime
from pathlib import Path
from collect_mapping import query


def sanitize_transitions(transitions):
    tokens={device:f'Device-{index}' for index,device in enumerate(sorted({t['EquipId'] for t in transitions}),1)}
    result=[]
    for item in transitions:
        first=datetime.fromisoformat(item['previousSourceTime'])
        shift=first.replace(hour=0,minute=0,second=0,microsecond=0)-datetime(2000,1,1)
        result.append({'device':tokens[item['EquipId']],
            'before':{k:(datetime.fromisoformat(item[source])-shift).isoformat() for k,source in [('sourceTime','previousSourceTime'),('time','previousTime')]},
            'after':{k:(datetime.fromisoformat(item[source])-shift).isoformat() for k,source in [('sourceTime','SourceTime'),('time','Time')]},
            'keyDelta':item['TimeStamp']-item['previousTimeStamp'],
            'observedSourceGapSeconds':item['sourceGapSeconds'],'observedTimeGapSeconds':item['timeGapSeconds']})
    return {'kind':'SANITIZED_OBSERVED_TRANSITIONS','timeZone':'Europe/Moscow','intervalApproved':False,
            'note':'Dates shifted per pair; identities replaced. Observed deltas are evidence, not an approved interval mapping.', 'pairs':result}


def collect(output):
    output.mkdir(parents=True,exist_ok=True,mode=0o700)
    queries={
        'regimes':"""SELECT EquipId,DATEPART(MINUTE,SourceTime) AS minute,DATEPART(SECOND,SourceTime) AS second,
 DATEDIFF(SECOND,SourceTime,Time) AS sourceToTimeSeconds,COUNT_BIG(*) AS rows,
 MIN(SourceTime) AS firstSourceTime,MAX(SourceTime) AS lastSourceTime
FROM dbo.Table_TV7_Present_Hour GROUP BY EquipId,DATEPART(MINUTE,SourceTime),DATEPART(SECOND,SourceTime),DATEDIFF(SECOND,SourceTime,Time)
ORDER BY EquipId,minute,second,sourceToTimeSeconds FOR JSON PATH,INCLUDE_NULL_VALUES;""",
        'transitions':"""WITH r AS (
 SELECT EquipId,TimeStamp,SourceTime,Time,
 LAG(SourceTime) OVER(PARTITION BY EquipId ORDER BY TimeStamp) AS previousSourceTime,
 LAG(Time) OVER(PARTITION BY EquipId ORDER BY TimeStamp) AS previousTime,
 LAG(TimeStamp) OVER(PARTITION BY EquipId ORDER BY TimeStamp) AS previousTimeStamp
 FROM dbo.Table_TV7_Present_Hour)
 SELECT EquipId,previousTimeStamp,TimeStamp,previousSourceTime,SourceTime,previousTime,Time,
 DATEDIFF(SECOND,previousSourceTime,SourceTime) AS sourceGapSeconds,
 DATEDIFF(SECOND,previousTime,Time) AS timeGapSeconds
 FROM r WHERE DATEPART(MINUTE,SourceTime)<>DATEPART(MINUTE,previousSourceTime)
 OR DATEDIFF(SECOND,previousSourceTime,SourceTime)<=0
 ORDER BY EquipId,TimeStamp FOR JSON PATH,INCLUDE_NULL_VALUES;""",
        'timeCollisions':"""SELECT COUNT_BIG(*) AS groups FROM (
 SELECT EquipId,Time FROM dbo.Table_TV7_Present_Hour GROUP BY EquipId,Time HAVING COUNT_BIG(*)>1) d FOR JSON PATH;""",
        'gaps':"""WITH r AS (SELECT EquipId,TimeStamp,SourceTime,Time,
 LAG(SourceTime) OVER(PARTITION BY EquipId ORDER BY TimeStamp) AS previousSourceTime,
 LAG(Time) OVER(PARTITION BY EquipId ORDER BY TimeStamp) AS previousTime,
 LAG(TimeStamp) OVER(PARTITION BY EquipId ORDER BY TimeStamp) AS previousTimeStamp
 FROM dbo.Table_TV7_Present_Hour)
 SELECT DATEDIFF(SECOND,previousSourceTime,SourceTime) AS sourceGapSeconds,
 DATEDIFF(SECOND,previousTime,Time) AS timeGapSeconds,TimeStamp-previousTimeStamp AS keyDelta,COUNT_BIG(*) AS rows
 FROM r WHERE previousTimeStamp IS NOT NULL
 GROUP BY DATEDIFF(SECOND,previousSourceTime,SourceTime),DATEDIFF(SECOND,previousTime,Time),TimeStamp-previousTimeStamp
 ORDER BY rows DESC FOR JSON PATH,INCLUDE_NULL_VALUES;""",
        'naturalComparison':"""SELECT DATEDIFF(SECOND,n.Time,p.SourceTime) AS naturalTimeToPresentSourceSeconds,
 DATEDIFF(SECOND,n.Time,p.Time) AS timeDifferenceSeconds,COUNT_BIG(*) AS rows
 FROM dbo.Table_TV7_Present_Hour p JOIN dbo.Table_TV7_Natural_Hour n ON n.EquipId=p.EquipId AND n.TimeStamp=p.TimeStamp
 GROUP BY DATEDIFF(SECOND,n.Time,p.SourceTime),DATEDIFF(SECOND,n.Time,p.Time)
 ORDER BY rows DESC FOR JSON PATH,INCLUDE_NULL_VALUES;"""
    }
    result={'table':'Table_TV7_Present_Hour','timeZone':'Europe/Moscow','intervalApproved':False}
    for key,sql in queries.items():
        result[key]=query(sql)
    (output/'tv7-transition-pairs.json').write_text(json.dumps(sanitize_transitions(result['transitions']),indent=2)+'\n')
    (output/'tv7-interval-evidence.json').write_text(json.dumps(result,ensure_ascii=False,indent=2)+'\n')
    print(json.dumps({'devices':len({r['EquipId'] for r in result['regimes']}),'regimes':len(result['regimes']),
                      'transitions':len(result['transitions']),'timeCollisions':result['timeCollisions'],'topGaps':result['gaps'][:5],
                      'naturalComparison':result['naturalComparison']},ensure_ascii=False))


if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__);p.add_argument('output',type=Path);collect(p.parse_args().output)
