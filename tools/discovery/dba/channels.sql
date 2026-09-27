SELECT t.name AS tableName,c.column_id AS ordinal,c.name AS channel,
 ty.name AS sqlType,c.is_nullable AS nullable,tf.MeasureUnit AS unitCode,
 mu.Name AS unitLabel,mg.Name AS unitGroup
FROM sys.tables t JOIN sys.schemas s ON s.schema_id=t.schema_id
JOIN sys.columns c ON c.object_id=t.object_id JOIN sys.types ty ON ty.user_type_id=c.user_type_id
LEFT JOIN dbo.TableField tf ON tf.TableId=t.name AND tf.Name=c.name
LEFT JOIN dbo.MeasureUnit mu ON mu.Id=tf.MeasureUnit
LEFT JOIN dbo.MeasureUnitGroup mg ON mg.Id=mu.MeasureUnitGroupId
WHERE s.name='dbo' AND t.name IN
 ('Table_SPT940_Present_Hour','Table_SPT941_11_Present_Hour','Table_SPT941_20_Present_Hour',
 'Table_SPT943_Full_Present_Hour','Table_SPT944_Present_Hour','Table_VKT_7_Present_Hour',
 'Table_TV7_Present_Hour','Table_TV7M_Present_Hour','Table_TSRV_024M_Present_Hour',
 'Table_TSRV_026M_Present_Hour','Table_TSRV_043_Present_Hour')
ORDER BY t.name,c.column_id FOR JSON PATH,INCLUDE_NULL_VALUES;
