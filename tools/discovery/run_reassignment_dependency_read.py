#!/usr/bin/env python3
"""Exercise the application's read-only dependency query on an isolated discovery clone."""
import argparse
import hashlib
import json
from json import JSONDecodeError
from pathlib import Path
import subprocess

from run_verification_rehearsal import BACKUP_SHA256, CLONE_DATABASE, disposable_clone, prepare_database, read_json, require, sql

QUERY = Path(__file__).resolve().parents[2] / "backend/src/main/resources/vzljot/reassignment-dependencies.sql"

FIXTURES = {
    "schemeOnly": "hasScheme=1 AND hasParameter=0",
    "parameterOnly": "hasScheme=0 AND hasParameter=1",
    "multipleLinks": "attachments>1",
    "unattached": "attachments=0",
    "unknownDestination": "attachments>0",
}


def scenario(clone, output, name, condition, query):
    destination = "-1" if name == "unknownDestination" else "(SELECT MIN(Id) FROM dbo.Node)"
    result = sql(clone, CLONE_DATABASE, f"""
SET NOCOUNT ON;
SET LOCK_TIMEOUT 3000;
SET TRANSACTION ISOLATION LEVEL READ COMMITTED;
DECLARE @Device int, @Destination int={destination}, @Expected int;
SELECT TOP (1) @Device=device.Id,@Expected=stats.attachments FROM dbo.Equip device
CROSS APPLY (SELECT
    (SELECT COUNT(*) FROM dbo.NodeEquip link WHERE link.EquipId=device.Id) AS attachments,
    CASE WHEN EXISTS (SELECT 1 FROM dbo.NodeEquip link JOIN dbo.MeasureScheme scheme ON scheme.NodeEquipId=link.Id
        WHERE link.EquipId=device.Id) THEN 1 ELSE 0 END AS hasScheme,
    CASE WHEN EXISTS (SELECT 1 FROM dbo.NodeEquip link JOIN dbo.MeasureSchemeParam parameter ON parameter.NodeEquipId=link.Id
        WHERE link.EquipId=device.Id) THEN 1 ELSE 0 END AS hasParameter
) stats WHERE {condition} ORDER BY device.Id;
IF @Device IS NULL OR @Destination IS NULL THROW 51120, 'Missing dependency read fixture.', 1;
DECLARE @Rows int,@Links int,@Schemes int,@Parameters int,@Snapshot bit,@ReadOnly bit,@TargetExists bit;
EXECUTE AS USER=N'arisha_dependency_read_fixture';
SET @ReadOnly=CASE WHEN HAS_PERMS_BY_NAME('dbo.NodeEquip','OBJECT','INSERT')=0
    AND HAS_PERMS_BY_NAME('dbo.NodeEquip','OBJECT','UPDATE')=0
    AND HAS_PERMS_BY_NAME('dbo.NodeEquip','OBJECT','DELETE')=0
    AND HAS_PERMS_BY_NAME('dbo.MeasureScheme','OBJECT','UPDATE')=0
    AND HAS_PERMS_BY_NAME('dbo.MeasureSchemeParam','OBJECT','UPDATE')=0 THEN 1 ELSE 0 END;
;WITH Evidence AS (
{query}
)
SELECT @Rows=COUNT(*),@Links=COALESCE(SUM(CASE WHEN AttachmentId IS NOT NULL THEN 1 ELSE 0 END),0),
    @Schemes=COALESCE(SUM(CONVERT(int,SchemeReference)),0),
    @Parameters=COALESCE(SUM(CONVERT(int,ParameterReference)),0),
    @Snapshot=CONVERT(bit,MIN(CONVERT(int,ReadCommittedSnapshot))),@TargetExists=CONVERT(bit,MAX(CONVERT(int,TargetExists)))
FROM Evidence;
REVERT;
SELECT @Rows AS rows,@Links AS links,@Schemes AS schemeLinks,@Parameters AS parameterLinks,
    @Expected AS expectedLinks,@Snapshot AS readCommittedSnapshot,@ReadOnly AS readOnly,@TargetExists AS targetExists
FOR JSON PATH, INCLUDE_NULL_VALUES, WITHOUT_ARRAY_WRAPPER;
""")
    try:
        return read_json(result, name, output)
    except JSONDecodeError as failure:
        raise ValueError("Invalid aggregate evidence output for " + name) from failure


def validate(name, data):
    if data["readOnly"] is not True:
        raise ValueError("Expected a SELECT-only fixture principal")
    if data["readCommittedSnapshot"] is not True:
        raise ValueError("Expected consistent statement snapshot reads")
    if name == "unknownDestination":
        if data["targetExists"] is not False or data["rows"] != 1 or data["links"] != 0:
            raise ValueError("Unknown destination returned attachment rows")
        return
    if (data["targetExists"] is not True or data["links"] != data["expectedLinks"]
            or data["rows"] != max(1, data["expectedLinks"])):
        raise ValueError("Expected one source row per attachment from a consistent statement")
    if name == "schemeOnly" and not (data["schemeLinks"] > 0 and data["parameterLinks"] == 0):
        raise ValueError("Scheme-only case did not match the retained relationships")
    if name == "parameterOnly" and not (data["parameterLinks"] > 0 and data["schemeLinks"] == 0):
        raise ValueError("Parameter-only case did not match the retained relationships")
    if name == "unattached" and (data["schemeLinks"] != 0 or data["parameterLinks"] != 0):
        raise ValueError("Unattached case returned dependency references")


def rehearse(output):
    original = QUERY.read_text()
    if original.count("?") != 2:
        raise ValueError("Expected just the destination and device parameters")
    query = original.replace("?", "@Destination", 1).replace("?", "@Device", 1).strip()
    with disposable_clone(output, prefix="arisha-dependency-read") as clone:
        prepare_database(clone, output)
        require(sql(clone, CLONE_DATABASE, """
CREATE USER [arisha_dependency_read_fixture] WITHOUT LOGIN;
GRANT SELECT ON OBJECT::dbo.Node (Id) TO [arisha_dependency_read_fixture];
GRANT SELECT ON OBJECT::dbo.Equip (Id) TO [arisha_dependency_read_fixture];
GRANT SELECT ON OBJECT::dbo.NodeEquip (Id,NodeId,EquipId) TO [arisha_dependency_read_fixture];
GRANT SELECT ON OBJECT::dbo.MeasureScheme (NodeId,NodeEquipId) TO [arisha_dependency_read_fixture];
GRANT SELECT ON OBJECT::dbo.MeasureSchemeParam (NodeEquipId) TO [arisha_dependency_read_fixture];
"""), "Cannot provision the isolated dependency reader", output / "permissions.log")
        proofs = {name: scenario(clone, output, name, condition, query) for name, condition in FIXTURES.items()}
        for name, proof in proofs.items():
            validate(name, proof)
    return {"kind": "VZLJOT_ATTACHMENT_DEPENDENCY_READ_DISPOSABLE_RESTORE",
            "productionWriteApproved": False, "originalBackupSha256": BACKUP_SHA256,
            "querySha256": hashlib.sha256(original.encode()).hexdigest(), "scenarios": proofs}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    try:
        args.output.mkdir(mode=0o700, parents=True)
        evidence = rehearse(args.output)
        (args.output / "evidence.json").write_text(json.dumps(evidence, indent=2) + "\n")
    except (OSError, KeyError, ValueError, RuntimeError, subprocess.TimeoutExpired) as error:
        parser.error(str(error))
    print(json.dumps(evidence["scenarios"]))


if __name__ == "__main__":
    main()
