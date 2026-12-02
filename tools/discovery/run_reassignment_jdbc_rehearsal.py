#!/usr/bin/env python3
"""Exercise the Java reassignment candidate on a network-isolated discovery clone."""

import argparse
import hashlib
import json
from pathlib import Path
import re
import secrets
import shutil
import subprocess
import time
from tempfile import TemporaryDirectory

from reassignment_recovery_capture import read_capture, start_capture, terminal_state
from run_verification_rehearsal import (
    BACKUP_SHA256, CLONE_DATABASE, SOURCE_DATABASE, disposable_clone, docker, inspect_source, prepare_database, require, sql,
)

ROOT = Path(__file__).resolve().parents[2]
TARGET = ROOT / 'backend/target'
CLASS = 'ru.vzljot.platform.inventory.MssqlReassignmentRehearsal'
LEDGER = 'ArishaJdbcReceipt'
LEDGER_EPOCH = '11111111-1111-1111-1111-111111111111'
LEDGER_SQL = Path(__file__).with_name('dba')/'reassignment_atomic_receipt.sql'
LINEAGE_SQL = Path(__file__).with_name('dba')/'reassignment_lineage.sql'
JAVA_IMAGE = 'sha256:51ab5e3302e7141ce665ca3ea85e8b5cd648eafbc3c0c90dd79d6537684e4555'
EXPECTED = {
    'QUALIFICATION': 'APPROVED',
    'EXTRA_GRANT': 'REFUSED',
    'MISSING_GRANT': 'REFUSED',
    'TRIGGER_DRIFT': 'REFUSED',
    'ADD_COMMIT': 'APPLIED',
    'REUSE_COMMIT': 'APPLIED',
    'SCHEME_BLOCKED': 'STALE',
    'PARAMETER_BLOCKED': 'STALE',
    'STALE_PLAN': 'STALE',
    'CONTRACT_CHANGED': 'STALE',
    'POST_INSERT_ROLLBACK': 'UNCERTAIN',
    'LOST_READBACK': 'UNCERTAIN',
    'LOST_COMMIT_ACK': 'UNCERTAIN',
    'MARKER_FAULT': 'UNCERTAIN',
    'BOUND_JOURNAL_FAULT': 'UNCERTAIN',
    'PRECOMMIT_JOURNAL_FAULT': 'UNCERTAIN',
    'RECEIPT_STORE_FAULT': 'UNCERTAIN',
    'SOURCE_FORK_DRIFT': 'UNCERTAIN',
    'LEDGER_FORK_DRIFT': 'UNCERTAIN',
    'DEADLINE_EXPIRED': 'UNCERTAIN',
}
WRITER = 'arisha_reassignment_jdbc'
EXPECTED_TERMINALS = {
    'ADD_COMMIT': 'Commit',
    'REUSE_COMMIT': 'Commit',
    'POST_INSERT_ROLLBACK': 'Rollback',
    'LOST_READBACK': 'Commit',
    'LOST_COMMIT_ACK': 'Commit',
    'PRECOMMIT_JOURNAL_FAULT': 'Rollback',
    'RECEIPT_STORE_FAULT': 'Rollback',
}


def parse_results(stdout):
    lines = [line.split() for line in stdout.splitlines()]
    if any(len(line) != 2 for line in lines):
        raise ValueError('Malformed JDBC scenario evidence')
    fields = dict(lines)
    metadata = fields.pop('QUALIFIED_METADATA', '')
    coordinates = {key[3:]: fields.pop(key) for key in list(fields) if key.startswith('TX_')}
    if (coordinates.keys() != EXPECTED_TERMINALS.keys() or fields != EXPECTED
            or len(lines) != len(EXPECTED) + len(EXPECTED_TERMINALS) + 1
            or not re.fullmatch('[0-9a-f]{64}', metadata)):
        raise ValueError('Incomplete JDBC scenario evidence')
    attempts = {}
    for label, coordinate in coordinates.items():
        if not re.fullmatch(r'[1-9][0-9]*:[0-9a-fA-F]{32}', coordinate):
            raise ValueError('Invalid JDBC transaction coordinate')
        transaction_id, context = coordinate.split(':')
        attempts[label] = {'transactionId': int(transaction_id), 'context': context.lower()}
    if (len({attempt['transactionId'] for attempt in attempts.values()}) != len(attempts)
            or len({attempt['context'] for attempt in attempts.values()}) != len(attempts)):
        raise ValueError('JDBC transaction coordinates are not distinct')
    return metadata, fields, attempts


def provision(clone, password):
    require(sql(clone, CLONE_DATABASE, f"""
SET NOCOUNT ON;
CREATE LOGIN [arisha_reassignment_jdbc] WITH PASSWORD=N'{password}', CHECK_POLICY=ON;
CREATE USER [arisha_reassignment_jdbc] FOR LOGIN [arisha_reassignment_jdbc];
GRANT SELECT ON OBJECT::dbo.Equip (Id) TO [arisha_reassignment_jdbc];
GRANT SELECT ON OBJECT::dbo.Node (Id) TO [arisha_reassignment_jdbc];
GRANT SELECT ON OBJECT::dbo.NodeEquip (Id,NodeId,EquipId) TO [arisha_reassignment_jdbc];
GRANT SELECT ON OBJECT::dbo.MeasureScheme (NodeEquipId) TO [arisha_reassignment_jdbc];
GRANT SELECT ON OBJECT::dbo.MeasureSchemeParam (NodeEquipId) TO [arisha_reassignment_jdbc];
GRANT INSERT,DELETE ON OBJECT::dbo.NodeEquip TO [arisha_reassignment_jdbc];
GRANT VIEW DEFINITION ON DATABASE::[{CLONE_DATABASE}] TO [arisha_reassignment_jdbc];
DECLARE @deny nvarchar(max);
SELECT @deny=STRING_AGG(CONVERT(nvarchar(max),
    N'DENY EXECUTE ON OBJECT::'+QUOTENAME(s.name)+N'.'+QUOTENAME(o.name)+N' TO [arisha_reassignment_jdbc];'),N' ')
FROM sys.database_permissions p
JOIN sys.objects o ON o.object_id=p.major_id AND p.class=1
JOIN sys.schemas s ON s.schema_id=o.schema_id
WHERE p.grantee_principal_id=DATABASE_PRINCIPAL_ID(N'public') AND p.permission_name=N'EXECUTE'
    AND p.state IN ('G','W') AND o.is_ms_shipped=0;
IF @deny IS NOT NULL EXEC sys.sp_executesql @deny;
"""), 'Cannot provision the restricted JDBC fixture')
    trigger = require(sql(clone, CLONE_DATABASE, """
SET NOCOUNT ON;
SELECT LOWER(CONVERT(varchar(64),HASHBYTES('SHA2_256',(
    SELECT t.name,t.is_disabled,OBJECT_DEFINITION(t.object_id) AS definition
    FROM sys.triggers t WHERE t.parent_id=OBJECT_ID('dbo.NodeEquip') ORDER BY t.name FOR JSON PATH
)),2));
"""), 'Cannot fingerprint the disposable SQL triggers')
    digest = next((line.strip() for line in trigger.splitlines()
                   if len(line.strip()) == 64 and all(c in '0123456789abcdef' for c in line.strip())), '')
    if not digest:
        raise ValueError('Missing disposable trigger fingerprint')
    return digest


def provision_ledger(clone, output):
    require(sql(clone, 'master', f'CREATE DATABASE [{LEDGER}];'), 'Cannot create the disposable receipt database')
    script = LEDGER_SQL.read_text().replace('$(LedgerDatabase)', LEDGER).replace('$(LedgerEpoch)', LEDGER_EPOCH)
    require(sql(clone, LEDGER, script), 'Cannot install the disposable receipt procedures', output/'ledger.log')
    require(sql(clone, LEDGER, f"""
CREATE USER [{WRITER}] FOR LOGIN [{WRITER}];
GRANT EXECUTE ON dbo.FenceAttempt TO [{WRITER}];
GRANT EXECUTE ON dbo.StoreReceipt TO [{WRITER}];
"""), 'Cannot provision the disposable receipt writer', output/'ledger-grants.log')


def provision_lineage(clone, output, source, ledger, logins):
    script = LINEAGE_SQL.read_text().replace('$(SourceDatabase)', source).replace('$(LedgerDatabase)', ledger)
    require(sql(clone, 'master', script), 'Cannot install the lineage procedure', output/'lineage.log')
    key = secrets.token_hex(24) + 'aA7!'
    grants = '\n'.join(f"""
IF DATABASE_PRINCIPAL_ID(N'{login}') IS NULL CREATE USER [{login}] FOR LOGIN [{login}];
GRANT EXECUTE ON dbo.AssertArishaReassignmentLineage TO [{login}];""" for login in logins)
    require(sql(clone, 'master', f"""
CREATE CERTIFICATE ArishaLineageFixture ENCRYPTION BY PASSWORD='{key}' WITH SUBJECT='Disposable lineage';
CREATE LOGIN ArishaLineageFixtureLogin FROM CERTIFICATE ArishaLineageFixture;
GRANT VIEW ANY DATABASE TO ArishaLineageFixtureLogin;
ADD SIGNATURE TO OBJECT::dbo.AssertArishaReassignmentLineage BY CERTIFICATE ArishaLineageFixture WITH PASSWORD='{key}';
{grants}
"""), 'Cannot authorize the disposable lineage procedure')
    forks = require(sql(clone, 'master', f"""
SET NOCOUNT ON;
SELECT CONVERT(varchar(36),source.recovery_fork_guid),CONVERT(varchar(36),ledger.recovery_fork_guid)
FROM sys.database_recovery_status source CROSS JOIN sys.database_recovery_status ledger
WHERE source.database_id=DB_ID(N'{source}') AND ledger.database_id=DB_ID(N'{ledger}');
"""), 'Cannot identify disposable recovery forks').split()
    if len(forks) != 2 or not all(re.fullmatch('[a-fA-F0-9-]{36}', fork) for fork in forks):
        raise ValueError('Could not establish two disposable recovery forks')
    return forks


def wait_for_restore(clone):
    deadline = time.monotonic() + 75
    while time.monotonic() < deadline:
        result = sql(clone, 'master', f"""
SET NOCOUNT ON;
SELECT N'ARISHA_RESTORE_ONLINE'
FROM sys.databases WHERE name=N'{SOURCE_DATABASE}' AND state_desc=N'ONLINE' AND is_read_only=1;
""")
        if result.returncode == 0 and 'ARISHA_RESTORE_ONLINE' in result.stdout.split():
            return
        time.sleep(1)
    raise RuntimeError('Disposable restore did not reach its read-only online state')


def rehearse(output, driver):
    package = Path('ru/vzljot/platform/inventory')
    application_classes = TARGET / 'classes'
    names = ('MssqlReassignmentStatements', 'MssqlReassignmentTransaction', 'MssqlReassignmentSourceQualification',
             'MssqlReassignmentAtomicReceipt', 'MssqlReassignmentLineage')
    required = [application_classes / package / (name + '.class') for name in names]
    harness_dir = TARGET / 'test-classes' / package
    harness = harness_dir / 'MssqlReassignmentRehearsal.class'
    if not all(path.is_file() for path in [*required, harness, driver]):
        raise ValueError('Compile the Java 21 test classes and provide the Maven-resolved JDBC driver jar')
    _, administrator = inspect_source()
    password = secrets.token_hex(24) + 'aA7!'
    with TemporaryDirectory(prefix='arisha-jdbc-bundle-') as temporary:
        bundle = Path(temporary) / 'qualification'
        classes = bundle / 'classes'
        target = classes / package
        target.mkdir(parents=True)
        for pattern in (*names, 'ReassignmentWriteGateway', 'ReassignmentPreviewService'):
            for path in (application_classes / package).glob(pattern + '*.class'):
                shutil.copy2(path, target / path.name)
        for path in harness_dir.glob('MssqlReassignmentRehearsal*.class'):
            shutil.copy2(path, target / path.name)
        common = classes / 'ru/vzljot/platform/common'
        common.mkdir()
        shutil.copy2(application_classes / 'ru/vzljot/platform/common/Sha256.class', common)
        resources = classes / 'vzljot'
        resources.mkdir()
        for path in (application_classes / 'vzljot').glob('reassignment-write-*.sql'):
            shutil.copy2(path, resources)
        shutil.copy2(driver, bundle / 'mssql-jdbc.jar')
        class_hashes = {path.name: hashlib.sha256(path.read_bytes()).hexdigest() for path in sorted(target.glob('MssqlReassignment*.class'))}
        sql_hashes = {path.name: hashlib.sha256(path.read_bytes()).hexdigest() for path in sorted(resources.glob('*.sql'))}
        driver_hash = hashlib.sha256((bundle / 'mssql-jdbc.jar').read_bytes()).hexdigest()
        with disposable_clone(output, prefix='arisha-reassignment-jdbc') as clone:
            wait_for_restore(clone)
            prepare_database(clone, output)
            trigger = provision(clone, password)
            provision_ledger(clone, output)
            source_fork, ledger_fork = provision_lineage(clone, output, CLONE_DATABASE, LEDGER, (WRITER,))
            database_id = int(require(sql(clone, CLONE_DATABASE, 'SET NOCOUNT ON; SELECT DB_ID();'),
                                      'Cannot identify the disposable source database'))
            start_capture(clone, database_id, WRITER, output)
            client = clone + '-java'
            require(docker(
                'create', '-i', '--name', client, '--pull', 'never', '--platform', 'linux/amd64',
                '--network', 'container:' + clone, '--entrypoint', 'java',
                JAVA_IMAGE, '-cp', '/qualification/classes:/qualification/mssql-jdbc.jar', CLASS),
                'Cannot create isolated Java rehearsal client')
            try:
                require(docker('cp', str(bundle), client + ':/'), 'Cannot copy the rehearsal bundle')
                result = docker('start', '-a', '-i', client,
                                input=f'{administrator}\n{password}\n{trigger}\n{source_fork}\n{ledger_fork}\n',
                                timeout=240)
                require(result, 'Java reassignment rehearsal failed', output / 'jdbc-failure.log')
            finally:
                docker('rm', '-f', client)
            metadata, scenarios, attempts = parse_results(result.stdout)
            health, records = read_capture(clone, output)
            for label, attempt in attempts.items():
                attempt['terminalState'] = terminal_state(records, transaction_id=attempt['transactionId'],
                    context=attempt['context'], database_id=database_id, principal=WRITER)
            capture = {'databaseId': database_id, 'principal': WRITER, 'health': health,
                       'attempts': attempts, 'records': records}
            (output/'transaction-capture.json').write_text(json.dumps(capture, indent=2) + '\n')
            terminal_outcomes = {label: attempt['terminalState'] for label, attempt in attempts.items()}
            if terminal_outcomes != EXPECTED_TERMINALS:
                raise ValueError(f'Unexpected JDBC source terminal evidence: {terminal_outcomes}')
            if health['droppedEventCount'] or health['droppedBufferCount'] or health['bytesWritten'] <= 0:
                raise ValueError('JDBC Extended Events did not report a healthy capture')
    return {
        'kind': 'VZLJOT_REASSIGNMENT_JDBC_DISPOSABLE_RESTORE',
        'productionWriteApproved': False,
        'originalBackupSha256': BACKUP_SHA256,
        'attachmentTriggersSha256': trigger,
        'qualifiedMetadataSha256': metadata,
        'jdbcDriverSha256': driver_hash,
        'javaImage': JAVA_IMAGE,
        'classHashes': class_hashes,
        'qualificationSqlHashes': sql_hashes,
        'receiptProcedureSha256': hashlib.sha256(LEDGER_SQL.read_bytes()).hexdigest(),
        'lineageProcedureSha256': hashlib.sha256(LINEAGE_SQL.read_bytes()).hexdigest(),
        'scenarios': scenarios,
        'terminalEvidence': capture,
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('output', type=Path)
    parser.add_argument('--jdbc-driver', type=Path, required=True)
    args = parser.parse_args()
    try:
        args.output.mkdir(mode=0o700, parents=True)
        evidence = rehearse(args.output, args.jdbc_driver.resolve())
        (args.output / 'evidence.json').write_text(json.dumps(evidence, indent=2) + '\n')
        print(json.dumps(evidence['scenarios']))
    except (OSError, RuntimeError, ValueError, subprocess.TimeoutExpired) as error:
        parser.error(str(error))


if __name__ == '__main__':
    main()
