#!/usr/bin/env python3
"""Exercise the Java reassignment candidate on a network-isolated discovery clone."""

import argparse
import hashlib
import json
from pathlib import Path
import secrets
import shutil
import subprocess
import time
from tempfile import TemporaryDirectory

from run_verification_rehearsal import (
    BACKUP_SHA256, CLONE_DATABASE, SOURCE_DATABASE, disposable_clone, docker, inspect_source, prepare_database, require, sql,
)

ROOT = Path(__file__).resolve().parents[2]
TARGET = ROOT / 'backend/target'
CLASS = 'ru.vzljot.platform.inventory.MssqlReassignmentRehearsal'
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
    'DEADLINE_EXPIRED': 'UNCERTAIN',
}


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
    names = ('MssqlReassignmentStatements', 'MssqlReassignmentTransaction', 'MssqlReassignmentSourceQualification')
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
            client = clone + '-java'
            require(docker(
                'create', '-i', '--name', client, '--pull', 'never', '--platform', 'linux/amd64',
                '--network', 'container:' + clone, '--entrypoint', 'java',
                JAVA_IMAGE, '-cp', '/qualification/classes:/qualification/mssql-jdbc.jar', CLASS),
                'Cannot create isolated Java rehearsal client')
            try:
                require(docker('cp', str(bundle), client + ':/'), 'Cannot copy the rehearsal bundle')
                result = docker('start', '-a', '-i', client, input=f'{administrator}\n{password}\n{trigger}\n',
                                timeout=240)
                require(result, 'Java reassignment rehearsal failed', output / 'jdbc-failure.log')
            finally:
                docker('rm', '-f', client)
            scenarios = dict(line.split() for line in result.stdout.splitlines())
            metadata = scenarios.pop('QUALIFIED_METADATA', '')
            if (scenarios != EXPECTED or len(result.stdout.splitlines()) != len(EXPECTED) + 1
                    or len(metadata) != 64 or any(c not in '0123456789abcdef' for c in metadata)):
                raise ValueError('Incomplete JDBC scenario evidence')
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
        'scenarios': scenarios,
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
