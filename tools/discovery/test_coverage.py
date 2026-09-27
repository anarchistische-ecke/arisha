import unittest
import json
from datetime import datetime
from pathlib import Path
from profile_coverage import classify, summarize


class CoverageTests(unittest.TestCase):
    def test_source_switches_are_not_missing_intervals(self):
        for source in (1, 7199, None):
            self.assertEqual(classify(3600, source), ('HOURLY_SOURCE_DISCONTINUITY', 0))
        self.assertEqual(classify(3600, 3600), ('HOURLY', 0))

    def test_only_positive_whole_hour_gaps_estimate_slots(self):
        self.assertEqual(classify(10800, 10800), ('CANDIDATE_GAP', 2))
        for delta in (1, 3599, 3600.001, 7199):
            self.assertEqual(classify(delta, delta), ('NON_HOURLY_TIME', 0))
        for delta in (0, -3600):
            self.assertEqual(classify(delta, delta), ('NON_INCREASING_TIME', 0))
        self.assertEqual(classify(None, 3600), ('UNKNOWN_TIME', 0))

    def test_summary_counts_pairs_and_keeps_private_ids_out(self):
        identity = {'devices': [{'Id': 99, 'EquipTypeId': 7}, {'Id': 100, 'EquipTypeId': 7},
                                {'Id': 101, 'EquipTypeId': 8}], 'types': [{'Id': 7, 'Name': 'Test'}]}
        coverage = [{'EquipId': i, 'rows': n, 'nullTimeRows': 0, 'nullSourceTimeRows': 0}
                    for i, n in [(99, 5), (102, 1)]]
        gaps = [{'EquipId': 99, 'timeGapSeconds': t, 'sourceGapSeconds': s, 'pairs': n}
                for t, s, n in [(3600, 7199, 1), (7200, 7200, 3)]]
        result = summarize('test', coverage, gaps, identity)
        self.assertEqual(result['rows'], 6)
        self.assertEqual(result['missingOwners'], 1)
        self.assertEqual(result['registeredDevicesOfObservedTypesWithoutRows'], 1)
        self.assertEqual(result['candidateMissingSlots'], 3)
        self.assertEqual(result['devicesWithCandidateGaps'], 1)
        self.assertNotIn('EquipId', str(result))
        with self.assertRaises(ValueError):
            summarize('test', coverage, gaps[:1], identity)

    def test_empty_archive_has_no_inferred_support_or_missing_slots(self):
        result = summarize('test', [], [], {'devices': [], 'types': []})
        self.assertEqual(result['candidateMissingSlots'], 0)
        self.assertEqual(result['observedRegisteredTypes'], [])

    def test_retained_pairs_reconcile_to_full_scan(self):
        root = Path(__file__).resolve().parents[2]
        fixture = json.loads((root/'backend/src/test/resources/discovery/hourly-continuity-pairs.json').read_text())
        summary = json.loads((root/'docs/discovery/hourly-continuity-summary.json').read_text())
        summaries = {r['table']: r for r in summary['tables']}
        self.assertFalse(summary['intervalApproved'])
        self.assertEqual(sum(r['rows'] for r in summary['tables']), 2586133)
        self.assertEqual(sum(len(f['pairs']) for f in fixture), 36)
        slots = 0
        for family in fixture:
            self.assertFalse(family['intervalApproved'])
            categories = {}
            for pair in family['pairs']:
                delta = lambda key: (datetime.fromisoformat(pair['after'][key]) -
                                     datetime.fromisoformat(pair['before'][key])).total_seconds()
                self.assertEqual(delta('time'), pair['observedTimeGapSeconds'])
                self.assertEqual(delta('sourceTime'), pair['observedSourceGapSeconds'])
                category, missing = classify(delta('time'), delta('sourceTime'))
                categories[category] = categories.get(category, 0) + 1
                slots += missing
                self.assertNotIn('EquipId', pair)
            for category, count in categories.items():
                self.assertEqual(count, summaries[family['table']]['pairsByCategory'][category])
        self.assertEqual(slots, 31563)
