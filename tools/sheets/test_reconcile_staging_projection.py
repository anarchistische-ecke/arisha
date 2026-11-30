import copy
from http.server import BaseHTTPRequestHandler, HTTPServer
import json
from pathlib import Path
import tempfile
import threading
import unittest
from urllib.parse import parse_qs, urlsplit

from read_staging_events import ExportError
from reconcile_staging_projection import (COMPARE_PATH, RUNNER_COMPARE_PATH, application_compare, read_json,
                                          reconcile, staging_origin)
from staging_projection_summary import summarize
from test_read_staging_projection import CONFIG, RECORD_ID, WORKBOOK, fixture, row

SECOND_ID = '70000000-0000-0000-0000-000000000002'


def compare_fixture(sample):
    return {'tabId': sample['tabId'], 'targetKind': 'UUTE', 'rows': [
        {'row': entry['row'], 'recordId': entry['recordId'], 'sheetVersion': entry['version'],
         'applicationVersion': entry['version'], 'state': 'VERSION_MATCH',
         'cells': {code: {'state': 'DIFFERENT', 'observed': literal, 'expected': 'private expected'}
                   for code, literal in entry['cells'].items()}}
        for entry in sample['rows']
    ]}


class ReconcileStagingProjectionTest(unittest.TestCase):
    def test_detects_all_duplicate_rows_across_pages_before_comparing(self):
        source_rows = {
            2: row(c20={'stringValue': 'sensitive text'}, c53={'stringValue': RECORD_ID}, c54={'numberValue': 3}),
            5: row(c20={'stringValue': 'private current'}, c53={'stringValue': SECOND_ID}, c54={'numberValue': 10}),
            6: row(c53={'stringValue': RECORD_ID}, c54={'stringValue': 'invalid version'}),
        }
        request_ranges = []

        def fetch(path):
            data_range = parse_qs(urlsplit(path).query)['ranges'][1]
            start, end = (int(''.join(filter(str.isdigit, cell))) for cell in data_range.split('!')[1].split(':'))
            request_ranges.append((start, end))
            response = fixture()
            response['sheets'][0]['data'][1] = {
                'startRow': start - 1, 'rowData': [source_rows.get(number, {}) for number in range(start, end + 1)],
            }
            return response

        def compare(sample):
            self.assertEqual(request_ranges, [(2, 3), (4, 5), (6, 6)])
            self.assertEqual([entry['row'] for entry in sample['rows']], [5])
            return compare_fixture(sample)

        report = reconcile(fetch, compare, CONFIG, WORKBOOK, 0, 2, 6, 2)
        self.assertEqual((report['pagesRead'], report['pagesCompared'], report['rowsObserved'], report['blankRows']),
                         (3, 1, 3, 2))
        self.assertEqual(report['rowStates'], {'DUPLICATE_BINDING': 2, 'VERSION_MATCH': 1})
        self.assertEqual(report['cellStates'], {'DIFFERENT': 2})
        self.assertEqual([entry['row'] for entry in report['discrepancies']], [2, 5, 6])
        for private in (RECORD_ID, SECOND_ID, 'private expected', 'sensitive text', 'private current'):
            self.assertNotIn(private, json.dumps(report))

    def test_refuses_missing_page_evidence_before_posting_to_the_application(self):
        def fetch(_):
            source = fixture()
            source['sheets'][0]['data'].pop()
            return source

        with self.assertRaisesRegex(ExportError, 'omitted the selected grid range'):
            reconcile(fetch, lambda _: self.fail('Application received an incomplete sample'), CONFIG, WORKBOOK, 0, 2, 3, 2)

    def test_validates_response_coordinate_version_and_typed_cell(self):
        sample = {'tabId': 0, 'fieldCodes': ['signalValue'], 'rows': [
            {'row': 2, 'recordId': RECORD_ID, 'version': 3, 'cells': {'signalValue': {'numberValue': 1.0}}},
        ]}
        response = compare_fixture(sample)
        response['rows'][0]['cells']['signalValue']['observed'] = {'numberValue': 1}
        self.assertEqual(summarize(sample, response, 'UUTE')[1], {'DIFFERENT': 1})
        for key, value in (('row', 3), ('state', 'VERSION_AHEAD'), ('applicationVersion', True), ('recordId', SECOND_ID)):
            invalid = copy.deepcopy(response)
            invalid['rows'][0][key] = value
            with self.subTest(key=key), self.assertRaisesRegex(ExportError, 'did not match'):
                summarize(sample, invalid, 'UUTE')
        response['rows'][0]['cells']['signalValue']['observed'] = {'numberValue': True}
        with self.assertRaisesRegex(ExportError, 'did not match'):
            summarize(sample, response, 'UUTE')

    def test_reports_unexplained_literal_edits_without_including_private_values(self):
        source = fixture()
        source['sheets'][0]['data'][1]['rowData'][2] = {}

        def compare(sample):
            response = compare_fixture(sample)
            response['rows'][0]['cells']['accessNotes']['editEvidence'] = 'UNEXPLAINED_EDIT'
            return response

        report = reconcile(lambda _: source, compare, CONFIG, WORKBOOK, 0, 11, 13, 3)
        self.assertEqual(report['editEvidenceStates'], {'UNEXPLAINED_EDIT': 1})
        self.assertEqual(report['discrepancies'][0]['editEvidence'], {'accessNotes': 'UNEXPLAINED_EDIT'})
        self.assertNotIn('=literal', json.dumps(report))
        self.assertNotIn(RECORD_ID, json.dumps(report))

        sample = {'tabId': 0, 'fieldCodes': ['referenceCanonicalAddress'], 'rows': [
            {'row': 2, 'recordId': RECORD_ID, 'version': 3,
             'cells': {'referenceCanonicalAddress': {'stringValue': 'protected drift'}}},
        ]}
        invalid = compare_fixture(sample)
        invalid['rows'][0]['cells']['referenceCanonicalAddress']['editEvidence'] = 'UNEXPLAINED_EDIT'
        with self.assertRaisesRegex(ExportError, 'did not match'):
            summarize(sample, invalid, 'UUTE', {'accessNotes'})

    def test_session_permissions_and_origin(self):
        self.assertEqual(staging_origin('http://127.0.0.1:8080'), ('http', '127.0.0.1', 8080))
        self.assertEqual(staging_origin('https://stage.example.test'), ('https', 'stage.example.test', None))
        for invalid in ('http://stage.example.test', 'https://user@stage.example.test', 'https://stage.example.test/api'):
            with self.subTest(invalid=invalid), self.assertRaises(ExportError):
                staging_origin(invalid)
        with tempfile.TemporaryDirectory() as directory:
            credentials = Path(directory) / 'session.json'
            credentials.write_text('{}')
            credentials.chmod(0o644)
            with self.assertRaises(ExportError):
                read_json(credentials, 4096, private=True)
            credentials.chmod(0o600)
            self.assertEqual(read_json(credentials, 4096, private=True), {})
            alias = Path(directory) / 'alias.json'
            alias.symlink_to(credentials)
            with self.assertRaises(OSError):
                read_json(alias, 4096, private=True)

    def test_application_transport_uses_csrf_and_refuses_redirects(self):
        captured = []

        class Redirect(BaseHTTPRequestHandler):
            def do_POST(self):
                body = json.loads(self.rfile.read(int(self.headers['Content-Length'])))
                captured.append((self.path, self.headers['Cookie'], self.headers['X-XSRF-TOKEN'],
                                 self.headers['Authorization'], body))
                self.send_response(307)
                self.send_header('Location', '/other')
                self.end_headers()

            def log_message(self, *args):
                pass

        for credentials in ({'session': 'fixture-session', 'csrf': 'fixture-csrf'}, {'bearer': 'a' * 43}):
            with HTTPServer(('127.0.0.1', 0), Redirect) as server:
                server.timeout = 5
                thread = threading.Thread(target=server.handle_request)
                thread.start()
                try:
                    with self.assertRaisesRegex(ExportError, 'HTTP 307'):
                        application_compare(('http', '127.0.0.1', server.server_port), credentials, {'tabId': 0})
                finally:
                    thread.join(timeout=6)
        self.assertEqual(captured, [
            (COMPARE_PATH, 'VZLJOT_SESSION=fixture-session; XSRF-TOKEN=fixture-csrf', 'fixture-csrf', None, {'tabId': 0}),
            (RUNNER_COMPARE_PATH, None, None, 'Bearer ' + 'a' * 43, {'tabId': 0}),
        ])
