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

if __name__ == '__main__': unittest.main()
