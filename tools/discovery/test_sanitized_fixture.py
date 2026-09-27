import json
from pathlib import Path
import unittest


class SanitizedFixtureTests(unittest.TestCase):
    def test_fixture_preserves_dependencies_and_anomalies(self):
        path=Path(__file__).resolve().parents[2]/'backend/src/test/resources/discovery/sanitized-vzljot.json'
        data=json.loads(path.read_text())
        self.assertFalse(data['mappingApproved'])
        devices={d['id'] for d in data['devices']};nodes={n['id'] for n in data['nodes']}
        addresses={a['id'] for a in data['addresses']};links={a['id']:a for a in data['attachments']}
        counts={d:0 for d in devices}
        for a in links.values():
            self.assertIn(a['deviceId'],devices);self.assertIn(a['nodeId'],nodes);counts[a['deviceId']]+=1
        self.assertIn(0,counts.values());self.assertTrue(any(n>1 for n in counts.values()))
        for n in data['nodes']:
            self.assertTrue(n['addressId'] is None or n['addressId'] in addresses)
        for a in data['addresses']:
            self.assertTrue(a['parentId'] is None or a['parentId'] in addresses)
        for s in data['schemes']:
            self.assertIn(s['nodeId'],nodes)
            if s['attachmentId'] is not None:
                self.assertEqual(links[s['attachmentId']]['nodeId'],s['nodeId'])
        for d in data['devices']:
            self.assertTrue(d['name'].startswith('Device '))
            self.assertTrue(d['serial'] is None or d['serial'].startswith('SERIAL-'))
        offsets=set()
        for archive in data['archives']:
            self.assertEqual(archive['timeZone'],'Europe/Moscow');self.assertIsNone(archive['qualitySemantics'])
            for row in archive['rows']:
                self.assertIn(row['deviceId'],devices)
                self.assertTrue(2000 <= int(row['sourceTime'][:4]) < 2010)
                offsets.add(row['sourceTime'][14:19])
                self.assertNotIn('EquipId',row)
                self.assertNotIn('SourceRowVersion',row)
        self.assertIn('00:00',offsets);self.assertIn('59:59',offsets)
