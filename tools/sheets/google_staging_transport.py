"""Bounded retries for Google Sheets reads and staging token exchanges."""
from http.client import HTTPException, HTTPSConnection, IncompleteRead
import json
import random
import time

from google_retry_delay import retry_delay

RETRYABLE_STATUS = frozenset({408, 429, 500, 502, 503, 504})
ATTEMPTS = 3
MAX_ATTEMPT_SECONDS = 15
RETRY_WINDOW_SECONDS = 20


class ExportError(ValueError):
    pass


class TransientGoogleError(Exception):
    def __init__(self, message, retry_after=None):
        super().__init__(message)
        self.retry_after = retry_after


def request_google_json(host, method, path, body, headers, response_limit, operation):
    deadline = time.monotonic() + RETRY_WINDOW_SECONDS
    timeout = MAX_ATTEMPT_SECONDS
    for attempt in range(ATTEMPTS):
        try:
            return read_json_once(host, method, path, body, headers, response_limit, operation, timeout)
        except TransientGoogleError as error:
            if attempt == ATTEMPTS - 1:
                raise ExportError(str(error)) from None
            delay = retry_delay(attempt, error.retry_after, time.time(), random.random())
            if delay is None or time.monotonic() + delay >= deadline:
                raise ExportError(str(error)) from None
            time.sleep(delay)
            remaining = deadline - time.monotonic()
            if remaining <= 0:
                raise ExportError(str(error)) from None
            timeout = min(MAX_ATTEMPT_SECONDS, remaining)


def read_json_once(host, method, path, body, headers, response_limit, operation, timeout):
    connection = HTTPSConnection(host, timeout=timeout)
    try:
        connection.request(method, path, body, headers)
        with connection.getresponse() as response:
            if response.status != 200:
                message = f'{operation} returned HTTP {response.status}'
                if response.status in RETRYABLE_STATUS:
                    raise TransientGoogleError(message, response.getheader('Retry-After'))
                raise ExportError(message)
            raw = response.read(response_limit + 1)
    except (TimeoutError, ConnectionError, IncompleteRead):
        raise TransientGoogleError(f'{operation} request failed') from None
    except (OSError, HTTPException):
        raise ExportError(f'{operation} request failed') from None
    finally:
        connection.close()
    if len(raw) > response_limit:
        raise ExportError(f'{operation} response is too large')
    try:
        return json.loads(raw)
    except (ValueError, RecursionError):
        raise ExportError(f'{operation} response is malformed') from None
