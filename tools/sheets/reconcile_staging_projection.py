#!/usr/bin/env python3
"""Compare an approved staging tab range and save a private discrepancy report."""
import argparse
from collections import Counter
from datetime import datetime, timezone
from http.client import HTTPConnection, HTTPException, HTTPSConnection
import ipaddress
import json
import os
from pathlib import Path
import re
import stat
import sys
from urllib.parse import urlsplit

from google_staging_credentials import StagingServiceAccountToken
from read_staging_events import ExportError, MAX_RESPONSE_BYTES, read_token, request, write_private
from read_staging_projection import MAX_TAB, read_projection, tab_mapping
from scheduled_reconciliation_report import publish_scheduled_report
from staging_projection_summary import summarize

COMPARE_PATH = '/api/v1/administration/sheets/shadow/projection/compare'
RUNNER_COMPARE_PATH = '/api/v1/sheet-reconciliation/compare'
MAX_PAGES = 100
MAX_ROWS = 5000
MAX_SCAN_BYTES = 24 * 1024 * 1024
MAX_BATCH_BYTES = 2 * 1024 * 1024
AUTH_TOKEN = re.compile(r'[A-Za-z0-9._~+/-]{1,512}={0,2}')
RUNNER_TOKEN = re.compile(r'[A-Za-z0-9_-]{43}')


def json_bytes(value):
    return json.dumps(value, ensure_ascii=False, separators=(',', ':'), allow_nan=False).encode('utf-8')


def read_json(path, maximum, *, private=False):
    flags = os.O_RDONLY | os.O_NONBLOCK
    if private:
        flags |= os.O_NOFOLLOW
    with os.fdopen(os.open(path, flags), 'rb') as stream:
        details = os.fstat(stream.fileno())
        if not stat.S_ISREG(details.st_mode) or private and (details.st_mode & 0o077 or details.st_uid != os.getuid()):
            raise ExportError('Configuration or credential file permissions are invalid')
        raw = stream.read(maximum + 1)
    if len(raw) > maximum:
        raise ExportError('Configuration or credential file is too large')
    return json.loads(raw)


def staging_origin(value):
    try:
        origin = urlsplit(value)
        if (origin.scheme not in ('http', 'https') or not origin.hostname or origin.username is not None
                or origin.password is not None or origin.path not in ('', '/') or origin.query or origin.fragment
                or any(ord(char) < 33 or ord(char) > 126 or char in '\\%' for char in value)):
            raise ValueError
        if origin.scheme == 'http' and not ipaddress.ip_address(origin.hostname).is_loopback:
            raise ValueError
        return origin.scheme, origin.hostname, origin.port
    except ValueError:
        raise ExportError('Use a staging HTTPS origin or a loopback HTTP origin') from None


def application_compare(origin, credentials, sample):
    headers = {'Content-Type': 'application/json'}
    if 'bearer' in credentials:
        path = RUNNER_COMPARE_PATH
        headers['Authorization'] = 'Bearer ' + credentials['bearer']
    else:
        path = COMPARE_PATH
        csrf = credentials['csrf']
        session = credentials['session']
        headers.update({'X-XSRF-TOKEN': csrf, 'Cookie': f'VZLJOT_SESSION={session}; XSRF-TOKEN={csrf}'})
    return request_staging_application(origin, 'POST', path, headers, json_bytes(sample), 'comparison')


def request_staging_application(origin, method, path, headers, body, operation):
    scheme, host, port = origin
    transport = HTTPSConnection if scheme == 'https' else HTTPConnection
    connection = transport(host, port, timeout=30)
    try:
        connection.request(method, path, body, headers)
        with connection.getresponse() as response:
            if response.status != 200:
                raise ExportError(f'Staging application {operation} returned HTTP {response.status}')
            raw = response.read(MAX_RESPONSE_BYTES + 1)
    except (OSError, HTTPException):
        raise ExportError(f'Staging application {operation} failed') from None
    finally:
        connection.close()
    if len(raw) > MAX_RESPONSE_BYTES:
        raise ExportError(f'Staging application {operation} response is too large')
    try:
        return json.loads(raw)
    except (ValueError, RecursionError):
        raise ExportError(f'Staging application {operation} response is malformed') from None


def scan_projection(fetch, config, workbook, tab, first, last, page_size):
    if (not 2 <= first <= last <= 100001 or last - first + 1 > MAX_ROWS
            or not 1 <= page_size <= 100 or (last - first + page_size) // page_size > MAX_PAGES):
        raise ExportError('The approved reconciliation range or page size is invalid')
    samples = []
    identities = {}
    total_bytes = 0
    for start in range(first, last + 1, page_size):
        sample = read_projection(fetch, config, workbook, tab, start, min(page_size, last - start + 1),
                                 allow_empty=True, identities=identities)
        size = len(json_bytes(sample))
        total_bytes += size
        if size > MAX_BATCH_BYTES or total_bytes > MAX_SCAN_BYTES:
            raise ExportError('The staging range exceeds the reconciliation byte limit')
        samples.append(sample)
    return samples, identities


def reconcile(fetch, compare, config, workbook, tab, first, last, page_size):
    kind = tab_mapping(config, workbook, tab)[0]
    source = next(item for item in config['tabs'] if item['id'] == tab)
    editable_codes = {field['code'] for field in source['fields'].values()}
    started = datetime.now(timezone.utc)
    samples, identities = scan_projection(fetch, config, workbook, tab, first, last, page_size)
    occurrences = Counter(identities.values())
    row_counts = Counter()
    cell_counts = Counter()
    evidence_counts = Counter()
    discrepancies = []
    compared_pages = 0
    for sample in samples:
        unique = []
        for row in sample['rows']:
            if occurrences[identities.get(row['row'])] > 1:
                row_counts['DUPLICATE_BINDING'] += 1
                discrepancies.append({'row': row['row'], 'rowState': 'DUPLICATE_BINDING', 'cells': {}})
            else:
                unique.append(row)
        if unique:
            query = {**sample, 'rows': unique}
            rows, cells, issues = summarize(query, compare(query), kind, editable_codes)
            row_counts.update(rows)
            cell_counts.update(cells)
            discrepancies.extend(issues)
            for issue in issues:
                evidence_counts.update(issue.get('editEvidence', {}).values())
            compared_pages += 1
    return {
        'reportVersion': 1, 'workbookId': workbook, 'tabId': tab, 'targetKind': kind,
        'startedAt': started.isoformat(), 'completedAt': datetime.now(timezone.utc).isoformat(),
        'range': {'firstRow': first, 'lastRow': last},
        'pagesRead': len(samples), 'pagesCompared': compared_pages,
        'rowsObserved': sum(row_counts.values()),
        'blankRows': last - first + 1 - sum(row_counts.values()),
        'rowStates': dict(sorted(row_counts.items())), 'cellStates': dict(sorted(cell_counts.items())),
        'editEvidenceStates': dict(sorted(evidence_counts.items())),
        'discrepancies': sorted(discrepancies, key=lambda row: row['row']),
    }


def run_comparison(args):
    origin = staging_origin(args.staging_origin)
    config = read_json(args.capture_config, 65536)
    runner = args.staging_token is not None
    credentials = read_json(args.staging_token if runner else args.staging_session, 4096, private=True)
    required_keys = {'bearer'} if runner else {'session', 'csrf'}
    token_pattern = RUNNER_TOKEN if runner else AUTH_TOKEN
    if (not isinstance(credentials, dict) or credentials.keys() != required_keys
            or any(not isinstance(value, str) or not token_pattern.fullmatch(value)
                   for value in credentials.values())):
        raise ExportError('The staging credential file has invalid fields or values')
    if args.google_service_account is not None:
        provider = StagingServiceAccountToken(read_json(args.google_service_account, 65536, private=True))
        access_token = provider.get
    else:
        token = read_token()

        def access_token():
            return token

    def fetch(path):
        return request(access_token(), path)

    return reconcile(fetch, lambda sample: application_compare(origin, credentials, sample),
                     config, args.staging_workbook_id, args.tab_id,
                     args.first_row, args.last_row, args.page_size)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--staging-workbook-id', required=True)
    parser.add_argument('--tab-id', required=True, type=int)
    parser.add_argument('--capture-config', required=True, type=Path)
    parser.add_argument('--staging-origin', required=True)
    auth = parser.add_mutually_exclusive_group(required=True)
    auth.add_argument('--staging-session', type=Path)
    auth.add_argument('--staging-token', type=Path)
    parser.add_argument('--google-service-account', type=Path,
                        help='owner-only Google service-account JSON for read-only Sheets access')
    parser.add_argument('--first-row', type=int, default=2)
    parser.add_argument('--last-row', required=True, type=int)
    parser.add_argument('--page-size', type=int, default=100)
    output = parser.add_mutually_exclusive_group(required=True)
    output.add_argument('--output', type=Path)
    output.add_argument('--scheduled-output-directory', type=Path,
                        help='owner-only directory for the latest successful unattended report')
    args = parser.parse_args()
    if not 0 <= args.tab_id <= MAX_TAB:
        parser.error('Invalid staging tab ID')
    if args.scheduled_output_directory is not None and (
            args.staging_token is None or args.google_service_account is None):
        parser.error('Scheduled reconciliation requires --staging-token and --google-service-account')
    try:
        if args.scheduled_output_directory is not None:
            report = publish_scheduled_report(args.scheduled_output_directory, lambda: run_comparison(args), json_bytes)
        else:
            if args.output.exists() or args.output.is_symlink():
                raise ExportError('Staging reconciliation output already exists')
            report = run_comparison(args)
            write_private(args.output, report)
    except ExportError as error:
        print(error, file=sys.stderr)
        return 1
    except (OSError, ValueError, RecursionError):
        print('Could not read configuration or write the staging reconciliation report', file=sys.stderr)
        return 1
    print(f'Compared {report["rowsObserved"]} staging rows; {len(report["discrepancies"])} need review')
    return 0


if __name__ == '__main__':
    sys.exit(main())
