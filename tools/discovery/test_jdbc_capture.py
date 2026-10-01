import json
from pathlib import Path
import tempfile
import unittest
from capture_jdbc_evidence import (load_credentials, publish_metadata_bundle, load_sample_selection,
                                   bounded_query, collect_bounded_samples)
from collect_mapping import TABLES
from test_source_read_grants import fixture
from discovery_bundle import DATASETS, validate_bundle, utcnow, write_new
from test_discovery_bundle import identity, schema


class PrivateDiscoveryCredentialsTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.file = Path(self.temp.name) / 'credentials.json'
        self.file.write_text(json.dumps({'username': 'vzljot_operations_discovery', 'password': 'synthetic-$#-fixture'}))
        self.file.chmod(0o600)

    def test_private_credentials_preserve_special_characters(self):
        self.assertEqual(load_credentials(self.file)['password'], 'synthetic-$#-fixture')

    def test_public_file_and_symlink_are_rejected(self):
        self.file.chmod(0o644)
        with self.assertRaises(ValueError): load_credentials(self.file)
        self.file.chmod(0o600)
        link = self.file.with_name('link'); link.symlink_to(self.file)
        with self.assertRaises(ValueError): load_credentials(link)

    def test_multiline_password_cannot_inject_container_environment(self):
        for invalid in ['line\nOTHER_KEY=value', 'line\rnew', 'nul\0value', '']:
            self.file.write_text(json.dumps({'username': 'fixture', 'password': invalid}))
            with self.assertRaises(ValueError): load_credentials(self.file)
        self.file.write_text('[]')
        with self.assertRaises(ValueError): load_credentials(self.file)


class MetadataBundleTest(unittest.TestCase):
    def test_complete_capture_is_intact_but_does_not_approve_capabilities_or_samples(self):
        with tempfile.TemporaryDirectory() as temporary:
            output = Path(temporary)
            data = {'environment': {'database': 'fixture', 'collectorLogin': 'discovery', 'metadataVisibilityComplete': True},
                    'schema': schema(), 'identity': identity(), 'channels': [], 'permissions': []}
            for name, value in data.items(): write_new(output / (name + '.json'), value)
            status = {'datasets': {name: {'status': 'COLLECTED'} for name in DATASETS[:-1]},
                      'capturedAtUtc': utcnow(), 'finishedAtUtc': utcnow(), 'queries': {}}
            self.assertTrue(publish_metadata_bundle(output, status, 'fixture-source'))
            result, _ = validate_bundle(output)
            self.assertTrue(result['valid'])
            self.assertFalse(result['capabilityApproved'])
            self.assertIn('CROSS_QUERY_CONSISTENCY_NOT_ESTABLISHED', result['unknowns'])
            self.assertIn('APPLICATION_READ_PERMISSIONS_REVIEW_REQUIRED', result['unknowns'])

    def test_partial_capture_never_publishes_complete_manifest(self):
        with tempfile.TemporaryDirectory() as temporary:
            output = Path(temporary)
            self.assertFalse(publish_metadata_bundle(output, {'datasets': {'identity': {'status': 'UNAVAILABLE'}}}, 'fixture'))
            self.assertFalse((output / 'manifest.json').exists())


class BoundedJdbcSamplesTest(unittest.TestCase):
    def setUp(self):
        self.schema = fixture()
        for table in TABLES:
            for ordinal, name in [(4, 'SourceTime'), (5, 'Time')]:
                self.schema['columns'].append({'schemaName': 'dbo', 'tableName': table,
                                              'column_id': ordinal, 'columnName': name})
        self.identity = identity()
        self.table = TABLES[0]
        self.row = {'EquipId': 3, 'TimeStamp': 1, 'SO_in#1_Temperature': None, 'SourceTime': None, 'Time': None}

    def test_private_explicit_selection_rejects_invalid_or_injectable_ids(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / 'selection.json'
            for invalid in [{self.table: [True]}, {self.table: [0]}, {self.table: [3, 3]},
                            {self.table: []}, {self.table: [1, 2, 3, 4]}, {self.table: ['1; DELETE']},
                            {'Equip': [3]}, []]:
                path.write_text(json.dumps(invalid)); path.chmod(0o600)
                with self.assertRaises(ValueError): load_sample_selection(path)
            path.write_text(json.dumps({self.table: [3]}))
            self.assertEqual(load_sample_selection(path), {self.table: [3]})
            path.chmod(0o644)
            with self.assertRaises(ValueError): load_sample_selection(path)
            link = path.with_name('link'); link.symlink_to(path)
            with self.assertRaises(ValueError): load_sample_selection(link)

    def test_unknown_inventory_owner_prevents_any_query(self):
        called = []
        with self.assertRaisesRegex(ValueError, 'absent'):
            collect_bounded_samples(self.schema, self.identity, {self.table: [999]}, lambda *args: called.append(args))
        self.assertEqual(called, [])

    def test_explicit_owner_samples_preserve_nulls_and_zero_and_partial_selection(self):
        row = {**self.row, 'SO_in#1_Temperature': '0.000'}
        def run(table, query):
            self.assertEqual(table, self.table)
            self.assertIn('WHERE EquipId=3', query)
            self.assertEqual(query.count('TOP(36)'), 2)
            self.assertIn('i.is_disabled=0', query)
            self.assertIn('i.has_filter=0', query)
            self.assertNotIn('COUNT(', query)
            return {'status': 'COLLECTED', 'results': [[row]]}
        samples, queries = collect_bounded_samples(self.schema, self.identity, {self.table: [3]}, run)
        self.assertEqual(samples[0]['rows'], [row])
        self.assertEqual(set(queries), {self.table})
        self.assertTrue(all(sample['status'] == 'NOT_SELECTED' for sample in samples[1:]))

    def test_per_device_bound_wrong_owner_extra_column_and_result_count_rejected(self):
        for sets in [[[self.row] * 73], [[{**self.row, 'EquipId': 99}]],
                     [[{**self.row, 'Password': 'synthetic secret'}]], [[self.row], [self.row]], []]:
            with self.subTest(sets=len(sets)), self.assertRaises(ValueError):
                collect_bounded_samples(self.schema, self.identity, {self.table: [3]},
                                        lambda *args: {'status': 'COLLECTED', 'results': sets})

    def test_unavailable_archive_is_explicit_and_other_archives_remain_unselected(self):
        samples, _ = collect_bounded_samples(self.schema, self.identity, {self.table: [3]},
            lambda *args: {'status': 'UNAVAILABLE', 'errorCode': 50013, 'sqlState': 'S0001'})
        self.assertEqual(samples[0]['status'], 'UNAVAILABLE')
        self.assertEqual(samples[0]['errorCode'], 50013)
        self.assertEqual(samples[0]['rows'], [])

    def test_query_rejects_non_allowlisted_tables_and_preserves_bracketed_channels(self):
        with self.assertRaises(ValueError): bounded_query('Equip', ['EquipId', 'TimeStamp', 'SourceTime', 'Time'], [3])
        sql = bounded_query(self.table, list(self.row), [3])
        self.assertIn('[SO_in#1_Temperature]', sql)
        self.assertNotIn('EXEC ', sql)

    def test_manifest_hashes_nonempty_samples_and_remains_unapproved(self):
        with tempfile.TemporaryDirectory() as directory:
            output = Path(directory)
            data = {'environment': {'database': 'fixture', 'collectorLogin': 'discovery', 'metadataVisibilityComplete': True},
                    'schema': schema(), 'identity': identity(), 'channels': [], 'permissions': []}
            for name, value in data.items(): write_new(output / (name + '.json'), value)
            samples, _ = collect_bounded_samples(self.schema, self.identity, {self.table: [3]},
                lambda *args: {'status': 'COLLECTED', 'results': [[self.row]]})
            status = {'datasets': {name: {'status': 'COLLECTED'} for name in DATASETS[:-1]},
                      'capturedAtUtc': utcnow(), 'finishedAtUtc': utcnow(), 'queries': {},
                      'sampleQueries': {self.table: 'query-hash'}}
            self.assertTrue(publish_metadata_bundle(output, status, 'fixture', samples, {self.table: [3]}))
            manifest = json.loads((output / 'manifest.json').read_text())
            self.assertEqual(manifest['files']['readings.json']['sampleRowCounts'][self.table], 1)
            self.assertEqual(manifest['sampleSelection'], {self.table: [3]})
            self.assertEqual(manifest['sampleQueries'], status['sampleQueries'])
            self.assertFalse(manifest['consistentSnapshot'])
            self.assertFalse(manifest['capabilityApproved'])
            self.assertTrue(validate_bundle(output)[0]['valid'])


if __name__ == '__main__': unittest.main()
