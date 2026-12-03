import json
import tempfile
import unittest
from datetime import datetime, timezone
from pathlib import Path
from unittest.mock import Mock, patch
from uuid import uuid4

from host_alert_delivery import config, forward, initialize, private_json
from host_alert_webhook import HostAlertWebhook


class HostAlertDeliveryTest(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.root = Path(directory.name)
        self.state = self.root / 'checkpoint.json'
        self.events = self.root / 'events.jsonl'
        self.status = self.root / 'status.json'
        (self.root / '.monitor.lock').touch()
        self.when = '2026-11-30T03:30:00+03:00'
        self.codes = {'APP_DOWN'}
        self.events.touch()
        self.status.write_text(json.dumps({'checkedAtUtc': self.when, 'failures': list(self.codes)}))
        self.status.chmod(0o600)
        self.receiver = Mock()

    def append(self, kind, code):
        with self.events.open('a') as log:
            log.write(json.dumps({'kind': kind, 'code': code, 'atUtc': self.when}) + '\n')

    def run_forward(self):
        forward(self.state, self.events, self.receiver, self.codes, 'scope')

    def test_delivers_current_incident_and_later_clear_without_replaying_history(self):
        self.append('RAISED', 'APP_DOWN')
        initialize(self.state, self.events, self.status, 'scope', self.codes)
        self.state.chmod(0o600)
        self.append('CLEARED', 'APP_DOWN')
        self.append('RAISED', 'PROXY_DOWN')
        self.run_forward()
        self.run_forward()
        self.assertEqual([call.args[1:3] for call in self.receiver.deliver.call_args_list],
                         [('APP_DOWN', 'OPENED'), ('APP_DOWN', 'RECOVERED')])

    def test_mismatched_cursor_refuses_initialization_without_state(self):
        self.append('RAISED', 'APP_DOWN')
        self.status.write_text(json.dumps({'checkedAtUtc': self.when, 'failures': list(self.codes),
                                           'eventOffset': 0}))
        self.status.chmod(0o600)
        with self.assertRaises(BlockingIOError):
            initialize(self.state, self.events, self.status, 'scope', self.codes)
        self.assertFalse(self.state.exists())

    def test_retry_reuses_id_and_log_replacement_is_refused(self):
        initialize(self.state, self.events, self.status, 'scope', self.codes)
        self.state.chmod(0o600)
        self.receiver.deliver.side_effect = RuntimeError('fixture failure')
        with self.assertRaises(RuntimeError):
            self.run_forward()
        self.receiver.deliver.side_effect = None
        self.run_forward()
        self.assertEqual(self.receiver.deliver.call_args_list[0], self.receiver.deliver.call_args_list[1])
        self.events.rename(self.root / 'old-events.jsonl')
        self.events.touch()
        with self.assertRaisesRegex(ValueError, 'checkpoint'):
            self.run_forward()

    def test_config_requires_private_permissions_and_fixed_monitor_codes(self):
        cfg = self.root / 'config.json'
        cfg.write_text(json.dumps({'url': 'https://example.test/alert', 'token': 'fixture', 'codes': ['APP_DOWN']}))
        cfg.chmod(0o644)
        with self.assertRaisesRegex(ValueError, 'Private'):
            config(cfg)
        cfg.chmod(0o600)
        self.assertEqual(config(cfg)[1], {'APP_DOWN'})
        self.assertEqual(private_json(cfg)['codes'], ['APP_DOWN'])

    def test_webhook_validates_and_sends_only_four_fields(self):
        for url in ['http://example.test', 'https://example.test:', 'https://host:0', 'https://host?', 'https://secret@host']:
            with self.subTest(url=url), self.assertRaisesRegex(ValueError, '^invalid webhook settings$'):
                HostAlertWebhook(url, 'fixture')
        sender = HostAlertWebhook('https://[::1]/hook', 'fixture')
        with patch('host_alert_webhook.http.client.HTTPSConnection') as connect:
            response = connect.return_value.getresponse.return_value.__enter__.return_value
            response.status = 204
            event_id = uuid4()
            sender.deliver(event_id, 'APP_DOWN', 'OPENED', datetime(2026, 11, 30, tzinfo=timezone.utc))
            request = connect.return_value.request.call_args
            self.assertEqual(request.args, ('POST', '/hook'))
            self.assertEqual(request.kwargs['headers']['Idempotency-Key'], str(event_id))
            self.assertEqual(json.loads(request.kwargs['body']), {'alertId': str(event_id), 'code': 'APP_DOWN',
                'transition': 'OPENED', 'createdAt': '2026-11-30T00:00:00Z'})
            response.status = 302
            with self.assertRaisesRegex(RuntimeError, '^webhook delivery failed$'):
                sender.deliver(event_id, 'APP_DOWN', 'OPENED', datetime.now(timezone.utc))
