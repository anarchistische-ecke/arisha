"""Compute delta classifications between two normalized verification client records."""

from datetime import time


MARKER_KEYS = (
    "markerOperation",
    "markerSession",
    "markerServerTime",
)


def _row_version_change(before, after):
    old = before["rowVersion"]
    new = after["rowVersion"]
    if old == new:
        return "UNCHANGED"
    if old is not None and new is not None and new == old + 1:
        return "INCREMENTED_BY_ONE"
    return "OTHER"


def _marker_tuple(record):
    return tuple(record[key] for key in MARKER_KEYS)


def _is_midnight(value):
    if value is None:
        return False
    return value.time() == time.min


def _last_verification_rule(before, after):
    unchanged = before["lastVerification"] == after["lastVerification"]
    prior_next = before["nextVerification"]
    moved_to_previous_next = (
        prior_next is not None
        and after["lastVerification"] == prior_next
    )
    if unchanged and moved_to_previous_next:
        return "MATCHES_BOTH"
    if moved_to_previous_next:
        return "MOVED_PREVIOUS_NEXT"
    if unchanged:
        return "UNCHANGED"
    return "OTHER"


def classify(before, after):
    """Classify the differences between two normalized record dictionaries."""
    return {
        "rowVersionChange": _row_version_change(before, after),
        "editTimeChanged": before["lastEditedAtUtc"] != after["lastEditedAtUtc"],
        "editUserChanged": before["lastEditedBy"] != after["lastEditedBy"],
        "markerChanged": _marker_tuple(before) != _marker_tuple(after),
        "markerIsEdit": after["markerOperation"] == 1,
        "lastVerificationRule": _last_verification_rule(before, after),
        "nextAtMidnight": _is_midnight(after["nextVerification"]),
    }
