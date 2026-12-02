#!/usr/bin/env python3
"""Probe SQL Server transaction evidence on a disposable retained-restore instance."""
import argparse
import json
import os
from pathlib import Path
import secrets

from reassignment_recovery_capture import SESSION_OPTIONS, read_capture, start_capture, terminal_state
from run_reassignment_jdbc_rehearsal import wait_for_restore
from run_verification_rehearsal import IMAGE, disposable_clone, docker, read_json, require, sql

DATABASE = 'ArishaRecoveryProbe'
WRITER = 'arisha_recovery_fixture'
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
        start_capture(clone, database_id, WRITER, output)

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

        health, records = read_capture(clone, output)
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
