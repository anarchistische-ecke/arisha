import unittest

from run_reassignment_recovery_rehearsal import terminal_state


TX = 42
OTHER_TX = 7
DB = 5
CTX = "0x" + "ab" * 16
PADDED_CTX = "0x" + "ab" * 16 + "00" * 112
OTHER_CTX = "0x" + "cd" * 16
PRINCIPAL = "user@example.com"


def event(state, *, tx=TX, ctx=CTX, db=DB, principal=PRINCIPAL, savepoint=""):
    return {
        "transactionId": tx,
        "context": ctx,
        "databaseId": db,
        "principal": principal,
        "state": state,
        "savepoint": savepoint,
    }


def call(records):
    return terminal_state(
        records,
        transaction_id=TX,
        context=CTX,
        database_id=DB,
        principal=PRINCIPAL,
    )


class TerminalStateTest(unittest.TestCase):
    def test_explicit_commit(self):
        records = [event("Begin"), event("Commit")]
        self.assertEqual(call(records), "Commit")

    def test_explicit_rollback(self):
        records = [event("Begin"), event("Rollback")]
        self.assertEqual(call(records), "Rollback")

    def test_savepoint_rollback_then_real_commit(self):
        records = [
            event("Begin"),
            event("Savepoint", savepoint="sp1"),
            event("Rollback", savepoint="sp1"),
            event("Commit"),
        ]
        self.assertEqual(call(records), "Commit")

    def test_ignores_begin_and_savepoint(self):
        records = [
            event("Savepoint", savepoint="sp1"),
            event("Begin"),
        ]
        self.assertIsNone(call(records))

    def test_right_transaction_wrong_context(self):
        records = [event("Commit", ctx=OTHER_CTX)]
        self.assertIsNone(call(records))

    def test_right_context_wrong_transaction(self):
        records = [event("Commit", tx=OTHER_TX)]
        self.assertIsNone(call(records))

    def test_wrong_database_and_principal(self):
        records = [
            event("Commit", db=DB + 1),
            event("Commit", principal="other@example.com"),
        ]
        self.assertIsNone(call(records))

    def test_context_case_insensitive_and_zero_padded(self):
        records = [event("Commit", ctx=PADDED_CTX.upper())]
        self.assertEqual(call(records), "Commit")

    def test_real_event_file_context_hex_without_prefix(self):
        records = [event("Commit", ctx=CTX.removeprefix("0x"))]
        self.assertEqual(call(records), "Commit")

    def test_missing_field_cannot_settle_attempt(self):
        fields = ("transactionId", "context", "databaseId", "principal", "savepoint")
        for field in fields:
            with self.subTest(field=field):
                record = event("Commit")
                del record[field]
                self.assertIsNone(call([record]))

    def test_context_not_prefix_or_suffix_matched(self):
        records = [
            event("Commit", ctx=CTX + "00"),
            event("Commit", ctx=CTX[:2] + "00" + CTX[4:]),
        ]
        self.assertIsNone(call(records))

    def test_missing_evidence(self):
        records = [event("Begin")]
        self.assertIsNone(call(records))
        self.assertIsNone(call([]))

    def test_duplicate_equal_terminal_records(self):
        records = [event("Commit"), event("Commit")]
        self.assertIsNone(call(records))

    def test_contradictory_terminals(self):
        records = [event("Commit"), event("Rollback")]
        self.assertIsNone(call(records))

    def test_unrelated_events_cannot_settle(self):
        records = [
            event("Commit", tx=OTHER_TX),
            event("Rollback", ctx=OTHER_CTX),
            event("Commit", db=DB + 1),
        ]
        self.assertIsNone(call(records))


if __name__ == "__main__":
    unittest.main()
