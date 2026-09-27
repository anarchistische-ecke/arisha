-- Explicit operational column allowlist. Never select vendor credentials.
SELECT
 JSON_QUERY((SELECT Id,Name,AddressId FROM dbo.Address ORDER BY Id FOR JSON PATH,INCLUDE_NULL_VALUES)) AS addresses,
 JSON_QUERY((SELECT Id,Name,AddressId FROM dbo.Node ORDER BY Id FOR JSON PATH,INCLUDE_NULL_VALUES)) AS nodes,
 JSON_QUERY((SELECT Id,Name,SerialNumber,EquipTypeId FROM dbo.Equip ORDER BY Id FOR JSON PATH,INCLUDE_NULL_VALUES)) AS devices,
 JSON_QUERY((SELECT Id,NodeId,EquipId FROM dbo.NodeEquip ORDER BY Id FOR JSON PATH,INCLUDE_NULL_VALUES)) AS attachments,
 JSON_QUERY((SELECT Id,Name,NodeId,NodeEquipId,SchemeId,TimeStart,TimeEnd FROM dbo.MeasureScheme ORDER BY Id FOR JSON PATH,INCLUDE_NULL_VALUES)) AS schemes,
 JSON_QUERY((SELECT Id,Name,Guid FROM dbo.Scheme ORDER BY Id FOR JSON PATH,INCLUDE_NULL_VALUES)) AS schemeCatalog,
 JSON_QUERY((SELECT Id,Name,Guid FROM dbo.EquipType ORDER BY Id FOR JSON PATH,INCLUDE_NULL_VALUES)) AS types,
 JSON_QUERY((SELECT EquipID,SchemeMeasure,EquipTypeActual,SchemeMeasureActual,SerialNumber FROM dbo.EquipTGK01 ORDER BY EquipID FOR JSON PATH,INCLUDE_NULL_VALUES)) AS tgk01
FOR JSON PATH,INCLUDE_NULL_VALUES,WITHOUT_ARRAY_WRAPPER;
