#!/usr/bin/env python3
"""Rehearse atomic reassignment receipts in two databases on a disposable SQL Server."""
import argparse
import hashlib
import json
from pathlib import Path
import secrets
import subprocess
import time

from reassignment_recovery_capture import SESSION_OPTIONS
from run_reassignment_jdbc_rehearsal import LINEAGE_SQL, provision_lineage
from run_reassignment_recovery_restart import fixture, wait_ready
from run_verification_rehearsal import IMAGE, SQLCMD, docker, require, sql

SOURCE = 'ArishaReceiptSource'
LEDGER = 'ArishaReceiptLedger'
WRITER = 'arisha_receipt_writer'
READER = 'arisha_receipt_reader'
ATTEMPTS = {name: f'a7010000-0000-0000-0000-{number:012x}' for number, name in enumerate(
    ('committed', 'rolledBack', 'interrupted'), 1)}
EPOCH = '11111111-1111-1111-1111-111111111111'
COMMAND = 'abc00000-0000-0000-0000-000000000001'
CONTRACT = 'a' * 64
LEDGER_SQL = Path(__file__).with_name('dba')/'reassignment_atomic_receipt.sql'
DEVICES = dict(zip(ATTEMPTS, (1001, 1002, 1003)))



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
    script = LEDGER_SQL.read_text().replace('$(LedgerDatabase)', LEDGER).replace('$(LedgerEpoch)', EPOCH)
    execute(LEDGER, script, 'install-ledger')
    execute(LEDGER, f"""
CREATE USER [{WRITER}] FOR LOGIN [{WRITER}];
CREATE USER [{READER}] FOR LOGIN [{READER}];
GRANT EXECUTE ON dbo.FenceAttempt TO [{WRITER}];
GRANT EXECUTE ON dbo.StoreReceipt TO [{WRITER}];
GRANT EXECUTE ON dbo.ReadAttemptReceipt TO [{READER}];
""", 'ledger-grants')


def write_sequence(case, link, finish):
    previous_link = link + 800
    device = DEVICES[case]
    return f"""
EXECUTE AS LOGIN='{WRITER}';
SET XACT_ABORT ON;
BEGIN TRANSACTION;
DECLARE @tx bigint = CURRENT_TRANSACTION_ID();
EXEC [{LEDGER}].dbo.FenceAttempt '{EPOCH}', '{ATTEMPTS[case]}', @tx;
INSERT dbo.NodeEquip VALUES ({link}, 201, {device});
DELETE dbo.NodeEquip WHERE Id={previous_link};
IF @@ROWCOUNT<>1 THROW 51045, 'Expected one superseded fixture attachment.', 1;
EXEC [{LEDGER}].dbo.StoreReceipt '{EPOCH}', '{ATTEMPTS[case]}', '{COMMAND}', '{CONTRACT}', @tx, {device}, 201, {link};
SELECT @tx;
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

        def observe(case, tx, *, epoch=EPOCH, command=COMMAND, contract=CONTRACT, device=None):
            device = DEVICES[case] if device is None else device
            outcome = execute(LEDGER, f"""
EXECUTE AS LOGIN='{READER}';
BEGIN TRY
    EXEC dbo.ReadAttemptReceipt '{SOURCE}', '{LEDGER}', '{source_fork}', '{ledger_fork}', '{epoch}', '{ATTEMPTS[case]}', '{command}', '{contract}', {tx}, {device};
END TRY
BEGIN CATCH
    IF ERROR_NUMBER() IN (51046,51047,51048,51049) SELECT ERROR_NUMBER();
    ELSE THROW;
END CATCH;
REVERT;
""", 'receipt').split()
            if outcome == ['51047']:
                return {'state': 'IN_FLIGHT', 'linkId': None}
            if outcome in (['51046'], ['51048'], ['51049']):
                return {'state': 'REFUSED', 'linkId': None}
            if outcome == ['SETTLED_ABSENT', 'NULL', 'NULL']:
                return {'state': 'ABSENT', 'linkId': None}
            if len(outcome) == 3 and outcome[0] == 'COMMITTED' and outcome[2] == '201':
                return {'state': 'COMMITTED', 'linkId': int(outcome[1])}
            raise ValueError('Unexpected receipt procedure output')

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
        source_fork, ledger_fork = provision_lineage(name, output, SOURCE, LEDGER, (READER,))
        backup = '/var/opt/mssql/data/arisha-receipt-before-attempt.bak'
        execute('master', f"BACKUP DATABASE [{LEDGER}] TO DISK=N'{backup}' WITH COPY_ONLY,CHECKSUM;", 'backup')
        restrictions = {
            'readerWriteDenied': denied(READER, 'UPDATE dbo.AttemptReceipt SET SourceLinkId=999'),
            'writerReadDenied': denied(WRITER, 'SELECT SourceLinkId FROM dbo.AttemptReceipt'),
        }
        unfenced = execute(LEDGER, f"""
EXECUTE AS LOGIN='{WRITER}';
BEGIN TRY
    BEGIN TRANSACTION;
    DECLARE @tx bigint = CURRENT_TRANSACTION_ID();
    EXEC dbo.StoreReceipt '{EPOCH}', '{ATTEMPTS['committed']}', '{COMMAND}', '{CONTRACT}', @tx, 1001, 201, 999;
    ROLLBACK TRANSACTION;
END TRY
BEGIN CATCH
    IF @@TRANCOUNT > 0 ROLLBACK TRANSACTION;
    IF ERROR_NUMBER()=51044 SELECT N'DENIED';
    ELSE THROW;
END CATCH;
REVERT;
""", 'unfenced-receipt').endswith('DENIED')
        coordinates = {case: int(execute(SOURCE, write_sequence(case, link, finish), case))
                       for case, link, finish in (('committed', 101, 'COMMIT TRANSACTION;'),
                                                  ('rolledBack', 102, 'ROLLBACK TRANSACTION;'))}
        before = {case: observe(case, tx) for case, tx in coordinates.items()}
        committed = coordinates['committed']
        refused = {
            'wrongEpoch': observe('committed', committed, epoch=COMMAND)['state'] == 'REFUSED',
            'wrongCommand': observe('committed', committed, command=EPOCH)['state'] == 'REFUSED',
            'wrongContract': observe('committed', committed, contract='b' * 64)['state'] == 'REFUSED',
            'wrongTransaction': observe('committed', committed+1)['state'] == 'REFUSED',
            'wrongDevice': observe('committed', committed, device=1002)['state'] == 'REFUSED',
        }
        if not all(refused.values()):
            raise ValueError(f'The reader accepted a mismatched receipt: {refused}')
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
SELECT r.transaction_id, COUNT(DISTINCT d.database_id)
FROM sys.dm_exec_requests r
JOIN sys.dm_tran_database_transactions d ON d.transaction_id=r.transaction_id
CROSS APPLY sys.dm_exec_sql_text(r.sql_handle) batch
WHERE r.session_id<>@@SPID AND r.wait_type=N'WAITFOR'
  AND CHARINDEX(N'{ATTEMPTS['interrupted']}',batch.text)>0
  AND d.database_id IN (DB_ID(N'{SOURCE}'),DB_ID(N'{LEDGER}'))
  AND d.database_transaction_log_record_count>0
GROUP BY r.transaction_id;
""", 'pending-writes')
                    parts = logged.split()
                    if len(parts) == 2 and parts[1] == '2':
                        coordinates['interrupted'] = int(parts[0])
                        break
                    time.sleep(.1)
                if 'interrupted' not in coordinates:
                    raise RuntimeError('The interrupted request did not log writes in both databases')
                while_active = observe('interrupted', coordinates['interrupted'])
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
            'before': before, 'after': {case: observe(case, tx) for case, tx in coordinates.items()},
            'sourceLinksAfter': [int(value) for value in execute(SOURCE,
                'SELECT Id FROM dbo.NodeEquip ORDER BY Id;', 'source-readback').split()],
            'receiptLinksAfter': [int(value) for value in execute(LEDGER,
                'SELECT SourceLinkId FROM dbo.AttemptReceipt ORDER BY SourceLinkId;', 'ledger-readback').split()],
            'restrictions': restrictions,
            'unfencedWriteDenied': unfenced, 'identityMismatchesRefused': refused,
            'receiptProcedureSha256': hashlib.sha256(LEDGER_SQL.read_bytes()).hexdigest(),
            'lineageProcedureSha256': hashlib.sha256(LINEAGE_SQL.read_bytes()).hexdigest(),
            'absenceProof': 'SETTLED_ABSENT',
        }
        execute('master', f"""
ALTER DATABASE [{LEDGER}] SET SINGLE_USER WITH ROLLBACK IMMEDIATE;
RESTORE DATABASE [{LEDGER}] FROM DISK=N'{backup}' WITH REPLACE,RECOVERY,CHECKSUM;
ALTER DATABASE [{LEDGER}] SET MULTI_USER;
""", 'restore-old-ledger')
        evidence['restoredLedgerRefused'] = observe('committed', committed)['state'] == 'REFUSED'
        if not evidence['restoredLedgerRefused']:
            raise ValueError('Restored ledger yielded an absence observation')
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
