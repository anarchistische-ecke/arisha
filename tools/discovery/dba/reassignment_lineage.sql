-- Install in master with SQLCMD -b. Substitute reviewed SQL-escaped literal contents.
-- Sign the procedure with a certificate whose login has VIEW ANY DATABASE.
-- Grant app logins EXECUTE on this procedure. Sign again after any change.
USE [master];
GO
CREATE OR ALTER PROCEDURE dbo.AssertArishaReassignmentLineage
    @source_name sysname, @ledger_name sysname, @source_fork uniqueidentifier, @ledger_fork uniqueidentifier,
    @absence_qualified bit = NULL OUTPUT
AS
BEGIN
    SET NOCOUNT ON;
    IF @source_name IS NULL OR @ledger_name IS NULL
        OR @source_name COLLATE Latin1_General_100_BIN2 <> N'$(SourceDatabase)'
        OR @ledger_name COLLATE Latin1_General_100_BIN2 <> N'$(LedgerDatabase)'
        OR @source_fork IS NULL OR @ledger_fork IS NULL OR @source_fork = @ledger_fork
        THROW 51049, 'Expected distinct reassignment recovery fork IDs.', 1;

    SET @absence_qualified = 0;
    IF (
        SELECT COUNT(*)
        FROM sys.databases d
        JOIN sys.database_recovery_status r ON r.database_id = d.database_id
        WHERE d.database_id > 4 AND d.state = 0 AND d.delayed_durability = 0
          AND CONVERT(nvarchar(16), DATABASEPROPERTYEX(d.name, 'Updateability')) = N'READ_WRITE'
          AND (
              (d.name COLLATE Latin1_General_100_BIN2 = N'$(SourceDatabase)' AND r.recovery_fork_guid = @source_fork)
              OR (d.name COLLATE Latin1_General_100_BIN2 = N'$(LedgerDatabase)' AND r.recovery_fork_guid = @ledger_fork)
          )
    ) <> 2
        THROW 51049, 'Reassignment database lineage or durability differs from its approval.', 1;

    IF CONVERT(int, SERVERPROPERTY('IsHadrEnabled')) = 0
        AND CONVERT(int, SERVERPROPERTY('IsClustered')) = 0
        AND (
            SELECT COUNT(*) FROM sys.databases d
            JOIN sys.database_mirroring m ON d.database_id=m.database_id
            WHERE d.database_id IN (DB_ID(@source_name),DB_ID(@ledger_name))
              AND d.group_database_id IS NULL AND m.mirroring_guid IS NULL
        ) = 2
        SET @absence_qualified = 1;
END;
GO
