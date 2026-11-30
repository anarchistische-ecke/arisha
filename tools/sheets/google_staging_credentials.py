"""Mint and renew read-only Sheets access for a staging service account."""
from http.client import HTTPException, HTTPSConnection
import json
import re
import subprocess
import tempfile
import time
from urllib.parse import urlencode

from google_staging_assertion import READ_SCOPE, TOKEN_URL, assertion
from read_staging_events import ExportError

GOOGLE_HOST = 'oauth2.googleapis.com'
GOOGLE_PATH = '/token'
MAX_TOKEN_RESPONSE = 65536
ACCESS_TOKEN = re.compile(r'[A-Za-z0-9._~+/-]{1,8192}={0,2}')
SERVICE_EMAIL = re.compile(r'[A-Za-z0-9._-]+@(?:[A-Za-z0-9._-]+\.iam|developer)\.gserviceaccount\.com')
KEY_ID = re.compile(r'[A-Za-z0-9_-]{1,128}')
PRIVATE_KEY = re.compile(r'-----BEGIN PRIVATE KEY-----\r?\n[A-Za-z0-9+/=\r\n]+-----END PRIVATE KEY-----\r?\n?')


def sign_rs256(key, message):
    try:
        with tempfile.TemporaryFile() as key_file:
            key_file.write(key.encode('ascii'))
            key_file.seek(0)
            descriptor = key_file.fileno()
            completed = subprocess.run(
                ['openssl', 'dgst', '-sha256', '-sign', f'/dev/fd/{descriptor}'],
                input=message, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL,
                pass_fds=(descriptor,), timeout=10, check=True,
            )
    except (OSError, subprocess.SubprocessError):
        raise ExportError('Could not sign the staging service-account assertion') from None
    if not 128 <= len(completed.stdout) <= 1024:
        raise ExportError('The staging service-account signature is invalid')
    return completed.stdout


def exchange_assertion(signed):
    connection = HTTPSConnection(GOOGLE_HOST, timeout=15)
    body = urlencode({'grant_type': 'urn:ietf:params:oauth:grant-type:jwt-bearer', 'assertion': signed})
    try:
        connection.request('POST', GOOGLE_PATH, body, {'Content-Type': 'application/x-www-form-urlencoded'})
        with connection.getresponse() as response:
            if response.status != 200:
                raise ExportError(f'Google staging token exchange returned HTTP {response.status}')
            raw = response.read(MAX_TOKEN_RESPONSE + 1)
    except (OSError, HTTPException):
        raise ExportError('Google staging token exchange failed') from None
    finally:
        connection.close()
    if len(raw) > MAX_TOKEN_RESPONSE:
        raise ExportError('Google staging token response is too large')
    try:
        return json.loads(raw)
    except (ValueError, RecursionError):
        raise ExportError('Google staging token response is malformed') from None


class StagingServiceAccountToken:
    def __init__(self, credentials):
        if (not isinstance(credentials, dict) or credentials.get('type') != 'service_account'
                or credentials.get('token_uri', TOKEN_URL) != TOKEN_URL
                or credentials.get('universe_domain', 'googleapis.com') != 'googleapis.com'):
            raise ExportError('Invalid Google staging service-account configuration')
        email = credentials.get('client_email')
        key_id = credentials.get('private_key_id')
        key = credentials.get('private_key')
        if (not isinstance(email, str) or len(email) > 254 or not SERVICE_EMAIL.fullmatch(email)
                or not isinstance(key_id, str) or not KEY_ID.fullmatch(key_id)
                or not isinstance(key, str) or len(key) > 16384 or not PRIVATE_KEY.fullmatch(key)):
            raise ExportError('Invalid Google staging service-account identity or key')
        self._email, self._key_id, self._key = email, key_id, key
        self._token = None
        self._refresh_at = 0.0

    def get(self):
        started = time.monotonic()
        if self._token is not None and started < self._refresh_at:
            return self._token
        signed = assertion(self._email, self._key_id, int(time.time()),
                           lambda message: sign_rs256(self._key, message))
        response = exchange_assertion(signed)
        if not isinstance(response, dict):
            raise ExportError('Invalid Google staging token response')
        token, kind, expires = response.get('access_token'), response.get('token_type'), response.get('expires_in')
        if (not isinstance(token, str) or not ACCESS_TOKEN.fullmatch(token)
                or not isinstance(kind, str) or kind.lower() != 'bearer'
                or type(expires) is not int or not 1 <= expires <= 3600
                or response.get('scope', READ_SCOPE) != READ_SCOPE):
            raise ExportError('Invalid Google staging token response')
        if time.monotonic() >= started + expires:
            raise ExportError('Google staging token expired during exchange')
        self._token = token
        self._refresh_at = started + expires - min(60, expires / 2)
        return token
