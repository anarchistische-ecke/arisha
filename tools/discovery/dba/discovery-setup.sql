-- Run the WHOLE file in SSMS as a DBA permitted to create logins/users/grants.
-- SQL Server 2012 compatible. Applies only to the dedicated discovery account.
-- Before FIRST use, replace the password below in SSMS with a unique strong
-- password. Keep it in your password manager; do not send it in chat or Git.
-- Existing login passwords are preserved when the script is rerun.
USE [master];
DECLARE @DiscoveryPassword nvarchar(128) = N'REPLACE_WITH_A_UNIQUE_STRONG_PASSWORD';
IF SUSER_ID(N'vzljot_operations_discovery') IS NULL
BEGIN
    IF @DiscoveryPassword = N'REPLACE_WITH_A_UNIQUE_STRONG_PASSWORD' OR LEN(@DiscoveryPassword) < 16
        THROW 50001, 'Set a unique discovery password of at least 16 characters at the top of this script.', 1;
    DECLARE @CreateLogin nvarchar(max) = N'CREATE LOGIN [vzljot_operations_discovery] WITH PASSWORD = '
        + QUOTENAME(@DiscoveryPassword, '''') + N', CHECK_POLICY = ON, DEFAULT_DATABASE = [VzljotSp];';
    EXEC sys.sp_executesql @CreateLogin;
END;
USE [VzljotSp];
SET XACT_ABORT ON;
BEGIN TRY
    BEGIN TRANSACTION;
    IF USER_ID(N'vzljot_operations_discovery') IS NULL
        CREATE USER [vzljot_operations_discovery] FOR LOGIN [vzljot_operations_discovery];
    IF NOT EXISTS (SELECT 1 FROM sys.database_principals
                   WHERE name = N'vzljot_operations_discovery'
                     AND sid = SUSER_SID(N'vzljot_operations_discovery'))
        THROW 50002, 'Existing database user is mapped to another login; DBA must review its mapping.', 1;
    GRANT CONNECT TO [vzljot_operations_discovery];
    GRANT VIEW DEFINITION TO [vzljot_operations_discovery];
    GRANT SELECT ON OBJECT::dbo.Address (Id, Name, AddressId) TO [vzljot_operations_discovery];
    GRANT SELECT ON OBJECT::dbo.Node (Id, Name, AddressId) TO [vzljot_operations_discovery];
    GRANT SELECT ON OBJECT::dbo.Equip (Id, Name, SerialNumber, EquipTypeId) TO [vzljot_operations_discovery];
    GRANT SELECT ON OBJECT::dbo.NodeEquip (Id, NodeId, EquipId) TO [vzljot_operations_discovery];
    GRANT SELECT ON OBJECT::dbo.MeasureScheme (Id, Name, NodeId, NodeEquipId, SchemeId, TimeStart, TimeEnd) TO [vzljot_operations_discovery];
    GRANT SELECT ON OBJECT::dbo.Scheme (Id, Name, Guid) TO [vzljot_operations_discovery];
    GRANT SELECT ON OBJECT::dbo.EquipType (Id, Name, Guid) TO [vzljot_operations_discovery];
    GRANT SELECT ON OBJECT::dbo.EquipTGK01 (ID, EquipID, SchemeMeasure, EquipTypeActual, SchemeMeasureActual, SerialNumber) TO [vzljot_operations_discovery];
    GRANT SELECT ON OBJECT::dbo.TableField (TableId, Name, MeasureUnit) TO [vzljot_operations_discovery];
    GRANT SELECT ON OBJECT::dbo.MeasureUnit (Id, Name, MeasureUnitGroupId) TO [vzljot_operations_discovery];
    GRANT SELECT ON OBJECT::dbo.MeasureUnitGroup (Id, Name) TO [vzljot_operations_discovery];
    COMMIT TRANSACTION;
END TRY
BEGIN CATCH
    IF XACT_STATE() <> 0 ROLLBACK TRANSACTION;
    THROW;
END CATCH;
-- Verification: one mapped discovery principal; no server-wide/admin role added.
SELECT name AS discovery_user, type_desc
FROM sys.database_principals WHERE name = N'vzljot_operations_discovery';
