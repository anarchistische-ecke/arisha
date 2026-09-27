-- One JSON result set. VERSION values are observed SQL values, not Vzljot product versions.
SELECT DB_NAME() AS [database], CONVERT(nvarchar(128),SERVERPROPERTY('ProductVersion')) AS sqlVersion,
 CONVERT(nvarchar(128),SERVERPROPERTY('Edition')) AS sqlEdition,
 CONVERT(nvarchar(128),SERVERPROPERTY('Collation')) AS serverCollation,
 d.compatibility_level AS compatibilityLevel, d.collation_name AS databaseCollation,
 d.snapshot_isolation_state_desc AS snapshotIsolation, d.is_read_committed_snapshot_on AS readCommittedSnapshot,
 CONVERT(nvarchar(40),SYSDATETIMEOFFSET(),127) AS serverTimeWithOffset,
 CONVERT(nvarchar(40),SYSUTCDATETIME(),127) AS capturedAtUtc,
 CONVERT(bit,CASE WHEN HAS_PERMS_BY_NAME(DB_NAME(),'DATABASE','VIEW DEFINITION')=1 THEN 1 ELSE 0 END) AS metadataVisibilityComplete,
 ORIGINAL_LOGIN() AS collectorLogin, USER_NAME() AS databaseUser,
 JSON_QUERY((SELECT permission_name FROM fn_my_permissions(NULL,'DATABASE') ORDER BY permission_name FOR JSON PATH)) AS databasePermissions,
 CAST(NULL AS nvarchar(100)) AS vzljotProductVersion,
 CAST(0 AS bit) AS readAccountPermissionsVerified
FROM sys.databases d WHERE d.name=DB_NAME() FOR JSON PATH, INCLUDE_NULL_VALUES, WITHOUT_ARRAY_WRAPPER;
