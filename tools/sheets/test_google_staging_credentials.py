import base64
from contextlib import redirect_stderr, redirect_stdout
from io import StringIO
import json
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import patch
from urllib.parse import parse_qs

import google_staging_credentials as google
import google_staging_transport as google_transport
from read_staging_events import ExportError
import reconcile_staging_projection as runner
from test_read_staging_projection import CONFIG, WORKBOOK, fixture
from test_reconcile_staging_projection import compare_fixture


class GoogleStagingCredentialsTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.credentials = {
            'type': 'service_account',
            'client_email': 'reconciliation@staging-example.iam.gserviceaccount.com',
            'private_key_id': 'synthetic-key-id',
            'private_key': subprocess.run(
                ['openssl', 'genpkey', '-algorithm', 'RSA', '-pkeyopt', 'rsa_keygen_bits:2048'],
                check=True, capture_output=True, text=True,
            ).stdout,
            'token_uri': 'https://oauth2.googleapis.com/token',
        }

    def test_signs_only_the_read_only_google_assertion(self):
        provider = google.StagingServiceAccountToken(self.credentials)
        with patch.object(google.time, 'time', return_value=1760000000), patch.object(
                google, 'exchange_assertion',
                return_value={'access_token': 'fixture.google-token', 'token_type': 'Bearer', 'expires_in': 3600},
        ) as exchange:
            self.assertEqual(provider.get(), 'fixture.google-token')
        signed = exchange.call_args.args[0]
        self.assertNotIn('=', signed)
        header, claims, signature = signed.split('.')

        def decode(segment):
            return base64.urlsafe_b64decode(segment + '=' * (-len(segment) % 4))

        self.assertEqual(json.loads(decode(header)), {'alg': 'RS256', 'typ': 'JWT', 'kid': 'synthetic-key-id'})
        self.assertEqual(json.loads(decode(claims)), {
            'aud': 'https://oauth2.googleapis.com/token',
            'scope': 'https://www.googleapis.com/auth/spreadsheets.readonly',
            'iss': self.credentials['client_email'], 'iat': 1760000000, 'exp': 1760000300,
        })
        with tempfile.TemporaryDirectory() as temporary:
            public_key = Path(temporary) / 'public.pem'
            public_key.write_bytes(subprocess.run(
                ['openssl', 'pkey', '-pubout'], input=self.credentials['private_key'].encode('ascii'),
                check=True, capture_output=True,
            ).stdout)
            signature_file = Path(temporary) / 'signature'
            signature_file.write_bytes(decode(signature))
            subprocess.run(
                ['openssl', 'dgst', '-sha256', '-verify', str(public_key), '-signature', str(signature_file)],
                input=f'{header}.{claims}'.encode('ascii'), check=True, capture_output=True,
            )

    def test_renews_before_expiry_and_rejects_invalid_responses(self):
        provider = google.StagingServiceAccountToken(self.credentials)
        replies = (
            {'access_token': 'first', 'token_type': 'Bearer', 'expires_in': 180},
            {'access_token': 'second', 'token_type': 'bearer', 'expires_in': 30},
            {'access_token': 'wrong', 'token_type': 'Bearer', 'expires_in': 180,
             'scope': 'https://www.googleapis.com/auth/spreadsheets'},
            {'access_token': 'wrong', 'token_type': 'Bearer', 'expires_in': 2},
        )
        with patch.object(google.time, 'monotonic', side_effect=[0, 1, 119, 120, 121, 134, 135, 136, 138]), patch.object(
                google, 'sign_rs256', return_value=b'signature',
        ), patch.object(google, 'exchange_assertion', side_effect=replies) as exchange:
            self.assertEqual(provider.get(), 'first')
            self.assertEqual(provider.get(), 'first')
            self.assertEqual(provider.get(), 'second')
            self.assertEqual(provider.get(), 'second')
            with self.assertRaisesRegex(ExportError, 'Invalid Google staging token response'):
                provider.get()
            with self.assertRaisesRegex(ExportError, 'expired during exchange'):
                provider.get()
            self.assertEqual(exchange.call_count, 4)

    def test_posts_form_to_fixed_google_endpoint_and_refuses_redirect(self):
        with patch.object(google_transport, 'HTTPSConnection') as transport:
            connection = transport.return_value
            response = connection.getresponse.return_value.__enter__.return_value
            response.status = 200
            response.read.return_value = b'{"token_type":"Bearer"}'
            self.assertEqual(google.exchange_assertion('fixture.assertion.signature'), {'token_type': 'Bearer'})
            transport.assert_called_once_with('oauth2.googleapis.com', timeout=15)
            method, path, body, headers = connection.request.call_args.args
            self.assertEqual((method, path, headers), (
                'POST', '/token', {'Content-Type': 'application/x-www-form-urlencoded'},
            ))
            self.assertEqual(parse_qs(body), {
                'grant_type': ['urn:ietf:params:oauth:grant-type:jwt-bearer'],
                'assertion': ['fixture.assertion.signature'],
            })
            connection.close.assert_called_once()
            connection.reset_mock()
            response.status = 307
            with self.assertRaisesRegex(ExportError, 'HTTP 307'):
                google.exchange_assertion('fixture.assertion.signature')
            self.assertEqual(connection.request.call_count, 1)
            response.read.assert_not_called()
            connection.close.assert_called_once()

    def test_cli_uses_private_key_file_and_keeps_tokens_out_of_report(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            service = root / 'service.json'
            service.write_text(json.dumps(self.credentials))
            config = root / 'config.json'
            config.write_text(json.dumps(CONFIG))
            staging = root / 'staging.json'
            staging.write_text(json.dumps({'bearer': 'a' * 43}))
            staging.chmod(0o600)
            output = root / 'report.json'
            arguments = [
                'reconcile_staging_projection.py', '--staging-workbook-id', WORKBOOK, '--tab-id', '0',
                '--capture-config', str(config), '--staging-origin', 'https://stage.example.test',
                '--staging-token', str(staging), '--google-service-account', str(service),
                '--first-row', '11', '--last-row', '13', '--output', str(output),
            ]
            sheet = fixture()
            sheet['sheets'][0]['data'][1]['rowData'][2] = {}
            errors = StringIO()
            with patch('sys.argv', arguments), redirect_stdout(StringIO()), redirect_stderr(errors), patch.object(
                    runner, 'read_token', side_effect=AssertionError('Unexpected stdin read'),
            ), patch.object(google, 'exchange_assertion', return_value={
                'access_token': 'fixture.google-token', 'token_type': 'Bearer', 'expires_in': 3600,
            }) as exchange, patch.object(runner, 'request', return_value=sheet) as request, patch.object(
                runner, 'application_compare', side_effect=lambda *args: compare_fixture(args[-1]),
            ):
                service.chmod(0o644)
                self.assertEqual(runner.main(), 1)
                exchange.assert_not_called()
                self.assertFalse(output.exists())
                service.chmod(0o600)
                errors.truncate(0)
                errors.seek(0)
                self.assertEqual(runner.main(), 0, errors.getvalue())
                exchange.assert_called_once()
                self.assertEqual(request.call_args.args[0], 'fixture.google-token')
            report = output.read_text()
            self.assertNotIn('fixture.google-token', report)
            self.assertNotIn('a' * 43, report)
            self.assertEqual(json.loads(report)['pagesCompared'], 1)

            scheduled = root / 'scheduled'
            scheduled.mkdir(mode=0o700)
            unattended = arguments[:-2] + ['--scheduled-output-directory', str(scheduled)]
            for required in ('--staging-token', '--google-service-account'):
                index = unattended.index(required)
                incomplete = unattended[:index] + unattended[index + 2:]
                if required == '--staging-token':
                    incomplete += ['--staging-session', str(staging)]
                with patch('sys.argv', incomplete), redirect_stderr(StringIO()), self.assertRaises(SystemExit) as error:
                    runner.main()
                self.assertEqual(error.exception.code, 2)

            latest = scheduled / 'latest.json'
            with patch('sys.argv', unattended), redirect_stdout(StringIO()), redirect_stderr(StringIO()), patch.object(
                    google, 'exchange_assertion', return_value={
                        'access_token': 'fixture.google-token', 'token_type': 'Bearer', 'expires_in': 3600,
                    },
            ), patch.object(runner, 'request', return_value=sheet), patch.object(
                runner, 'application_compare', side_effect=lambda *args: compare_fixture(args[-1]),
            ) as compare:
                self.assertEqual(runner.main(), 0)
                self.assertEqual(json.loads(latest.read_text())['pagesCompared'], 1)
                previous = latest.read_bytes()
                compare.side_effect = ExportError('Staging application comparison failed')
                self.assertEqual(runner.main(), 1)
                self.assertEqual(latest.read_bytes(), previous)
