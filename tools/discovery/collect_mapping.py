#!/usr/bin/env python3
"""Collect read-only discovery evidence from the isolated restored SQL Server.
No operational credentials or connection configuration are selected.
"""
import argparse
import json
import subprocess
from pathlib import Path

TABLES = [
    'Table_SPT940_Present_Hour', 'Table_SPT941_11_Present_Hour',
    'Table_SPT941_20_Present_Hour', 'Table_SPT943_Full_Present_Hour',
    'Table_SPT944_Present_Hour', 'Table_VKT_7_Present_Hour',
    'Table_TV7_Present_Hour', 'Table_TV7M_Present_Hour',
    'Table_TSRV_024M_Present_Hour', 'Table_TSRV_026M_Present_Hour',
    'Table_TSRV_043_Present_Hour',
]


def query(sql):
    guard = """USE [VzljotDiscovery]; SET NOCOUNT ON; SET LOCK_TIMEOUT 10000;
IF DATABASEPROPERTYEX(DB_NAME(),'Updateability') <> 'READ_ONLY'
 THROW 50000, 'Read-only discovery database required', 1;
"""
    command = ['docker', 'exec', '-i', 'vzljot-discovery-20260922', 'sh', '-c',
               'SQLCMDPASSWORD="$MSSQL_SA_PASSWORD" /opt/mssql-tools18/bin/sqlcmd -S tcp:127.0.0.1,1433 -U sa -C -b -l 20 -t 180 -w 65535 -y 0']
    result = subprocess.run(command, input=guard + sql, text=True, capture_output=True, timeout=210)
    if result.returncode:
        raise RuntimeError(result.stdout + result.stderr)
    text = ''.join(line for line in result.stdout.splitlines() if not line.startswith('Changed database context'))
    return json.loads(text)


def collect(output):
    output.mkdir(parents=True, exist_ok=True, mode=0o700)
    catalog = query("""SELECT t.name AS tableName,c.column_id AS ordinal,c.name AS channel,
 ty.name AS sqlType,c.is_nullable AS nullable,tf.MeasureUnit AS unitCode,
 mu.Name AS unitLabel,mg.Name AS unitGroup
FROM sys.tables t JOIN sys.columns c ON c.object_id=t.object_id
JOIN sys.types ty ON ty.user_type_id=c.user_type_id
LEFT JOIN dbo.TableField tf ON tf.TableId=t.name AND tf.Name=c.name
LEFT JOIN dbo.MeasureUnit mu ON mu.Id=tf.MeasureUnit
LEFT JOIN dbo.MeasureUnitGroup mg ON mg.Id=mu.MeasureUnitGroupId
WHERE t.name LIKE 'Table[_]%[_]Hour'
ORDER BY t.name,c.column_id FOR JSON PATH,INCLUDE_NULL_VALUES;""")
    (output/'channel-catalog.json').write_text(json.dumps(catalog, ensure_ascii=False, indent=2)+'\n')
    profiles = []
    for table in TABLES:
        # Identifiers come only from the fixed reviewed table list above and its SQL metadata.
        columns = [row['channel'] for row in catalog if row['tableName'] == table]
        assert columns and len(columns) == len(set(columns)), 'Missing or duplicate channel metadata'
        selected = ','.join('['+c.replace(']', ']]')+']' for c in columns)
        times = query(f"""SELECT DATEPART(MINUTE,SourceTime) AS minute,DATEPART(SECOND,SourceTime) AS second,
 COUNT_BIG(*) AS rows FROM dbo.[{table}] GROUP BY DATEPART(MINUTE,SourceTime),DATEPART(SECOND,SourceTime)
 ORDER BY minute,second FOR JSON PATH,INCLUDE_NULL_VALUES;""")
        duplicates = query(f"""SELECT COUNT_BIG(*) AS duplicateDeviceSourceTimes FROM
 (SELECT EquipId,SourceTime FROM dbo.[{table}] GROUP BY EquipId,SourceTime HAVING COUNT_BIG(*)>1) d FOR JSON PATH;""")
        samples = query(f"""DECLARE @device int=(SELECT TOP(1) EquipId FROM dbo.[{table}] GROUP BY EquipId ORDER BY COUNT_BIG(*) DESC,EquipId);
 SELECT TOP(72) {selected} FROM dbo.[{table}] WHERE EquipId=@device ORDER BY TimeStamp DESC FOR JSON PATH,INCLUDE_NULL_VALUES;""")
        sampled_offsets={(int(row['SourceTime'][14:16]),int(row['SourceTime'][17:19])) for row in samples}
        for offset in times:
            pair=(offset['minute'],offset['second'])
            if pair not in sampled_offsets and None not in pair:
                samples += query(f"SELECT TOP(12) {selected} FROM dbo.[{table}] WHERE DATEPART(MINUTE,SourceTime)={pair[0]} AND DATEPART(SECOND,SourceTime)={pair[1]} ORDER BY EquipId,TimeStamp DESC FOR JSON PATH,INCLUDE_NULL_VALUES;")
        deltas=query(f"SELECT DATEDIFF(SECOND,SourceTime,Time) AS deltaSeconds,COUNT_BIG(*) AS rows FROM dbo.[{table}] GROUP BY DATEDIFF(SECOND,SourceTime,Time) ORDER BY deltaSeconds FOR JSON PATH,INCLUDE_NULL_VALUES;")
        coverage=query(f"SELECT COUNT_BIG(*) AS rows,COUNT(DISTINCT EquipId) AS devices,MIN(SourceTime) AS firstSourceTime,MAX(SourceTime) AS lastSourceTime FROM dbo.[{table}] FOR JSON PATH,INCLUDE_NULL_VALUES;")
        profiles.append({'coverage':coverage[0],'table':table,'sourceTimeOffsets':times,'duplicateDeviceSourceTimes':duplicates[0]['duplicateDeviceSourceTimes'],
                         'sourceToTimeSeconds':deltas,'sampling':'latest 72 rows for device with most archive rows, plus 12 rows for each unrepresented minute/second pattern; not exhaustive quality coverage', 'samples':samples})
        print(table, 'sample rows', len(samples), flush=True)
    (output/'archive-profiles.json').write_text(json.dumps(profiles, ensure_ascii=False, indent=2)+'\n')
    # Minimal identity data needed for local workbook comparison; retained privately.
    inventory = {}
    for name, sql in {
        'devices':'SELECT Id,Name,SerialNumber,EquipTypeId FROM dbo.Equip ORDER BY Id',
        'nodes':'SELECT Id,Name,AddressId FROM dbo.Node ORDER BY Id',
        'addresses':'SELECT Id,Name,AddressId FROM dbo.Address ORDER BY Id',
        'attachments':'SELECT Id,NodeId,EquipId FROM dbo.NodeEquip ORDER BY Id',
        'schemes':'SELECT Id,Name,NodeId,NodeEquipId,SchemeId,TimeStart,TimeEnd FROM dbo.MeasureScheme ORDER BY Id',
        'schemeCatalog':'SELECT Id,Name,Guid FROM dbo.Scheme ORDER BY Id',
        'types':'SELECT Id,Name,Guid FROM dbo.EquipType ORDER BY Id',
    }.items():
        inventory[name] = query(sql+' FOR JSON PATH,INCLUDE_NULL_VALUES;')
    (output/'identity.json').write_text(json.dumps(inventory, ensure_ascii=False, indent=2)+'\n')


if __name__ == '__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('output',type=Path)
    collect(parser.parse_args().output)
