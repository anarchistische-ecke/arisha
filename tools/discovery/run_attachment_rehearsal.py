#!/usr/bin/env python3
"""Verify guarded attachment replacement on a disposable Vzljot discovery clone."""
import argparse
import hashlib
import json
from pathlib import Path
import subprocess

from attachment_rehearsal_evidence import validate
from run_verification_rehearsal import (
    BACKUP_SHA256, CLONE_DATABASE, IMAGE, disposable_clone, prepare_database, read_json, require, sql,
)

PROBE = Path(__file__).with_name("attachment_rehearsal.sql")
MODES = ("ADD_ROLLBACK", "ADD_COMMIT", "REUSE_COMMIT", "SCHEME_DEPENDENCY_BLOCKED",
         "PARAMETER_DEPENDENCY_BLOCKED", "STALE_BLOCKED")
SCENARIO = "__ARISHA_ATTACHMENT_SCENARIO__"


def rehearse(output):
    probe = PROBE.read_text()
    if probe.count(SCENARIO) != 1:
        raise ValueError("Expected one attachment scenario placeholder")
    with disposable_clone(output, prefix="arisha-attachment") as clone:
        prepare_database(clone, output)
        require(sql(clone, CLONE_DATABASE, """
SET NOCOUNT ON;
CREATE USER [arisha_attachment_fixture] WITHOUT LOGIN;
GRANT SELECT ON OBJECT::dbo.NodeEquip (Id,NodeId,EquipId) TO [arisha_attachment_fixture];
GRANT INSERT, DELETE ON OBJECT::dbo.NodeEquip TO [arisha_attachment_fixture];
GRANT SELECT ON OBJECT::dbo.Node (Id) TO [arisha_attachment_fixture];
GRANT SELECT ON OBJECT::dbo.MeasureScheme (NodeEquipId) TO [arisha_attachment_fixture];
GRANT SELECT ON OBJECT::dbo.MeasureSchemeParam (NodeEquipId) TO [arisha_attachment_fixture];
"""), "Cannot provision least-privilege attachment fixture", output / "permissions.log")
        metadata = read_json(sql(clone, CLONE_DATABASE, """
SET NOCOUNT ON;
SELECT (SELECT COUNT(*) FROM sys.triggers t JOIN sys.trigger_events e ON e.object_id=t.object_id
        WHERE t.parent_id=OBJECT_ID('dbo.NodeEquip') AND t.is_disabled=0 AND e.type_desc='DELETE')
        AS enabledAttachmentDeleteTriggers,
    LOWER(CONVERT(varchar(64), HASHBYTES('SHA2_256', (
        SELECT t.name,t.is_disabled,OBJECT_DEFINITION(t.object_id) AS definition
        FROM sys.triggers t WHERE t.parent_id=OBJECT_ID('dbo.NodeEquip') ORDER BY t.name FOR JSON PATH)), 2))
        AS attachmentTriggersSha256
FOR JSON PATH, WITHOUT_ARRAY_WRAPPER;
"""), "metadata", output)
        if metadata["enabledAttachmentDeleteTriggers"] < 1 or not metadata["attachmentTriggersSha256"]:
            raise ValueError("Expected the retained attachment delete trigger")
        scenarios = []
        for mode in MODES:
            # Each report contains counts and invariant flags. The probe never returns raw rows.
            result = read_json(sql(clone, CLONE_DATABASE, probe.replace(SCENARIO, mode)), mode.lower(), output)
            validate(mode, result)
            scenarios.append(result)
    return {
        "kind": "VZLJOT_ATTACHMENT_DISPOSABLE_RESTORE",
        "productionWriteApproved": False,
        "originalBackupSha256": BACKUP_SHA256,
        "network": "none",
        "sqlServerImage": IMAGE,
        "probeSha256": hashlib.sha256(probe.encode()).hexdigest(),
        "metadata": metadata,
        "scenarios": scenarios,
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    try:
        args.output.mkdir(mode=0o700, parents=True)
        result = rehearse(args.output)
        (args.output / "evidence.json").write_text(json.dumps(result, indent=2) + "\n")
    except (OSError, KeyError, ValueError, RuntimeError, subprocess.TimeoutExpired) as error:
        parser.error(str(error))
    print(json.dumps(result["scenarios"]))


if __name__ == "__main__":
    main()
