-- Run under each dedicated application login on the installed source database.
-- Use SQLCMD -b with reviewed values for the role, login, databases, epoch and forks.
SET NOCOUNT ON;
SET XACT_ABORT ON;
SET LOCK_TIMEOUT 3000;

DECLARE @role varchar(16) = '$(PreflightRole)';
DECLARE @source sysname = N'$(SourceDatabase)', @ledger sysname = N'$(LedgerDatabase)';
DECLARE @source_fork uniqueidentifier = TRY_CONVERT(uniqueidentifier, '$(SourceFork)');
DECLARE @ledger_fork uniqueidentifier = TRY_CONVERT(uniqueidentifier, '$(LedgerFork)');
DECLARE @epoch uniqueidentifier = TRY_CONVERT(uniqueidentifier, '$(LedgerEpoch)');
DECLARE @login sysname = ORIGINAL_LOGIN();
IF @role NOT IN ('WRITER','RECOVERY') OR @epoch IS NULL
    OR DB_NAME() COLLATE Latin1_General_100_BIN2 <> @source
    OR @login COLLATE Latin1_General_100_BIN2 <> N'$(ExpectedLogin)'
    OR @@TRANCOUNT <> 0 OR @source COLLATE Latin1_General_100_CI_AS = @ledger
    THROW 51050, 'Unexpected reassignment preflight identity, role or database.', 1;

DECLARE @absence bit;
EXEC master.dbo.AssertArishaReassignmentLineage @source, @ledger, @source_fork, @ledger_fork, @absence OUTPUT;
IF @absence IS NULL THROW 51051, 'Reassignment lineage result is unavailable.', 1;

DECLARE @ledger_ok bit, @writer int = CASE WHEN @role='WRITER' THEN 1 ELSE 0 END;
EXEC [$(LedgerDatabase)].sys.sp_executesql N'
SELECT @ok=CASE WHEN
    COALESCE(HAS_PERMS_BY_NAME(N''dbo.AttemptReceipt'',N''OBJECT'',N''SELECT''),0)=0
    AND COALESCE(HAS_PERMS_BY_NAME(N''dbo.AttemptReceipt'',N''OBJECT'',N''INSERT''),0)=0
    AND COALESCE(HAS_PERMS_BY_NAME(N''dbo.AttemptReceipt'',N''OBJECT'',N''UPDATE''),0)=0
    AND COALESCE(HAS_PERMS_BY_NAME(N''dbo.AttemptReceipt'',N''OBJECT'',N''DELETE''),0)=0
    AND COALESCE(HAS_PERMS_BY_NAME(N''dbo.AttemptReceipt'',N''OBJECT'',N''ALTER''),0)=0
    AND COALESCE(HAS_PERMS_BY_NAME(N''dbo.ReceiptEpoch'',N''OBJECT'',N''INSERT''),0)=0
    AND COALESCE(HAS_PERMS_BY_NAME(N''dbo.ReceiptEpoch'',N''OBJECT'',N''UPDATE''),0)=0
    AND COALESCE(HAS_PERMS_BY_NAME(N''dbo.ReceiptEpoch'',N''OBJECT'',N''DELETE''),0)=0
    AND COALESCE(HAS_PERMS_BY_NAME(N''dbo.ReceiptEpoch'',N''OBJECT'',N''ALTER''),0)=0
    AND NOT EXISTS (
        SELECT 1 FROM sys.columns c
        CROSS JOIN (VALUES (N''dbo.AttemptReceipt''),(N''dbo.ReceiptEpoch'')) t(object_name)
        WHERE c.object_id=OBJECT_ID(t.object_name)
          AND (HAS_PERMS_BY_NAME(t.object_name,N''OBJECT'',N''SELECT'',c.name,N''COLUMN'')=1
               OR HAS_PERMS_BY_NAME(t.object_name,N''OBJECT'',N''UPDATE'',c.name,N''COLUMN'')=1)
    )
    AND COALESCE(HAS_PERMS_BY_NAME(DB_NAME(),N''DATABASE'',N''CONTROL''),0)=0
    AND COALESCE(HAS_PERMS_BY_NAME(DB_NAME(),N''DATABASE'',N''ALTER''),0)=0
    AND COALESCE(HAS_PERMS_BY_NAME(N''dbo.FenceAttempt'',N''OBJECT'',N''EXECUTE''),0)=@writer
    AND COALESCE(HAS_PERMS_BY_NAME(N''dbo.StoreReceipt'',N''OBJECT'',N''EXECUTE''),0)=@writer
    AND COALESCE(HAS_PERMS_BY_NAME(N''dbo.ReadAttemptReceipt'',N''OBJECT'',N''EXECUTE''),0)=1-@writer
    THEN 1 ELSE 0 END;',
    N'@writer int,@ok bit OUTPUT', @writer=@writer, @ok=@ledger_ok OUTPUT;
IF @ledger_ok <> 1 OR @ledger_ok IS NULL
    THROW 51052, 'Receipt permissions differ from the approved role.', 1;

DECLARE @probe uniqueidentifier = NEWID();
IF @role = 'WRITER'
BEGIN
    BEGIN TRY
        BEGIN TRANSACTION;
        DECLARE @transaction_id bigint = CURRENT_TRANSACTION_ID();
        EXEC [$(LedgerDatabase)].dbo.FenceAttempt @epoch, @probe, @transaction_id;
        ROLLBACK TRANSACTION;
    END TRY
    BEGIN CATCH
        IF XACT_STATE() <> 0 ROLLBACK TRANSACTION;
        THROW;
    END CATCH;
END
ELSE
BEGIN
    IF COALESCE(HAS_PERMS_BY_NAME(N'dbo.NodeEquip',N'OBJECT',N'INSERT'),0)<>0
        OR COALESCE(HAS_PERMS_BY_NAME(N'dbo.NodeEquip',N'OBJECT',N'UPDATE'),0)<>0
        OR COALESCE(HAS_PERMS_BY_NAME(N'dbo.NodeEquip',N'OBJECT',N'DELETE'),0)<>0
        OR EXISTS (
            SELECT 1 FROM sys.fn_my_permissions(NULL,N'SERVER')
            WHERE permission_name IN (N'VIEW SERVER PERFORMANCE STATE', N'VIEW SERVER STATE', N'CONTROL SERVER')
        )
        OR EXISTS (
            SELECT 1 FROM sys.columns WHERE object_id=OBJECT_ID(N'dbo.NodeEquip')
              AND HAS_PERMS_BY_NAME(N'dbo.NodeEquip',N'OBJECT',N'UPDATE',name,N'COLUMN')=1
        )
        THROW 51053, 'Recovery login has a forbidden source permission.', 1;
    DECLARE @link_grants int;
    SELECT @link_grants=COUNT(*) FROM sys.columns
    WHERE object_id=OBJECT_ID(N'dbo.NodeEquip') AND name IN (N'Id',N'NodeId',N'EquipId')
      AND HAS_PERMS_BY_NAME(N'dbo.NodeEquip',N'OBJECT',N'SELECT',name,N'COLUMN')=1;
    IF @link_grants<>3 THROW 51054, 'Recovery login cannot read exact attachment coordinates.', 1;

    -- A random namespace tests the signed event query without reading or writing a vendor row.
    DECLARE @marker binary(16) = CONVERT(binary(16), @probe);
    DECLARE @events TABLE(outcome varchar(16), record_sha256 varchar(64));
    INSERT @events EXEC master.dbo.ArishaReassignmentOutcome 1, @marker;
    IF EXISTS (SELECT 1 FROM @events) THROW 51055, 'Unexpected event for the preflight probe.', 1;
END;

SELECT 'arisha-reassignment-installed-preflight-v1' AS format, @role AS role,
    CONVERT(nvarchar(128),SERVERPROPERTY('ServerName')) AS server,
    @source AS sourceDatabase, @ledger AS ledgerDatabase, @login AS login,
    LOWER(CONVERT(varchar(36),@source_fork)) AS sourceFork,
    LOWER(CONVERT(varchar(36),@ledger_fork)) AS ledgerFork,
    LOWER(CONVERT(varchar(36),@epoch)) AS ledgerEpoch,
    IIF(@absence=1,'SETTLED_ABSENT','UNPROVEN_ABSENT') AS absenceMode,
    CAST(1 AS bit) AS restricted
FOR JSON PATH, WITHOUT_ARRAY_WRAPPER;
