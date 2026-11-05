import copy
import json
import unittest

from issue_retention_fixture import frozen_issues


class IssueRetentionEvidenceTest(unittest.TestCase):
    def setUp(self):
        self.rows = {
            'issue': [{'id': 'issue', 'state': 'IN_PROGRESS', 'version': 5, 'resolved_at': None}],
            'issue_comment': [{'id': 'comment', 'event_id': 'e2', 'work_log': True}],
            'issue_transition': [{'id': str(i), 'event_id': 'e' + str(i)} for i in range(3, 6)],
            'issue_command': [{'id': str(i), 'event_id': 'e' + str(i),
                               'response_snapshot': {'version': i}} for i in range(6)],
            'change_event': [{'id': 'e' + str(i), 'metadata': {'reason': 'fixture'}} for i in range(6)],
            'outbox_event': [{'id': str(i), 'payload': {'changeEventId': 'e' + str(i)}} for i in range(6)],
        }

    def sql(self, query):
        for table, rows in self.rows.items():
            if 'FROM ' + table + ' t WHERE' in query:
                return json.dumps(rows)
        raise AssertionError(query)

    def test_every_retained_table_payload_affects_the_evidence(self):
        original = frozen_issues(self.sql)
        saved = copy.deepcopy(self.rows)
        for table in self.rows:
            with self.subTest(table=table):
                self.rows[table][0]['additional_payload'] = 'changed'
                self.assertNotEqual(original, frozen_issues(self.sql))
                self.rows = copy.deepcopy(saved)
        self.rows['issue_command'][0]['response_snapshot']['version'] = 999
        self.assertNotEqual(original, frozen_issues(self.sql))

    def test_missing_evidence_and_broken_event_links_cannot_pass(self):
        saved = copy.deepcopy(self.rows)
        for table in self.rows:
            with self.subTest(table=table):
                self.rows[table].pop()
                with self.assertRaisesRegex(RuntimeError, 'cardinalities'):
                    frozen_issues(self.sql)
                self.rows = copy.deepcopy(saved)
        self.rows['issue_command'][0]['event_id'] = 'foreign'
        with self.assertRaisesRegex(RuntimeError, 'links'):
            frozen_issues(self.sql)
        self.rows = copy.deepcopy(saved)
        self.rows['outbox_event'][0]['payload']['changeEventId'] = 'foreign'
        with self.assertRaisesRegex(RuntimeError, 'links'):
            frozen_issues(self.sql)


if __name__ == '__main__':
    unittest.main()
