import json
from pathlib import Path
import stat
import tempfile
import unittest

from compare_verification_client import compare, sha256, write_private


def observation():
    return {
        "observedAtUtc": "2026-12-01T10:00:00.1234567+00:00",
        "sourceIdentitySha256": "a" * 64,
        "sqlServerVersion": "15.0.4335.1",
        "compatibilityLevel": 150,
        "readCommittedSnapshot": True,
        "equipmentId": 42,
        "rowVersion": 10,
        "lastVerification": "2024-04-01T00:00:00",
        "nextVerification": "2026-04-01T00:00:00",
        "lastEditedAtUtc": None,
        "lastEditedBy": None,
        "markerOperation": None,
        "markerSession": None,
        "markerServerTime": None,
    }


class VerificationClientTest(unittest.TestCase):
    def setUp(self):
        self.directory = tempfile.TemporaryDirectory()
        self.addCleanup(self.directory.cleanup)
        root = Path(self.directory.name)
        self.before = root / "before.json"
        self.after = root / "after.json"
        self.manifest = root / "manifest.json"
        self.output = root / "comparison.json"

    def pair(self, before=None, after=None, **manifest_updates):
        before = observation() if before is None else before
        after = dict(before, observedAtUtc="2026-12-01T10:02:00.1Z", rowVersion=11,
                     lastVerification=before["nextVerification"], nextVerification="2027-06-01T00:00:00",
                     lastEditedAtUtc="2026-12-01T10:01:00.12", lastEditedBy=801,
                     markerOperation=1, markerSession="313", markerServerTime="2026-12-01T13:01:00") if after is None else after
        self.before.write_text(json.dumps(before))
        self.after.write_text(json.dumps(after))
        self.manifest.write_text(json.dumps({
            "kind": "VZLJOT_INSTALLED_CLIENT_EDIT_V1",
            "clientBuild": "Company device client fixture",
            "editMode": "BULK",
            "expectedNextDate": "2027-06-01",
            "approvedCaseSha256": "b" * 64,
            "sourceSchemaSha256": "c" * 64,
            "beforeSha256": sha256(self.before.read_bytes()),
            "afterSha256": sha256(self.after.read_bytes()),
            **manifest_updates,
        }))
        return before, after

    def compare(self):
        return compare(self.manifest, self.before, self.after)

    def test_classifies_evidence_without_exposing_raw_capture_data(self):
        self.pair()
        result = self.compare()
        self.assertEqual(result["rowVersionChange"], "INCREMENTED_BY_ONE")
        self.assertEqual(result["lastVerificationRule"], "MOVED_PREVIOUS_NEXT")
        for flag in ("editTimeChanged", "editTimeWithinObservationWindow", "editUserChanged", "markerChanged",
                     "markerIsEdit", "nextAtMidnight"):
            self.assertIs(result[flag], True, flag)
        self.assertIs(result["productionWriteApproved"], False)
        self.assertTrue({"equipmentId", "lastEditedBy", "markerSession", "expectedNextDate", "clientBuild"}.isdisjoint(result))
        self.assertEqual(result["manifestSha256"], sha256(self.manifest.read_bytes()))

    def test_distinguishes_ambiguous_last_date_and_unusual_metadata(self):
        before, after = self.pair()
        before["lastVerification"] = before["nextVerification"]
        after.update(rowVersion=17, nextVerification="2027-06-01T09:00:00", lastEditedAtUtc="2026-11-30T09:00:00",
                     markerOperation=2, markerSession=None, markerServerTime=None)
        self.pair(before, after)
        result = self.compare()
        self.assertEqual(result["lastVerificationRule"], "MATCHES_BOTH")
        self.assertEqual(result["rowVersionChange"], "OTHER")
        for flag in ("nextAtMidnight", "editTimeWithinObservationWindow", "markerIsEdit"):
            self.assertIs(result[flag], False, flag)

    def test_refuses_tampered_or_structurally_ambiguous_evidence(self):
        self.pair()
        self.after.write_text(self.after.read_text() + "\n")
        with self.assertRaisesRegex(ValueError, "bytes do not match"):
            self.compare()
        self.pair()
        self.manifest.write_text('{"kind":"one","kind":"two"}')
        with self.assertRaisesRegex(ValueError, "Duplicate JSON"):
            self.compare()
        self.manifest.write_bytes(b' ' * 65537)
        with self.assertRaisesRegex(ValueError, "64 KiB"):
            self.compare()

    def test_refuses_inconsistent_source_order_and_edit_result(self):
        for changed, message in (
            ({"equipmentId": 43}, "differ in equipment"),
            ({"sourceIdentitySha256": "d" * 64}, "differ in equipment"),
            ({"readCommittedSnapshot": False}, "differ in equipment"),
            ({"observedAtUtc": "2026-12-01T09:59:59Z"}, "strictly increasing"),
            ({"observedAtUtc": "2026-12-01T12:02:00+02:00"}, "Invalid timestamp"),
            ({"nextVerification": None}, "next date differs"),
            ({"nextVerification": "2027-06-02T00:00:00"}, "next date differs"),
        ):
            with self.subTest(changed=changed):
                before, after = self.pair()
                self.pair(before, {**after, **changed})
                with self.assertRaisesRegex(ValueError, message):
                    self.compare()

    def test_requires_an_actual_date_change_and_preserves_existing_reports(self):
        before, after = self.pair()
        self.pair(dict(before, nextVerification=after["nextVerification"]), after)
        with self.assertRaisesRegex(ValueError, "must change"):
            self.compare()

        self.pair()
        result = self.compare()
        write_private(self.output, result)
        self.assertEqual(stat.S_IMODE(self.output.stat().st_mode), 0o600)
        self.assertEqual(json.loads(self.output.read_text()), result)
        with self.assertRaises(FileExistsError):
            write_private(self.output, {"changed": True})
        self.assertEqual(json.loads(self.output.read_text()), result)


if __name__ == "__main__":
    unittest.main()
