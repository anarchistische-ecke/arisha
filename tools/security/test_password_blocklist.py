import hashlib
import unittest
from build_password_blocklist import build


class PasswordCorpusBuildTest(unittest.TestCase):
    def build(self, raw):
        return build(raw, hashlib.sha256(raw).hexdigest(), 'https://example.test/public-corpus', 'fixture-v1')

    def test_preserves_unicode_spaces_and_case_and_deduplicates(self):
        passwords = [' Twelve bytes ', 'twelve bytes', 'Twelve bytes', 'длинный пароль🙂']
        raw = ('\n'.join(passwords + passwords[:1]) + '\n\n').encode()
        data, manifest = self.build(raw)
        self.assertEqual(b''.join(sorted(hashlib.sha256(x.encode()).digest() for x in passwords)), data)
        self.assertEqual(4, manifest['entryCount'])
        self.assertEqual(1, manifest['emptyLinesExcluded'])
        self.assertEqual(1, manifest['duplicateEntriesExcluded'])
        self.assertEqual(data, self.build(raw.replace(b'\n', b'\r\n'))[0])

    def test_refuses_checksum_mismatch_invalid_utf8_empty_and_mixed_delimiters(self):
        with self.assertRaisesRegex(ValueError, 'checksum'):
            build(b'public example', '0' * 64, 'https://example.test/public-corpus', 'fixture-v1')
        for raw in (b'\xff\n', b'\n\n', b'one\r\ntwo\n'):
            with self.assertRaises((ValueError, UnicodeDecodeError)): self.build(raw)

    def test_does_not_record_provenance_credentials(self):
        raw = b'public example\n'
        with self.assertRaisesRegex(ValueError, 'provenance'):
            build(raw, hashlib.sha256(raw).hexdigest(), 'https://user:secret@example.test/list', 'fixture-v1')


if __name__ == '__main__': unittest.main()
