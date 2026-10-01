import json
import os
import types
import unittest
from restore_drill import read_event

class EventReaderTest(unittest.TestCase):
    def test_consumes_multiple_frames_and_ignores_comment_heartbeats(self):
        read, write = os.pipe()
        with os.fdopen(read, 'rb') as stream:
            process = types.SimpleNamespace(stdout=stream)
            payload = b':heartbeat\n\nevent:jobs-changed\ndata:{"revision":"1"}\n\nevent:access-revoked\ndata:{"code":"AUTHENTICATION_REQUIRED"}\n\n'
            os.write(write, payload); os.close(write)
            self.assertEqual({'revision': '1'}, read_event(process, 'jobs-changed'))
            self.assertEqual('AUTHENTICATION_REQUIRED', read_event(process, 'access-revoked')['code'])
    def test_rejects_wrong_event_and_early_eof(self):
        read, write = os.pipe()
        with os.fdopen(read, 'rb') as stream:
            process = types.SimpleNamespace(stdout=stream)
            os.write(write,b'event:wrong\ndata:{}\n\n');os.close(write)
            with self.assertRaisesRegex(RuntimeError,'Unexpected'):read_event(process,'jobs-changed')
            with self.assertRaisesRegex(RuntimeError,'closed early'):read_event(process,'jobs-changed')

    def test_logout_requires_revocation_after_queued_valid_job_hints(self):
        read, write = os.pipe()
        with os.fdopen(read, 'rb') as stream:
            process = types.SimpleNamespace(stdout=stream)
            hint = {'type': 'READING_EXPORT', 'scope': 'mine', 'revision': '2', 'resync': False}
            os.write(write, ('event:jobs-changed\ndata:' + json.dumps(hint) + '\n\n'
                             'event:access-revoked\ndata:{"code":"AUTHENTICATION_REQUIRED"}\n\n').encode())
            os.close(write)
            self.assertEqual('AUTHENTICATION_REQUIRED', read_event(process, 'access-revoked', allow_queued_job_hints=True)['code'])

    def test_queued_hint_cannot_hide_extra_payload_or_missing_revocation(self):
        for extra in ({'password': 'unexpected'}, {}):
            read, write = os.pipe()
            with os.fdopen(read, 'rb') as stream:
                process = types.SimpleNamespace(stdout=stream)
                hint = {'type': 'READING_EXPORT', 'scope': 'mine', 'revision': '2', 'resync': False, **extra}
                os.write(write, ('event:jobs-changed\ndata:' + json.dumps(hint) + '\n\n').encode()); os.close(write)
                with self.assertRaisesRegex(RuntimeError, 'Invalid queued' if extra else 'closed early'):
                    read_event(process, 'access-revoked', allow_queued_job_hints=True)

if __name__ == '__main__': unittest.main()
