import copy
from contextlib import redirect_stderr, redirect_stdout
from http.server import BaseHTTPRequestHandler, HTTPServer
from io import StringIO
import json
from pathlib import Path
import tempfile
import threading
import unittest
from unittest.mock import MagicMock, patch
from urllib.parse import parse_qs, urlsplit

import google_staging_transport
import reconcile_staging_projection as runner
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
    def test_scheduled_cli_keeps_latest_report_when_google_fails_mid_scan(self):
        def page(number, record_id):
            source = fixture()
            entry = row(c20={'stringValue': 'test'}, c53={'stringValue': record_id},
                        c54={'numberValue': 1}) if record_id else {}
            source['sheets'][0]['data'][1] = {'startRow': number - 1, 'rowData': [entry]}
            return source

        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            for name, value in (('capture.json', CONFIG), ('runner.json', {'bearer': 'a' * 43}),
                                ('google.json', {})):
                path = root / name
                path.write_text(json.dumps(value))
                path.chmod(0o600)
            output = root / 'reports'
            output.mkdir(mode=0o700)
            latest = output / 'latest.json'
            argv = ['reconcile_staging_projection', '--staging-workbook-id', WORKBOOK, '--tab-id', '0',
                    '--capture-config', str(root / 'capture.json'), '--staging-origin', 'https://stage.example.test',
                    '--staging-token', str(root / 'runner.json'), '--google-service-account', str(root / 'google.json'),
                    '--first-row', '2', '--last-row', '3', '--page-size', '1',
                    '--scheduled-output-directory', str(output)]

            def compare_sample(_origin, _credentials, sample):
                return compare_fixture(sample)

            def invoke(replies, expected_ranges):
                connections = []
                for status, body in replies:
                    connection = MagicMock()
                    response = connection.getresponse.return_value.__enter__.return_value
                    response.status = status
                    response.getheader.return_value = None
                    response.read.return_value = json.dumps(body).encode()
                    connections.append(connection)
                errors = StringIO()
                with patch('sys.argv', argv), \
                        patch.object(runner, 'StagingServiceAccountToken') as token, \
                        patch.object(runner, 'application_compare', side_effect=compare_sample) as compare, \
                        patch.object(google_staging_transport, 'HTTPSConnection', side_effect=connections) as dial, \
                        patch.object(google_staging_transport, 'retry_delay', return_value=0), \
                        redirect_stdout(StringIO()), redirect_stderr(errors):
                    token.return_value.get.return_value = 'synthetic-google-token'
                    result = runner.main()
                self.assertEqual(dial.call_count, len(connections))
                actual_ranges = []
                for connection in connections:
                    connection.request.assert_called_once()
                    _, path, _, headers = connection.request.call_args.args
                    self.assertEqual(headers['Authorization'], 'Bearer synthetic-google-token')
                    query = parse_qs(urlsplit(path).query)
                    actual_ranges.append(query['ranges'][1].rsplit('!', 1)[1])
                    connection.close.assert_called_once()
                self.assertEqual(actual_ranges, expected_ranges)
                compared = [call.args[2]['rows'][0]['row'] for call in compare.call_args_list]
                return result, errors.getvalue(), compared

            first = (200, page(2, RECORD_ID))
            normal_ranges = ['A2:BB2', 'A3:BB3']
            self.assertEqual(invoke([first, (200, page(3, None))], normal_ranges), (0, '', [2]))
            prior = latest.read_bytes()
            self.assertEqual(json.loads(prior)['rowsObserved'], 1)

            result, error, compared = invoke([first] + [(503, {})] * 3, ['A2:BB2'] + ['A3:BB3'] * 3)
            self.assertEqual((result, compared), (1, []))
            self.assertIn('returned HTTP 503', error)
            self.assertEqual(latest.read_bytes(), prior)
            self.assertFalse((output / 'pending.json').exists())

            self.assertEqual(invoke([first, (200, page(3, SECOND_ID))], normal_ranges), (0, '', [2, 3]))
            self.assertEqual(json.loads(latest.read_bytes())['rowsObserved'], 2)
            self.assertEqual(latest.stat().st_mode & 0o777, 0o600)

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
