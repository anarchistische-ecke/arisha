#!/usr/bin/env python3
"""Validate two read-only Vzljot observations around one approved client edit."""
import argparse
from datetime import date, datetime
import hashlib
import json
import os
from pathlib import Path
import re
import tempfile

from verification_client_delta import classify

MAX_INPUT_BYTES = 65536
HASH = re.compile(r"[0-9a-f]{64}")
DATE = re.compile(r"[0-9]{4}-[0-9]{2}-[0-9]{2}")
TIMESTAMP = r"[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(?:\.[0-9]{1,7})?"
LOCAL_DATETIME = re.compile(TIMESTAMP)
UTC_DATETIME = re.compile(TIMESTAMP + r"(?:Z|\+00:00)")
SQL_VERSION = re.compile(r"[0-9]+(?:\.[0-9]+){2,3}")
MANIFEST_FIELDS = {
    "kind", "clientBuild", "editMode", "expectedNextDate", "beforeSha256", "afterSha256",
    "sourceSchemaSha256", "approvedCaseSha256",
}
COMMON_FIELDS = ("sourceIdentitySha256", "sqlServerVersion", "compatibilityLevel",
                 "readCommittedSnapshot", "equipmentId")
OBSERVATION_FIELDS = set(COMMON_FIELDS) | {
    "observedAtUtc", "rowVersion", "lastVerification", "nextVerification", "lastEditedAtUtc",
    "lastEditedBy", "markerOperation", "markerSession", "markerServerTime",
}


def require(condition, message):
    if not condition:
        raise ValueError(message)


def sha256(value):
    return hashlib.sha256(value).hexdigest()


def read_document(path):
    def unique(pairs):
        result = {}
        for key, value in pairs:
            require(key not in result, "Duplicate JSON property in evidence")
            result[key] = value
        return result

    with path.open("rb") as source:
        content = source.read(MAX_INPUT_BYTES + 1)
    require(len(content) <= MAX_INPUT_BYTES, "Evidence input exceeds 64 KiB")
    obj = json.loads(content, object_pairs_hook=unique)
    require(isinstance(obj, dict), "Each evidence input must contain one JSON object")
    return sha256(content), obj


def matches(pattern, value):
    return isinstance(value, str) and pattern.fullmatch(value) is not None


def text(value, limit):
    return (isinstance(value, str) and 0 < len(value) <= limit and value == value.strip()
            and not any(ord(char) < 32 or ord(char) == 127 for char in value))


def sql_int(value):
    return type(value) is int and -(2**31) <= value < 2**31


def timestamp(value, field):
    if value is None and field != "observedAtUtc":
        return None
    pattern = UTC_DATETIME if field == "observedAtUtc" else LOCAL_DATETIME
    require(matches(pattern, value), "Invalid timestamp in " + field)
    try:
        # Python 3.9 requires three or six fractional digits. SQL datetime2 emits up to seven.
        iso = re.sub(r"\.([0-9]+)", lambda match: "." + match[1].ljust(6, "0")[:6], value)
        return datetime.fromisoformat(iso.replace("Z", "+00:00"))
    except ValueError:
        raise ValueError("Invalid timestamp in " + field) from None


def normalize(row):
    require(set(row) == OBSERVATION_FIELDS, "Invalid observation fields")
    require(matches(HASH, row["sourceIdentitySha256"]), "Invalid SQL source identity")
    require(matches(SQL_VERSION, row["sqlServerVersion"]), "Invalid SQL Server version")
    require(sql_int(row["compatibilityLevel"]) and row["compatibilityLevel"] > 0, "Invalid compatibility level")
    require(type(row["readCommittedSnapshot"]) is bool, "Invalid snapshot isolation setting")
    require(sql_int(row["equipmentId"]) and row["equipmentId"] > 0, "Invalid equipment identity")
    for field in ("rowVersion", "lastEditedBy", "markerOperation"):
        require(row[field] is None or sql_int(row[field]), "Invalid integer in " + field)
    require(row["markerSession"] is None or text(row["markerSession"], 128), "Invalid marker session")
    normalized = row.copy()
    for field in ("observedAtUtc", "lastVerification", "nextVerification", "lastEditedAtUtc", "markerServerTime"):
        normalized[field] = timestamp(row[field], field)
    return normalized


def compare_observations(before, after, expected):
    require(all(before[field] == after[field] for field in COMMON_FIELDS),
            "Observations differ in equipment, source identity or SQL settings")
    require(before["observedAtUtc"] < after["observedAtUtc"], "Observation order must be strictly increasing")
    next_check = after["nextVerification"]
    require(next_check is not None and next_check.date() == expected, "Observed next date differs from the approved edit")
    previous_next = before["nextVerification"]
    require(previous_next is None or previous_next.date() != expected, "The case must change the next verification date")

    after_edit = after["lastEditedAtUtc"]
    in_window = (after_edit is not None and
                 before["observedAtUtc"].replace(tzinfo=None) <= after_edit <= after["observedAtUtc"].replace(tzinfo=None))
    return {"editTimeWithinObservationWindow": in_window, **classify(before, after)}


def compare(manifest_path, before_path, after_path):
    manifest_hash, manifest = read_document(manifest_path)
    require(set(manifest) == MANIFEST_FIELDS and manifest["kind"] == "VZLJOT_INSTALLED_CLIENT_EDIT_V1",
            "Invalid installed-client evidence manifest")
    require(text(manifest["clientBuild"], 200), "Invalid installed-client build")
    require(manifest["editMode"] in ("BULK", "SINGLE"), "Invalid client edit mode")
    require(matches(DATE, manifest["expectedNextDate"]), "Expected next date must be ISO YYYY-MM-DD")
    expected = date.fromisoformat(manifest["expectedNextDate"])
    for field in ("beforeSha256", "afterSha256", "sourceSchemaSha256", "approvedCaseSha256"):
        require(matches(HASH, manifest[field]), "Invalid digest in " + field)

    before_hash, before_data = read_document(before_path)
    after_hash, after_data = read_document(after_path)
    require((before_hash, after_hash) == (manifest["beforeSha256"], manifest["afterSha256"]),
            "Observation bytes do not match the manifest")
    before = normalize(before_data)
    after = normalize(after_data)
    findings = compare_observations(before, after, expected)
    return {
        "kind": "VZLJOT_INSTALLED_CLIENT_EDIT_COMPARISON_V1",
        "productionWriteApproved": False,
        "manifestSha256": manifest_hash,
        "beforeSha256": before_hash,
        "afterSha256": after_hash,
        "sourceSchemaSha256": manifest["sourceSchemaSha256"],
        "approvedCaseSha256": manifest["approvedCaseSha256"],
        "editMode": manifest["editMode"],
        **findings,
    }


def write_private(destination, result):
    with tempfile.NamedTemporaryFile(mode="w", encoding="utf-8", dir=destination.parent) as temporary:
        json.dump(result, temporary, indent=2)
        temporary.write("\n")
        temporary.flush()
        os.link(temporary.name, destination)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("manifest", type=Path)
    parser.add_argument("before", type=Path)
    parser.add_argument("after", type=Path)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    try:
        write_private(args.output, compare(args.manifest, args.before, args.after))
    except (OSError, ValueError) as error:
        parser.error(str(error))


if __name__ == "__main__":
    main()
