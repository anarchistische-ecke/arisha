#!/usr/bin/env python3
"""Check the manual grant handoff in a disposable SQL Server with synthetic tables."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import secrets
import subprocess
import time
import uuid

ROOT = Path(__file__).resolve().parents[2]
DIAGRAM_PROCEDURES = ('sp_alterdiagram', 'sp_creatediagram', 'sp_dropdiagram',
                      'sp_helpdiagramdefinition', 'sp_helpdiagrams', 'sp_renamediagram',
                      'sp_upgraddiagrams')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--image', required=True, help='Locally cached SQL Server image identity')
    parser.add_argument('--script', type=Path, default=ROOT / 'deploy/sql/source-read-grants-20261001.sql')
    args = parser.parse_args()
    script = args.script.read_text(encoding='utf-8-sig')
    expression = r"CAST\(N'' AS nvarchar\(max\)\)(?:\s*\+\s*N'[^']*')*"
    encoded = re.findall(r"\(N'([^']+)',\s*(" + expression + r"),\s*(" + expression + r")\)", script)
    rows = [(table, ''.join(re.findall(r"N'([^']*)'", allowed)), ''.join(re.findall(r"N'([^']*)'", expected)))
            for table, allowed, expected in encoded]
    if len(rows) != 103:
        raise RuntimeError('Unexpected handoff scope')
    name = 'vzljot-read-grants-test-' + uuid.uuid4().hex[:12]
    env = os.environ.copy(); env['MSSQL_SA_PASSWORD'] = 'Synthetic_' + secrets.token_urlsafe(32)
    container = False
    command = ['docker', 'exec', '-i', name, 'sh', '-c',
               'SQLCMDPASSWORD="$MSSQL_SA_PASSWORD" /opt/mssql-tools18/bin/sqlcmd -S tcp:127.0.0.1,1433 -U sa -C -b -l 5 -t 120 -f 65001']

    def sql(value, success=True):
        result = subprocess.run(command, input=value, text=True, capture_output=True, timeout=130)
        if success and result.returncode:
            raise RuntimeError('Synthetic SQL verification failed: ' + (result.stdout + result.stderr)[-1600:])
        if not success and not result.returncode:
            raise RuntimeError('A denied synthetic operation unexpectedly succeeded')
        return result.stdout + result.stderr

    try:
        subprocess.run(['docker', 'run', '--detach', '--rm', '--platform', 'linux/amd64', '--name', name,
                        '--network', 'none', '--memory', '3g', '--cpus', '2', '-e', 'ACCEPT_EULA=Y',
                        '-e', 'MSSQL_SA_PASSWORD', '-e', 'MSSQL_MEMORY_LIMIT_MB=1024', args.image],
                       env=env, check=True, stdout=subprocess.DEVNULL)
        container = True
        deadline = time.monotonic() + 100
        while True:
            result = subprocess.run(command, input='SELECT 1;\n', text=True, capture_output=True, timeout=15)
            if result.returncode == 0:
                break
            if time.monotonic() > deadline:
                raise RuntimeError('Disposable SQL Server failed startup')
            time.sleep(1)
        sql('CREATE DATABASE [VzljotSp];\nGO\nUSE [VzljotSp];\n'
            'CREATE USER [vzljot_operations_read] WITHOUT LOGIN;\n'
            'CREATE USER [vzljot_operations_discovery] WITHOUT LOGIN;\n'
            'CREATE USER [diagram_operator] WITHOUT LOGIN;\n'
            'CREATE TABLE dbo.SecretStore (Id int, Password nvarchar(100));\n')
        for procedure in (*DIAGRAM_PROCEDURES, 'VendorProbe'):
            sql('USE [VzljotSp];\nGO\nCREATE PROCEDURE dbo.[' + procedure + '] AS SELECT 1 AS Synthetic;\nGO\n')
        sql('USE [VzljotSp];\nGO\nCREATE FUNCTION dbo.fn_diagramobjects() RETURNS int AS BEGIN RETURN 1; END;\nGO\n')
        diagram_names = (*DIAGRAM_PROCEDURES, 'fn_diagramobjects')
        sql('USE [VzljotSp];\n' + '\n'.join('GRANT EXECUTE ON dbo.[' + name + '] TO public;' for name in diagram_names))
        sql("USE [VzljotSp]; EXECUTE AS USER='vzljot_operations_read';\n"
            "IF HAS_PERMS_BY_NAME('dbo.sp_creatediagram','OBJECT','EXECUTE')<>1 "
            "THROW 51000, 'Public diagram permission fixture is absent.', 1; REVERT;")
        ddl = []
        for table, _, expected in rows:
            names = re.findall(r'\[([^\]]+)\]', expected)
            if not names:
                raise RuntimeError('Missing synthetic layout')
            ddl.append('CREATE TABLE dbo.[' + table + '] (' + ',\n'.join('[' + c + '] int NULL' for c in names) + ');')
        sql('USE [VzljotSp];\n' + '\n'.join(ddl))
        sql('USE [VzljotSp]; ALTER TABLE dbo.Equip ADD UnexpectedColumn int;')
        drift_output = sql(script, success=False)
        if 'Scoped table columns differ' not in drift_output:
            raise RuntimeError('Schema drift failed for another reason: ' + drift_output[-1600:])
        output = sql("USE [VzljotSp]; EXECUTE AS USER='vzljot_operations_read';\n"
                     "SELECT HAS_PERMS_BY_NAME('dbo.Equip','OBJECT','SELECT','Id','COLUMN'); REVERT;")
        if not re.search(r'\n\s*0\s*\n', output):
            raise RuntimeError('Schema failure committed some grants')
        sql('USE [VzljotSp]; ALTER TABLE dbo.Equip DROP COLUMN UnexpectedColumn;')
        # The known public diagram permissions may be restricted for our users,
        # but a separate vendor procedure must still fail and roll back all changes.
        for user in ('vzljot_operations_read', 'vzljot_operations_discovery'):
            sql('USE [VzljotSp]; GRANT EXECUTE ON dbo.VendorProbe TO [' + user + '];')
            denied_output = sql(script, success=False)
            if 'Existing non-read permission: ' + user + ' / dbo.[VendorProbe] / EXECUTE' not in denied_output:
                raise RuntimeError('Vendor permission rejection lacked the account/object detail: ' + denied_output[-1600:])
            sql("USE [VzljotSp]; EXECUTE AS USER='vzljot_operations_read';\n"
                "IF HAS_PERMS_BY_NAME('dbo.Equip','OBJECT','SELECT','Id','COLUMN')<>0 "
                "OR HAS_PERMS_BY_NAME('dbo.sp_creatediagram','OBJECT','EXECUTE')<>1 "
                "THROW 51001, 'Failed handoff retained new grants or diagram denies.', 1; REVERT;")
            sql('USE [VzljotSp]; REVOKE EXECUTE ON dbo.VendorProbe FROM [' + user + '];')
        output = sql(script)
        if 'READ_GRANTS_VERIFIED' not in output:
            raise RuntimeError('Handoff did not report verified grants')
        sql(script)  # Repeat execution preserves the same permission boundary.
        unicode_table, unicode_column = next((table, column) for table, allowed, _ in rows
            for column in re.findall(r'\[([^\]]+)\]', allowed) if any(ord(char)>127 for char in column))
        for user in ('vzljot_operations_read', 'vzljot_operations_discovery'):
            prefix = "USE [VzljotSp]; EXECUTE AS USER=N'" + user + "';\n"
            sql(prefix + 'SELECT TOP(0) Id,Name,SerialNumber,TimeLastChecking FROM dbo.Equip;\n'
                f'SELECT TOP(0) [{unicode_column}] FROM dbo.[{unicode_table}]; REVERT;')
            sql(prefix + '\n'.join("IF HAS_PERMS_BY_NAME('dbo." + name + "','OBJECT','EXECUTE')<>0 "
                                   "THROW 51002, 'A service user retained diagram execution.', 1;"
                                   for name in diagram_names) + '\nREVERT;')
            for denied in ('SELECT TOP(0) Password FROM dbo.Equip;', 'SELECT TOP(0) Password FROM dbo.SecretStore;',
                           'UPDATE dbo.Equip SET Name=0 WHERE 1=0;', 'DELETE FROM dbo.Equip WHERE 1=0;',
                           'INSERT INTO dbo.Equip(Id) VALUES(1);', 'ALTER TABLE dbo.Equip ADD Unauthorized int;'):
                sql(prefix + denied + '\nREVERT;', success=False)
        sql("USE [VzljotSp]; EXECUTE AS USER='diagram_operator';\n" +
            '\n'.join("IF HAS_PERMS_BY_NAME('dbo." + name + "','OBJECT','EXECUTE')<>1 "
                      "THROW 51003, 'Other users lost public diagram permissions.', 1;" for name in diagram_names) + '\nREVERT;')
        # Table write rights also still fail; the correction is not a blanket denial.
        sql('USE [VzljotSp]; GRANT UPDATE ON dbo.Equip TO [vzljot_operations_read];')
        write_output = sql(script, success=False)
        if 'dbo.[Equip] / UPDATE' not in write_output:
            raise RuntimeError('Pre-existing source write permission was not reported: ' + write_output[-1600:])
        sql('USE [VzljotSp]; REVOKE UPDATE ON dbo.Equip FROM [vzljot_operations_read];')
        # A pre-existing unexpected read permission must make the whole transaction fail.
        sql('USE [VzljotSp]; GRANT SELECT ON dbo.SecretStore TO [vzljot_operations_read];')
        scope_output = sql(script, success=False)
        if 'Unexpected data-read rights' not in scope_output:
            raise RuntimeError('Unexpected-rights check failed for another reason: ' + scope_output[-1600:])
        print(json.dumps({'result': 'PASS', 'tables': len(rows),
                          'scriptSha256': hashlib.sha256(args.script.read_bytes()).hexdigest(),
                          'checks': 'schema rollback, effective reads, Cyrillic channels, both users, idempotency, credential/write/admin denial, inherited-scope rejection, public diagram helper isolation, other-user preservation and detailed vendor/write rejection with rollback'}))
    finally:
        if container:
            subprocess.run(['docker', 'rm', '--force', '--volumes', name], check=True, stdout=subprocess.DEVNULL)


if __name__ == '__main__':
    main()
