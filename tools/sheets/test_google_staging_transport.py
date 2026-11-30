from datetime import datetime, timezone
from email.utils import format_datetime
import json
from ssl import SSLCertVerificationError
import unittest
from unittest.mock import MagicMock, call, patch

from google_retry_delay import retry_delay
from google_staging_credentials import exchange_assertion
import google_staging_transport as transport
from read_staging_events import ExportError, request

WORKBOOK = '/v4/spreadsheets/synthetic-workbook'


def connection(status, *, retry_after=None, body=b'{"result":true}'):
    client = MagicMock()
    response = client.getresponse.return_value.__enter__.return_value
    response.status = status
    response.getheader.return_value = retry_after
    response.read.return_value = body
    return client, response


class GoogleStagingTransportTest(unittest.TestCase):
    def test_retry_after_bounded_delay_dates_and_malformed_values(self):
        now = 1760000000
        recent, soon, later = (format_datetime(datetime.fromtimestamp(now + offset, timezone.utc), usegmt=True)
                               for offset in (-1, 4, 9))
        for value, expected in (
            (None, 1.25), ('invalid', 1.25), ('001', 1.25), ('5', 5), ('9' * 5000, None),
            ('0' * 5000 + '2', 2), ('7', None), (recent, 1.25), (soon, 4), (later, None),
        ):
            with self.subTest(expected=expected):
                self.assertEqual(retry_delay(0, value, now, .25), expected)

    def test_read_only_post_retries_throttling_and_service_unavailability(self):
        limited, quota = connection(429, retry_after='3')
        unavailable, error = connection(503)
        healthy, _ = connection(200)
        url = WORKBOOK + '/values:batchGetByDataFilter'
        payload = {'dataFilters': []}
        with patch.object(transport, 'HTTPSConnection', side_effect=[limited, unavailable, healthy]) as dial, patch.object(
                transport.time, 'sleep',
        ) as sleep, patch.object(transport.random, 'random', return_value=.25):
            self.assertEqual(request('test-token', url, payload), {'result': True})
        self.assertEqual(sleep.call_args_list, [call(3), call(2.25)])
        self.assertEqual(dial.call_count, 3)
        for client in (limited, unavailable, healthy):
            client.request.assert_called_once_with('POST', url, json.dumps(payload).encode('utf-8'), {
                'Authorization': 'Bearer test-token', 'Content-Type': 'application/json',
            })
            client.close.assert_called_once()
        quota.read.assert_not_called()
        error.read.assert_not_called()

    def test_permanent_or_long_deferral_failures_have_no_retry(self):
        for status, hint, body, message in (
            (429, '60', b'', 'HTTP 429'), (403, None, b'', 'HTTP 403'),
            (307, None, b'', 'HTTP 307'), (200, None, b'not JSON', 'malformed'),
        ):
            with self.subTest(status=status), patch.object(
                    transport, 'HTTPSConnection', return_value=connection(status, retry_after=hint, body=body)[0],
            ) as dial, patch.object(transport.time, 'sleep') as sleep:
                with self.assertRaisesRegex(ExportError, message):
                    request('test-token', WORKBOOK + '?fields=spreadsheetId')
                dial.assert_called_once()
                sleep.assert_not_called()
        invalid, _ = connection(200)
        invalid.request.side_effect = SSLCertVerificationError()
        with patch.object(transport, 'HTTPSConnection', return_value=invalid) as dial, patch.object(
                transport.time, 'sleep',
        ) as sleep:
            with self.assertRaisesRegex(ExportError, 'request failed'):
                request('test-token', WORKBOOK)
            with self.assertRaisesRegex(ExportError, 'read endpoint'):
                request('test-token', WORKBOOK + '/values:batchUpdate', {})
        dial.assert_called_once()
        sleep.assert_not_called()

    def test_token_exchange_retries_connection_reset_and_caps_attempts(self):
        reset, _ = connection(200)
        reset.request.side_effect = ConnectionResetError('private socket data')
        failed, _ = connection(502)
        states = [reset, failed, failed]
        with patch.object(transport, 'HTTPSConnection', side_effect=states) as dial, patch.object(
                transport.time, 'sleep',
        ) as sleep:
            with self.assertRaisesRegex(ExportError, 'HTTP 502'):
                exchange_assertion('synthetic.assertion')
        self.assertEqual(dial.call_count, 3)
        self.assertEqual(sleep.call_count, 2)
        self.assertEqual(dial.call_args.args, ('oauth2.googleapis.com',))

    def test_deadline_shortens_the_followup_connection_timeout(self):
        in_progress, _ = connection(503, retry_after='2')
        recovered, _ = connection(200)
        with patch.object(transport, 'HTTPSConnection', side_effect=[in_progress, recovered]) as dial, patch.object(
                transport.time, 'monotonic', side_effect=[0, 14, 16],
        ), patch.object(transport.time, 'sleep') as sleep:
            self.assertEqual(request('test-token', WORKBOOK), {'result': True})
        self.assertEqual(dial.call_args_list, [call('sheets.googleapis.com', timeout=15),
                                              call('sheets.googleapis.com', timeout=4)])
        sleep.assert_called_once_with(2)
