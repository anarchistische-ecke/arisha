-- Run with SQLCMD -b connected to the dedicated Arisha ledger database.
-- Supply reviewed values for LedgerDatabase and LedgerEpoch.
SET XACT_ABORT ON;
IF DB_ID() <= 4 OR DB_NAME() COLLATE Latin1_General_100_BIN2 <> N'$(LedgerDatabase)'
    THROW 51040, 'Expected the dedicated Arisha receipt database.', 1;
BEGIN TRANSACTION;

CREATE TABLE dbo.ReceiptEpoch (
    Singleton bit NOT NULL PRIMARY KEY CHECK (Singleton = 1),
    EpochId uniqueidentifier NOT NULL
);
INSERT dbo.ReceiptEpoch (Singleton, EpochId) VALUES (1, CONVERT(uniqueidentifier, '$(LedgerEpoch)'));

CREATE TABLE dbo.AttemptReceipt (
    AttemptId uniqueidentifier NOT NULL PRIMARY KEY,
    EpochId uniqueidentifier NOT NULL,
    CommandId uniqueidentifier NOT NULL,
    ContractSha256 varchar(64) COLLATE Latin1_General_100_BIN2 NOT NULL
        CHECK (DATALENGTH(ContractSha256) = 64 AND ContractSha256 NOT LIKE '%[^0-9a-f]%'),
    SourceTransactionId bigint NOT NULL CHECK (SourceTransactionId > 0),
    SourceDeviceId int NOT NULL CHECK (SourceDeviceId > 0),
    SourceNodeId int NOT NULL CHECK (SourceNodeId > 0),
    SourceLinkId int NOT NULL CHECK (SourceLinkId > 0)
);
GO
CREATE PROCEDURE dbo.FenceAttempt @epoch uniqueidentifier, @attempt uniqueidentifier, @transaction_id bigint
AS
BEGIN
    SET NOCOUNT ON;
    IF @attempt IS NULL OR @transaction_id IS NULL OR @transaction_id <= 0
        OR @@TRANCOUNT <> 1 OR XACT_STATE() <> 1 OR CURRENT_TRANSACTION_ID() <> @transaction_id
        OR NOT EXISTS (SELECT 1 FROM dbo.ReceiptEpoch WITH (HOLDLOCK) WHERE Singleton=1 AND EpochId=@epoch)
        THROW 51041, 'Expected the bound transaction and approved receipt epoch.', 1;

    DECLARE @resource nvarchar(64) = CONCAT(N'ArishaReceipt:', CONVERT(nvarchar(36), @attempt));
    DECLARE @lock int;
    EXEC @lock=sys.sp_getapplock @Resource=@resource, @LockMode='Exclusive',
        @LockOwner='Transaction', @LockTimeout=0, @DbPrincipal='public';
    IF @lock < 0 THROW 51042, 'Could not fence the writer attempt.', 1;
    IF EXISTS (SELECT 1 FROM dbo.AttemptReceipt WITH (READCOMMITTEDLOCK) WHERE AttemptId=@attempt)
        THROW 51043, 'The receipt attempt is already committed.', 1;
END;
GO
CREATE PROCEDURE dbo.StoreReceipt
    @epoch uniqueidentifier, @attempt uniqueidentifier, @command uniqueidentifier, @contract varchar(64),
    @transaction_id bigint, @device int, @node int, @link int
AS
BEGIN
    SET NOCOUNT ON;
    DECLARE @resource nvarchar(64) = CONCAT(N'ArishaReceipt:', CONVERT(nvarchar(36), @attempt));
    IF @attempt IS NULL OR @transaction_id IS NULL OR @transaction_id <= 0
        OR @@TRANCOUNT <> 1 OR XACT_STATE() <> 1 OR CURRENT_TRANSACTION_ID() <> @transaction_id
        OR ISNULL(APPLOCK_MODE('public', @resource, 'Transaction'), 'NoLock') <> 'Exclusive'
        OR NOT EXISTS (SELECT 1 FROM dbo.ReceiptEpoch WITH (HOLDLOCK) WHERE Singleton=1 AND EpochId=@epoch)
        THROW 51044, 'Expected an active attempt fence and approved receipt epoch.', 1;

    INSERT dbo.AttemptReceipt (AttemptId, EpochId, CommandId, ContractSha256, SourceTransactionId,
        SourceDeviceId, SourceNodeId, SourceLinkId)
    VALUES (@attempt, @epoch, @command, @contract, @transaction_id, @device, @node, @link);
END;
GO
COMMIT TRANSACTION;
GO
