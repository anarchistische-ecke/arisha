from contextlib import redirect_stderr, redirect_stdout
from datetime import datetime, timezone, timedelta
from io import StringIO
import json
from pathlib import Path
import tempfile
import os
import unittest
from unittest import mock

import encrypted_backup
from backup import file_sha256
from encrypted_backup import prune, cleanup_staging
from recovery_preflight import REQUIRED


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


    def _backup_fixture(self):
        destination = self.root / 'backups/encrypted'
        destination.mkdir(parents=True, mode=0o700)
        day = datetime.now(timezone.utc) - timedelta(days=1)
        archive = destination / day.strftime('%Y%m%dT%H%M%S.%fZ.tar.gz.age')
        archive.write_bytes(b'old')
        archive.with_suffix('.age.sha256').write_text(
            file_sha256(archive) + '  ' + archive.name + '\n')
        latest = destination / 'latest.json'
        latest.write_text(json.dumps({'status': 'VERIFIED_LOCAL', 'archive': archive.name}) + '\n')
        return archive, latest

    def _run_backup(self, *, fail_replace=False, fail_capture=False, image='sha256:' + 'a' * 64):
        identity = self.root / 'identity'
        identity.write_text('synthetic')
        recipient = self.root / 'recipient'
        recipient.write_text('synthetic')
        original_replace = os.replace

        def fake_capture(directory):
            if fail_capture:
                raise OSError('capture failed')
            directory.mkdir()
            (directory / 'manifest.json').write_text(json.dumps({
                'format': 1, 'image': image, 'files': {name: 'b' * 64 for name in REQUIRED}}))
            directory.with_name(directory.name + '.tar.gz').write_bytes(b'plaintext')

        def fake_age(command, **kwargs):
            Path(command[command.index('--output') + 1]).write_bytes(b'encrypted')

        def replace(source, destination):
            if fail_replace and Path(destination).name == 'latest.json':
                raise OSError('pointer write failed')
            return original_replace(source, destination)

        out = StringIO()
        argv = ['encrypted_backup', '--age', 'age', '--recipient-file', str(recipient),
                '--identity-file', str(identity), '--keep', '1', '--max-bytes', '1000000']
        with mock.patch.object(encrypted_backup, 'ROOT', self.root), \
             mock.patch.object(encrypted_backup.sys, 'platform', 'linux'), \
             mock.patch.object(encrypted_backup.sys, 'argv', argv), \
             mock.patch.object(encrypted_backup.os, 'umask'), \
             mock.patch.object(encrypted_backup, 'install_termination_handler'), \
             mock.patch.object(encrypted_backup.os, 'replace', side_effect=replace), \
             mock.patch.object(encrypted_backup, 'capture', side_effect=fake_capture), \
             mock.patch.object(encrypted_backup.subprocess, 'run', side_effect=fake_age), \
             mock.patch.object(encrypted_backup, 'verify_encryption'), \
             mock.patch.object(encrypted_backup, 'ensure_space'), redirect_stdout(out):
            encrypted_backup.main()
        return json.loads(out.getvalue())

    def test_failed_pointer_publication_and_followup_capture_keep_previous_recovery(self):
        previous, latest = self._backup_fixture()
        pointer_bytes = latest.read_bytes()
        checksum_bytes = previous.with_suffix('.age.sha256').read_bytes()
        with self.assertRaisesRegex(OSError, 'pointer write failed'):
            self._run_backup(fail_replace=True)
        self.assertEqual(latest.read_bytes(), pointer_bytes)
        self.assertEqual(previous.read_bytes(), b'old')
        self.assertEqual(previous.with_suffix('.age.sha256').read_bytes(), checksum_bytes)
        replacement, = set(latest.parent.glob('*.age')) - {previous}
        self.assertEqual(replacement.read_bytes(), b'encrypted')
        self.assertEqual(replacement.with_suffix('.age.sha256').read_text(),
                         file_sha256(replacement) + '  ' + replacement.name + '\n')
        self.assertEqual(set((self.root / 'backups').iterdir()),
                         {latest.parent, self.root / 'backups/.backup.lock'})
        self.assertEqual(set(latest.parent.iterdir()),
                         {latest, previous, previous.with_suffix('.age.sha256'),
                          replacement, replacement.with_suffix('.age.sha256')})
        with self.assertRaisesRegex(OSError, 'capture failed'):
            self._run_backup(fail_capture=True)
        self.assertEqual(latest.read_bytes(), pointer_bytes)
        self.assertEqual(previous.read_bytes(), b'old')
        self.assertEqual(previous.with_suffix('.age.sha256').read_bytes(), checksum_bytes)

    def test_successful_backup_commits_private_pointer_and_removes_old_archive(self):
        previous, latest = self._backup_fixture()
        with redirect_stderr(StringIO()) as warnings:
            status = self._run_backup()
        self.assertEqual(warnings.getvalue(), '')
        report = json.loads(latest.read_bytes())
        rows = report.pop('verifiedCaptures')
        self.assertEqual(status, report)
        target = latest.parent / report['archive']
        self.assertEqual(rows, [{'archive': target.name, 'finishedAtUtc': report['finishedAtUtc'],
                                 'image': 'sha256:' + 'a' * 64, 'sha256': file_sha256(target)}])
        self.assertEqual((report['status'], report['retained'], report['deleted']), ('VERIFIED_LOCAL', 1, 1))
        self.assertEqual(target.read_bytes(), b'encrypted')
        self.assertEqual(target.with_suffix('.age.sha256').read_text(),
                         file_sha256(target) + '  ' + target.name + '\n')
        self.assertEqual(latest.stat().st_mode & 0o777, 0o600)
        self.assertFalse(previous.exists())
        self.assertFalse(previous.with_suffix('.age.sha256').exists())

    def test_receipts_survive_rotation_and_keep_the_latest_32_in_order(self):
        _, latest = self._backup_fixture()
        names = [self._run_backup()['archive'] for _ in range(34)]
        rows = json.loads(latest.read_bytes())['verifiedCaptures']
        self.assertEqual([row['archive'] for row in rows], names[::-1][:32])
        self.assertEqual([p.name for p in latest.parent.glob('*.age')], names[-1:])

    def test_failed_publication_keeps_history_and_excludes_orphan_on_retry(self):
        _, latest = self._backup_fixture()
        first = self._run_backup()
        old = latest.read_bytes()
        with self.assertRaisesRegex(OSError, 'pointer write failed'):
            self._run_backup(fail_replace=True)
        self.assertEqual(latest.read_bytes(), old)
        last = self._run_backup(image='sha256:' + 'c' * 64)
        rows = json.loads(latest.read_bytes())['verifiedCaptures']
        self.assertEqual([row['archive'] for row in rows], [last['archive'], first['archive']])
        self.assertEqual([row['image'] for row in rows], ['sha256:' + key * 64 for key in 'ca'])

    def test_invalid_history_resets_without_logging_untrusted_values(self):
        _, latest = self._backup_fixture()
        self._run_backup()
        bad = json.loads(latest.read_bytes())
        row = bad['verifiedCaptures'][0]
        for data in ('{sensitive', ' ' * 65536 + json.dumps(bad), json.dumps(dict(bad, archive='bad')),
                     json.dumps(dict(bad, verifiedCaptures=[row, row])),
                     json.dumps(dict(bad, verifiedCaptures=[dict(row, secret='sensitive')]))):
            with self.subTest(size=len(data)):
                latest.write_text(data)
                with redirect_stderr(StringIO()) as warnings:
                    status = self._run_backup()
                self.assertEqual(warnings.getvalue(), 'Warning: invalid backup history, starting fresh.\n')
                self.assertNotIn('sensitive', latest.read_text())
                receipt, = json.loads(latest.read_bytes())['verifiedCaptures']
                self.assertEqual(receipt['archive'], status['archive'])

    def test_symlink_pointer_is_replaced_without_importing_history_or_touching_target(self):
        _, latest = self._backup_fixture()
        self._run_backup()
        valid = latest.read_bytes()
        target = latest.rename(latest.parent / 'other.json')
        latest.symlink_to(target)
        with redirect_stderr(StringIO()) as warnings:
            self._run_backup()
        self.assertTrue(warnings.getvalue())
        self.assertFalse(latest.is_symlink())
        self.assertEqual(target.read_bytes(), valid)
        self.assertEqual(len(json.loads(latest.read_bytes())['verifiedCaptures']), 1)

    def test_invalid_image_preserves_previous_recovery_point(self):
        previous, latest = self._backup_fixture()
        good = latest.read_bytes()
        with self.assertRaisesRegex(ValueError, 'image'):
            self._run_backup(image='mutable:latest')
        self.assertEqual(latest.read_bytes(), good)
        self.assertEqual(list(latest.parent.glob('*.age')), [previous])
        self.assertEqual(previous.read_bytes(), b'old')


if __name__ == '__main__': unittest.main()
