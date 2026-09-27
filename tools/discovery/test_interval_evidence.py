from datetime import datetime
import json
from pathlib import Path
import unittest
from investigate_intervals import sanitize_transitions


class IntervalEvidenceTests(unittest.TestCase):
    def test_observed_transitions_preserve_hourly_time_without_approving_source_adjustments(self):
        p=Path(__file__).resolve().parents[2]/'backend/src/test/resources/discovery/tv7-transition-pairs.json'
        fixture=json.loads(p.read_text())
        self.assertFalse(fixture['intervalApproved'])
        self.assertEqual(len(fixture['pairs']),30)
        gaps=set()
        for pair in fixture['pairs']:
            delta=lambda key:(datetime.fromisoformat(pair['after'][key])-datetime.fromisoformat(pair['before'][key])).total_seconds()
            self.assertEqual(delta('sourceTime'),pair['observedSourceGapSeconds'])
            self.assertEqual(delta('time'),3600)
            self.assertEqual(pair['keyDelta'],3600)
            gaps.add(delta('sourceTime'))
            self.assertNotIn('EquipId',pair)
        self.assertEqual(gaps,{1,7199})

    def test_sanitization_preserves_relative_dates_and_removes_ids(self):
        raw={'EquipId':87654,'previousTimeStamp':123,'TimeStamp':3723,'previousSourceTime':'2026-09-22T01:00:00','SourceTime':'2026-09-22T02:59:59',
             'previousTime':'2026-09-22T01:59:59','Time':'2026-09-22T02:59:59','sourceGapSeconds':7199,'timeGapSeconds':3600}
        out=sanitize_transitions([raw])
        self.assertEqual(out['pairs'][0]['before']['sourceTime'],'2000-01-01T01:00:00')
        self.assertNotIn('87654',json.dumps(out))
        self.assertFalse(out['intervalApproved'])
