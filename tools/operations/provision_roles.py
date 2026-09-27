#!/usr/bin/env python3
"""Provision application roles, generating separate credentials into the private env file."""
import os
from pathlib import Path
import re
import secrets
import subprocess
from backup import ROOT, COMPOSE


def main():
    os.umask(0o077)
    envfile = ROOT / '.env.production'
    content = envfile.read_text()
    passwords = {}
    for key, role in [('POSTGRES_RUNTIME_PASSWORD', 'vzljot_runtime'),
                      ('POSTGRES_MIGRATION_PASSWORD', 'vzljot_migrator')]:
        matches = re.findall(r'^' + key + r'=(.*)$', content, re.MULTILINE)
        if matches:
            value = matches[-1].strip().strip("'\"")
            if not re.fullmatch('[a-f0-9]{64}', value):
                raise RuntimeError('Expected a generated 64-character hex credential for ' + key)
        else:
            value = secrets.token_hex(32)
            content += '\n' + key + '=' + value + '\n'
        passwords[role] = value
    # Persist before SQL: a retry reuses credentials, including after interruption.
    temporary = envfile.with_suffix('.roles.tmp')
    temporary.write_text(content)
    temporary.chmod(0o600)
    temporary.replace(envfile)
    sql = (ROOT / 'deploy/sql/postgres-roles.sql').read_text()
    sql += '\nBEGIN;\n'
    for role, password in passwords.items():
        sql += "ALTER ROLE " + role + " PASSWORD '" + password + "';\n"
    sql += 'COMMIT;\n'
    subprocess.run([*COMPOSE, 'exec', '-T', 'postgres', 'psql', '-X', '-q', '-v', 'ON_ERROR_STOP=1',
                    '-U', 'vzljot_app', '-d', 'vzljot_operations'], input=sql, text=True, check=True,
                   stdout=subprocess.DEVNULL, stderr=subprocess.PIPE)
    print('Provisioned separate runtime/migration roles; credentials retained only in private environment file.')


if __name__ == '__main__':
    main()
