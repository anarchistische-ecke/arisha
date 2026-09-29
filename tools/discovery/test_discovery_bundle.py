import copy
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
from collect_mapping import TABLES
from collect_dba_export import sample_sql, row_results, json_value, dataset_value, collect, SQL_DIR
from discovery_bundle import (DATASETS, IDENTITIES, compare_schema, compare_inventory, digest, identity_errors,
                              normalized, row_counts, schema_errors, sha, validate_bundle, write_new, read)


def identity():
    return {'addresses': [{'Id': 1, 'Name': 'Street', 'AddressId': None}],
            'nodes': [{'Id': 2, 'Name': '7', 'AddressId': 1}],
            'types': [{'Id': 6, 'Name': 'Type', 'Guid': None}],
            'devices': [{'Id': 3, 'Name': 'Meter', 'SerialNumber': '001', 'EquipTypeId': 6}],
            'attachments': [{'Id': 4, 'NodeId': 2, 'EquipId': 3}],
            'schemes': [{'Id': 5, 'Name': 'scheme', 'NodeId': 2, 'NodeEquipId': 4, 'SchemeId': 7, 'TimeStart': None, 'TimeEnd': None}],
            'schemeCatalog': [{'Id': 7, 'Name': 'Scheme', 'Guid': None}],
            'tgk01': [{'ID': 8, 'EquipID': 3, 'SchemeMeasure': 'SI-1', 'EquipTypeActual': None, 'SchemeMeasureActual': None, 'SerialNumber': '001'}]}


def schema():
    tables = ('Address', 'Node', 'Equip', 'NodeEquip', 'MeasureScheme', 'EquipType', 'Scheme', 'EquipTGK01')
    return [[{'schemaName': 'dbo', 'tableName': t, 'columnName': 'Id', 'typeName': 'int'} for t in tables], [], [],
            [{'schemaName': 'dbo', 'name': 'procedure', 'type_desc': 'SQL_STORED_PROCEDURE', 'definition': 'SELECT 1'}]]


class BundleTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.data = {'environment': {'database': 'fixture', 'metadataVisibilityComplete': True,
                                     'vzljotProductVersion': 'test', 'readAccountPermissionsVerified': True},
                     'identity': identity(), 'schema': schema(), 'channels': [], 'permissions': [],
                     'readings': [{'archive': table, 'status': 'COLLECTED', 'rows': []} for table in TABLES]}
        self.manifest = {'bundleVersion': 1, 'queryVersion': 3, 'sourceId': 'synthetic', 'database': 'fixture',
                         'capturedAtUtc': '2026-01-01T00:00:00Z', 'collector': 'test', 'scope': 'synthetic fixture',
                         'consistentSnapshot': True, 'files': {}}
        self.save()

    def save(self):
        for name in DATASETS:
            path = self.root / (name + '.json')
            path.write_text(json.dumps(self.data[name]))
            self.manifest['files'][path.name] = {'sha256': sha(path), 'rowCounts': row_counts(self.data[name])}
            if name == 'readings':
                self.manifest['files'][path.name]['sampleRowCounts'] = {r['archive']: len(r['rows']) for r in self.data[name]}
        (self.root / 'manifest.json').write_text(json.dumps(self.manifest))

    def test_intact_never_approves(self):
        result, _ = validate_bundle(self.root)
        self.assertTrue(result['valid'])
        self.assertFalse(result['capabilityApproved'])

    def test_legacy_tgk01_ids_are_explicitly_unknown(self):
        for version in (1, 2):
            self.manifest['queryVersion'] = version
            self.data['identity']['tgk01'][0].pop('ID', None)
            self.save()
            result, _ = validate_bundle(self.root)
            self.assertTrue(result['valid'])
            self.assertIn('TGK01_ROW_IDENTITIES_UNAVAILABLE', result['unknowns'])
        self.manifest['queryVersion'] = 3
        self.save()
        self.assertFalse(validate_bundle(self.root)[0]['valid'])

    def test_invalid_legacy_tgk01_section_fails_without_exception(self):
        self.manifest['queryVersion'] = 2
        self.data['identity']['tgk01'] = None
        self.save()
        self.assertIn('IDENTITY_SECTION_INVALID:tgk01', validate_bundle(self.root)[0]['errors'])

    def test_missing_file_and_bad_hash(self):
        (self.root / 'identity.json').unlink()
        self.assertFalse(validate_bundle(self.root)[0]['valid'])
        self.save()
        (self.root / 'schema.json').write_text('[]')
        self.assertIn('HASH_MISMATCH:schema', validate_bundle(self.root)[0]['errors'])

    def test_counts_and_source_identity_checked(self):
        self.manifest['files']['identity.json']['rowCounts']['devices'] = 100
        self.manifest['database'] = 'different'
        (self.root / 'manifest.json').write_text(json.dumps(self.manifest))
        result, _ = validate_bundle(self.root)
        self.assertIn('ROW_COUNT_MISMATCH:identity', result['errors'])
        self.assertIn('SOURCE_DATABASE_MISMATCH', result['errors'])

    def test_missing_metadata_is_unknown_not_empty_parity(self):
        self.data['schema'][3][0]['definition'] = None
        self.data['environment']['metadataVisibilityComplete'] = False
        self.save()
        result, _ = validate_bundle(self.root)
        self.assertIn('MODULE_DEFINITION_UNKNOWN', result['unknowns'])
        self.assertIn('METADATA_VISIBILITY_UNKNOWN', result['unknowns'])
        self.assertIsNone(result['schemaFingerprint'])

    def test_incomplete_and_wrong_owner_samples(self):
        self.data['readings'][0]['rows'] = [{'EquipId': 999, 'value': None}]
        self.data['readings'].pop()
        self.save()
        result, _ = validate_bundle(self.root)
        self.assertIn('READING_OWNER_MISSING', result['errors'])
        self.assertIn('INCOMPLETE_ARCHIVE_SET', result['errors'])

    def test_unknown_capture_consistency(self):
        self.manifest['consistentSnapshot'] = False
        self.data['environment']['readAccountPermissionsVerified'] = False
        self.save()
        result, _ = validate_bundle(self.root)
        self.assertIn('CROSS_QUERY_CONSISTENCY_NOT_ESTABLISHED', result['unknowns'])
        self.assertIsNone(result['schemaFingerprint'])

    def test_version_symlink_and_duplicate_json_rejected(self):
        self.manifest['bundleVersion'] = 99
        self.save()
        self.assertFalse(validate_bundle(self.root)[0]['valid'])
        p = self.root / 'duplicate.json'
        p.write_text('{"a":1,"a":2}')
        with self.assertRaises(ValueError): read(p)
        with self.assertRaises(FileExistsError): write_new(p, {})
        (self.root / 'identity.json').unlink()
        (self.root / 'identity.json').symlink_to(p)
        self.assertIn('MISSING_OR_UNSAFE_FILE:identity', validate_bundle(self.root)[0]['errors'])


class DriftTests(unittest.TestCase):
    def test_reordered_metadata_same_fingerprint_and_diff(self):
        before = schema()
        after = copy.deepcopy(before)
        after[0].reverse()
        self.assertEqual(compare_schema(before, after), [])
        self.assertEqual(digest(normalized(before)), digest(normalized(after)))

    def test_equal_counts_changed_definition_detected(self):
        before = schema(); after = copy.deepcopy(before)
        after[3][0]['definition'] = 'SELECT 2'
        diff = compare_schema(before, after)
        self.assertEqual(len(diff), 1)
        self.assertEqual(diff[0]['change'], 'CHANGED')
        self.assertIn('FUTURE_WRITES', diff[0]['reviewImpact'])
        self.assertNotIn('SELECT', json.dumps(diff))

    def test_added_removed_and_duplicate_keys(self):
        before = schema(); after = copy.deepcopy(before)
        after[0][0]['columnName'] = 'new'
        self.assertEqual({r['change'] for r in compare_schema(before, after)}, {'ADDED', 'REMOVED'})
        after[0].append(after[0][0])
        with self.assertRaises(ValueError): compare_schema(before, after)
        self.assertIn('DUPLICATE_SCHEMA_ROW', schema_errors(after))

    def test_relationship_integrity_and_nullable_links(self):
        data = identity()
        self.assertEqual(identity_errors(data), [])
        name = data['devices'][0].pop('Name')
        self.assertIn('IDENTITY_FIELDS_MISSING:devices', identity_errors(data))
        data['devices'][0]['Name'] = name
        data['schemes'][0]['NodeEquipId'] = None
        self.assertEqual(identity_errors(data), [])
        data['attachments'][0]['EquipId'] = 999
        self.assertIn('BROKEN_RELATION:attachments.EquipId', identity_errors(data))

    def test_multiple_links_preserved_but_duplicate_pair_flagged(self):
        data = identity()
        data['nodes'].append({'Id': 10, 'Name': 'other', 'AddressId': 1})
        data['attachments'].append({'Id': 11, 'NodeId': 10, 'EquipId': 3})
        self.assertEqual(identity_errors(data), [])
        data['attachments'].append({'Id': 12, 'NodeId': 10, 'EquipId': 3})
        self.assertIn('DUPLICATE_ATTACHMENT_PAIR', identity_errors(data))

    def test_inventory_datetime_encoding_does_not_invent_changes(self):
        before = identity(); after = copy.deepcopy(before)
        before['schemes'][0]['TimeStart'] = '2026-03-18T00:00:00'
        after['schemes'][0]['TimeStart'] = '2026-03-18T00:00'
        self.assertEqual(compare_inventory(before, after)['schemes']['changedIds'], [])
        after['schemes'][0]['TimeStart'] = '2026-03-18T00:00:00.003'
        self.assertEqual(compare_inventory(before, after)['schemes']['changedIds'], [5])
        after['schemes'][0]['TimeStart'] = '2026-03-18T00:00:00+03:00'
        self.assertEqual(compare_inventory(before, after)['schemes']['changedIds'], [5])
        after['schemes'][0]['TimeStart'] = 'unrecognized'
        self.assertEqual(compare_inventory(before, after)['schemes']['changedIds'], [5])

    def test_tgk01_row_identity_preserves_repeated_and_null_device_links(self):
        before = identity()
        before['tgk01'] += [dict(before['tgk01'][0], ID=9), dict(before['tgk01'][0], ID=10, EquipID=None)]
        self.assertEqual(identity_errors(before), [])
        after = copy.deepcopy(before)
        after['tgk01'][1]['SchemeMeasure'] = 'changed'
        self.assertEqual(compare_inventory(before, after)['tgk01']['changedIds'], [9])
        after['tgk01'][2]['EquipID'] = 999
        self.assertIn('BROKEN_RELATION:tgk01.EquipID', identity_errors(after))
        after['tgk01'][1]['ID'] = 8
        self.assertIn('DUPLICATE_ID:tgk01', identity_errors(after))
        with self.assertRaises(ValueError): compare_inventory(before, after)
        before['tgk01'][0].pop('ID')
        self.assertEqual(compare_inventory(before, after)['tgk01']['state'], 'ROW_IDENTITIES_UNAVAILABLE')
        self.assertIn('IDENTITY_ID_INVALID:tgk01', identity_errors(before, allow_legacy_tgk01=True))
        for row in before['tgk01']:
            row.pop('ID', None)
        self.assertEqual(identity_errors(before, allow_legacy_tgk01=True), [])

    def test_inventory_changes_and_missing_baseline_sections(self):
        before = identity(); after = copy.deepcopy(before)
        after['devices'][0]['SerialNumber'] = '002'
        del before['tgk01']
        changes = compare_inventory(before, after)
        self.assertEqual(changes['devices']['changedIds'], [3])
        self.assertEqual(changes['tgk01']['state'], 'BASELINE_OR_CURRENT_MISSING')


class CollectorTests(unittest.TestCase):
    def test_complete_capture_and_interruption_preserve_evidence(self):
        class Cursor:
            def __enter__(self): return self
            def __exit__(self, *args): pass
            def execute(self, sql): return self
            def fetchone(self): return ['fixture']
        class Connection:
            def cursor(self): return Cursor()
        values = {'environment': {'database': 'fixture', 'metadataVisibilityComplete': True},
                  'schema': schema(), 'identity': identity(), 'channels': [], 'permissions': []}
        def execute(connection, sql):
            name = next(n for n in values if (SQL_DIR / (n + '.sql')).read_text() == sql)
            if name == 'environment': return [[values[name]], []]
            if name == 'identity': return [values[name][key] for key in IDENTITIES]
            return values[name] if name == 'schema' else [values[name]]
        with tempfile.TemporaryDirectory() as directory:
            out = Path(directory) / 'capture'
            with patch('collect_dba_export.row_results', side_effect=execute):
                collect(Connection(), out, 'fixture', 'synthetic', 'tester', {})
            result, _ = validate_bundle(out)
            self.assertTrue(result['valid'])
            self.assertFalse(result['capabilityApproved'])
            self.assertIn('ARCHIVE_UNAVAILABLE:' + TABLES[0], result['unknowns'])
            with self.assertRaises(ValueError): collect(Connection(), out, 'fixture', 'id', 'tester', {})
            interrupted = Path(directory) / 'interrupted'
            with patch('collect_dba_export.row_results', side_effect=RuntimeError('failure')):
                with self.assertRaises(RuntimeError): collect(Connection(), interrupted, 'fixture', 'id', 'tester', {})
            self.assertFalse((interrupted / 'manifest.json').exists())
            with self.assertRaises(ValueError): collect(Connection(), Path(directory) / 'wrong', 'other-db', 'id', 'tester', {})

    def test_samples_bounded_allowlisted_and_explicit(self):
        table = TABLES[0]
        sql = sample_sql(table, ['EquipId', 'TimeStamp', 'SourceTime', 'Time', 'odd]name'], [1])[0]
        self.assertEqual(sql.count('TOP(36)'), 2)
        self.assertIn('[odd]]name]', sql)
        self.assertNotIn('FOR JSON', sql)
        with self.assertRaises(ValueError): sample_sql('other', [], [1])
        with self.assertRaises(ValueError): sample_sql(table, [], [1])
        with self.assertRaises(ValueError): sample_sql(table, ['EquipId', 'TimeStamp', 'SourceTime', 'Time'], ['1;delete'])

    def test_sql_2012_queries_have_no_server_json_dependency(self):
        for path in (SQL_DIR / (name + '.sql') for name in DATASETS[:-1]):
            self.assertNotRegex(path.read_text().upper(), r'FOR\s+JSON|JSON_QUERY|OPENJSON|STRING_AGG')

    def test_lossless_client_value_encoding(self):
        from decimal import Decimal
        from datetime import datetime
        self.assertEqual(json_value(Decimal('12345678901234567890.123456789')), '12345678901234567890.123456789')
        self.assertEqual(json_value(datetime(2026, 6, 10, 0, 0)), '2026-06-10T00:00:00')
        self.assertEqual(json_value(b'\x00\xff'), '0x00ff')
        self.assertIsNone(json_value(None))
        self.assertEqual(json_value(0), 0)
        with self.assertRaises(TypeError): json_value(object())
        with self.assertRaises(ValueError): dataset_value('environment', [[], []])
        with self.assertRaises(ValueError): dataset_value('identity', [[]])

    def test_odbc_rowsets_keep_null_zero_and_cursor_close(self):
        class Cursor:
            description = [('v',)]
            closed = False
            def execute(self, sql): pass
            def fetchall(self): return [(None,), (0,)]
            def nextset(self): return False
            def close(self): self.closed = True
        class Connection:
            c = Cursor()
            def cursor(self): return self.c
        connection = Connection()
        self.assertEqual(row_results(connection, 'SELECT'), [[{'v': None}, {'v': 0}]])
        self.assertTrue(connection.c.closed)


if __name__ == '__main__': unittest.main()
