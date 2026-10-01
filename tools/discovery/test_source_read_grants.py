import re
import unittest
from build_source_read_grants import CORE, TELEMETRY, generate, scope


def fixture():
    columns = []
    for table in sorted(set(CORE) | TELEMETRY):
        names = CORE[table].split() if table in CORE else ['EquipId', 'TimeStamp', 'SO_in#1_Temperature']
        if table == 'Equip':
            names = names + ['Password', 'NetworkId', 'Properties']
        if table == 'SystemDataEvent':
            names = names + ['Properties']
        for ordinal, name in enumerate(names, 1):
            columns.append({'schemaName': 'dbo', 'tableName': table, 'column_id': ordinal, 'columnName': name})
    return {'columns': columns}


class SourceReadGrantsTest(unittest.TestCase):
    def test_grants_operational_columns_and_all_reviewed_telemetry_only(self):
        rows = {table: allowed for table, allowed, _ in scope(fixture())}
        self.assertEqual(len(rows), 103)
        self.assertNotIn('Password', rows['Equip'])
        self.assertNotIn('NetworkId', rows['Equip'])
        self.assertNotIn('Properties', rows['SystemDataEvent'])
        self.assertIn('SO_in#1_Temperature', rows['Table_TV7_Present_Hour'])
        sql, summary = generate(fixture())
        self.assertEqual(summary['telemetryTables'], 89)
        self.assertIn('BEGIN TRANSACTION', sql)
        self.assertIn('ROLLBACK TRANSACTION', sql)
        self.assertIn("EXECUTE AS USER = N'vzljot_operations_read'", sql)
        self.assertIn("EXECUTE AS USER = N'vzljot_operations_discovery'", sql)
        self.assertNotRegex(sql, r'(?im)^\s*(INSERT|UPDATE|DELETE)\s+(?:INTO\s+)?dbo\.')
        self.assertNotRegex(sql, r'(?im)^\s*GRANT\s+(UPDATE|INSERT|DELETE|EXECUTE|CONTROL)\b')

    def test_cyrillic_vendor_channel_identifiers_are_preserved(self):
        data = fixture()
        data['columns'].append({'schemaName': 'dbo', 'tableName': 'Table_TV7_Present_Hour', 'column_id': 4, 'columnName': 'СП'})
        sql, _ = generate(data)
        self.assertIn('[СП]', sql)

    def test_archive_credential_column_requires_review(self):
        data = fixture()
        data['columns'].append({'schemaName': 'dbo', 'tableName': 'Table_TV7_Present_Hour', 'column_id': 4, 'columnName': 'Password'})
        with self.assertRaisesRegex(ValueError, 'Sensitive column'):
            generate(data)

    def test_incomplete_schema_is_rejected(self):
        data = fixture()
        data['columns'] = [c for c in data['columns'] if c['tableName'] != 'Equip']
        with self.assertRaisesRegex(ValueError, 'table missing'):
            generate(data)

    def test_missing_required_column_is_rejected(self):
        data = fixture()
        data['columns'] = [c for c in data['columns'] if not (c['tableName'] == 'Node' and c['columnName'] == 'AddressId')]
        with self.assertRaisesRegex(ValueError, 'column missing'):
            generate(data)

    def test_duplicate_column_identity_is_rejected(self):
        data = fixture(); data['columns'].append(dict(data['columns'][0]))
        with self.assertRaisesRegex(ValueError, 'Duplicate column'):
            generate(data)

    def test_unknown_tables_are_never_granted(self):
        data = fixture(); data['columns'].append({'schemaName': 'dbo', 'tableName': 'VendorUsers', 'column_id': 1, 'columnName': 'Password'})
        rows = scope(data)
        self.assertNotIn('VendorUsers', [table for table, _, _ in rows])

    def test_list_capture_matches_dictionary_capture(self):
        data = fixture()
        self.assertEqual(generate(data), generate([data['columns'], [], [], []]))

    def test_unreviewed_identifier_is_rejected(self):
        data = fixture(); data['columns'][0]['columnName'] = "a'); GRANT CONTROL; --"
        with self.assertRaisesRegex(ValueError, 'identifier'):
            generate(data)


if __name__ == '__main__':
    unittest.main()
