import unittest

from run_reassignment_recovery_restart import validate


HASH_A = "a" * 64
HASH_B = "b" * 64
HASH_C = "c" * 64


def base_evidence():
    return {
        "crashExitCode": 137,
        "engineBootChanged": True,
        "sessionRestarted": True,
        "durableRowsBeforeCrash": [1, 3],
        "durableRowsAfterRestart": [1, 3],
        "before": {
            "flushedCommit": {"outcome": "COMMIT", "recordSha256": HASH_A},
            "flushedRollback": {"outcome": "ROLLBACK", "recordSha256": HASH_B},
        },
        "after": {
            "flushedCommit": {"outcome": "COMMIT", "recordSha256": HASH_A},
            "flushedRollback": {"outcome": "ROLLBACK", "recordSha256": HASH_B},
            "unflushedCommit": {"outcome": "COMMIT", "recordSha256": HASH_C},
            "interrupted": None,
        },
    }


class ReassignmentRecoveryRestartTests(unittest.TestCase):
    def assertValid(self, evidence):
        self.assertIsNone(validate(evidence))

    def assertInvalid(self, evidence):
        with self.assertRaises(ValueError):
            validate(evidence)

    def test_successful_recovery_after_restart(self):
        self.assertValid(base_evidence())

    def test_successful_loss_leaves_unflushed_none(self):
        evidence = base_evidence()
        evidence["after"]["unflushedCommit"] = None
        self.assertValid(evidence)

    def test_successful_interrupted_rolls_back(self):
        evidence = base_evidence()
        evidence["after"]["interrupted"] = {
            "outcome": "ROLLBACK",
            "recordSha256": HASH_C,
        }
        self.assertValid(evidence)

    def test_falsely_reported_terminal_flushed_commit(self):
        evidence = base_evidence()
        evidence["after"]["flushedCommit"] = None
        self.assertInvalid(evidence)

    def test_falsely_reported_terminal_flushed_rollback(self):
        evidence = base_evidence()
        evidence["after"]["flushedRollback"] = None
        self.assertInvalid(evidence)

    def test_falsely_unflushed_commit_with_rollback_outcome(self):
        evidence = base_evidence()
        evidence["after"]["unflushedCommit"] = {
            "outcome": "ROLLBACK",
            "recordSha256": HASH_C,
        }
        self.assertInvalid(evidence)

    def test_falsely_interrupted_commit(self):
        evidence = base_evidence()
        evidence["after"]["interrupted"] = {
            "outcome": "COMMIT",
            "recordSha256": HASH_C,
        }
        self.assertInvalid(evidence)

    def test_missing_field(self):
        evidence = base_evidence()
        del evidence["sessionRestarted"]
        self.assertInvalid(evidence)

    def test_missing_nested_field(self):
        evidence = base_evidence()
        del evidence["before"]["flushedCommit"]["recordSha256"]
        self.assertInvalid(evidence)

    def test_unknown_field(self):
        evidence = base_evidence()
        evidence["after"]["unexpected"] = None
        self.assertInvalid(evidence)

    def test_flushed_hash_drift(self):
        evidence = base_evidence()
        evidence["after"]["flushedCommit"]["recordSha256"] = HASH_C
        self.assertInvalid(evidence)

    def test_uppercase_sha256(self):
        evidence = base_evidence()
        evidence["before"]["flushedCommit"]["recordSha256"] = HASH_A.upper()
        self.assertInvalid(evidence)

    def test_unverified_restart(self):
        evidence = base_evidence()
        evidence["engineBootChanged"] = False
        self.assertInvalid(evidence)

    def test_graceful_stop_does_not_qualify_as_a_crash(self):
        evidence = base_evidence()
        evidence["crashExitCode"] = 0
        self.assertInvalid(evidence)

    def test_changed_row_readback(self):
        evidence = base_evidence()
        evidence["durableRowsAfterRestart"] = 2
        self.assertInvalid(evidence)

    def test_unsafe_claim(self):
        evidence = base_evidence()
        evidence["durableRowsBeforeCrash"] = 5
        self.assertInvalid(evidence)


if __name__ == "__main__":
    unittest.main()
