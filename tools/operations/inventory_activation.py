"""Shared local audit predicate. No activation, source access or state mutation."""
from pathlib import Path

AUDIT_SQL = (Path(__file__).resolve().parents[2] /
             'backend/src/main/resources/inventory/activation-audit.sql').read_text().strip()

SOURCE_SQL = (Path(__file__).resolve().parents[2] /
              'backend/src/main/resources/inventory/activation-source.sql').read_text().strip()

def audited_sql(sql):
    if sql.count('__ACTIVATION_VALID__') != 1:
        raise ValueError('Inventory activation audit placeholder missing or duplicated')
    if sql.count('__ACTIVATION_SOURCE_VALID__') > 1:
        raise ValueError('Inventory activation source placeholder duplicated')
    return sql.replace('__ACTIVATION_VALID__', AUDIT_SQL).replace('__ACTIVATION_SOURCE_VALID__', SOURCE_SQL)
