# Native inventory mapping evidence — 3 October 2026

The next source-engineering check is complete: the deployed inventory-topology-v1
adapter executed against native SQL Server 2012 through the deployed Microsoft
JDBC driver. This is read-only diagnostic evidence, not wider runtime activation,
a new business/UUTE approval, or Phase 1 acceptance. The existing production
installation remains PILOT-owned; no PostgreSQL inventory publication occurred.

## Native execution and consistency

At 00:21:45–00:21:49 Moscow on 3 October (21:21 UTC on 2 October), the probe used
image `sha256:386dceb8176385f5b985e14de056fd76aaae7330751e7816deed3ac7e3c01cbd`
and its exact extracted adapter classes and dependencies. Native engine metadata
reports Microsoft SQL Server `11.00.7001`, compatibility level 110, and Microsoft
JDBC Driver 13.4 (`13.4.0.0`). The earlier environment probe reports engine build
`11.0.7001.0`, Express Edition (64-bit). These are engine/driver versions, not
proof of the installed Vzljot product/build.

Existing snapshot_isolation_state is **1 / ON**; READ_COMMITTED_SNAPSHOT is also
on. No database option was changed and no DBA grant or procedure was invoked.
The exact adapter executes SET TRANSACTION ISOLATION LEVEL SNAPSHOT and reads
all five fixed prepared projections in one transaction. All 29 TOP(0) column
positions, JDBC types, labels, widths, precision, scale and nullability contribute
to the candidate projection fingerprint:

`711dcedd8a3335a58af86e7075c7a77f5463f83cf5c61b2c8f75773419dd3906`

All five expected type contracts matched. The fingerprint is independent of the
pilot/archive fingerprints and is not an access credential or runtime approval.
The diagnostic supplied the observed candidate fingerprint to the otherwise
unchanged adapter solely to validate this bounded source capture. It was never
installed into application configuration or an approval record.

The complete capture started at 00:21:48.173 and completed at 00:21:48.461 Moscow,
about 0.287 seconds. Validation and commit succeeded. Limits remain 10,001 requested
rows with overflow refusal at 10,000 per group, five-second statements, bounded
fetching and the existing connection/socket limits. This single execution is not
a p95 performance/load result or a controlled concurrent source-mutation test.
Snapshot transaction use establishes this capture's consistency under the native
engine contract; it does not make the older nontransactional discovery bundle
consistent retroactively.

| Projection | Read-only source scope | Captured rows |
| --- | --- | ---: |
| Address | Id, Name, AddressId parent identity | 40 |
| Node | Id, Name, AddressId, Hidden | 386 |
| Equip with type/modification catalogues | Id, Name, SerialNumber, EquipTypeId/type Name, EquipTypeModificationId/modification Name/catalogue parent, TimeLastChecking, TimeNextChecking | 2,247 |
| NodeEquip | Id, NodeId, EquipId | 2,269 |
| MeasureScheme with Scheme catalogue | Id, Name, NodeId, SchemeId/definition existence, NodeEquipId, TimeStart, TimeEnd, IsExclude | 385 |

The eight tables are Address, Node, Equip, EquipType, EquipTypeModification,
NodeEquip, MeasureScheme and Scheme. No notes, connection configuration,
credentials, archive families or report-generation procedures are included.
Source authorization uses the already verified application principal and its
existing reviewed SELECT scope; the read-grant step is not being reopened.

## Mapping review facts

InventorySnapshot validation passed for duplicate/positive identities, required
labels, catalogue parents, address hierarchy, attachment pairs, scheme definitions
and node consistency. The complete scope retains zero/one/multiple attachments,
and includes hidden/excluded records without adding filters. In this capture:
12 devices have no attachment, 34 have multiple attachments, and 414 have no
modification. All nodes have an address; hidden nodes and excluded schemes are
zero; all schemes have an attachment. Zero counts describe this capture, not
permanent source constraints. Fixture tests retain nullable node addresses,
hidden/excluded records, missing catalogues and unattached/multiple devices.
A device/source calculator string is never converted into a UUTE binding.

Date conversion was checked in a separate bounded SNAPSHOT transaction, using
fixed Equip/MeasureScheme queries and SQL CONVERT(varchar(33), value, 126).
These query results are independent of the later topology transaction. JDBC
LocalDateTime matched every non-null native ISO local value; no timezone was
added or UTC conversion performed. All four native fields report datetime,
JDBC TIMESTAMP (93), precision 23, scale 3. TimeStart is non-nullable; the other
three fields are nullable.

| Field | Non-null matched | Null | Mismatched | Non-midnight |
| --- | ---: | ---: | ---: | ---: |
| Equip.TimeLastChecking | 1,928 | 319 | 0 | 0 |
| Equip.TimeNextChecking | 2,149 | 98 | 0 | 0 |
| MeasureScheme.TimeStart | 385 | 0 | 0 | 0 |
| MeasureScheme.TimeEnd | 0 | 385 | 0 | 0 |

The proposed mapping preserves complete local values in source_payload and uses
the local date part for existing verification-date columns. The current midnight
values make that display projection numerically lossless for this capture; they
do not prove all historical/future values lack time, that a stored value is UTC,
or that source quality/business verification semantics are approved. Native SQL
clock offset was observed as Z, which does not identify the timezone semantics
of naive stored dates or archives. Future non-midnight values remain retained in
the payload. Final production review must explicitly retain these distinctions.

## Evidence and privacy

Raw rows never leave Linux. Immutable evidence directories (0700) are:

- artifacts/discovery/native-inventory-20261003-initial: environment check.
- artifacts/discovery/native-inventory-20261003-metadata-v1: exact projection metadata.
- artifacts/discovery/native-inventory-20261003-capture-v1: first native capture.
- artifacts/discovery/native-inventory-20261003-capture-v2: final native capture and
  date-conversion evidence, private snapshot and aggregate scope profile.

Final evidence SHA-256:
`0644c8d2a033ccb52e086da5deae8df84c91bf6c55260f84ed95327b9445d41d`.
The snapshot hash includes capture timestamps and is not the publisher's canonical
content hash or a between-capture drift comparison. Private snapshot SHA-256:
`de5a13efcf85b1c7bf4878992296a797c3a16e6602f66758d392ab241f11641e`.
Aggregate scope profile SHA-256:
`d1c443e7d9e9d9162e23628b38e4238a6d1c7d3528474bf08fcefc49a2414cc1`.
Collector SHA-256:
`a2ff885eec8d4a91b2b965274391906885285bd42ad6cceed309033b9b82ad1a`.
Java probe SHA-256:
`fe832dc7fa3a87d7ac419b407c7e7fc8dd11f20a0376745af38947645f171a1b`.

The Linux-only collector runs the immutable healthy production image, extracts
its adapter/driver into a temporary private directory, compiles the standalone
probe with pinned JDK 21 without network access, and executes only the fixed
read projections. It uses private environment files and certificate validation.
Temporary classes/dependencies/credential files are removed. Captured snapshot,
evidence and logs are 0600. Standard output explicitly allows only technical
metadata, status codes, counts, hashes and capture timestamps. Exceptions cannot
forward driver messages, source values or credentials. No publisher, endpoint,
scheduler, ownership handoff or source-writing capability is registered.

The probe always records capabilityApproved=false, mappingReviewed=false and
published=false. A fresh capture never overwrites an evidence directory. A
missing projection, drift, unavailable isolation, row overflow or failed topology
is explicit rather than silently truncated or accepted. Compiler/serialization,
archive traversal, environment injection and nested public-report privacy tests
are included in the required full verification gate.

## Next work

Native projection/type compatibility, existing SNAPSHOT availability and local
value conversion now have direct evidence. The exact scope and date projection
above form the concrete mapping-review record. Next implement governed production
activation/handoff and durable health/metrics/scheduling/retries, retaining review
and default-off gates until the mapping/scope and rollback policy are accepted.
Measure five-minute detection during outages and recovery and representative
source performance before widening the live installation. Older pilot-only images
must not run after FULL handoff. No new vendor setting/permission is required by
this successful probe. Product/build identification, wider channel/time/quality
and reporting acceptance, 225 unresolved UUTE content rows and operational/work
modules remain separate open work. Phase 1 remains unaccepted.


The final full gate passed 224 backend tests with zero skips, 130 discovery tests
(including native-probe compilation/serialization and privacy boundaries), 110
frontend tests and 12 Chromium scenarios, plus PostgreSQL roles, operations,
security-builder, verification and generated-contract checks. Evidence:
`artifacts/verification/20261002T212141Z-bigwork-verify-826b7d0551b9`.
A hash-checked temporary source checkout avoided the Mac build-directory clean
stall. The final collector/probe bytes match the native v2 evidence hashes.
Backend/frontend/OpenAPI and the production image were unchanged; no application
migration or new image deployment is needed for this diagnostic increment.


Operational verification at 00:27:39 Moscow on 3 October passed trusted-HTTPS
readiness (200) and monitor/backup-hash checks. Production remains the unchanged
inventory-ownership image on V12, PILOT epoch zero, 168 readings and one active
device, with no pilot error, zero UUTE imports and zero broader snapshot states.
Pilot refresh succeeded at 00:27:21 Moscow. History UPDATE/DELETE remain denied.
All temporary native adapter/driver/credential directories were removed. The
new diagnostic source is committed as `e70c035`; its tested scripts and evidence
are retained on Linux. This is source-evidence publication, not an app deployment.
