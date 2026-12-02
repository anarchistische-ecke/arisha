#!/usr/bin/env python3
"""Probe SQL Server transaction evidence on a disposable retained-restore instance."""
import argparse
import json
import os
from pathlib import Path
import secrets

from run_reassignment_jdbc_rehearsal import wait_for_restore
from run_verification_rehearsal import IMAGE, disposable_clone, docker, read_json, require, sql

DATABASE = 'ArishaRecoveryProbe'
WRITER = 'arisha_recovery_fixture'
EVENT_FILE = '/var/opt/mssql/log/arisha_recovery_probe'
SESSION_OPTIONS = 'SET NOCOUNT ON; SET QUOTED_IDENTIFIER ON;\n'
CASES = (
    ('commit', 'COMMIT TRANSACTION;'),
    ('rollback', 'ROLLBACK TRANSACTION;'),
    ('savepoint-rollback-then-commit', """
SAVE TRANSACTION probe;
INSERT dbo.SyntheticWrites VALUES (99);
ROLLBACK TRANSACTION probe;
COMMIT TRANSACTION;
"""),
    ('disconnect', ''),
    ('nested-commit-then-disconnect', 'BEGIN TRANSACTION; COMMIT TRANSACTION;'),
)


def terminal_state(records, *, transaction_id, context, database_id, principal):
    """Return a single correlated full-transaction outcome, or None."""
    context = context.lower().removeprefix('0x')
    accepted_contexts = (context, context.ljust(256, '0'))
    matches = [
        record['state']
        for record in records
        if record.get('transactionId') == transaction_id
        and (record.get('context') or '').lower().removeprefix('0x') in accepted_contexts
        and record.get('databaseId') == database_id
        and record.get('principal') == principal
        and record.get('state') in ('Commit', 'Rollback')
        and record.get('savepoint') == ''
    ]
    return matches[0] if len(matches) == 1 else None


def validate(evidence):
    outcomes = {label: case['terminalState'] for label, case in evidence['cases'].items()}
    expected = {
        'commit': 'Commit',
        'rollback': 'Rollback',
        'savepoint-rollback-then-commit': 'Commit',
        'disconnect': 'Rollback',
        'nested-commit-then-disconnect': 'Rollback',
    }
    if outcomes != expected or evidence['readback'] != [{'probeId': 1}, {'probeId': 3}]:
        raise ValueError(f'Unexpected terminal evidence or readback: {outcomes}')
    capture = evidence['capture']
    if capture['droppedEventCount'] or capture['droppedBufferCount'] or capture['bytesWritten'] <= 0:
        raise ValueError('Extended Events did not report a healthy capture')


def rehearse(output):
    with disposable_clone(output, prefix='arisha-recovery-xe') as clone:
        wait_for_restore(clone)

        def query(database, statement):
            return sql(clone, database, SESSION_OPTIONS + statement)

        def execute(database, statement, label):
            return require(query(database, statement), label + ' failed', output/(label + '.log')).strip()

        password = secrets.token_hex(24) + 'aA7!'
        require(query('master', f"CREATE LOGIN [{WRITER}] WITH PASSWORD = '{password}';"),
                'Cannot create the restricted fixture login')
        execute('master', f'CREATE DATABASE [{DATABASE}];', 'prepare')
        engine = read_json(query('master', f"""
SELECT CAST(SERVERPROPERTY('ProductVersion') AS varchar(50)) AS version,
       DB_ID(N'{DATABASE}') AS databaseId, N'{WRITER}' AS principal,
       CAST(value_in_use AS int) AS commonCriteria
FROM sys.configurations WHERE name='common criteria compliance enabled'
FOR JSON PATH, WITHOUT_ARRAY_WRAPPER;
"""), 'engine', output)
        database_id = engine['databaseId']
        execute(DATABASE, f"""
CREATE TABLE dbo.SyntheticWrites (probe_id int NOT NULL PRIMARY KEY);
CREATE USER [{WRITER}] FOR LOGIN [{WRITER}];
GRANT INSERT ON dbo.SyntheticWrites TO [{WRITER}];
""", 'synthetic-table')
        execute('master', f"""
CREATE EVENT SESSION [arisha_recovery_probe] ON SERVER
 ADD EVENT sqlserver.sql_transaction(
  ACTION(sqlserver.context_info, sqlserver.database_id, sqlserver.server_principal_name)
  WHERE ([sqlserver].[database_id]=({database_id}) AND [transaction_type]=(1)
         AND [sqlserver].[server_principal_name]=N'{WRITER}'))
 ADD TARGET package0.event_file(SET filename=N'{EVENT_FILE}.xel', max_file_size=(5), max_rollover_files=(2))
 WITH (MAX_DISPATCH_LATENCY=1 SECONDS, EVENT_RETENTION_MODE=NO_EVENT_LOSS);
ALTER EVENT SESSION [arisha_recovery_probe] ON SERVER STATE=START;
""", 'capture')

        cases = {}
        for probe_id, (label, finish) in enumerate(CASES, 1):
            context = f'0xA715{probe_id:028X}'
            statement = SESSION_OPTIONS + f"""
IF ORIGINAL_LOGIN() <> N'{WRITER}'
 OR HAS_PERMS_BY_NAME(NULL, 'SERVER', 'VIEW SERVER PERFORMANCE STATE') <> 0
    THROW 51020, 'Expected the restricted fixture writer.', 1;
SET CONTEXT_INFO {context};
BEGIN TRANSACTION;
INSERT dbo.SyntheticWrites VALUES ({probe_id});
SELECT CURRENT_TRANSACTION_ID();
{finish}
"""
            result = docker('exec', '-i', '-e', 'SQLCMDPASSWORD', clone,
                            '/opt/mssql-tools18/bin/sqlcmd', '-S', 'tcp:127.0.0.1,1433',
                            '-U', WRITER, '-C', '-b', '-l', '5', '-t', '30', '-d', DATABASE,
                            '-w', '65535', '-y', '0', input=statement, timeout=40,
                            env=dict(os.environ, SQLCMDPASSWORD=password))
            transaction_id = int(require(result, label + ' failed', output/(label + '.log')).strip())
            cases[label] = {'probeId': probe_id, 'transactionId': transaction_id, 'context': context}

        health = read_json(query('master', """
SELECT s.dropped_event_count AS droppedEventCount, s.dropped_buffer_count AS droppedBufferCount,
       t.bytes_written AS bytesWritten
FROM sys.dm_xe_sessions s JOIN sys.dm_xe_session_targets t ON t.event_session_address=s.address
WHERE s.name='arisha_recovery_probe' AND t.target_name='event_file' FOR JSON PATH, WITHOUT_ARRAY_WRAPPER;
"""), 'session-health', output)
        records = read_json(query('master', f"""
WITH events AS (
 SELECT CONVERT(xml,event_data) AS ev
 FROM sys.fn_xe_file_target_read_file('{EVENT_FILE}*.xel', NULL, NULL, NULL)
)
SELECT ev.value('(event/data[@name="transaction_id"]/value/text())[1]','bigint') AS transactionId,
 ev.value('(event/data[@name="transaction_state"]/text/text())[1]','nvarchar(16)') AS state,
 ev.value('(event/action[@name="context_info"]/value/text())[1]','nvarchar(300)') AS context,
 ev.value('(event/action[@name="server_principal_name"]/value/text())[1]','nvarchar(128)') AS principal,
 ev.value('(event/action[@name="database_id"]/value/text())[1]','int') AS databaseId,
 COALESCE(ev.value('(event/data[@name="savepoint_name"]/value/text())[1]','nvarchar(128)'),N'') AS savepoint
FROM events ORDER BY ev.value('(event/@timestamp)[1]','nvarchar(80)') FOR JSON PATH;
"""), 'events', output)
        readback = read_json(query(DATABASE, """
SELECT probe_id AS probeId FROM dbo.SyntheticWrites ORDER BY probe_id FOR JSON PATH;
"""), 'readback', output)
        for case in cases.values():
            case['terminalState'] = terminal_state(records, transaction_id=case['transactionId'],
                                                    context=case['context'], database_id=database_id,
                                                    principal=engine['principal'])
        evidence = {'disposable': True, 'image': IMAGE, 'engine': engine, 'cases': cases,
                    'capture': health, 'records': records, 'readback': readback}
        (output/'evidence.json').write_text(json.dumps(evidence, indent=2) + '\n')
        validate(evidence)
        return evidence


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('output', type=Path, help='new directory for synthetic evidence')
    args = parser.parse_args()
    args.output.mkdir(parents=True)
    evidence = rehearse(args.output)
    print(json.dumps({label: case['terminalState'] for label, case in evidence['cases'].items()}))


if __name__ == '__main__':
    main()
