-- Metadata only. Retain the output privately; this is not a DDL recreation script.
SET NOCOUNT ON;
IF DB_NAME() <> N'VzljotDiscovery' OR DATABASEPROPERTYEX(DB_NAME(), 'Updateability') <> 'READ_ONLY'
    THROW 50000, 'Expected isolated read-only VzljotDiscovery database.', 1;
SELECT s.name AS schemaName,t.name AS tableName,c.column_id,c.name AS columnName,
 ty.name AS typeName,c.max_length,c.precision,c.scale,c.is_nullable,c.is_identity,
 dc.definition AS defaultDefinition,cc.definition AS computedDefinition
FROM sys.tables t JOIN sys.schemas s ON s.schema_id=t.schema_id
JOIN sys.columns c ON c.object_id=t.object_id JOIN sys.types ty ON ty.user_type_id=c.user_type_id
LEFT JOIN sys.default_constraints dc ON dc.object_id=c.default_object_id
LEFT JOIN sys.computed_columns cc ON cc.object_id=c.object_id AND cc.column_id=c.column_id
WHERE t.is_ms_shipped=0 ORDER BY s.name,t.name,c.column_id FOR JSON PATH;
SELECT OBJECT_SCHEMA_NAME(i.object_id) AS schemaName,OBJECT_NAME(i.object_id) AS tableName,
 i.name,i.type_desc,i.is_unique,i.is_primary_key,i.is_unique_constraint,i.filter_definition,
 ic.key_ordinal,ic.index_column_id,ic.is_descending_key,ic.is_included_column,COL_NAME(ic.object_id,ic.column_id) AS columnName
FROM sys.indexes i JOIN sys.index_columns ic ON ic.object_id=i.object_id AND ic.index_id=i.index_id
JOIN sys.tables t ON t.object_id=i.object_id WHERE t.is_ms_shipped=0
ORDER BY schemaName,tableName,i.name,ic.index_column_id FOR JSON PATH;
SELECT fk.name,OBJECT_NAME(fk.parent_object_id) AS parentTable,COL_NAME(fc.parent_object_id,fc.parent_column_id) AS parentColumn,
 OBJECT_NAME(fk.referenced_object_id) AS referencedTable,COL_NAME(fc.referenced_object_id,fc.referenced_column_id) AS referencedColumn,
 fk.delete_referential_action_desc,fk.update_referential_action_desc,fk.is_disabled,fk.is_not_trusted
FROM sys.foreign_keys fk JOIN sys.foreign_key_columns fc ON fc.constraint_object_id=fk.object_id
ORDER BY fk.name,fc.constraint_column_id FOR JSON PATH;
SELECT s.name AS schemaName,o.name,o.type_desc,m.definition
FROM sys.objects o JOIN sys.schemas s ON s.schema_id=o.schema_id
LEFT JOIN sys.sql_modules m ON m.object_id=o.object_id
WHERE o.is_ms_shipped=0 AND o.type IN ('TR','P','V','FN','IF','TF')
ORDER BY s.name,o.type,o.name FOR JSON PATH;
