import json
from pathlib import Path
import tempfile
import unittest
from capture_jdbc_evidence import load_credentials, publish_metadata_bundle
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


if __name__ == '__main__': unittest.main()
