import json
import unittest
from unittest.mock import Mock, patch

from read_staging_events import ExportError
from staging_intake_poll import poll_once

WORKBOOK = 'synthetic-workbook'


def checkpoint(row=5):
    return {'workbookId': WORKBOOK, 'eventTabId': 0, 'lastLogRow': row}


class StagingIntakePollTest(unittest.TestCase):
    def test_replays_anchor_and_fits_a_byte_bounded_prefix(self):
        fetch = Mock(return_value=[['first'], ['Я'], ['will not fit']])
        submit = Mock(return_value={'lastLogRow': 6, 'ingestedRows': 1, 'replayedRows': 1, 'states': {'VERSION_MATCH': 1}})
        with patch('staging_intake_poll.MAX_BODY_BYTES', 18):
            self.assertEqual(poll_once(WORKBOOK, 0, 500, checkpoint, fetch, submit), submit.return_value)
        fetch.assert_called_once_with(5, 500)
        first, data = submit.call_args.args
        self.assertEqual((first, len(data)), (5, 18))
        self.assertEqual(json.loads(data), [['first'], ['Я']])

    def test_rejects_only_anchor_if_another_row_cannot_fit(self):
        submit = Mock()
        with patch('staging_intake_poll.MAX_BODY_BYTES', 12), self.assertRaisesRegex(ExportError, 'byte limit'):
            poll_once(WORKBOOK, 0, 2, checkpoint, lambda *_: [['first'], ['other']], submit)
        submit.assert_not_called()

    def test_empty_new_log_and_missing_existing_anchor(self):
        submit = Mock()
        fetch = Mock(return_value=[])
        self.assertEqual(poll_once(WORKBOOK, 0, 100, lambda: checkpoint(1), fetch, submit)['lastLogRow'], 1)
        fetch.assert_called_once_with(2, 100)
        submit.assert_not_called()
        with self.assertRaisesRegex(ExportError, 'previously retained row'):
            poll_once(WORKBOOK, 0, 100, checkpoint, fetch, submit)

    def test_target_cap_and_concurrent_receipt(self):
        valid = {'lastLogRow': 100001, 'ingestedRows': 0, 'replayedRows': 2, 'states': {}}
        fetch = Mock(return_value=[['anchor'], ['next']])
        submit = Mock(return_value=valid)
        self.assertEqual(poll_once(WORKBOOK, 0, 500, lambda: checkpoint(99999), fetch, submit), valid)
        fetch.assert_called_once_with(99999, 3)
        with self.assertRaisesRegex(ExportError, 'checkpoint'):
            poll_once(WORKBOOK, 1, 500, checkpoint, fetch, submit)
        for invalid in ({**valid, 'replayedRows': True}, {**valid, 'lastLogRow': 99999},
                        {**valid, 'ingestedRows': 1, 'replayedRows': 1, 'states': {'VERSION_MATCH': 1}}):
            submit.return_value = invalid
            with self.assertRaisesRegex(ExportError, 'receipt'):
                poll_once(WORKBOOK, 0, 500, lambda: checkpoint(99999), fetch, submit)
