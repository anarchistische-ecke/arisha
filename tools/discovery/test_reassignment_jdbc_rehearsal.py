import unittest

from run_reassignment_jdbc_rehearsal import (
    EXPECTED,
    EXPECTED_TERMINALS,
    parse_results,
)


METADATA = "ab" * 32


def build_stdout(overrides=None, extra_lines=None):
    lines = ["QUALIFIED_METADATA " + METADATA]
    for name in EXPECTED:
        lines.append("%s %s" % (name, EXPECTED[name]))
    for index, name in enumerate(EXPECTED_TERMINALS, start=1):
        marker = ("%02x" % index) * 16
        lines.append("TX_%s %d:%s" % (name, index, marker))
    if overrides:
        for position, value in overrides.items():
            lines[position] = value
    if extra_lines:
        lines.extend(extra_lines)
    return "\n".join(lines) + "\n"


def expected_attempts():
    attempts = {}
    for index, name in enumerate(EXPECTED_TERMINALS, start=1):
        attempts[name] = {
            "transactionId": index,
            "context": (("%02x" % index) * 16),
        }
    return attempts


class ParseResultsTest(unittest.TestCase):
    def test_valid_sample(self):
        metadata, outcomes, attempts = parse_results(build_stdout())
        self.assertEqual(metadata, METADATA)
        self.assertEqual(outcomes, EXPECTED)
        self.assertEqual(attempts, expected_attempts())

    def test_context_normalized_to_lowercase(self):
        first = "TX_ADD_COMMIT 1:" + "aB" * 16
        _, _, attempts = parse_results(build_stdout(overrides={len(EXPECTED) + 1: first}))
        self.assertEqual(attempts["ADD_COMMIT"]["context"], "ab" * 16)

    def test_malformed_line(self):
        with self.assertRaises(ValueError):
            parse_results(build_stdout(extra_lines=["ONLYONE"]))

    def test_malformed_three_fields(self):
        with self.assertRaises(ValueError):
            parse_results(build_stdout(extra_lines=["A B C"]))

    def test_duplicate_stdout_entry(self):
        with self.assertRaises(ValueError):
            parse_results(build_stdout(extra_lines=["QUALIFICATION APPROVED"]))

    def test_missing_attempt_line(self):
        lines = build_stdout().splitlines()
        del lines[-1]
        with self.assertRaises(ValueError):
            parse_results("\n".join(lines) + "\n")

    def test_same_transaction_id_distinct_markers(self):
        first = "TX_ADD_COMMIT 1:" + "ab" * 16
        second = "TX_REUSE_COMMIT 1:" + "cd" * 16
        with self.assertRaises(ValueError):
            parse_results(build_stdout(overrides={len(EXPECTED) + 1: first, len(EXPECTED) + 2: second}))

    def test_same_marker_ignoring_case_distinct_transactions(self):
        first = "TX_ADD_COMMIT 1:" + "ab" * 16
        second = "TX_REUSE_COMMIT 2:" + "AB" * 16
        with self.assertRaises(ValueError):
            parse_results(build_stdout(overrides={len(EXPECTED) + 1: first, len(EXPECTED) + 2: second}))

    def test_invalid_coordinate(self):
        bad = "TX_ADD_COMMIT 0:" + "ab" * 16
        with self.assertRaises(ValueError):
            parse_results(build_stdout(overrides={len(EXPECTED) + 1: bad}))

    def test_invalid_coordinate_marker(self):
        bad = "TX_ADD_COMMIT 1:" + "zz" * 16
        with self.assertRaises(ValueError):
            parse_results(build_stdout(overrides={len(EXPECTED) + 1: bad}))


if __name__ == "__main__":
    unittest.main()
