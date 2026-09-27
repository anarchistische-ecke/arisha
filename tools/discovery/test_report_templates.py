import hashlib
import json
from pathlib import Path
import tempfile
import unittest
from audit_report_templates import DATE, HOUR, PREFIX, SOURCES, audit, parse_plan, verify_sources

TABLE = 'Table_TV7_Present_Hour'

def sql(expression):
    return (f'SELECT {DATE}, {HOUR}, {expression} FROM {TABLE} '
            'WHERE EquipId = ? AND SourceTime BETWEEN ? AND ? '
            'AND NOT (CONVERT(date, SourceTime) = ? AND DATEPART(HOUR, SourceTime) = 1) ORDER BY SourceTime')


def plan(expression):
    return {'deviceType': 'Test', 'scheme': 'SI-1', 'supportedByReference': True,
            'columnCount': 3, 'sql': sql(expression)}


class ReportTemplateTests(unittest.TestCase):
    def test_exact_positions_distinguish_literal_and_column(self):
        literal = parse_plan(sql("N'-' AS c3"), 3)
        column = parse_plan(sql("COALESCE(CONVERT(nvarchar(50), [M3]), N'-') AS c3"), 3)
        self.assertEqual(literal['slots'][2], {'position': 3, 'kind': 'LITERAL', 'value': '-'})
        self.assertEqual(column['slots'][2], {'position': 3, 'kind': 'COLUMN', 'column': 'M3'})
        self.assertEqual(literal['endDateExcludedHour'], 1)

    def test_changed_query_or_reordered_slots_fail_closed(self):
        valid = sql("N'-' AS c3")
        for changed in (valid.replace('AS c3', 'AS c4'), valid.replace('BETWEEN', 'NOT BETWEEN'),
                        valid.replace('ORDER BY SourceTime', ''), valid.replace("N'-' AS c3", 'GETDATE() AS c3')):
            with self.assertRaises(ValueError):
                parse_plan(changed, 3)
        with self.assertRaises(ValueError):
            parse_plan(valid, 4)

    def test_missing_schema_null_occupancy_and_unsupported_stay_distinct(self):
        p = plan("COALESCE(CONVERT(nvarchar(50), [M3]), N'-') AS c3")
        metadata = [{'tableName': TABLE, 'channel': 'M3', 'sqlType': 'float', 'unitLabel': None}]
        coverage = {'tables': [{'table': TABLE, 'channels': [{'column': 'M3', 'nonNullRows': 0, 'zeroRows': 0}]}]}
        expected = [('MISSING_COLUMN', [], coverage), ('NO_OCCUPANCY_EVIDENCE', metadata, {'tables': []}),
                    ('ALL_NULL_IN_BACKUP', metadata, coverage)]
        for status, catalog, counts in expected:
            result = audit([p], catalog, counts)[0]
            self.assertFalse(result['approved'])
            self.assertEqual(result['slots'][2]['evidence'], status)
        unsupported = audit([{'supportedByReference': False, 'scheme': 'SI-4'}], [], {'tables': []})[0]
        self.assertNotIn('slots', unsupported)
        self.assertFalse(unsupported['approved'])
        with self.assertRaises(ValueError):
            audit([p], metadata * 2, coverage)

    def test_pinned_source_change_is_rejected_before_execution(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            files = []
            for name in SOURCES:
                path = root/(PREFIX+name)
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_bytes(b'original')
                files.append({'path': PREFIX+name, 'sha256': hashlib.sha256(b'original').hexdigest()})
            verify_sources(root, {'files': files})
            path.write_bytes(b'changed')
            with self.assertRaises(ValueError):
                verify_sources(root, {'files': files})

    def test_retained_audit_has_complete_unapproved_reference_matrix(self):
        root = Path(__file__).resolve().parents[2]
        doc = json.loads((root/'docs/discovery/report-template-audit.json').read_text())
        self.assertFalse(doc['approved'])
        self.assertFalse(doc['numericalParityVerified'])
        supported = [p for p in doc['plans'] if p['supportedByReference']]
        unsupported = [p for p in doc['plans'] if not p['supportedByReference']]
        self.assertEqual((len(supported), len(unsupported)), (16, 2))
        slots = [s for p in supported for s in p['slots'] if s['kind'] == 'COLUMN']
        self.assertEqual(len(slots), 196)
        self.assertTrue(all(s['existsInRestoredSchema'] for s in slots))
        self.assertEqual(sum(s['evidence']=='ALL_NULL_IN_BACKUP' for s in slots), 10)
        for p in supported:
            self.assertFalse(p['approved'])
            self.assertEqual(p['columnCount'], {'SI-1': 20, 'SI-4': 26, 'SI-5': 33}[p['scheme']])
