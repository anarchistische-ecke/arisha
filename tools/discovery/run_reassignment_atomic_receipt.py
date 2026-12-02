#!/usr/bin/env python3
"""Rehearse atomic reassignment receipts in two databases on a disposable SQL Server."""
import argparse
import json
from pathlib import Path
import secrets
import subprocess
import time

from reassignment_recovery_capture import SESSION_OPTIONS
from run_reassignment_recovery_restart import fixture, wait_ready
from run_verification_rehearsal import IMAGE, SQLCMD, docker, read_json, require, sql

SOURCE = 'ArishaReceiptSource'
LEDGER = 'ArishaReceiptLedger'
WRITER = 'arisha_receipt_writer'
READER = 'arisha_receipt_reader'
ATTEMPTS = {name: f'a7010000-0000-0000-0000-{number:012x}' for number, name in enumerate(
    ('committed', 'rolledBack', 'interrupted'), 1)}


def validate(evidence):
    absent = {'state': 'ABSENT', 'linkId': None}
    before = {'committed': {'state': 'COMMITTED', 'linkId': 101}, 'rolledBack': absent}
    expected = {
        'crashExitCode': 137,
        'whileActive': {'state': 'IN_FLIGHT', 'linkId': None},
        'before': before,
        'after': dict(before, interrupted=absent),
        'sourceLinksAfter': [101, 902, 903],
        'receiptLinksAfter': [101],
        'restrictions': {'readerWriteDenied': True, 'writerReadDenied': True},
    }
    if (evidence.get('engineBootChanged') is not True or evidence.get('unfencedWriteDenied') is not True
            or any(evidence.get(key) != value for key, value in expected.items())):
        raise ValueError('Atomic receipt, settlement, restart or permission evidence differs')


def provision(execute):
    # Only the disposable server uses these generated logins.
    execute('master', f"""
CREATE LOGIN [{WRITER}] WITH PASSWORD='{secrets.token_hex(24)}aA7!';
CREATE LOGIN [{READER}] WITH PASSWORD='{secrets.token_hex(24)}aA7!';
""", 'logins', retain_failure=False)
    for database in (SOURCE, LEDGER):
        execute('master', f'CREATE DATABASE [{database}];', 'database')
        execute('master', f'ALTER DATABASE [{database}] SET DELAYED_DURABILITY=DISABLED;', 'durability')
    execute(SOURCE, f"""
CREATE TABLE dbo.NodeEquip (Id int PRIMARY KEY, NodeId int NOT NULL, EquipId int NOT NULL);
INSERT dbo.NodeEquip VALUES (901,301,1001), (902,302,1002), (903,303,1003);
CREATE USER [{WRITER}] FOR LOGIN [{WRITER}];
GRANT INSERT, DELETE ON dbo.NodeEquip TO [{WRITER}];
GRANT SELECT ON dbo.NodeEquip (Id) TO [{WRITER}];
""", 'source')
    execute(LEDGER, f"""
CREATE TABLE dbo.AttemptReceipt (AttemptId uniqueidentifier PRIMARY KEY, LinkId int NOT NULL CHECK(LinkId>0));
CREATE USER [{WRITER}] FOR LOGIN [{WRITER}];
CREATE USER [{READER}] FOR LOGIN [{READER}];
GO
CREATE PROCEDURE dbo.FenceAttempt @attempt uniqueidentifier
AS
BEGIN
    SET NOCOUNT ON;
    IF @attempt IS NULL OR @@TRANCOUNT <> 1 OR XACT_STATE() <> 1
        THROW 51040, 'Expected one active writer transaction.', 1;
    DECLARE @resource nvarchar(64) = CONCAT(N'ArishaReceipt:', CONVERT(nvarchar(36), @attempt));
    DECLARE @lock int;
    EXEC @lock=sys.sp_getapplock @Resource=@resource, @LockMode='Exclusive',
        @LockOwner='Transaction', @LockTimeout=0, @DbPrincipal='public';
    IF @lock < 0 THROW 51041, 'Could not fence the writer attempt.', 1;
END;
GO
CREATE PROCEDURE dbo.StoreReceipt @attempt uniqueidentifier, @link int
AS
BEGIN
    SET NOCOUNT ON;
    DECLARE @resource nvarchar(64) = CONCAT(N'ArishaReceipt:', CONVERT(nvarchar(36), @attempt));
    IF @attempt IS NULL OR @@TRANCOUNT <> 1 OR XACT_STATE() <> 1
        OR ISNULL(APPLOCK_MODE('public', @resource, 'Transaction'),'NoLock') <> 'Exclusive'
        THROW 51042, 'Expected the active attempt fence.', 1;
    INSERT dbo.AttemptReceipt (AttemptId, LinkId) VALUES (@attempt, @link);
END;
GO
CREATE PROCEDURE dbo.ObserveReceipt @attempt uniqueidentifier
AS
BEGIN
    SET NOCOUNT ON;
    IF @attempt IS NULL OR @@TRANCOUNT <> 0
        THROW 51043, 'Expected a standalone reader request.', 1;
    DECLARE @resource nvarchar(64) = CONCAT(N'ArishaReceipt:', CONVERT(nvarchar(36), @attempt));
    DECLARE @lock int, @link int;
    BEGIN TRY
        BEGIN TRANSACTION;
        EXEC @lock=sys.sp_getapplock @Resource=@resource, @LockMode='Exclusive',
            @LockOwner='Transaction', @LockTimeout=0, @DbPrincipal='public';
        IF @lock = -1
        BEGIN
            ROLLBACK TRANSACTION;
            SELECT 'IN_FLIGHT' AS state, CAST(NULL AS int) AS linkId
            FOR JSON PATH, INCLUDE_NULL_VALUES, WITHOUT_ARRAY_WRAPPER;
            RETURN;
        END;
        IF @lock < 0 THROW 51044, 'Could not prove the attempt settled.', 1;
        SELECT @link=LinkId FROM dbo.AttemptReceipt WHERE AttemptId=@attempt;
        COMMIT TRANSACTION;
        SELECT IIF(@link IS NULL,'ABSENT','COMMITTED') AS state, @link AS linkId
        FOR JSON PATH, INCLUDE_NULL_VALUES, WITHOUT_ARRAY_WRAPPER;
    END TRY
    BEGIN CATCH
        IF @@TRANCOUNT > 0 ROLLBACK TRANSACTION;
        THROW;
    END CATCH;
END;
GO
GRANT EXECUTE ON dbo.FenceAttempt TO [{WRITER}];
GRANT EXECUTE ON dbo.StoreReceipt TO [{WRITER}];
GRANT EXECUTE ON dbo.ObserveReceipt TO [{READER}];
""", 'ledger')


def write_sequence(case, link, finish):
    previous_link = link + 800
    device = link + 900
    return f"""
EXECUTE AS LOGIN='{WRITER}';
SET XACT_ABORT ON;
BEGIN TRANSACTION;
EXEC [{LEDGER}].dbo.FenceAttempt '{ATTEMPTS[case]}';
INSERT dbo.NodeEquip VALUES ({link}, 201, {device});
DELETE dbo.NodeEquip WHERE Id={previous_link};
IF @@ROWCOUNT<>1 THROW 51045, 'Expected one superseded fixture attachment.', 1;
EXEC [{LEDGER}].dbo.StoreReceipt '{ATTEMPTS[case]}', {link};
{finish}
REVERT;
"""


def rehearse(output):
    with fixture() as name:
        wait_ready(name, 'master', output)

        def query(database, statement):
            return sql(name, database, SESSION_OPTIONS + statement)

        def execute(database, statement, label, *, retain_failure=True):
            log = output/(label + '.log') if retain_failure else None
            return require(query(database, statement), label + ' failed', log).strip()

        def observe(case):
            return read_json(query(LEDGER, f"""
EXECUTE AS LOGIN='{READER}';
EXEC dbo.ObserveReceipt '{ATTEMPTS[case]}';
REVERT;
"""), 'receipt', output)

        def boot():
            return int(execute('master', """
SELECT DATEDIFF_BIG(ms,'20000101',sqlserver_start_time) FROM sys.dm_os_sys_info;
""", 'engine-start'))

        def denied(login, statement):
            return execute(LEDGER, f"""
EXECUTE AS LOGIN='{login}';
BEGIN TRY
    EXEC(N'{statement}');
END TRY
BEGIN CATCH
    IF ERROR_NUMBER()=229 SELECT N'DENIED';
    ELSE THROW;
END CATCH;
REVERT;
""", 'role-check').endswith('DENIED')

        provision(execute)
        restrictions = {
            'readerWriteDenied': denied(READER, 'INSERT dbo.AttemptReceipt VALUES(NEWID(),999)'),
            'writerReadDenied': denied(WRITER, 'SELECT LinkId FROM dbo.AttemptReceipt'),
        }
        unfenced = execute(LEDGER, f"""
EXECUTE AS LOGIN='{WRITER}';
BEGIN TRY
    BEGIN TRANSACTION;
    EXEC dbo.StoreReceipt '{ATTEMPTS['committed']}', 999;
    ROLLBACK TRANSACTION;
END TRY
BEGIN CATCH
    IF @@TRANCOUNT > 0 ROLLBACK TRANSACTION;
    IF ERROR_NUMBER()=51042 SELECT N'DENIED';
    ELSE THROW;
END CATCH;
REVERT;
""", 'unfenced-receipt').endswith('DENIED')
        execute(SOURCE, write_sequence('committed', 101, 'COMMIT TRANSACTION;'), 'commit')
        execute(SOURCE, write_sequence('rolledBack', 102, 'ROLLBACK TRANSACTION;'), 'rollback')
        before = {case: observe(case) for case in ('committed', 'rolledBack')}
        before_boot = boot()
        active_command = [
            'docker', 'exec', name, 'sh', '-c', SQLCMD, 'sqlcmd',
            '-S', 'tcp:127.0.0.1,1433', '-U', 'sa', '-C', '-b', '-d', SOURCE, '-t', '120',
            '-Q', write_sequence('interrupted', 103, "WAITFOR DELAY '00:01:30'; ROLLBACK TRANSACTION;"),
        ]
        with (output/'interrupted-client.log').open('w') as client_log, subprocess.Popen(
                active_command, stdout=client_log, stderr=subprocess.STDOUT, text=True) as client:
            try:
                limit = time.monotonic() + 20
                logged = ''
                while client.poll() is None and time.monotonic() < limit:
                    logged = execute('master', f"""
SELECT COUNT(DISTINCT d.database_id)
FROM sys.dm_exec_requests r
JOIN sys.dm_tran_database_transactions d ON d.transaction_id=r.transaction_id
CROSS APPLY sys.dm_exec_sql_text(r.sql_handle) batch
WHERE r.session_id<>@@SPID AND r.wait_type=N'WAITFOR'
  AND CHARINDEX(N'{ATTEMPTS['interrupted']}',batch.text)>0
  AND d.database_id IN (DB_ID(N'{SOURCE}'),DB_ID(N'{LEDGER}'))
  AND d.database_transaction_log_record_count>0;
""", 'pending-writes')
                    if logged == '2':
                        break
                    time.sleep(.1)
                if logged != '2':
                    raise RuntimeError('The interrupted request did not log writes in both databases')
                while_active = observe('interrupted')
                require(docker('kill', '--signal', 'KILL', name), 'Cannot hard-stop the atomic receipt fixture')
            finally:
                if client.poll() is None:
                    client.kill()
        crash_exit_code = int(require(docker('inspect', '--format', '{{.State.ExitCode}}', name),
                                      'Cannot confirm hard-stop status'))
        require(docker('start', name), 'Cannot restart the atomic receipt fixture')
        for database in (SOURCE, LEDGER):
            wait_ready(name, database, output)
        evidence = {
            'scenario': 'DISPOSABLE_SAME_INSTANCE_CROSS_DATABASE_RECEIPT',
            'sqlServerImage': IMAGE, 'engineBootChanged': boot() > before_boot,
            'crashExitCode': crash_exit_code, 'whileActive': while_active,
            'before': before, 'after': {case: observe(case) for case in ATTEMPTS},
            'sourceLinksAfter': [int(value) for value in execute(SOURCE,
                'SELECT Id FROM dbo.NodeEquip ORDER BY Id;', 'source-readback').split()],
            'receiptLinksAfter': [int(value) for value in execute(LEDGER,
                'SELECT LinkId FROM dbo.AttemptReceipt ORDER BY LinkId;', 'ledger-readback').split()],
            'restrictions': restrictions,
            'unfencedWriteDenied': unfenced,
        }
        (output/'evidence.json').write_text(json.dumps(evidence, indent=2) + '\n')
        validate(evidence)
        return evidence


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('output', type=Path)
    args = parser.parse_args()
    args.output.mkdir(parents=True)
    evidence = rehearse(args.output)
    print(json.dumps(evidence['after']))


if __name__ == '__main__':
    main()
