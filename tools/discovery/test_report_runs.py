import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from compare_report_runs import compare_run, validate_manifest, inventory
from test_report_comparison import synthetic


def manifest():
    return {'schemaVersion': 1, 'context': {'periodFrom': '2000-01-01', 'periodTo': '2000-01-02',
            'timeZone': 'Europe/Moscow', 'sourceSnapshotSha256': 'a'*64, 'configurationSha256': 'b'*64,
            'referenceGeneratorVersion': 'synthetic-reference', 'candidateGeneratorVersion': 'synthetic-candidate'},
            'files': [{'name': 'one.txt', 'scheme': 'SI-1'}, {'name': 'two.txt', 'scheme': 'SI-5'}]}


class ReportRunTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.reference, self.candidate = self.root/'reference', self.root/'candidate'
        for directory in (self.reference, self.candidate):
            directory.mkdir()
            (directory/'one.txt').write_bytes(synthetic())
            (directory/'two.txt').write_bytes(synthetic(scheme='SI-5', values=()))

    def run_compare(self):
        return compare_run(manifest(), self.reference, self.candidate)

    def test_complete_mixed_scheme_run_matches_without_approval(self):
        result = self.run_compare()
        self.assertTrue(result['exactRunMatch'])
        self.assertFalse(result['approved'])
        self.assertFalse(result['sourceTrustVerified'])
        self.assertEqual(result['statusCounts']['MATCH'], 2)
        self.assertTrue(all(len(i['sha256']['expected']) == 64 for i in result['items']))

    def test_missing_both_and_undeclared_identical_files_prevent_match(self):
        for directory in (self.reference, self.candidate):
            (directory/'two.txt').unlink()
            (directory/'extra.txt').write_bytes(b'same')
        result = self.run_compare()
        self.assertFalse(result['exactRunMatch'])
        items = {i['name']: i for i in result['items']}
        self.assertEqual(items['two.txt']['missingSides'], ['expected', 'actual'])
        self.assertEqual(items['extra.txt']['status'], 'UNDECLARED_FILE')

    def test_case_rename_is_missing_plus_unexpected_not_silent_match(self):
        (self.candidate/'one.txt').rename(self.candidate/'ONE.txt')
        result = self.run_compare()
        self.assertFalse(result['exactRunMatch'])
        self.assertEqual(result['statusCounts']['MISSING_FILE'], 1)
        self.assertEqual(result['statusCounts']['UNDECLARED_FILE'], 1)

    def test_invalid_report_does_not_stop_other_items(self):
        (self.candidate/'one.txt').write_bytes(b'broken')
        result = self.run_compare()
        self.assertFalse(result['valid'])
        self.assertEqual(result['statusCounts']['MATCH'], 1)
        self.assertEqual(result['statusCounts']['INVALID_REPORT'], 1)

    def test_bad_or_ambiguous_manifest_rejected(self):
        cases = []
        for name in ('../escape.txt', '/absolute', 'nested/file', 'bad\\path'):
            item = manifest(); item['files'][0]['name'] = name; cases.append(item)
        for extra in ('one.txt', 'ONE.txt'):
            item = manifest(); item['files'].append({'name': extra, 'scheme': 'SI-1'}); cases.append(item)
        item = manifest(); item['files'] = []; cases.append(item)
        item = manifest(); item['context']['periodTo'] = '1999-01-01'; cases.append(item)
        item = manifest(); item['context']['sourceSnapshotSha256'] = 'unknown'; cases.append(item)
        item = manifest(); item['files'][0]['scheme'] = 'SI-9'; cases.append(item)
        for item in cases:
            with self.assertRaises(ValueError):
                validate_manifest(item)

    def test_nested_files_and_symlinks_not_silently_skipped(self):
        (self.reference/'subdir').mkdir()
        with self.assertRaises(ValueError):
            inventory(self.reference)
        (self.reference/'subdir').rmdir()
        (self.reference/'link').symlink_to(self.candidate/'one.txt')
        with self.assertRaises(ValueError):
            inventory(self.reference)

    def test_cli_exit_codes_and_output_protection(self):
        path = self.root/'manifest.json'; path.write_text(json.dumps(manifest()))
        output = self.root/'result.json'
        cmd = [sys.executable, str(Path(__file__).with_name('compare_report_runs.py')),
               str(path), str(self.reference), str(self.candidate), '--output', str(output)]
        for value, expected in [(synthetic(), 0), (synthetic(values=('99',)), 1), (b'broken', 2)]:
            (self.candidate/'one.txt').write_bytes(value)
            run = subprocess.run(cmd, capture_output=True)
            self.assertEqual(run.returncode, expected, run.stderr)
            result = json.loads(output.read_text())
            self.assertEqual(result['exactRunMatch'], expected == 0)
            self.assertEqual(len(result['manifestSha256']), 64)
        cmd[-1] = str(self.reference/'one.txt')
        self.assertEqual(subprocess.run(cmd, capture_output=True).returncode, 2)
        self.assertEqual((self.reference/'one.txt').read_bytes(), synthetic())
