#!/usr/bin/env python3
"""Hard-stop a loopback-free SQL Server fixture and inspect retained attempt evidence."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import secrets
import subprocess
import time
from contextlib import contextmanager

from reassignment_recovery_capture import EVENT_FILE, SESSION_OPTIONS, read_capture, start_capture
from run_verification_rehearsal import IMAGE, SQLCMD, docker, read_json, require, sql

DATABASE = 'ArishaRestartProbe'
READER = 'arisha_restart_reader'
MARKERS = {name: f'0xA722{number:028X}' for number, name in enumerate(
    ('flushedCommit', 'flushedRollback', 'unflushedCommit', 'interrupted'), 1)}
PROCEDURE = Path(__file__).with_name('dba')/'reassignment_recovery_outcome.sql'


def is_terminal(record, outcome):
    return (isinstance(record, dict) and record.get('outcome') == outcome
            and isinstance(record.get('recordSha256'), str)
            and re.fullmatch('[a-f0-9]{64}', record['recordSha256']) is not None)


def validate(evidence):
    before = evidence.get('before')
    after = evidence.get('after')
    if (evidence.get('crashExitCode') != 137 or evidence.get('engineBootChanged') is not True
            or evidence.get('sessionRestarted') is not True
            or evidence.get('durableRowsBeforeCrash') != [1, 3]
            or evidence.get('durableRowsAfterRestart') != [1, 3]
            or not isinstance(before, dict) or before.keys() != {'flushedCommit', 'flushedRollback'}
            or not isinstance(after, dict) or after.keys() != MARKERS.keys()):
        raise ValueError('Incomplete SQL restart or attachment readback evidence')
    if (not is_terminal(before['flushedCommit'], 'COMMIT') or not is_terminal(before['flushedRollback'], 'ROLLBACK')
            or any(after[name] != value for name, value in before.items())):
        raise ValueError('Flushed outcomes did not retain their exact evidence across restart')
    for name, outcome in (('unflushedCommit', 'COMMIT'), ('interrupted', 'ROLLBACK')):
        if after[name] is not None and not is_terminal(after[name], outcome):
            raise ValueError(f'Unexpected outcome for {name}')


@contextmanager
def fixture():
    name = 'arisha-reassign-restart-' + secrets.token_hex(6)
    password = secrets.token_hex(24) + 'aA7!'
    require(docker('create', '--name', name, '--network', 'none', '--platform', 'linux/amd64',
                   '--memory', '4g', '-e', 'ACCEPT_EULA=Y', '-e', 'MSSQL_PID=Developer',
                   '-e', 'MSSQL_MEMORY_LIMIT_MB=1600', '-e', 'MSSQL_SA_PASSWORD', IMAGE,
                   env=dict(os.environ, MSSQL_SA_PASSWORD=password)), 'Cannot create restart fixture')
    try:
        inspected = json.loads(require(docker('inspect', name), 'Cannot verify restart fixture'))[0]
        if (inspected['HostConfig']['NetworkMode'] != 'none' or inspected['HostConfig']['PortBindings']
                or inspected['Mounts'] or inspected['Name'] != '/' + name):
            raise ValueError('Restart fixture has unexpected networking or mounts')
        require(docker('start', name), 'Cannot start restart fixture')
        yield name
    finally:
        docker('rm', '-f', '-v', name)


def wait_ready(name, database, output):
    end = time.monotonic() + 85
    while sql(name, database, 'SELECT 1;').returncode:
        if time.monotonic() >= end:
            result = docker('logs', name, '--tail', '100')
            (output/'startup.log').write_text(result.stdout + result.stderr)
            raise RuntimeError('Restart fixture did not become ready')
        time.sleep(1)


def install_reader(execute):
    password = secrets.token_hex(24) + 'aA7!'
    certificate_password = secrets.token_hex(24) + 'aA7!'
    execute('master', f"""
CREATE LOGIN [{READER}] WITH PASSWORD='{password}';
CREATE USER [{READER}] FOR LOGIN [{READER}];
CREATE CERTIFICATE ArishaRestartCertificate ENCRYPTION BY PASSWORD='{certificate_password}' WITH SUBJECT='Disposable restart probe';
CREATE LOGIN ArishaRestartCertificateLogin FROM CERTIFICATE ArishaRestartCertificate;
GRANT VIEW SERVER PERFORMANCE STATE TO ArishaRestartCertificateLogin;
""", 'reader', retain_failure=False)
    rendered = PROCEDURE.read_text()
    for key, value in {'SourceDatabase': DATABASE, 'WriterLogin': 'sa', 'EventFilePattern': EVENT_FILE+'*.xel'}.items():
        rendered = rendered.replace('$(' + key + ')', value)
    execute('master', rendered, 'procedure')
    execute('master', f"""
ADD SIGNATURE TO OBJECT::dbo.ArishaReassignmentOutcome BY CERTIFICATE ArishaRestartCertificate
WITH PASSWORD='{certificate_password}';
GRANT EXECUTE ON dbo.ArishaReassignmentOutcome TO [{READER}];
""", 'signature', retain_failure=False)


def rehearse(output):
    with fixture() as name:
        wait_ready(name, 'master', output)

        def query(database, statement):
            return sql(name, database, SESSION_OPTIONS + statement)

        def execute(database, statement, label, *, retain_failure=True):
            log = output/(label + '.log') if retain_failure else None
            return require(query(database, statement), f'{label} failed', log).strip()

        def boot():
            return int(execute('master', """
SELECT DATEDIFF_BIG(ms, '20000101', sqlserver_start_time) FROM sys.dm_os_sys_info;
""", 'engine-start'))

        def outcome(transaction_id, marker):
            rows = read_json(query('master', f"""
EXECUTE AS LOGIN = '{READER}';
DECLARE @rows TABLE (outcome varchar(16), recordSha256 varchar(64));
INSERT @rows EXEC dbo.ArishaReassignmentOutcome {transaction_id},{marker};
SELECT COALESCE((SELECT outcome,recordSha256 FROM @rows FOR JSON PATH), N'[]');
REVERT;
"""), 'signed-outcome', output)
            if len(rows) > 1:
                raise ValueError('Unexpected duplicate signed outcomes in a restart fixture')
            return rows[0] if rows else None

        def transact(case, row, finish):
            return int(execute(DATABASE, f"""
SET CONTEXT_INFO {MARKERS[case]};
BEGIN TRANSACTION;
INSERT dbo.NodeEquip VALUES ({row});
SELECT CURRENT_TRANSACTION_ID();
{finish} TRANSACTION;
""", case))

        def durable_rows():
            rows = execute(DATABASE, """
SET LOCK_TIMEOUT 3000;
SELECT id FROM dbo.NodeEquip ORDER BY id;
""", 'readback')
            return [int(row) for row in rows.split()]

        before_boot = boot()
        execute('master', f'CREATE DATABASE [{DATABASE}];', 'create-database')
        execute('master', f'ALTER DATABASE [{DATABASE}] SET DELAYED_DURABILITY=DISABLED;', 'durability')
        execute(DATABASE, 'CREATE TABLE dbo.NodeEquip (id int NOT NULL PRIMARY KEY);', 'create-table')
        database_id = int(execute(DATABASE, 'SELECT DB_ID();', 'database-id'))
        install_reader(execute)
        start_capture(name, database_id, 'sa', output, restart_probe=True)
        tx_ids = {
            'flushedCommit': transact('flushedCommit', 1, 'COMMIT'),
            'flushedRollback': transact('flushedRollback', 2, 'ROLLBACK'),
        }
        health, _ = read_capture(name, output)
        if health['droppedEventCount'] or health['droppedBufferCount'] or health['bytesWritten'] <= 0:
            raise ValueError('Flushed evidence capture did not report healthy buffers')
        before = {case: outcome(tx, MARKERS[case]) for case, tx in tx_ids.items()}
        tx_ids['unflushedCommit'] = transact('unflushedCommit', 3, 'COMMIT')
        before_rows = durable_rows()

        command = [
            'docker', 'exec', name, 'sh', '-c', SQLCMD, 'sqlcmd',
            '-S', 'tcp:127.0.0.1,1433', '-U', 'sa', '-C', '-b', '-d', DATABASE, '-t', '120',
            '-Q', f"""
SET CONTEXT_INFO {MARKERS['interrupted']};
BEGIN TRANSACTION;
INSERT dbo.NodeEquip VALUES (4);
WAITFOR DELAY '00:01:30';
ROLLBACK TRANSACTION;
""",
        ]
        with (output/'interrupted-client.log').open('w') as client_log, subprocess.Popen(
                command, stdout=client_log, stderr=subprocess.STDOUT, text=True) as interrupted:
            try:
                end = time.monotonic() + 20
                while interrupted.poll() is None and time.monotonic() < end:
                    tx = execute('master', f"""
SELECT r.transaction_id
FROM sys.dm_exec_requests r
JOIN sys.dm_tran_database_transactions d ON d.transaction_id=r.transaction_id AND d.database_id={database_id}
CROSS APPLY sys.dm_exec_sql_text(r.sql_handle) source
WHERE r.session_id<>@@SPID AND r.wait_type=N'WAITFOR'
  AND CHARINDEX(N'{MARKERS['interrupted']}',source.text)>0
  AND d.database_transaction_log_record_count > 0;
""", 'live-transaction')
                    if tx:
                        tx_ids['interrupted'] = int(tx.split()[0])
                        break
                    time.sleep(.1)
                if 'interrupted' not in tx_ids:
                    raise RuntimeError('No tagged write transaction was active at the crash boundary')
                require(docker('kill', '--signal', 'KILL', name), 'Cannot hard-stop disposable SQL Server')
            finally:
                if interrupted.poll() is None:
                    interrupted.kill()

        crash_exit_code = int(require(docker('inspect', '--format', '{{.State.ExitCode}}', name),
                                      'Cannot confirm hard-stop exit status'))
        require(docker('start', name), 'Cannot restart disposable SQL Server')
        wait_ready(name, DATABASE, output)
        after_boot = boot()
        active = execute('master', """
SELECT COUNT(*) FROM sys.dm_xe_sessions WHERE name='arisha_recovery_probe';
""", 'startup-state')
        after = {case: outcome(tx, MARKERS[case]) for case, tx in tx_ids.items()}
        evidence = {
            'engineBootChanged': after_boot > before_boot, 'sessionRestarted': active == '1',
            'crashExitCode': crash_exit_code, 'engineBootBeforeMs': before_boot, 'engineBootAfterMs': after_boot,
            'flushedCaptureHealth': health,
            'durableRowsBeforeCrash': before_rows, 'durableRowsAfterRestart': durable_rows(),
            'before': before, 'after': after, 'sqlServerImage': IMAGE,
            'procedureSha256': hashlib.sha256(PROCEDURE.read_bytes()).hexdigest(),
            'scenario': 'DISPOSABLE_SQL_SERVER_SIGKILL_WITH_INFINITE_XE_DISPATCH',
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
