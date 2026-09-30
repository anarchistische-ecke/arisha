import json
from pathlib import Path
import tempfile
import unittest

from assess_permission_scope import assess, expected_columns, inspect


class PermissionScopeAssessmentTest(unittest.TestCase):
    def test_exact_pilot_scope_and_distinct_discovery_scope(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            grants = root / 'grants.sql'
            grants.write_text('GRANT SELECT ON OBJECT::dbo.Equip (Id, Name) TO [app];\n')
            app = root / 'app.json'
            discovery = root / 'discovery.json'
            row = lambda column, selected: dict(schemaName='dbo', tableName='Equip', columnName=column,
                                                 canSelect=selected, canUpdateObject=0, canDeleteObject=0)
            app.write_text(json.dumps([row('Id', 1), row('Name', 1)]))
            discovery.write_text(json.dumps([row('Id', 1), row('Name', 0)]))
            result = assess(app, discovery, grants)
            self.assertTrue(result['pilotGrantMatches'])
            self.assertFalse(result['capabilityApproved'])
            self.assertEqual(result['discovery']['applicationOnlyColumns'], [['equip', 'name']])

    def test_unknown_or_duplicate_evidence_fails_closed(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / 'permissions.json'
            row = dict(schemaName='dbo', tableName='Equip', columnName='Id',
                       canSelect=None, canUpdateObject=0, canDeleteObject=0)
            path.write_text(json.dumps([row]))
            with self.assertRaises(ValueError): inspect(path)
            row['canSelect'] = 1
            path.write_text(json.dumps([row, row]))
            with self.assertRaises(ValueError): inspect(path)

    def test_unrecognized_grant_line_fails_closed(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / 'grants.sql'
            path.write_text('GRANT SELECT ON OBJECT::dbo.Equip TO [app];\n')
            with self.assertRaises(ValueError): expected_columns(path)


if __name__ == '__main__':
    unittest.main()
