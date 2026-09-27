-- Run in SSMS as a database administrator on the VZLJOT instance.
-- This changes only permissions for the dedicated application user.
-- It does not alter vendor tables or records. Scope: SPT940 temperature pilot.
USE [VzljotSp];
GO
SET XACT_ABORT ON;
BEGIN TRANSACTION;
IF USER_ID(N'vzljot_operations_read') IS NULL
    THROW 50001, 'The dedicated database user is missing.', 1;
GRANT SELECT ON OBJECT::dbo.Equip (Id, Name, SerialNumber, EquipTypeId) TO [vzljot_operations_read];
GRANT SELECT ON OBJECT::dbo.EquipType (Id, Name) TO [vzljot_operations_read];
GRANT SELECT ON OBJECT::dbo.NodeEquip (Id, NodeId, EquipId) TO [vzljot_operations_read];
GRANT SELECT ON OBJECT::dbo.Node (Id, Name, AddressId) TO [vzljot_operations_read];
GRANT SELECT ON OBJECT::dbo.Address (Id, Name, AddressId) TO [vzljot_operations_read];
GRANT SELECT ON OBJECT::dbo.Table_SPT940_Present_Hour (EquipId, TimeStamp, SourceTime, t1, t2) TO [vzljot_operations_read];
GRANT SELECT ON OBJECT::dbo.TableField (TableId, Name, MeasureUnit) TO [vzljot_operations_read];
GRANT SELECT ON OBJECT::dbo.MeasureUnit (Id, Name) TO [vzljot_operations_read];
COMMIT TRANSACTION;
GO
