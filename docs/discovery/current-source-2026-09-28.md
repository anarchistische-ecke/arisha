# Current SQL Server evidence — 28 September 2026

Read-only capture through `homeserver-ts`, using the existing dedicated pilot
principal and mandatory JDBC encryption/certificate validation. No Windows
permissions, records, schema, procedures or collection services were changed.
Private raw evidence is retained under
`artifacts/discovery/current-sql2012-20260928/` on both the server and development
Mac. `capture-status.json` records query/file hashes and capture timestamps.

Observed SQL Server version: **11.0.7001.0** (SQL Server 2012). The version-1 DBA
queries depended on SQL Server's later JSON support. Query version 2 uses normal
row result sets and performs JSON serialization in the client. Exact decimals
are strings; timestamps retain their observed offset or lack of offset. No
archive timezone or interval semantics are inferred by conversion. Existing
version-1 evidence remains readable by the offline intake validator.

The revised environment/schema/permission queries executed successfully against
the live server. Visible evidence: 96 column definitions across eight tables,
27 index-column rows, nine foreign-key-column rows, 25 module records and 96
column-permission rows. Those are result-row counts, not distinct index/key
counts. Twenty-five columns have SELECT permission. Metadata visibility is
**incomplete**, and all 25 visible module definitions are unavailable. This is
not a full schema fingerprint or evidence that other tables are absent.

Identity and channel queries returned **229 / S0005**, a permission failure.
The pilot grants omit, among other discovery fields, `EquipType.Guid`,
`MeasureUnit.MeasureUnitGroupId`, the metering-scheme/catalogue/TGK01 projections
and the unit-group catalogue. Even a successful syntax run does not authorize
full-installation collection. No complete DBA-bundle manifest was fabricated.

## Concrete next action

A DBA can supply a full evidence bundle from an authorized read-only collector,
or review the [separate discovery-account grant proposal](../../tools/discovery/dba/discovery-read-grants.sql.review).
It explicitly lists operational columns and database metadata visibility; it
grants neither vendor passwords nor table-wide/archive reads or vendor EXECUTE.
Database-level VIEW DEFINITION exposes code/metadata and needs DBA review.
The initial collection uses empty sample selection `{}`. Further archive columns
and device samples are selected from reviewed metadata, separately.

After intake, review business UUTE identities and channel/time/quality semantics
in the existing decision workspace. Current capture does not approve those
business decisions, supported device families, source writes or Phase 1.

Validation: 86 discovery tests passed, including SQL-2012 query constraints,
lossless client encoding, bounded samples, partial-capture behavior, bundle
integrity and schema/identity drift handling. The Java JDBC evidence bridge
compiled for Java 21 and the metadata/permission queries ran on SQL Server 2012.
Full identity/channel execution remains unverified until access is available.
