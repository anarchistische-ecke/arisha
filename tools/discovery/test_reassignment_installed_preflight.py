import unittest

from verify_reassignment_installed_preflight import pair


SOURCE_FORK = "11111111-1111-1111-1111-111111111111"
LEDGER_FORK = "22222222-2222-2222-2222-222222222222"
LEDGER_EPOCH = "33333333-3333-3333-3333-333333333333"


def _record(role, login):
    return {
        "format": "arisha-reassignment-installed-preflight-v1",
        "role": role,
        "server": "srv1",
        "sourceDatabase": "src_db",
        "ledgerDatabase": "ledger_db",
        "login": login,
        "sourceFork": SOURCE_FORK,
        "ledgerFork": LEDGER_FORK,
        "ledgerEpoch": LEDGER_EPOCH,
        "absenceMode": "SETTLED_ABSENT",
        "restricted": True,
    }


def _records():
    return _record("WRITER", "writer_login"), _record("RECOVERY", "recovery_login")


class PairTests(unittest.TestCase):
    def test_returns_summary_identity_and_included_fields(self):
        writer, recovery = _records()
        result = pair(writer, recovery)
        self.assertEqual(
            result["format"], "arisha-reassignment-preflight-pair-v1"
        )
        self.assertEqual(result["sourceFork"], SOURCE_FORK)
        self.assertEqual(result["ledgerFork"], LEDGER_FORK)
        self.assertEqual(result["ledgerEpoch"], LEDGER_EPOCH)
        self.assertEqual(result["absenceMode"], "SETTLED_ABSENT")
        self.assertEqual(result["writerLogin"], "writer_login")
        self.assertEqual(result["recoveryLogin"], "recovery_login")
        self.assertEqual(result["server"], "srv1")
        self.assertEqual(result["sourceDatabase"], "src_db")
        self.assertEqual(result["ledgerDatabase"], "ledger_db")

    def test_rejects_extra_and_missing_fields(self):
        writer, recovery = _records()
        writer["extra"] = 1
        with self.assertRaises(ValueError):
            pair(writer, recovery)
        writer, recovery = _records()
        del recovery["absenceMode"]
        with self.assertRaises(ValueError):
            pair(writer, recovery)

    def test_rejects_same_identity_group(self):
        writer, recovery = _records()
        recovery["sourceFork"] = "44444444-4444-4444-4444-444444444444"
        with self.assertRaises(ValueError):
            pair(writer, recovery)
        writer, recovery = _records()
        writer["server"] = "srv2"
        with self.assertRaises(ValueError):
            pair(writer, recovery)

    def test_rejects_same_or_case_insensitive_login(self):
        writer, recovery = _records()
        recovery["login"] = "writer_login"
        with self.assertRaises(ValueError):
            pair(writer, recovery)
        writer, recovery = _records()
        recovery["login"] = "WRITER_LOGIN"
        with self.assertRaises(ValueError):
            pair(writer, recovery)

    def test_rejects_invalid_guid_and_canonical_form(self):
        writer, recovery = _records()
        writer["sourceFork"] = "not-a-guid"
        with self.assertRaises(ValueError):
            pair(writer, recovery)
        writer, recovery = _records()
        writer["ledgerEpoch"] = "{" + LEDGER_EPOCH + "}"
        with self.assertRaises(ValueError):
            pair(writer, recovery)
        writer, recovery = _records()
        recovery["ledgerFork"] = recovery["sourceFork"]
        with self.assertRaises(ValueError):
            pair(writer, recovery)

    def test_rejects_incorrect_role_and_types(self):
        writer, recovery = _records()
        writer["role"] = "RECOVERY"
        with self.assertRaises(ValueError):
            pair(writer, recovery)
        writer, recovery = _records()
        writer["restricted"] = 1
        with self.assertRaises(ValueError):
            pair(writer, recovery)
        writer, recovery = _records()
        writer["server"] = ""
        with self.assertRaises(ValueError):
            pair(writer, recovery)

    def test_rejects_distinct_required_database_and_fork_mismatch(self):
        writer, recovery = _records()
        writer["ledgerDatabase"] = "src_db"
        with self.assertRaises(ValueError):
            pair(writer, recovery)
        writer, recovery = _records()
        recovery["absenceMode"] = "UNPROVEN_ABSENT"
        with self.assertRaises(ValueError):
            pair(writer, recovery)


if __name__ == "__main__":
    unittest.main()
