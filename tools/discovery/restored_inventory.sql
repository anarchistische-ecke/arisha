-- Run only against the isolated restored database after setting READ_ONLY.
-- Does not read device passwords, endpoints, names, addresses or user records.
SET NOCOUNT ON;
SET LOCK_TIMEOUT 10000;
IF DB_NAME() <> N'VzljotDiscovery' OR DATABASEPROPERTYEX(DB_NAME(), 'Updateability') <> 'READ_ONLY'
    THROW 50000, 'Expected isolated read-only VzljotDiscovery database.', 1;
SELECT
 (SELECT COUNT(*) FROM sys.tables WHERE is_ms_shipped=0) AS tables,
 (SELECT COUNT(*) FROM sys.foreign_keys) AS foreignKeys,
 (SELECT COUNT(*) FROM sys.triggers WHERE is_ms_shipped=0) AS triggers,
 (SELECT COUNT(*) FROM sys.procedures WHERE is_ms_shipped=0) AS procedures,
 (SELECT COUNT(*) FROM sys.views WHERE is_ms_shipped=0) AS views,
 (SELECT COUNT(*) FROM sys.key_constraints WHERE type='PK') AS primaryKeys
FOR JSON PATH;
SELECT t.name AS tableName, SUM(p.rows) AS approximateRows
FROM sys.tables t JOIN sys.partitions p ON p.object_id=t.object_id AND p.index_id IN (0,1)
WHERE t.is_ms_shipped=0 GROUP BY t.name ORDER BY t.name FOR JSON PATH;
SELECT 'Address' AS entity, COUNT_BIG(*) AS records FROM dbo.Address
UNION ALL SELECT 'Node',COUNT_BIG(*) FROM dbo.Node
UNION ALL SELECT 'MeasureScheme',COUNT_BIG(*) FROM dbo.MeasureScheme
UNION ALL SELECT 'NodeEquip',COUNT_BIG(*) FROM dbo.NodeEquip
UNION ALL SELECT 'Equip',COUNT_BIG(*) FROM dbo.Equip
UNION ALL SELECT 'EquipType',COUNT_BIG(*) FROM dbo.EquipType
UNION ALL SELECT 'EquipTypeModification',COUNT_BIG(*) FROM dbo.EquipTypeModification
UNION ALL SELECT 'Scheme',COUNT_BIG(*) FROM dbo.Scheme;
SELECT
 (SELECT COUNT_BIG(*) FROM dbo.Equip e WHERE NOT EXISTS (SELECT 1 FROM dbo.NodeEquip ne WHERE ne.EquipId=e.Id)) AS devicesWithoutAttachment,
 (SELECT COUNT_BIG(*) FROM (SELECT EquipId FROM dbo.NodeEquip GROUP BY EquipId HAVING COUNT(*)>1) d) AS devicesWithMultipleAttachments,
 (SELECT COUNT_BIG(*) FROM (SELECT NodeId,EquipId FROM dbo.NodeEquip GROUP BY NodeId,EquipId HAVING COUNT(*)>1) d) AS duplicateAttachmentPairs,
 (SELECT COUNT_BIG(*) FROM dbo.MeasureScheme ms JOIN dbo.NodeEquip ne ON ne.Id=ms.NodeEquipId WHERE ms.NodeId<>ne.NodeId) AS crossNodeSchemeAttachments,
 (SELECT COUNT_BIG(*) FROM dbo.MeasureScheme ms WHERE ms.NodeEquipId IS NOT NULL AND NOT EXISTS (SELECT 1 FROM dbo.NodeEquip ne WHERE ne.Id=ms.NodeEquipId)) AS danglingSchemeAttachments,
 (SELECT COUNT_BIG(*) FROM dbo.Equip e JOIN dbo.EquipTypeModification m ON m.Id=e.EquipTypeModificationId WHERE m.EquipTypeId<>e.EquipTypeId) AS mismatchedDeviceModifications
FOR JSON PATH;
SELECT et.Name AS deviceType, COUNT_BIG(*) AS deviceCount FROM dbo.Equip e
JOIN dbo.EquipType et ON et.Id=e.EquipTypeId GROUP BY et.Name ORDER BY et.Name FOR JSON PATH;
