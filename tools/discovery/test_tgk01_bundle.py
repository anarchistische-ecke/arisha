import copy
import hashlib
import json
from pathlib import Path
import stat
import subprocess
import sys
import tempfile
import unittest
import warnings
from zipfile import ZipFile, ZipInfo

from compare_tgk01_bundle import compare_bundle, json_object
from test_report_comparison import synthetic


def digest(raw):
    return hashlib.sha256(raw).hexdigest()


class Tgk01BundleTests(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.root = Path(directory.name)
        self.reference = self.root/'reference'
        self.zip = self.root/'download.zip'
        self.declaration = self.root/'cycle.json'
        run = 'f28fc374-ba4d-4c43-a6d2-7347f5c68ea8'
        profile = '3bb0ef01-d49b-4692-90c5-1c17784c07db'
        self.reference_items = {}
        self.files = {'items/1.txt': synthetic(), 'items/2.txt': synthetic(scheme='SI-4', values=())}
        self.settings = {'report.contract': 'SYNTHETIC'}
        self.manifest = {'kind': 'TGK01_CYCLE_INPUT', 'schemaVersion': 1, 'context': {
            'periodFrom': '2000-01-01', 'periodTo': '2000-01-31', 'timeZone': 'Europe/Moscow',
            'sourceSnapshotSha256': 'a'*64, 'referenceBuildSha256': 'b'*64, 'referenceLogSha256': 'b'*64, 'referenceCommit': 'c'*40,
            'candidateRunId': run, 'candidateProfileId': profile, 'candidateInputsSha256': 'd'*64,
        }, 'referenceSettings': self.settings, 'items': []}
        self.candidate = {'runId': run, 'profileId': profile, 'start': '2000-01-01', 'endInclusive': '2000-01-31',
            'mode': 'COMPARISON', 'referenceCommit': 'c'*40, 'inputsSha256': 'd'*64,
            'settings': dict(self.settings), 'items': []}
        for selection, scheme in ((1, 'SI-1'), (2, 'SI-4')):
            # Two single-device reference runs preserve both files despite the shared reference name.
            path = f'device-{selection}/shared.txt'
            target = self.reference/path
            target.parent.mkdir(parents=True)
            raw = self.files[f'items/{selection}.txt']
            target.write_bytes(raw)
            self.reference_items[selection] = target
            item = {'selectionId': selection, 'externalDeviceId': selection + 9, 'referenceFilename': 'shared.txt'}
            self.manifest['items'].append(dict(item, scheme=scheme, referenceOutcome='FILE',
                                                referencePath=path, referenceSha256=digest(raw)))
            self.candidate['items'].append(dict(item, archivePath=f'items/{selection}.txt',
                sha256=digest(raw), sizeBytes=len(raw), rowCount=1 if selection == 1 else 0))
        unsupported = {'selectionId': 3, 'externalDeviceId': 12, 'referenceFilename': 'unsupported.txt'}
        self.manifest['items'].append(dict(unsupported, scheme='SI-5', referenceOutcome='ERROR',
            candidateErrorCode='REPORT_ITEM_UNSUPPORTED_OR_INVALID'))
        self.candidate['items'].append(dict(unsupported, errorCode='REPORT_ITEM_UNSUPPORTED_OR_INVALID'))

    def build(self, extra=None):
        with ZipFile(self.zip, 'w') as archive:
            for name, raw in self.files.items():
                archive.writestr(name, raw)
            archive.writestr('manifest.json', json.dumps(self.candidate))
            if extra is not None:
                archive.writestr(*extra)
        self.manifest['context']['candidateZipSha256'] = digest(self.zip.read_bytes())
        self.declaration.write_text(json.dumps(self.manifest))

    def compare(self):
        return compare_bundle(self.manifest, self.reference, self.zip)

    def test_colliding_reference_names_and_explicit_error_compare_exactly(self):
        self.build()
        result = self.compare()
        self.assertTrue(result['exactCycleMatch'])
        self.assertEqual(result['statusCounts'], {'MATCH': 2, 'EXPECTED_ERROR': 1})
        self.assertFalse(result['approved'])
        self.assertFalse(result['sourceTrustVerified'])

    def test_detects_byte_difference_even_when_numeric_values_are_equal(self):
        self.files['items/1.txt'] = synthetic(values=('0.0',))
        raw = self.files['items/1.txt']
        self.candidate['items'][0].update(sha256=digest(raw), sizeBytes=len(raw))
        self.build()
        result = self.compare()
        self.assertFalse(result['exactCycleMatch'])
        self.assertEqual(result['items'][0]['comparison']['cellDifferences'], {'NUMERIC_SPELLING': 1})

    def test_candidate_identity_and_configuration_must_match(self):
        for key, value in (('start', '2000-01-02'), ('inputsSha256', 'e'*64), ('settings', {})):
            with self.subTest(key=key):
                original = self.candidate[key]
                self.candidate[key] = value
                self.build()
                with self.assertRaises(ValueError):
                    self.compare()
                self.candidate[key] = original

    def test_schedule_provenance_must_match_when_present(self):
        schedule = '79213e79-cee8-450d-af82-8b6e09e65fce'
        self.candidate.update(scheduleId=schedule, scheduledFor='2000-02-01T06:00:00Z')
        self.build()
        with self.assertRaises(ValueError):
            self.compare()
        self.manifest['context'].update(scheduleId=schedule, scheduledFor='2000-02-01T06:00:00Z')
        self.assertTrue(self.compare()['exactCycleMatch'])

    def test_missing_and_unexpected_reference_files_do_not_compare_exactly(self):
        self.build()
        self.reference_items[1].rename(self.reference/'unexpected.txt')
        result = self.compare()
        self.assertEqual(result['statusCounts']['MISSING_REFERENCE_FILE'], 1)
        self.assertEqual(result['unexpectedReferenceFiles'], ['unexpected.txt'])
        self.assertFalse(result['exactCycleMatch'])

    def test_digest_mismatches_and_undeclared_members_are_rejected(self):
        self.build()
        self.manifest['context']['candidateZipSha256'] = 'f'*64
        with self.assertRaises(ValueError):
            self.compare()
        self.candidate['items'][0]['sha256'] = 'f'*64
        self.build()
        with self.assertRaises(ValueError):
            self.compare()
        self.candidate['items'][0]['sha256'] = digest(self.files['items/1.txt'])
        self.build(('items/20.txt', b'extra'))
        with self.assertRaises(ValueError):
            self.compare()
        self.build()
        self.reference_items[1].write_bytes(b'tampered')
        with self.assertRaises(ValueError):
            self.compare()

    def test_archive_rejects_duplicates_traversal_and_unix_symlinks(self):
        symlink = ZipInfo('items/20.txt')
        symlink.create_system = 3
        symlink.external_attr = (stat.S_IFLNK | 0o777) << 16
        with warnings.catch_warnings():
            warnings.simplefilter('ignore', UserWarning)
            for name in ('../items/20.txt', 'items/01.txt', 'items/1.txt', symlink):
                self.build((name, b'extra'))
                with self.assertRaises(ValueError):
                    self.compare()

    def test_reference_symlink_rejected_even_for_expected_name(self):
        self.build()
        target = self.reference_items[1]
        target.unlink()
        target.symlink_to(self.reference_items[2])
        with self.assertRaises(ValueError):
            self.compare()

    def test_differing_or_missing_candidate_outcome_stays_visible(self):
        self.candidate['items'][2]['errorCode'] = 'VZLJOT_READ_FAILED'
        self.candidate['items'].pop(1)
        self.files.pop('items/2.txt')
        self.build()
        result = self.compare()
        self.assertFalse(result['exactCycleMatch'])
        self.assertEqual(result['statusCounts'], {'MATCH': 1, 'MISSING_SELECTION': 1, 'OUTCOME_MISMATCH': 1})

    def test_duplicate_json_properties_and_ambiguous_reference_paths_rejected(self):
        with self.assertRaises(ValueError):
            json_object(b'{"selectionId":1,"selectionId":2}')
        self.build()
        duplicate = copy.copy(self.manifest['items'][0])
        duplicate['selectionId'] = 10
        duplicate['referencePath'] = 'DEVICE-1/SHARED.txt'
        duplicate['referenceFilename'] = 'SHARED.txt'
        self.manifest['items'].append(duplicate)
        with self.assertRaises(ValueError):
            self.compare()

    def test_command_writes_private_append_only_summary(self):
        self.build()
        output = self.root/'comparison.json'
        command = [sys.executable, str(Path(__file__).with_name('compare_tgk01_bundle.py')),
                   str(self.declaration), str(self.reference), str(self.zip), '--output', str(output)]
        success = subprocess.run(command, capture_output=True)
        self.assertEqual(success.returncode, 0, success.stderr)
        result = json.loads(output.read_bytes())
        self.assertEqual(result['cycleInputSha256'], digest(self.declaration.read_bytes()))
        self.assertEqual(stat.S_IMODE(output.stat().st_mode), 0o600)
        self.assertEqual(subprocess.run(command, capture_output=True).returncode, 2)

    def command(self, *extra):
        return [sys.executable, str(Path(__file__).with_name('compare_tgk01_bundle.py')),
                str(self.declaration), str(self.reference), str(self.zip), '--output',
                str(self.root/'comparison.json'), *map(str, extra)]

    def write_evidence(self):
        paths = {}
        for key, name in (('sourceSnapshotSha256', 'snapshot.bin'),
                          ('referenceBuildSha256', 'build.bin'),
                          ('referenceLogSha256', 'log.bin')):
            raw = (name + '-content').encode()
            path = self.root/name
            path.write_bytes(raw)
            self.manifest['context'][key] = digest(raw)
            paths[key] = path
        self.build()
        return paths

    def test_command_streams_evidence_and_records_hashes(self):
        paths = self.write_evidence()
        command = self.command('--source-snapshot', paths['sourceSnapshotSha256'],
                               '--reference-build', paths['referenceBuildSha256'],
                               '--reference-log', paths['referenceLogSha256'])
        success = subprocess.run(command, capture_output=True)
        self.assertEqual(success.returncode, 0, success.stderr)
        result = json.loads((self.root/'comparison.json').read_bytes())
        self.assertEqual(result['retainedEvidenceSha256'], {
            key: self.manifest['context'][key] for key in
            ('sourceSnapshotSha256', 'referenceBuildSha256', 'referenceLogSha256')})
        self.assertFalse(result['approved'])
        self.assertFalse(result['sourceTrustVerified'])

    def test_command_rejects_each_evidence_mismatch_without_output(self):
        for key in ('sourceSnapshotSha256', 'referenceBuildSha256', 'referenceLogSha256'):
            with self.subTest(key=key):
                paths = self.write_evidence()
                paths[key].write_bytes(b'changed original evidence')
                command = self.command('--source-snapshot', paths['sourceSnapshotSha256'],
                                       '--reference-build', paths['referenceBuildSha256'],
                                       '--reference-log', paths['referenceLogSha256'])
                result = subprocess.run(command, capture_output=True)
                self.assertEqual(result.returncode, 2)
                self.assertFalse((self.root/'comparison.json').exists())

    def test_command_rejects_partial_evidence_flags(self):
        paths = self.write_evidence()
        result = subprocess.run(self.command('--source-snapshot', paths['sourceSnapshotSha256']),
                                capture_output=True, timeout=5)
        self.assertEqual(result.returncode, 2)
        self.assertFalse((self.root/'comparison.json').exists())

    def test_command_rejects_symlink_and_nonregular_evidence(self):
        paths = self.write_evidence()
        link = self.root/'log-link.bin'
        link.symlink_to(paths['referenceLogSha256'])
        directory = self.root/'log-directory'
        directory.mkdir()
        for bad_log in (link, directory):
            with self.subTest(path=bad_log.name):
                result = subprocess.run(self.command(
                    '--source-snapshot', paths['sourceSnapshotSha256'],
                    '--reference-build', paths['referenceBuildSha256'],
                    '--reference-log', bad_log), capture_output=True, timeout=5)
                self.assertEqual(result.returncode, 2)
                self.assertFalse((self.root/'comparison.json').exists())

    def test_command_without_evidence_keeps_previous_output(self):
        self.build()
        success = subprocess.run(self.command(), capture_output=True)
        self.assertEqual(success.returncode, 0, success.stderr)
        result = json.loads((self.root/'comparison.json').read_bytes())
        self.assertNotIn('retainedEvidenceSha256', result)
        self.assertFalse(result['approved'])
        self.assertFalse(result['sourceTrustVerified'])
