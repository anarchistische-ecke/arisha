import hashlib
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
import verify_ddl


class DdlVerificationTest(unittest.TestCase):
    def inspect(self, content):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / 'script.sql'
            path.write_bytes(content)
            return verify_ddl.inspect(path)

    def test_changed_utf16_is_not_accepted(self):
        result = self.inspect('SELECT 1;\r\n'.encode('utf-16'))
        self.assertEqual(result['decodedLines'], 1)
        self.assertEqual(result['baselineStatus'], 'MISMATCH')
        self.assertFalse(result['capabilitiesApproved'])

    def test_utf8_is_not_misidentified(self):
        result = self.inspect(b'SELECT 1;\n')
        self.assertIsNone(result['encoding'])
        self.assertEqual(result['baselineStatus'], 'MISMATCH')

    def test_truncated_utf16_is_reported(self):
        result = self.inspect(b'\xff\xfeA')
        self.assertTrue(result['decodeError'])
        self.assertEqual(result['baselineStatus'], 'MISMATCH')

    def test_exact_bytes_still_do_not_approve_live_capabilities(self):
        content = 'SELECT 1;\r\n'.encode('utf-16')
        with patch.multiple(verify_ddl, EXPECTED_SHA256=hashlib.sha256(content).hexdigest(), EXPECTED_SIZE=len(content), EXPECTED_LINES=1):
            result = self.inspect(content)
        self.assertEqual(result['baselineStatus'], 'MATCH')
        self.assertFalse(result['liveInstallationVerified'])
        self.assertFalse(result['capabilitiesApproved'])


if __name__ == '__main__':
    unittest.main()
