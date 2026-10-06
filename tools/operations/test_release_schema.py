import copy
import json
import unittest

import release_schema as schema


class ReleaseSchemaTest(unittest.TestCase):
    def setUp(self):
        self.rows = [{'version': '1', 'description': 'Identity baseline', 'type': 'SQL',
                      'script': 'V1__identity.sql', 'checksum': -2147483648, 'success': True},
                     {'version': '16', 'description': 'Operational telemetry', 'type': 'SQL',
                      'script': 'V16__telemetry.sql', 'checksum': 2147483647, 'success': True}]

    def test_capture_is_bounded_and_ignores_host_execution_bookkeeping(self):
        def sql(statement):
            self.assertIn('LIMIT 513', statement);self.assertIn('ORDER BY installed_rank', statement)
            self.assertNotIn('installed_on', statement);self.assertNotIn('execution_time', statement)
            return json.dumps(self.rows)
        value = schema.capture(sql)
        self.assertEqual(value, schema.validate(value));self.assertEqual(self.rows, value['migrations'])

    def test_checksum_order_or_content_changes_are_detected(self):
        original = schema.contract(self.rows)
        changed = copy.deepcopy(self.rows);changed[1]['checksum'] -= 1
        self.assertNotEqual(original, schema.contract(changed))
        self.assertNotEqual(original, schema.contract(list(reversed(self.rows))))
        with self.assertRaisesRegex(ValueError, 'content/hash'): schema.validate(original | {'sha256': 'f'*64})

    def test_failed_duplicate_unknown_or_out_of_range_rows_are_refused(self):
        for field, value in (('success', False), ('success', 1), ('type', 'JAVA'), ('version', None),
                             ('script', '../V16__telemetry.sql'), ('checksum', True), ('checksum', 2**31)):
            rows = copy.deepcopy(self.rows);rows[1][field] = value
            with self.subTest(field=field, value=value), self.assertRaises(ValueError): schema.contract(rows)
        with self.assertRaises(ValueError): schema.contract([self.rows[0], self.rows[0]])

    def test_empty_oversized_or_extra_fields_do_not_become_a_valid_contract(self):
        for rows in ([], self.rows*257, [self.rows[0] | {'installed_on': 'private'}]):
            with self.assertRaises(ValueError): schema.contract(rows)
        with self.assertRaises(ValueError): schema.capture(lambda _: ' '*(512*1024+1))
        with self.assertRaises(ValueError): schema.validate(schema.contract(self.rows) | {'extra': True})


if __name__ == '__main__': unittest.main()
