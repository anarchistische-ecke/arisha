from pathlib import Path
import tempfile
import unittest
from verify import check_database_suites, REQUIRED_DATABASE_SUITES


class GateTests(unittest.TestCase):
    def test_missing_empty_skipped_or_failed_database_suite_is_rejected(self):
        with tempfile.TemporaryDirectory() as folder:
            root=Path(folder); source=root/'src'; reports=root/'reports'; source.mkdir(); reports.mkdir()
            for name in REQUIRED_DATABASE_SUITES:
                (source/(name+'.java')).write_text('TEST_POSTGRES_URL')
                if name != 'AuthenticationIntegrationTest':
                    (reports/('TEST-'+name+'.xml')).write_text('<testsuite name="test.'+name+'" tests="2" skipped="0"/>')
            with self.assertRaises(RuntimeError): check_database_suites(source,reports)
            for attributes in ['tests="0"', 'tests="2" skipped="1"', 'tests="2" failures="1"', 'tests="2" errors="1"']:
                (reports/'TEST-auth.xml').write_text('<testsuite name="test.AuthenticationIntegrationTest" '+attributes+'/>')
                with self.assertRaises(RuntimeError): check_database_suites(source,reports)

    def test_pass_requires_auth_and_every_discovered_database_suite(self):
        with tempfile.TemporaryDirectory() as folder:
            root=Path(folder); source=root/'src'; reports=root/'reports'; source.mkdir(); reports.mkdir()
            for name in REQUIRED_DATABASE_SUITES | {'OtherIntegrationTest'}:
                (source/(name+'.java')).write_text('TEST_POSTGRES_URL')
                (reports/('TEST-'+name+'.xml')).write_text('<testsuite name="test.'+name+'" tests="2" skipped="0"/>')
            self.assertEqual(check_database_suites(source,reports),2*(len(REQUIRED_DATABASE_SUITES)+1))
            (source/'AuthenticationIntegrationTest.java').unlink()
            with self.assertRaises(RuntimeError): check_database_suites(source,reports)


if __name__=='__main__': unittest.main()
