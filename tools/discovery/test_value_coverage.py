import unittest
import json
from pathlib import Path
from profile_values import columns_for, count_sql, summarize

TABLE = 'Table_TV7_Present_Hour'
COLUMNS = [{'tableName': TABLE, 'channel': 'Value', 'sqlType': 'float'},
           {'tableName': TABLE, 'channel': 'Raw', 'sqlType': 'varbinary'}]


class ValueCoverageTests(unittest.TestCase):
    def test_null_zero_nonzero_are_separate_and_counts_are_weighted(self):
        devices = [{'EquipId': 8765, 'rows': 4, 'n0': 3, 'z0': 1, 'n1': 0},
                   {'EquipId': 9876, 'rows': 2, 'n0': 0, 'z0': 0, 'n1': 2}]
        result = summarize(TABLE, COLUMNS, devices)
        value, raw = result['channels']
        self.assertEqual((value['nullRows'], value['zeroRows'], value['nonZeroRows']), (3, 1, 2))
        self.assertEqual((value['devicesWithAllNullRows'], value['devicesWithPartialNullRows'], value['devicesWithNoNullRows']), (1, 1, 0))
        self.assertIsNone(raw['zeroRows'])
        self.assertIsNone(raw['nonZeroRows'])
        self.assertNotIn('8765', str(result))
        self.assertFalse(value['semanticApproved'])

    def test_all_null_and_zero_only_are_not_conflated(self):
        null = summarize(TABLE, COLUMNS[:1], [{'EquipId': 1, 'rows': 5, 'n0': 0, 'z0': 0}])
        zero = summarize(TABLE, COLUMNS[:1], [{'EquipId': 1, 'rows': 5, 'n0': 5, 'z0': 5}])
        self.assertEqual(null['allNullChannels'], 1)
        self.assertEqual(zero['noNullChannels'], 1)
        self.assertEqual(zero['channels'][0]['nonZeroRows'], 0)
        empty = summarize(TABLE, COLUMNS, [])
        self.assertEqual(empty['allNullChannels'], 0)
        self.assertEqual(empty['noNullChannels'], 0)

    def test_invalid_aggregate_counts_fail_closed(self):
        for n, z in [(6, 0), (-1, 0), (2, 3), (2, -1), (2.5, 0)]:
            with self.assertRaises(ValueError):
                summarize(TABLE, COLUMNS[:1], [{'EquipId': 1, 'rows': 5, 'n0': n, 'z0': z}])
        d = {'EquipId': 1, 'rows': 5, 'n0': 2, 'z0': 1}
        with self.assertRaises(ValueError):
            summarize(TABLE, COLUMNS[:1], [d, d])

    def test_sql_preserves_types_and_quotes_identifiers(self):
        sql = count_sql(TABLE, COLUMNS + [{'channel': 'odd]name', 'sqlType': 'datetime'}])
        self.assertIn('COUNT_BIG([odd]]name]) AS n2', sql)
        self.assertIn('[Value]=0', sql)
        wide = count_sql(TABLE, [{'channel': 'Channel' + str(i), 'sqlType': 'float'} for i in range(230)])
        self.assertLess(max(map(len, wide.splitlines())), 256)
        self.assertNotIn('[Raw]=0', sql)
        self.assertNotIn('[odd]]name]=0', sql)
        with self.assertRaises(ValueError):
            count_sql('unreviewed', COLUMNS)
        with self.assertRaises(ValueError):
            columns_for(COLUMNS * 2, TABLE)
        self.assertEqual(columns_for(COLUMNS + [{'tableName': TABLE, 'channel': 'Time'}], TABLE), COLUMNS)

    def test_published_counts_reconcile_without_private_payloads(self):
        root = Path(__file__).resolve().parents[2]
        doc = json.loads((root/'docs/discovery/channel-value-summary.json').read_text())
        mappings = json.loads((root/'docs/discovery/archive-mapping-candidates.json').read_text())
        self.assertFalse(doc['approved'])
        self.assertEqual(doc['sourceBackupSha256'], mappings['sourceBackupSha256'])
        expected = {m['archive']: m for m in mappings['mappings']}
        self.assertEqual(len(doc['tables']), 11)
        for table in doc['tables']:
            self.assertEqual(table['rows'], expected[table['table']]['coverage']['rows'])
            self.assertEqual({c['column'] for c in table['channels']},
                             {c['column'] for c in expected[table['table']]['channels']})
            self.assertEqual(sum(table[k] for k in ('allNullChannels', 'partialNullChannels', 'noNullChannels')),
                             len(table['channels']))
            for c in table['channels']:
                self.assertFalse(c['semanticApproved'])
                self.assertEqual(c['rows'], table['rows'])
                self.assertEqual(c['nullRows'] + c['nonNullRows'], c['rows'])
                self.assertEqual(sum(c[k] for k in ('devicesWithAllNullRows', 'devicesWithPartialNullRows', 'devicesWithNoNullRows')),
                                 table['devicesWithRows'])
                if c['zeroRows'] is not None:
                    self.assertEqual(c['zeroRows'] + c['nonZeroRows'], c['nonNullRows'])
                else:
                    self.assertIsNone(c['nonZeroRows'])
        serialized = json.dumps(doc)
        for key in ('EquipId', 'SerialNumber', 'samples', 'measurements'):
            self.assertNotIn('"' + key + '"', serialized)
