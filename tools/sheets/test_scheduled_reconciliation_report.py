import fcntl
import json
import os
from pathlib import Path
import tempfile
import unittest
from unittest.mock import Mock, patch

from read_staging_events import ExportError
from reconcile_staging_projection import json_bytes
from scheduled_reconciliation_report import publish_scheduled_report


class ScheduledReportTest(unittest.TestCase):
    def test_publishes_private_latest_and_replaces_interrupted_staging_slot(self):
        with tempfile.TemporaryDirectory() as temporary:
            directory = Path(temporary)
            latest = directory / 'latest.json'
            pending = directory / 'pending.json'
            unaffected = directory / 'unaffected'
            unaffected.write_text('keep')
            pending.symlink_to(unaffected)

            for report in ({'rowsObserved': 1}, {'rowsObserved': 2}):
                self.assertEqual(publish_scheduled_report(directory, lambda: report, json_bytes), report)
                self.assertEqual(json.loads(latest.read_text()), report)
                self.assertEqual(latest.stat().st_mode & 0o777, 0o600)
                self.assertFalse(os.path.lexists(pending))
            self.assertEqual(unaffected.read_text(), 'keep')

    def test_does_not_scan_when_output_directory_is_public_symlinked_or_locked(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            directory = root / 'report'
            directory.mkdir()
            directory.chmod(0o750)
            build = Mock()
            with self.assertRaisesRegex(ExportError, 'must be owner-only'):
                publish_scheduled_report(directory, build, json_bytes)
            directory.chmod(0o700)
            symlink = root / 'aliased'
            symlink.symlink_to(directory)
            with self.assertRaises(OSError):
                publish_scheduled_report(symlink, build, json_bytes)
            descriptor = os.open(directory, os.O_RDONLY | os.O_DIRECTORY)
            try:
                fcntl.flock(descriptor, fcntl.LOCK_EX | fcntl.LOCK_NB)
                with self.assertRaisesRegex(ExportError, 'already running'):
                    publish_scheduled_report(directory, build, json_bytes)
            finally:
                os.close(descriptor)
            build.assert_not_called()

    def test_scan_and_publish_failures_preserve_last_successful_report(self):
        with tempfile.TemporaryDirectory() as temporary:
            directory = Path(temporary)
            latest = directory / 'latest.json'
            publish_scheduled_report(directory, lambda: {'first': True}, json_bytes)
            with self.assertRaisesRegex(ExportError, 'failed compare'):
                publish_scheduled_report(directory, Mock(side_effect=ExportError('failed compare')), json_bytes)
            with patch('scheduled_reconciliation_report.os.replace', side_effect=OSError), self.assertRaises(OSError):
                publish_scheduled_report(directory, lambda: {'second': True}, json_bytes)
            self.assertEqual(latest.read_bytes(), b'{"first":true}\n')
            self.assertFalse((directory / 'pending.json').exists())
