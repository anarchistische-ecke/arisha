-- Effective column SELECT for the collecting principal only. Does not grant permissions.
SELECT s.name AS schemaName,t.name AS tableName,c.name AS columnName,
 HAS_PERMS_BY_NAME(QUOTENAME(s.name)+'.'+QUOTENAME(t.name),'OBJECT','SELECT',c.name,'COLUMN') AS canSelect,
 HAS_PERMS_BY_NAME(QUOTENAME(s.name)+'.'+QUOTENAME(t.name),'OBJECT','UPDATE') AS canUpdateObject,
 HAS_PERMS_BY_NAME(QUOTENAME(s.name)+'.'+QUOTENAME(t.name),'OBJECT','DELETE') AS canDeleteObject
FROM sys.tables t JOIN sys.schemas s ON s.schema_id=t.schema_id
JOIN sys.columns c ON c.object_id=t.object_id
WHERE s.name='dbo' AND (t.name IN ('Address','Node','Equip','NodeEquip','MeasureScheme','Scheme','EquipType','EquipTGK01','TableField','MeasureUnit','MeasureUnitGroup')
 OR t.name LIKE 'Table[_]%[_]Present[_]Hour')
ORDER BY s.name,t.name,c.column_id FOR JSON PATH,INCLUDE_NULL_VALUES;
