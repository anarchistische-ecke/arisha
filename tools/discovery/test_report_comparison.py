import json
import unittest
from pathlib import Path
import subprocess
import sys
import tempfile
from compare_reports import compare, parse_report, WIDTHS


def synthetic(scheme='SI-1', values=('0',), ending='\r\n', encoding='utf-8', bom=False):
    width = WIDTHS[scheme]
    lines = [f'Fixture header $$${i}$$$synthetic' for i in (1, 2, 3, 4, 11, 12, 13, 14, 15, 16, 17)]
    lines += ['$$$data_start$$$', '\t'.join(['Column']*width), '\t'.join(['Unit']*width)]
    lines += ['\t'.join(['01.01.2000', str(i), value]+['-']*(width-3)) for i, value in enumerate(values, 1)]
    lines += ['$$$data_end$$$']
    raw = (ending.join(lines)+ending).encode(encoding)
    prefix = {'utf-8': b'\xef\xbb\xbf', 'utf-16-le': b'\xff\xfe', 'utf-16-be': b'\xfe\xff'}[encoding] if bom else b''
    return prefix + raw


def check(left, right, scheme='SI-1'):
    return compare(left, right, scheme, 'device.txt', 'device.txt')


class ReportComparisonTests(unittest.TestCase):
    def test_identical_files_are_exact_but_never_approved(self):
        for scheme in WIDTHS:
            for values in [(), ('0', '-', '', '1.23')]:
                raw = synthetic(scheme=scheme, values=values)
                result = check(raw, raw, scheme)
                self.assertTrue(result['exactFileMatch'])
                self.assertFalse(result['approved'])
                self.assertFalse(result['sourceTrustVerified'])

    def test_encoding_and_line_endings_are_preserved_as_differences(self):
        left = synthetic()
        for right in [synthetic(encoding='utf-16-le', bom=True), synthetic(encoding='utf-16-be', bom=True),
                      synthetic(bom=True), synthetic(ending='\n'), synthetic()[:-2]]:
            result = check(left, right)
            self.assertTrue(result['valid'])
            self.assertFalse(result['bytesEqual'])
            self.assertFalse(result['exactFileMatch'])
            self.assertEqual(result['cellDifferences'], {})
            self.assertNotEqual(result['formats']['expected'], result['formats']['actual'])

    def test_numeric_spelling_never_hides_precision_difference(self):
        result = check(synthetic(values=('1e-3', '1.234567890123456789')),
                       synthetic(values=('0.001', '1.234567890123456788')))
        self.assertEqual(result['cellDifferences'], {'NUMERIC_SPELLING': 1, 'NUMERIC_VALUE': 1})
        self.assertFalse(result['exactFileMatch'])

    def test_dash_blank_zero_and_text_remain_distinct(self):
        result = check(synthetic(values=('-', '', '0', 'bad')), synthetic(values=('0', '-', '-', 'NaN')))
        self.assertEqual(result['cellDifferences'], {'MISSING_TOKEN_OR_VALUE': 3, 'TEXT_VALUE': 1})
        self.assertNotIn('bad', json.dumps(result))
        self.assertNotIn('synthetic', json.dumps(result))

    def test_reordering_aligns_by_key_without_sorting_away_the_difference(self):
        left = synthetic(values=('1', '2'))
        lines = left.split(b'\r\n')
        lines[14], lines[15] = lines[15], lines[14]
        result = check(left, b'\r\n'.join(lines))
        self.assertFalse(result['rowOrderEqual'])
        self.assertEqual(result['cellDifferences'], {})
        self.assertEqual(result['rows']['missing'], 0)
        result = check(left, synthetic(values=('1',)))
        self.assertEqual(result['rows']['missing'], 1)

    def test_duplicate_keys_and_bad_boundaries_are_invalid_even_if_identical(self):
        raw = synthetic(values=('1', '2'))
        broken = [raw.replace(b'01.01.2000\t2', b'01.01.2000\t1'),
                  raw + b'extra\r\n', raw.replace(b'$$$data_end$$$', b'other'),
                  raw.replace(b'$$$2$$$', b'$$$1$$$'), raw.replace(b'01.01.2000', b'31.02.2000'),
                  raw.replace(b'01.01.2000\t1', b'01.01.2000\t0'),
                  raw.replace(b'Column\t', b'', 1)]
        for b in broken:
            with self.subTest(raw=b):
                result = check(b, b)
                self.assertFalse(result['valid'])
                self.assertTrue(result['bytesEqual'])
                self.assertFalse(result['exactFileMatch'])

    def test_invalid_encoding_does_not_guess_or_leak_input(self):
        for bad in [b'\xffprivate', synthetic(encoding='utf-16-le')]:
            result = check(synthetic(), bad)
            self.assertFalse(result['valid'])
            self.assertNotIn('private', json.dumps(result))

    def test_filename_headers_labels_and_units_compared(self):
        left = synthetic()
        result = compare(left, left, 'SI-1', 'one.txt', 'two.txt')
        self.assertFalse(result['filenameEqual'])
        self.assertFalse(result['exactFileMatch'])
        result = check(left, left.replace(b'Fixture header', b'Other header', 1).replace(b'Column', b'Other', 1).replace(b'Unit', b'Other', 1))
        for key in ('headerLinesEqual', 'columnLabelsEqual', 'unitsEqual'):
            self.assertFalse(result[key])

    def test_diagnostic_locations_bounded_without_losing_total(self):
        left = synthetic(values=tuple('1' for _ in range(24)))
        right = left.replace(b'\t-', b'\t0')
        result = check(left, right)
        self.assertEqual(result['cellDifferences']['MISSING_TOKEN_OR_VALUE'], 24*17)
        self.assertEqual(len(result['differenceLocations']), 100)
        self.assertTrue(result['locationsTruncated'])

    def test_cli_exit_codes_and_machine_readable_output(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            (root/'expected').mkdir()
            (root/'actual').mkdir()
            expected, actual = root/'expected/device.txt', root/'actual/device.txt'
            expected.write_bytes(synthetic())
            script = Path(__file__).with_name('compare_reports.py')
            for data, code in [(synthetic(), 0), (synthetic(values=('1',)), 1), (b'broken', 2)]:
                actual.write_bytes(data)
                result = subprocess.run([sys.executable, str(script), str(expected), str(actual),
                                         '--scheme', 'SI-1', '--output', str(root/'result.json')],
                                        capture_output=True, text=True)
                self.assertEqual(result.returncode, code, result.stderr)
                self.assertFalse(json.loads((root/'result.json').read_text())['approved'])
                self.assertEqual(json.loads(result.stdout)['exactFileMatch'], code == 0)

            protected = subprocess.run([sys.executable, str(script), str(expected), str(actual),
                                        '--scheme', 'SI-1', '--output', str(expected)], capture_output=True)
            self.assertEqual(protected.returncode, 2)
            self.assertEqual(expected.read_bytes(), synthetic())
