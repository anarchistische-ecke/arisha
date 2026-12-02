import unittest

from run_reassignment_atomic_receipt import validate


def base_evidence():
    return {
        "engineBootChanged": True,
        "crashExitCode": 137,
        "whileActive": {"state": "IN_FLIGHT", "linkId": None},
        "before": {
            "committed": {"state": "COMMITTED", "linkId": 101},
            "rolledBack": {"state": "ABSENT", "linkId": None},
        },
        "after": {
            "committed": {"state": "COMMITTED", "linkId": 101},
            "rolledBack": {"state": "ABSENT", "linkId": None},
            "interrupted": {"state": "ABSENT", "linkId": None},
        },
        "sourceLinksAfter": [101, 902, 903],
        "receiptLinksAfter": [101],
        "restrictions": {"readerWriteDenied": True, "writerReadDenied": True},
        "unfencedWriteDenied": True,
    }


class ReassignmentAtomicReceiptTest(unittest.TestCase):
    def check_ok(self, ev):
        self.assertIsNone(validate(ev))

    def check_bad(self, ev):
        with self.assertRaises(ValueError):
            validate(ev)

    def test_happy_path(self):
        self.check_ok(base_evidence())

    def test_extra_metadata_allowed(self):
        ev = base_evidence()
        ev["note"] = "extra"
        self.check_ok(ev)

    def test_graceful_or_unverified_stop(self):
        for field, value in (("engineBootChanged", False), ("crashExitCode", 0)):
            with self.subTest(field=field):
                ev = base_evidence()
                ev[field] = value
                self.check_bad(ev)

    def test_while_active_absent_unsafe(self):
        ev = base_evidence()
        ev["whileActive"] = {"state": "ABSENT", "linkId": None}
        self.check_bad(ev)

    def test_mismatched_readback(self):
        for field in ("receiptLinksAfter", "sourceLinksAfter"):
            with self.subTest(field=field):
                ev = base_evidence()
                ev[field] = [999]
                self.check_bad(ev)

    def test_missing_intended_commit(self):
        ev = base_evidence()
        ev["after"]["committed"] = {"state": "ABSENT", "linkId": None}
        self.check_bad(ev)

    def test_wrong_link_id(self):
        ev = base_evidence()
        ev["after"]["committed"]["linkId"] = 202
        ev["sourceLinksAfter"] = [202]
        ev["receiptLinksAfter"] = [202]
        self.check_bad(ev)

    def test_interrupted_committed(self):
        ev = base_evidence()
        ev["after"]["interrupted"] = {"state": "COMMITTED", "linkId": 101}
        self.check_bad(ev)

    def test_insufficient_permissions(self):
        for key in ("readerWriteDenied", "writerReadDenied"):
            with self.subTest(key=key):
                ev = base_evidence()
                ev["restrictions"][key] = False
                self.check_bad(ev)

    def test_unfenced_receipt_accepted(self):
        ev = base_evidence()
        ev["unfencedWriteDenied"] = False
        self.check_bad(ev)

    def test_missing_required_metadata(self):
        for key in ("engineBootChanged", "crashExitCode", "whileActive",
                    "before", "after", "sourceLinksAfter",
                    "receiptLinksAfter", "restrictions", "unfencedWriteDenied"):
            with self.subTest(key=key):
                ev = base_evidence()
                del ev[key]
                self.check_bad(ev)

    def test_missing_nested_metadata(self):
        cases = [
            ("before", "committed"),
            ("before", "rolledBack"),
            ("after", "committed"),
            ("after", "rolledBack"),
            ("after", "interrupted"),
        ]
        for outer, inner in cases:
            with self.subTest(outer=outer, inner=inner):
                ev = base_evidence()
                del ev[outer][inner]
                self.check_bad(ev)


if __name__ == "__main__":
    unittest.main()
