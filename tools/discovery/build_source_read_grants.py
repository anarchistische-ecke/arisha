#!/usr/bin/env python3
"""Generate an explicit SSMS read-grant handoff from retained schema metadata."""
import argparse
import hashlib
import json
from pathlib import Path
import re

PRINCIPALS = ('vzljot_operations_read', 'vzljot_operations_discovery')
DIAGRAM_HELPERS = {
    'fn_diagramobjects': 'FN',
    'sp_alterdiagram': 'P',
    'sp_creatediagram': 'P',
    'sp_dropdiagram': 'P',
    'sp_helpdiagramdefinition': 'P',
    'sp_helpdiagrams': 'P',
    'sp_renamediagram': 'P',
    'sp_upgraddiagrams': 'P',
}
CORE = {
    'Address': 'Id Name AddressId Type Hidden',
    'Node': 'Id Name AddressId Type Hidden RowVersion',
    'NodeEquip': 'Id NodeId EquipId',
    'Equip': 'Id Name SerialNumber EquipTypeId EquipTypeModificationId TimeLastChecking TimeNextChecking RowVersion TimeCreateUtc TimeLastEditUtc UserIdLastEdit',
    'MeasureScheme': 'Id Name NodeId NodeEquipId SchemeId TimeStart TimeEnd IsExclude IsWorkInSummer IsWorkInWinter EquipSystemNumber RowVersion',
    'Scheme': 'Id Name Guid',
    'EquipType': 'Id Name Guid',
    'EquipTypeModification': 'Id EquipTypeId Guid Name RowVersion',
    'EquipTGK01': 'ID EquipID SchemeMeasure EquipTypeActual SchemeMeasureActual SerialNumber',
    'TableField': 'TableId Name MeasureUnit',
    'MeasureUnit': 'Id Name MeasureUnitGroupId',
    'MeasureUnitGroup': 'Id Name',
    'EquipTypeParam': 'Id EquipTypeId Property ChannelNumber ParamNumber Name Format MeasureUnitCode MeasureUnitGroup DataType RowVersion',
    'SystemDataEvent': 'TableId ObjectId Operation SessionId Time',
}
FAMILIES = ('SPT940', 'SPT941_11', 'SPT941_20', 'SPT943_Full', 'SPT944', 'TSRV_024M', 'TSRV_026M', 'TSRV_033_034', 'TSRV_043', 'TV7', 'TV7M', 'VKT_7')
SCHEMES = {
    'G45b0cdaa830047bfada35dbc90d80eca': ('Day',),
    'G59d557469ed04eddbbc79bafc4adfac8': ('Hour', 'Day', 'Month'),
    'G7fbba4ac820a46279c140debb400cf7b': ('Hour', 'Day', 'Month'),
    'Gbd3bcc48e4c64b408aedb0c3333ffae3': ('Hour', 'Day', 'Month'),
    'Gc4db4534ed414eb28c8104adbd7a88a3': ('Hour', 'Day', 'Month'),
    'Gcd0d1469e7c04cfb9093f930c4210438': ('Day', 'Month'),
    'Gf2ebb35185524a71af3d44fb7127c91b': ('Hour', 'Day', 'Month'),
}
TELEMETRY = {f'Table_{family}_{kind}_{period}' for family in FAMILIES
             for kind in ('Natural', 'Present') for period in ('Hour', 'Day', 'Month')
             if not (family == 'TSRV_033_034' and period == 'Hour')}
TELEMETRY |= {f'Table_Scheme_{scheme}_{period}' for scheme, periods in SCHEMES.items() for period in periods}
TELEMETRY.add('Table_CurVal_Params')
SENSITIVE = ('password', 'pwd', 'secret', 'credential', 'token', 'connection', 'network', 'protocol', 'busaddress', 'parity', 'stopbits')


def scope(schema):
    columns = schema['columns'] if isinstance(schema, dict) else schema[0]
    tables = {}
    for row in columns:
        if row.get('schemaName') != 'dbo' or row.get('tableName') not in set(CORE) | TELEMETRY:
            continue
        name = row['columnName']
        if not re.fullmatch(r'(?:[^\W\d]|_)[\w#]*', name):
            raise ValueError('Unsupported operational column identifier; manual review required')
        tables.setdefault(row['tableName'], []).append((row['column_id'], name))
    result = []
    for table in sorted(set(CORE) | TELEMETRY):
        if table not in tables:
            raise ValueError('Required operational table missing: ' + table)
        ordered = sorted(tables[table]); names = [name for _, name in ordered]
        if len(names) != len(set(names)) or len({ordinal for ordinal, _ in ordered}) != len(names):
            raise ValueError('Duplicate column identity: ' + table)
        allowed = CORE[table].split() if table in CORE else names
        if not set(allowed) <= set(names):
            raise ValueError('Required operational column missing: ' + table)
        if any(any(word in name.lower() for word in SENSITIVE) for name in allowed):
            raise ValueError('Sensitive column requires separate review: ' + table)
        result.append((table, allowed, names))
    return result


def sql_text(value):
    # NVARCHAR(MAX) from the first operand prevents 4,000-character concatenation
    # truncation; short source lines also work with the sqlcmd stdin reader.
    return "CAST(N'' AS nvarchar(max))" + ''.join(
        "\n        + N'" + value[i:i + 400] + "'" for i in range(0, len(value), 400))


def generate(schema):
    rows = scope(schema)
    contract = hashlib.sha256(json.dumps(rows, separators=(',', ':')).encode()).hexdigest()
    statements = []
    for table, allowed, names in rows:
        selected = ','.join('[' + name + ']' for name in allowed)
        expected = ','.join('[' + name + ']' for name in names)
        statements.append(f"    (N'{table}', {sql_text(selected)}, {sql_text(expected)})")
    header = f'''-- Run the WHOLE file in SSMS on the VZLJOT SQL instance as the DBA.
-- Revision: 2026-10-02 diagram-helper permission correction.
-- Existing logins only; passwords and source business records are unchanged.
-- Scope: {len(CORE)} operational/catalog tables and {len(TELEMETRY)} telemetry tables.
-- Explicit columns only: no database-wide reader/admin role, vendor EXECUTE or writes.
-- Equip.Password, connection settings, SystemDataEvent.Properties and vendor user tables are excluded.
-- VIEW DEFINITION allows schema/module inspection; retain captures privately on Linux.
-- Deny existing SSMS diagram-helper EXECUTE only to the two service users; public is unchanged.
-- Column-name contract SHA-256: {contract}
-- Regenerate/review after schema changes. Read access does not approve archive semantics/import.
USE [VzljotSp];
GO
SET NOCOUNT ON;
SET QUOTED_IDENTIFIER ON;
SET ANSI_NULLS ON;
SET XACT_ABORT ON;
SET LOCK_TIMEOUT 10000;
IF DB_NAME() <> N'VzljotSp' THROW 50001, 'Wrong database; nothing granted.', 1;
IF USER_ID(N'vzljot_operations_read') IS NULL OR USER_ID(N'vzljot_operations_discovery') IS NULL
    THROW 50002, 'Both existing dedicated database users are required.', 1;
DECLARE @Scope TABLE (TableName sysname PRIMARY KEY, AllowedColumns nvarchar(max), ExpectedColumns nvarchar(max));
INSERT INTO @Scope VALUES
'''
    body = ',\n'.join(statements) + ';\n'
    footer = '''DECLARE @Table sysname, @Allowed nvarchar(max), @Expected nvarchar(max), @Actual nvarchar(max), @Sql nvarchar(max);
DECLARE @Impersonated bit = 0, @Failure nvarchar(2048);
DECLARE @DiagramHelpers TABLE (ObjectName sysname PRIMARY KEY, ObjectType char(2));
INSERT INTO @DiagramHelpers VALUES
'''
    footer += ',\n'.join(f"    (N'{name}', '{kind}')" for name, kind in DIAGRAM_HELPERS.items()) + ';\n'
    footer += '''BEGIN TRY
    BEGIN TRANSACTION;
    -- Check the complete captured column layout of every scoped table before granting anything.
    IF EXISTS (SELECT 1 FROM @Scope p WHERE OBJECT_ID(N'dbo.' + QUOTENAME(p.TableName), N'U') IS NULL)
        THROW 50003, 'A required table is missing; regenerate the handoff.', 1;
    DECLARE CheckScope CURSOR LOCAL FAST_FORWARD FOR SELECT TableName, ExpectedColumns FROM @Scope ORDER BY TableName;
    OPEN CheckScope;
    FETCH NEXT FROM CheckScope INTO @Table, @Expected;
    WHILE @@FETCH_STATUS = 0
    BEGIN
        SELECT @Actual = STUFF((SELECT N',' + QUOTENAME(c.name) FROM sys.columns c
            WHERE c.object_id = OBJECT_ID(N'dbo.' + QUOTENAME(@Table)) ORDER BY c.column_id
            FOR XML PATH(''), TYPE).value('.', 'nvarchar(max)'), 1, 1, N'');
        IF @Actual IS NULL OR @Actual COLLATE Latin1_General_100_BIN2 <> @Expected COLLATE Latin1_General_100_BIN2
            THROW 50004, 'Scoped table columns differ from the retained capture; nothing committed.', 1;
        FETCH NEXT FROM CheckScope INTO @Table, @Expected;
    END;
    CLOSE CheckScope;
    DEALLOCATE CheckScope;
    -- SSMS diagram setup grants these helpers to public. Remove that inherited
    -- capability only for our service users, without changing public or executing a helper.
    IF EXISTS (SELECT 1 FROM @DiagramHelpers h JOIN sys.objects o
        ON o.name=h.ObjectName AND o.schema_id=SCHEMA_ID(N'dbo')
        WHERE o.type COLLATE Latin1_General_100_BIN2 <> h.ObjectType COLLATE Latin1_General_100_BIN2)
        THROW 50010, 'A diagram-helper name has an unexpected object type; nothing committed.', 1;
    DECLARE DiagramScope CURSOR LOCAL FAST_FORWARD FOR
        SELECT h.ObjectName FROM @DiagramHelpers h JOIN sys.objects o
        ON o.name=h.ObjectName AND o.schema_id=SCHEMA_ID(N'dbo') ORDER BY h.ObjectName;
    OPEN DiagramScope;
    FETCH NEXT FROM DiagramScope INTO @Table;
    WHILE @@FETCH_STATUS = 0
    BEGIN
        SET @Sql = N'DENY EXECUTE ON OBJECT::dbo.' + QUOTENAME(@Table)
            + N' TO [vzljot_operations_read], [vzljot_operations_discovery];';
        EXEC sys.sp_executesql @Sql;
        FETCH NEXT FROM DiagramScope INTO @Table;
    END;
    CLOSE DiagramScope;
    DEALLOCATE DiagramScope;
    GRANT CONNECT TO [vzljot_operations_read], [vzljot_operations_discovery];
    GRANT VIEW DEFINITION TO [vzljot_operations_read], [vzljot_operations_discovery];
    DECLARE GrantScope CURSOR LOCAL FAST_FORWARD FOR SELECT TableName, AllowedColumns FROM @Scope ORDER BY TableName;
    OPEN GrantScope;
    FETCH NEXT FROM GrantScope INTO @Table, @Allowed;
    WHILE @@FETCH_STATUS = 0
    BEGIN
        SET @Sql = N'GRANT SELECT ON OBJECT::dbo.' + QUOTENAME(@Table) + N' (' + @Allowed
            + N') TO [vzljot_operations_read], [vzljot_operations_discovery];';
        EXEC sys.sp_executesql @Sql;
        FETCH NEXT FROM GrantScope INTO @Table, @Allowed;
    END;
    CLOSE GrantScope;
    DEALLOCATE GrantScope;
    -- Check effective rights, including inherited permissions, as each actual database user.
'''
    for principal in PRINCIPALS:
        footer += f"    EXECUTE AS USER = N'{principal}';\n    SET @Impersonated = 1;\n"
        footer += '''    IF EXISTS (SELECT 1 FROM @Scope p JOIN sys.tables t ON t.name=p.TableName AND t.schema_id=SCHEMA_ID(N'dbo')
        JOIN sys.columns c ON c.object_id=t.object_id
        WHERE CHARINDEX(N','+QUOTENAME(c.name)+N',', N','+p.AllowedColumns+N',')>0
          AND ISNULL(HAS_PERMS_BY_NAME(N'dbo.'+QUOTENAME(t.name),'OBJECT','SELECT',c.name,'COLUMN'),0)<>1)
        THROW 50005, 'A required SELECT is still denied; grants rolled back.', 1;
    IF EXISTS (SELECT 1 FROM sys.tables t JOIN sys.columns c ON c.object_id=t.object_id
        LEFT JOIN @Scope p ON p.TableName=t.name WHERE t.schema_id=SCHEMA_ID(N'dbo')
        AND (p.TableName IS NULL OR CHARINDEX(N','+QUOTENAME(c.name)+N',',N','+p.AllowedColumns+N',')=0)
        AND HAS_PERMS_BY_NAME(N'dbo.'+QUOTENAME(t.name),'OBJECT','SELECT',c.name,'COLUMN')=1)
        THROW 50006, 'Unexpected data-read rights exist outside the scope; DBA review required.', 1;
    SET @Failure = NULL;
    SELECT TOP(1) @Failure = N'Existing non-read permission: ' + USER_NAME()
        + N' / dbo.' + QUOTENAME(o.name) + N' / ' + v.PermissionName + N'; grants rolled back.'
    FROM sys.objects o CROSS JOIN (VALUES ('INSERT'),('UPDATE'),('DELETE'),('EXECUTE')) v(PermissionName)
    WHERE o.schema_id=SCHEMA_ID(N'dbo')
        AND (v.PermissionName<>'EXECUTE' OR o.type IN ('P','PC','X','FN','FS'))
        AND HAS_PERMS_BY_NAME(N'dbo.'+QUOTENAME(o.name),'OBJECT',v.PermissionName)=1
    ORDER BY o.name,v.PermissionName;
    IF @Failure IS NOT NULL THROW 50007, @Failure, 1;
    IF EXISTS (SELECT 1 FROM sys.tables t JOIN sys.columns c ON c.object_id=t.object_id
        WHERE t.schema_id=SCHEMA_ID(N'dbo')
        AND HAS_PERMS_BY_NAME(N'dbo.'+QUOTENAME(t.name),'OBJECT','UPDATE',c.name,'COLUMN')=1)
        THROW 50008, 'Existing column UPDATE rights require DBA review.', 1;
    IF IS_MEMBER('db_owner')=1 OR IS_MEMBER('db_securityadmin')=1 OR IS_MEMBER('db_ddladmin')=1
        OR IS_MEMBER('db_accessadmin')=1 OR IS_MEMBER('db_datawriter')=1
        OR HAS_PERMS_BY_NAME(DB_NAME(),'DATABASE','ALTER ANY ROLE')=1
        OR HAS_PERMS_BY_NAME(DB_NAME(),'DATABASE','ALTER ANY SCHEMA')=1
        OR HAS_PERMS_BY_NAME(DB_NAME(),'DATABASE','CONTROL')=1 OR HAS_PERMS_BY_NAME(DB_NAME(),'DATABASE','ALTER ANY USER')=1
        OR HAS_PERMS_BY_NAME(DB_NAME(),'DATABASE','CREATE TABLE')=1
        THROW 50009, 'An administrative database permission is present; use a dedicated read account.', 1;
    REVERT;
    SET @Impersonated = 0;
'''
    footer += '''    COMMIT TRANSACTION;
    SELECT N'READ_GRANTS_VERIFIED' AS Result, COUNT(*) AS ScopedTables,
        N'vzljot_operations_read + vzljot_operations_discovery' AS Accounts FROM @Scope;
END TRY
BEGIN CATCH
    IF XACT_STATE() <> 0 ROLLBACK TRANSACTION;
    IF @Impersonated = 1 REVERT;
    THROW;
END CATCH;
GO
'''
    return header + body + footer, {'tables': len(rows), 'telemetryTables': len(TELEMETRY),
                                   'selectedColumnsPerAccount': sum(len(allowed) for _, allowed, _ in rows),
                                   'columnContractSha256': contract}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('schema', type=Path)
    parser.add_argument('--output', required=True, type=Path)
    args = parser.parse_args()
    if args.output.exists():
        raise SystemExit('Use a new output file; review handoffs are not overwritten')
    sql, summary = generate(json.loads(args.schema.read_text()))
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(sql, encoding='utf-8-sig')
    print(json.dumps(summary))


if __name__ == '__main__':
    main()
