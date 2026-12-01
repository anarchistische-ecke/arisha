import unittest

from attachment_rehearsal_evidence import validate


def report(mode, outcome, inserted, removed, destinations):
    return {
        "mode": mode, "outcome": outcome, "inserted": inserted, "removed": removed,
        "destinationCount": destinations, "unrelatedAttachmentsPreserved": True,
        "schemesPreserved": True, "parametersPreserved": True, "nodesPreserved": True,
        "verifiedAfterTransaction": True, "leastPrivilegeVerified": True,
        "targetIdentityPreserved": True, "deviceStateVerified": True,
        "dependentSchemeFound": mode == "SCHEME_DEPENDENCY_BLOCKED",
        "dependentParameterFound": mode == "PARAMETER_DEPENDENCY_BLOCKED",
    }


class AttachmentRehearsalEvidenceTest(unittest.TestCase):
    def test_requires_the_distinct_outcome_and_counts_for_each_scenario(self):
        for spec in (
            ("ADD_ROLLBACK", "ROLLED_BACK", 1, 2, 0),
            ("ADD_COMMIT", "COMMITTED", 1, 2, 1),
            ("REUSE_COMMIT", "COMMITTED", 0, 2, 1),
            ("SCHEME_DEPENDENCY_BLOCKED", "DEPENDENCY_BLOCKED", 0, 0, 0),
            ("PARAMETER_DEPENDENCY_BLOCKED", "DEPENDENCY_BLOCKED", 0, 0, 0),
            ("STALE_BLOCKED", "STALE_BLOCKED", 0, 0, 0),
        ):
            with self.subTest(mode=spec[0]):
                validate(spec[0], report(*spec))
                with self.assertRaises(ValueError):
                    validate(spec[0], dict(report(*spec), inserted=True))
                with self.assertRaises(ValueError):
                    validate(spec[0], dict(report(*spec), removed=99))
                with self.assertRaises(ValueError):
                    validate(spec[0], dict(report(*spec), outcome="UNEXPECTED"))

    def test_refuses_unverified_invariants_or_missing_modes(self):
        result = report("ADD_ROLLBACK", "ROLLED_BACK", 1, 2, 0)
        for field, value in result.items():
            if value is True:
                with self.subTest(field=field):
                    with self.assertRaises(ValueError):
                        validate("ADD_ROLLBACK", {**result, field: False})
                    with self.assertRaises(ValueError):
                        validate("ADD_ROLLBACK", {**result, field: 1})
        with self.assertRaises(ValueError):
            validate("UNKNOWN", result)

    def test_dependency_evidence_requires_the_requested_reference_in_isolation(self):
        for mode, scheme, parameter in (
            ("SCHEME_DEPENDENCY_BLOCKED", True, False),
            ("PARAMETER_DEPENDENCY_BLOCKED", False, True),
        ):
            result = report(mode, "DEPENDENCY_BLOCKED", 0, 0, 0)
            validate(mode, result)
            for wrong in (
                {"dependentSchemeFound": not scheme, "dependentParameterFound": not parameter},
                {"dependentSchemeFound": True, "dependentParameterFound": True},
                {"dependentSchemeFound": False, "dependentParameterFound": False},
                {"dependentParameterFound": int(parameter)},
            ):
                with self.subTest(mode=mode, wrong=wrong), self.assertRaises(ValueError):
                    validate(mode, {**result, **wrong})
