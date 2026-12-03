#!/usr/bin/env python3
"""Unit tests for tools/operations/wait_for_bind_address.py."""

import contextlib
import io
import json
import subprocess
import unittest
from unittest import mock

import wait_for_bind_address as wfba


def _run(stdout, side_effect=None):
    return mock.Mock(
        return_value=mock.Mock(stdout=stdout, returncode=0),
        side_effect=side_effect,
    )


class AddressPresentTests(unittest.TestCase):
    def _call(self, payload, address="192.0.2.10", timeout=5.0):
        with mock.patch.object(
            wfba.subprocess,
            "run",
            _run(json.dumps(payload)),
        ) as run:
            return wfba.address_present(address, timeout), run

    def test_exact_inet_local_present(self):
        payload = [{"ifname": "eth0", "addr_info": [
            {"family": "inet", "local": "192.0.2.10"}]}]
        self.assertTrue(self._call(payload)[0])

    def test_missing_addr_info_allowed(self):
        payload = [{"ifname": "lo"}, {"ifname": "eth0", "addr_info": [
            {"family": "inet", "local": "192.0.2.10"}]}]
        self.assertTrue(self._call(payload)[0])

    def test_absent_exact_address(self):
        payload = [{"ifname": "eth0", "addr_info": [
            {"family": "inet", "local": "192.0.2.11"}]}]
        self.assertFalse(self._call(payload)[0])

    def test_non_inet_family_skipped(self):
        payload = [{"addr_info": [
            {"family": "inet6", "local": "192.0.2.10"}]}]
        self.assertFalse(self._call(payload)[0])

    def test_tentative_skipped(self):
        payload = [{"addr_info": [
            {"family": "inet", "local": "192.0.2.10", "tentative": True}]}]
        self.assertFalse(self._call(payload)[0])

    def test_dadfailed_skipped(self):
        payload = [{"addr_info": [
            {"family": "inet", "local": "192.0.2.10", "dadfailed": True}]}]
        self.assertFalse(self._call(payload)[0])

    def test_malformed_top_level_object_raises(self):
        with self.assertRaises(ValueError):
            self._call({})

    def test_malformed_interface_entry_raises(self):
        with self.assertRaises(ValueError):
            self._call(["nope"])

    def test_malformed_addr_info_raises(self):
        with self.assertRaises(ValueError):
            self._call([{"addr_info": {}}])

    def test_malformed_addr_info_entry_raises(self):
        with self.assertRaises(ValueError):
            self._call([{"addr_info": ["bad"]}])

    def test_query_bytes_and_timeout(self):
        with mock.patch.object(
            wfba.subprocess, "run", _run("[]"),
        ) as run:
            self.assertFalse(wfba.address_present("192.0.2.10", 2.5))
        run.assert_called_once_with(
            ["ip", "-j", "-4", "address", "show"],
            check=True,
            capture_output=True,
            text=True,
            timeout=2.5,
        )


class _Clock:
    def __init__(self, start=100.0):
        self.now = start
        self.sleeps = []

    def monotonic(self):
        return self.now

    def sleep(self, seconds):
        self.sleeps.append(seconds)
        self.now += seconds


class WaitTests(unittest.TestCase):
    def _patch(self, clock, present):
        return mock.patch.object(wfba, "time", clock), mock.patch.object(
            wfba, "address_present", side_effect=present)

    def test_immediate_success(self):
        clock = _Clock()
        tp, sp = self._patch(clock, lambda a, t: True)
        with tp, sp as present:
            self.assertTrue(wfba.wait_for_address("192.0.2.10", 10.0))
        present.assert_called_once()
        self.assertEqual(clock.sleeps, [])

    def test_late_success(self):
        clock = _Clock()
        results = iter([False, False, True])
        tp, sp = self._patch(clock, lambda a, t: next(results))
        with tp, sp:
            self.assertTrue(wfba.wait_for_address("192.0.2.10", 10.0))

    def test_timeout_expired_retried(self):
        clock = _Clock()
        calls = []

        def present(a, t):
            calls.append(t)
            if len(calls) == 1:
                raise subprocess.TimeoutExpired("ip", t)
            return True

        tp, sp = self._patch(clock, present)
        with tp, sp:
            self.assertTrue(wfba.wait_for_address("192.0.2.10", 10.0))
        self.assertEqual(len(calls), 2)

    def test_deadline_and_probe_bounds(self):
        clock = _Clock()
        probes = []

        def present(a, t):
            probes.append(t)
            return False

        tp, sp = self._patch(clock, present)
        with tp, sp:
            self.assertFalse(wfba.wait_for_address("192.0.2.10", 3.0))
        self.assertTrue(probes)
        self.assertLessEqual(max(probes), 2.0)
        for p in probes:
            self.assertGreater(p, 0)
        for s in clock.sleeps:
            self.assertLessEqual(s, 1.0)
            self.assertGreater(s, 0)
        self.assertEqual(clock.now, 103.0)


class MainTests(unittest.TestCase):
    def _assert_usage_error(self, argv):
        with mock.patch.object(wfba, "address_present", return_value=True) as present, \
             contextlib.redirect_stderr(io.StringIO()):
            with self.assertRaises(SystemExit) as caught:
                wfba.main(argv)
        self.assertEqual(caught.exception.code, 2)
        present.assert_not_called()

    def test_invalid_arguments(self):
        for argv in (
            ["hostname.example"],
            ["::1"],
            ["0.0.0.0"],
            ["224.0.0.1"],
            ["255.255.255.255"],
            ["192.0.2.10", "--timeout", "0"],
            ["192.0.2.10", "--timeout", "-1"],
            ["192.0.2.10", "--timeout", "nan"],
            ["192.0.2.10", "--timeout", "inf"],
        ):
            with self.subTest(argv=argv):
                self._assert_usage_error(argv)

    def _run_main(self, present, argv=None):
        argv = argv or ["192.0.2.10", "--timeout", "5"]
        with mock.patch.object(wfba, "address_present", side_effect=present), \
             mock.patch.object(wfba, "time", _Clock()), contextlib.redirect_stderr(io.StringIO()):
            return wfba.main(argv)

    def test_missing_ip_returns_one(self):
        rv = self._run_main(FileNotFoundError("ip"))
        self.assertEqual(rv, 1)

    def test_malformed_json_returns_one(self):
        rv = self._run_main(ValueError("malformed"))
        self.assertEqual(rv, 1)

    def test_absent_address_returns_one(self):
        self.assertEqual(self._run_main(lambda a, t: False), 1)

    def test_valid_returns_zero(self):
        self.assertEqual(self._run_main(lambda a, t: True), 0)


if __name__ == "__main__":
    unittest.main()
