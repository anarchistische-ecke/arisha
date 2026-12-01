-- Read-only observation for one approved device before or after a supported client edit.
-- Supply the approved internal Equip ID. Keep the result with private DBA evidence.
SET NOCOUNT ON;
SET LOCK_TIMEOUT 3000;
DECLARE @DeviceId int = NULL;
IF @DeviceId IS NULL OR @DeviceId < 1
    THROW 51030, 'Supply an approved Equip ID before running this observation.', 1;
IF SERVERPROPERTY('ServerName') IS NULL
    THROW 51032, 'Expected a SQL Server identity.', 1;

DECLARE @Observation nvarchar(max) = (
    SELECT SYSUTCDATETIME() AT TIME ZONE 'UTC' AS observedAtUtc,
        LOWER(CONVERT(varchar(64), HASHBYTES('SHA2_256',
            CONCAT(CONVERT(nvarchar(128), SERVERPROPERTY('ServerName')), NCHAR(31), DB_NAME())), 2))
            AS sourceIdentitySha256,
        CONVERT(nvarchar(128), SERVERPROPERTY('ProductVersion')) AS sqlServerVersion,
        d.compatibility_level AS compatibilityLevel,
        d.is_read_committed_snapshot_on AS readCommittedSnapshot,
        e.Id AS equipmentId, e.RowVersion AS rowVersion,
        e.TimeLastChecking AS lastVerification, e.TimeNextChecking AS nextVerification,
        e.TimeLastEditUtc AS lastEditedAtUtc, e.UserIdLastEdit AS lastEditedBy,
        marker.Operation AS markerOperation, CONVERT(nvarchar(128), marker.SessionId) AS markerSession,
        marker.[Time] AS markerServerTime
    FROM dbo.Equip e
    JOIN sys.databases d ON d.database_id = DB_ID()
    LEFT JOIN dbo.SystemDataEvent marker ON marker.TableId = N'Equip' AND marker.ObjectId = e.Id
    WHERE e.Id = @DeviceId
    FOR JSON PATH, INCLUDE_NULL_VALUES, WITHOUT_ARRAY_WRAPPER
);
IF ISNULL(ISJSON(@Observation), 0) <> 1
    THROW 51031, 'Expected exactly one approved equipment row.', 1;
SELECT @Observation;
