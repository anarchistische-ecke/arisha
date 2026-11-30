#!/usr/bin/env python3
"""Submit one page of an approved staging Sheet's log to the observation ledger."""
import argparse
from pathlib import Path
import re
import sys
from urllib.parse import urlencode

from google_staging_credentials import StagingServiceAccountToken
from read_staging_events import ExportError, read_page, request
from reconcile_staging_projection import RUNNER_TOKEN, read_json, request_staging_application, staging_origin
from staging_intake_poll import poll_once

INTAKE_PATH = '/api/v1/sheet-intake'


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--staging-workbook-id', required=True)
    parser.add_argument('--event-tab-id', type=int, required=True)
    parser.add_argument('--staging-origin', required=True)
    parser.add_argument('--intake-token', type=Path, required=True)
    parser.add_argument('--google-service-account', type=Path, required=True)
    parser.add_argument('--limit', type=int, default=100)
    args = parser.parse_args()
    if (not re.fullmatch(r'[A-Za-z0-9_-]{10,128}', args.staging_workbook_id)
            or not 0 <= args.event_tab_id <= 2147483647 or not 2 <= args.limit <= 500):
        parser.error('Invalid staging intake target or page limit')
    try:
        origin = staging_origin(args.staging_origin)
        credentials = read_json(args.intake_token, 4096, private=True)
        if (not isinstance(credentials, dict) or credentials.keys() != {'bearer'}
                or not isinstance(credentials['bearer'], str) or not RUNNER_TOKEN.fullmatch(credentials['bearer'])):
            raise ExportError('The staging intake credential file is invalid')
        google = StagingServiceAccountToken(read_json(args.google_service_account, 65536, private=True))
        headers = {'Authorization': 'Bearer ' + credentials['bearer']}
        target = {'workbookId': args.staging_workbook_id, 'eventTabId': args.event_tab_id}

        def checkpoint():
            return request_staging_application(origin, 'GET', INTAKE_PATH + '?' + urlencode(target),
                                               headers, None, 'intake checkpoint')

        def fetch(first, count):
            return read_page(lambda path, data=None: request(google.get(), path, data),
                             args.staging_workbook_id, args.event_tab_id, first, count)

        def submit(first, body):
            path = INTAKE_PATH + '?' + urlencode({**target, 'firstLogRow': first})
            return request_staging_application(origin, 'POST', path, {**headers, 'Content-Type': 'application/json'},
                                               body, 'intake')

        receipt = poll_once(args.staging_workbook_id, args.event_tab_id, args.limit, checkpoint, fetch, submit)
    except ExportError as error:
        print(error, file=sys.stderr)
        return 1
    except (OSError, ValueError, RecursionError):
        print('Could not read staging intake configuration', file=sys.stderr)
        return 1
    print(f'Staging checkpoint {receipt["lastLogRow"]}, ingested {receipt["ingestedRows"]}, replayed {receipt["replayedRows"]}')
    return 0


if __name__ == '__main__':
    sys.exit(main())
