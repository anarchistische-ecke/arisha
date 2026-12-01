"""Validation of synthetic SQL attachment rehearsal evidence reports.

This module performs pure, in-memory validation of rehearsal evidence. It
performs no I/O and exposes no report values in error messages.
"""

_COMMON_BOOLEANS = (
    "unrelatedAttachmentsPreserved",
    "schemesPreserved",
    "parametersPreserved",
    "nodesPreserved",
    "verifiedAfterTransaction",
    "leastPrivilegeVerified",
    "targetIdentityPreserved",
    "deviceStateVerified",
)

_COUNT_FIELDS = ("inserted", "removed", "destinationCount")

_EXPECTED = {
    "ADD_ROLLBACK": ("ROLLED_BACK", (1, 2, 0)),
    "ADD_COMMIT": ("COMMITTED", (1, 2, 1)),
    "REUSE_COMMIT": ("COMMITTED", (0, 2, 1)),
    "SCHEME_DEPENDENCY_BLOCKED": ("DEPENDENCY_BLOCKED", (0, 0, 0)),
    "PARAMETER_DEPENDENCY_BLOCKED": ("DEPENDENCY_BLOCKED", (0, 0, 0)),
    "STALE_BLOCKED": ("STALE_BLOCKED", (0, 0, 0)),
}


def _is_exact_int(value):
    return isinstance(value, int) and not isinstance(value, bool)


def validate(mode, report):
    """Validate a synthetic SQL attachment rehearsal evidence report.

    Returns ``None`` on success, or raises ``ValueError`` if the report is
    incomplete or inconsistent with the expected outcome for ``mode``.
    """
    if mode not in _EXPECTED:
        raise ValueError("unknown rehearsal mode")

    if not isinstance(report, dict):
        raise ValueError("report must be a dict")

    if report.get("mode") != mode:
        raise ValueError("report mode does not match requested mode")

    expected_outcome, expected_counts = _EXPECTED[mode]

    if report.get("outcome") != expected_outcome:
        raise ValueError("report outcome does not match expected outcome")

    for field in _COMMON_BOOLEANS:
        if report.get(field) is not True:
            raise ValueError("required boolean evidence missing or invalid")

    for field, expected in zip(_COUNT_FIELDS, expected_counts):
        value = report.get(field)
        if not _is_exact_int(value):
            raise ValueError("required count evidence missing or invalid")
        if value != expected:
            raise ValueError("count evidence does not match expected outcome")

    expected_dependencies = {
        "SCHEME_DEPENDENCY_BLOCKED": (True, False),
        "PARAMETER_DEPENDENCY_BLOCKED": (False, True),
    }.get(mode, (False, False))

    dependencies = (report.get("dependentSchemeFound"), report.get("dependentParameterFound"))
    if any(type(value) is not bool for value in dependencies) or dependencies != expected_dependencies:
        raise ValueError("dependency evidence does not match the requested scenario")
    return None
