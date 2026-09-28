from datetime import datetime, timezone, timedelta
from pathlib import Path
import tempfile
import os
import unittest
from backup import file_sha256
from encrypted_backup import prune, cleanup_staging


class RetentionTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)

    def add(self, days, size=10):
        date = datetime.now(timezone.utc) - timedelta(days=days)
        path = self.root / date.strftime('%Y%m%dT%H%M%S.%fZ.tar.gz.age')
        path.write_bytes(b'a' * size)
        path.with_suffix(path.suffix + '.sha256').write_text(file_sha256(path) + '  ' + path.name + '\n')
        return path

    def test_deletes_old_and_excess_copies_with_checksums(self):
        newest = self.add(0)
        for day in range(1, 10): self.add(day)
        retained, removed = prune(self.root, 7, 1000)
        self.assertEqual(len(retained), 7)
        self.assertEqual(len(removed), 3)
        self.assertIn(newest, retained)
        self.assertTrue(all(not p.exists() and not p.with_suffix(p.suffix + '.sha256').exists() for p in removed))

    def test_total_bytes_can_shorten_retention(self):
        newest = self.add(0, 20)
        self.add(1, 20); self.add(2, 20)
        retained, _ = prune(self.root, 7, 40)
        self.assertEqual(len(retained), 2)
        self.assertIn(newest, retained)

    def test_preserves_last_good_even_if_old(self):
        old = self.add(30)
        self.assertEqual(prune(self.root, 7, 100)[0], [old])

    def test_integrity_failure_never_deletes_previous_copy(self):
        previous = self.add(1)
        broken = self.add(0)
        broken.write_bytes(b'corrupt')
        with self.assertRaises(RuntimeError): prune(self.root, 1, 100)
        self.assertTrue(previous.exists())

    def test_oversized_latest_does_not_delete_last_backup(self):
        previous = self.add(1)
        self.add(0, 200)
        with self.assertRaises(RuntimeError): prune(self.root, 1, 100)
        self.assertTrue(previous.exists())

    def test_abandoned_plaintext_removed_but_recent_and_unrelated_kept(self):
        old = self.root / '20260920T010203.123456Z'; old.mkdir()
        (old / 'postgres.dump').write_text('abandoned')
        os.utime(old, (1, 1))
        recent = self.root / '20260928T010203.123456Z'; recent.mkdir()
        unrelated = self.root / 'manual'; unrelated.mkdir(); os.utime(unrelated, (1, 1))
        cleanup_staging(self.root)
        self.assertFalse(old.exists())
        self.assertTrue(recent.exists())
        self.assertTrue(unrelated.exists())

    def test_does_not_touch_unrelated_files(self):
        self.add(0)
        other = self.root / 'manual.age'; other.write_text('keep')
        prune(self.root, 1, 100)
        self.assertTrue(other.exists())


if __name__ == '__main__': unittest.main()
