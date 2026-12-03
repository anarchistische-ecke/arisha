"""Tests for the representative off-host transport and request validator.

These tests exercise the real IPv4 loopback HTTP transport using a background
``serve_forever`` thread.  Only the public component contract is assumed:

* ``serve(port, token, execute)`` -> HTTP server bound to IPv4 loopback.
* ``exchange(port, token, message)`` -> decoded response dict.
* ``validate_request(message)`` -> raises ``ValueError`` for schema errors.
"""

from contextlib import ExitStack
from pathlib import Path
import socket
import threading
import unittest
from unittest.mock import patch

from tools.operations import representative_offhost


class ServerTestCase(unittest.TestCase):
    def start_server(self, token, execute):
        server = representative_offhost.serve(0, token, execute)
        thread = threading.Thread(target=server.serve_forever, daemon=True)
        thread.start()
        self.addCleanup(self.stop_server, server, thread)
        return server.server_address[1]

    @staticmethod
    def stop_server(server, thread):
        server.shutdown()
        server.server_close()
        thread.join(timeout=5)


class TransportTests(ServerTestCase):
    def test_listen_backlog_holds_worker_burst(self):
        with representative_offhost.serve(0, "secret-token", lambda _: {"ok": True}) as server:
            with ExitStack() as stack:
                for _ in range(25):
                    stack.enter_context(socket.create_connection(server.server_address, timeout=1))

    def test_successful_roundtrip(self):
        received = []

        def execute(message):
            received.append(message)
            return {"ok": True}

        port = self.start_server("secret-token", execute)
        result = representative_offhost.exchange(port, "secret-token", {"sample": 4})
        self.assertEqual(result, {"ok": True})
        self.assertEqual(received, [{"sample": 4}])

    def test_wrong_token_never_calls_operation(self):
        received = []

        def execute(message):
            received.append(message)
            return {"ok": True}

        port = self.start_server("secret-token", execute)
        with self.assertRaises(RuntimeError):
            representative_offhost.exchange(port, "wrong-token", {"sample": 4})
        self.assertEqual(received, [])

    def test_wrong_path_never_calls_operation(self):
        received = []

        def execute(message):
            received.append(message)
            return {"ok": True}

        port = self.start_server("secret-token", execute)
        # The exchange helper always targets /run, so use the low-level HTTP
        # client here to reach a different path.
        import http.client
        import json

        conn = http.client.HTTPConnection("127.0.0.1", port, timeout=5)
        try:
            body = json.dumps({"sample": 4})
            conn.request(
                "POST",
                "/other",
                body=body,
                headers={
                    "Content-Type": "application/json",
                    "Content-Length": str(len(body)),
                    "X-Arisha-Load-Token": "secret-token",
                },
            )
            response = conn.getresponse()
            response.read()
            self.assertNotEqual(response.status, 200)
        finally:
            conn.close()
        self.assertEqual(received, [])

    def test_generic_error_hides_exception_details(self):
        def execute(message):
            raise ValueError("sensitive detail: DO_NOT_LEAK")

        port = self.start_server("secret-token", execute)
        with self.assertRaises(RuntimeError) as ctx:
            representative_offhost.exchange(port, "secret-token", {"sample": 4})
        self.assertNotIn("DO_NOT_LEAK", str(ctx.exception))
        self.assertNotIn("sensitive detail", str(ctx.exception))


class ValidateRequestTests(unittest.TestCase):
    def sample(self, **overrides):
        message = {
            "action": "request",
            "number": 7,
            "path": "/items?id=3&name=x",
            "method": "GET",
            "payload": None,
            "status": 200,
            "key": None,
            "binary": False,
        }
        message.update(overrides)
        return message

    def test_accepts_synthetic_get_query(self):
        representative_offhost.validate_request(self.sample())

    def test_accepts_post_with_payload_and_key(self):
        representative_offhost.validate_request(
            self.sample(
                method="POST",
                payload={"a": 1},
                key="safe_key-1",
                binary=True,
            )
        )

    def test_rejects_missing_and_extra_keys(self):
        missing = self.sample()
        del missing["action"]
        with self.assertRaises(ValueError):
            representative_offhost.validate_request(missing)

        extra = self.sample()
        extra["extra"] = 1
        with self.assertRaises(ValueError):
            representative_offhost.validate_request(extra)

    def test_rejects_non_dict(self):
        with self.assertRaises(ValueError):
            representative_offhost.validate_request([])

    def test_rejects_wrong_action(self):
        with self.assertRaises(ValueError):
            representative_offhost.validate_request(self.sample(action="reply"))

    def test_rejects_external_url_and_path(self):
        for bad in ("http://example.com/", "/relative/../x", "//evil.com", "items"):
            with self.assertRaises(ValueError):
                representative_offhost.validate_request(self.sample(path=bad))

    def test_rejects_injected_cr_lf(self):
        for bad in ("/ok\r\nX-Injected: 1", "/ok\nmore", "/ok\rmore"):
            with self.assertRaises(ValueError):
                representative_offhost.validate_request(self.sample(path=bad))

    def test_rejects_invalid_number(self):
        for bad in (0, 26, -1, True, "1", 1.5):
            with self.assertRaises(ValueError):
                representative_offhost.validate_request(self.sample(number=bad))

    def test_rejects_bool_confusion_for_status(self):
        with self.assertRaises(ValueError):
            representative_offhost.validate_request(self.sample(status=True))
        with self.assertRaises(ValueError):
            representative_offhost.validate_request(self.sample(status=99))
        with self.assertRaises(ValueError):
            representative_offhost.validate_request(self.sample(status=600))

    def test_rejects_bool_confusion_for_binary(self):
        for bad in (0, 1, "false", None):
            with self.assertRaises(ValueError):
                representative_offhost.validate_request(self.sample(binary=bad))

    def test_rejects_unsafe_key(self):
        for bad in ("", "has space", "tab\tkey", "cr\rkey", "lf\nkey", 12, "x" * 1024):
            with self.assertRaises(ValueError):
                representative_offhost.validate_request(self.sample(key=bad))

    def test_rejects_invalid_method(self):
        for bad in ("PUT", "get", "DELETE", ""):
            with self.assertRaises(ValueError):
                representative_offhost.validate_request(self.sample(method=bad))

    def test_rejects_invalid_payload(self):
        for bad in ([], "x", 3):
            with self.assertRaises(ValueError):
                representative_offhost.validate_request(self.sample(payload=bad))


class OffHostExerciseTests(unittest.TestCase):
    def test_round_dispatches_to_the_same_oracle_and_refuses_invalid_arguments(self):
        client = representative_offhost.FixtureClients(Path("."), 8443)
        account, oracle = object(), object()
        client.sessions[4] = account
        client.oracles[True] = oracle
        message = {"action": "exercise", "number": 4, "repeat": 2, "issues": True}
        with patch.object(representative_offhost, "exercise", return_value={"devices": 24.5}) as exercise:
            self.assertEqual(client.run_exercise(message), {"timings": {"devices": 24.5}})
            exercise.assert_called_once_with(account, 3, 2, oracle)
            exercise.reset_mock()
            for overrides in ({"repeat": True}, {"repeat": 10}, {"issues": 1}, {"number": 0}, {"extra": 0}):
                with self.subTest(overrides=overrides), self.assertRaises(ValueError):
                    client.run_exercise(message | overrides)
            exercise.assert_not_called()


if __name__ == "__main__":
    unittest.main()
