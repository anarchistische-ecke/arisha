#!/usr/bin/env python3
"""Exercise the Java reassignment candidate on a network-isolated discovery clone."""

import argparse
import hashlib
import json
from pathlib import Path
import secrets
import subprocess

from run_verification_rehearsal import (
    BACKUP_SHA256, CLONE_DATABASE, disposable_clone, docker, inspect_source, prepare_database, require, sql,
)

ROOT = Path(__file__).resolve().parents[2]
TARGET = ROOT / 'backend/target'
CLASS = 'ru.vzljot.platform.inventory.MssqlReassignmentRehearsal'
JAVA_IMAGE = 'sha256:51ab5e3302e7141ce665ca3ea85e8b5cd648eafbc3c0c90dd79d6537684e4555'
EXPECTED = {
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


def rehearse(output, driver):
    classes = TARGET / 'classes'
    tests = TARGET / 'test-classes'
    harness = tests / Path(CLASS.replace('.', '/') + '.class')
    if not harness.is_file() or not driver.is_file():
        raise ValueError('Compile the Java 21 test classes and provide the Maven-resolved JDBC driver jar')
    _, administrator = inspect_source()
    password = secrets.token_hex(24) + 'aA7!'
    with disposable_clone(output, prefix='arisha-reassignment-jdbc') as clone:
        prepare_database(clone, output)
        trigger = provision(clone, password)
        result = docker(
            'run', '--rm', '-i', '--pull', 'never', '--platform', 'linux/amd64',
            '--network', 'container:' + clone, '--entrypoint', 'java',
            '--mount', f'type=bind,source={classes},target=/classes,readonly',
            '--mount', f'type=bind,source={tests},target=/test-classes,readonly',
            '--mount', f'type=bind,source={driver},target=/mssql-jdbc.jar,readonly',
            JAVA_IMAGE, '-cp', '/classes:/test-classes:/mssql-jdbc.jar', CLASS,
            input=f'{administrator}\n{password}\n{trigger}\n', timeout=240)
        require(result, 'Java reassignment rehearsal failed', output / 'jdbc-failure.log')
        scenarios = dict(line.split() for line in result.stdout.splitlines())
        if scenarios != EXPECTED or len(result.stdout.splitlines()) != len(EXPECTED):
            raise ValueError('Incomplete JDBC scenario evidence')
    sources = classes / 'ru/vzljot/platform/inventory'
    return {
        'kind': 'VZLJOT_REASSIGNMENT_JDBC_DISPOSABLE_RESTORE',
        'productionWriteApproved': False,
        'originalBackupSha256': BACKUP_SHA256,
        'attachmentTriggersSha256': trigger,
        'jdbcDriverSha256': hashlib.sha256(driver.read_bytes()).hexdigest(),
        'javaImage': JAVA_IMAGE,
        'classHashes': {name: hashlib.sha256((sources / (name + '.class')).read_bytes()).hexdigest()
                        for name in ('MssqlReassignmentStatements', 'MssqlReassignmentTransaction')},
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
