-- Eight ordinary rowsets, in the order documented by the collector.
-- Explicit operational columns only; never select vendor credentials.
SELECT Id,Name,AddressId FROM dbo.Address ORDER BY Id;
SELECT Id,Name,AddressId FROM dbo.Node ORDER BY Id;
SELECT Id,Name,SerialNumber,EquipTypeId FROM dbo.Equip ORDER BY Id;
SELECT Id,NodeId,EquipId FROM dbo.NodeEquip ORDER BY Id;
SELECT Id,Name,NodeId,NodeEquipId,SchemeId,TimeStart,TimeEnd FROM dbo.MeasureScheme ORDER BY Id;
SELECT Id,Name,Guid FROM dbo.Scheme ORDER BY Id;
SELECT Id,Name,Guid FROM dbo.EquipType ORDER BY Id;
SELECT EquipID,SchemeMeasure,EquipTypeActual,SchemeMeasureActual,SerialNumber FROM dbo.EquipTGK01 ORDER BY EquipID;
