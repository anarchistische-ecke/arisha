SELECT TOP (501)
    CONVERT(bit, settings.is_read_committed_snapshot_on) AS ReadCommittedSnapshot,
    link.Id AS AttachmentId,
    link.NodeId AS AttachmentNodeId,
    CONVERT(bit, CASE WHEN EXISTS (
        SELECT 1 FROM dbo.MeasureScheme scheme WHERE scheme.NodeEquipId = link.Id
    ) THEN 1 ELSE 0 END) AS SchemeReference,
    CONVERT(bit, CASE WHEN EXISTS (
        SELECT 1 FROM dbo.MeasureSchemeParam parameter WHERE parameter.NodeEquipId = link.Id
    ) THEN 1 ELSE 0 END) AS ParameterReference,
    CONVERT(bit, CASE WHEN EXISTS (
        SELECT 1 FROM dbo.MeasureScheme scheme WHERE scheme.NodeEquipId = link.Id AND scheme.NodeId <> link.NodeId
    ) THEN 1 ELSE 0 END) AS InconsistentSchemeNode,
    CONVERT(bit, CASE WHEN device.Id IS NOT NULL AND destination.Id IS NOT NULL THEN 1 ELSE 0 END) AS TargetExists
FROM sys.databases settings
LEFT JOIN dbo.Node destination ON destination.Id = ?
LEFT JOIN dbo.Equip device ON device.Id = ?
LEFT JOIN dbo.NodeEquip link ON link.EquipId = device.Id AND destination.Id IS NOT NULL
WHERE settings.database_id = DB_ID()
ORDER BY link.Id
