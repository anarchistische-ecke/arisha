# Phase 0 discovery dossier

Opened 22 September 2026. Status: **INCOMPLETE — no live capability approved**.
This dossier separates collected evidence from statements inherited from the
design baseline. It is not a production acceptance record.

Current work is coordinated in the [Phase 0 decision workspace](15-phase-0-decision-workspace.md).
The owner selected a fresh DBA export, will review business bindings, and selected
the local Java report-generator project as the report reference. The collection
package, input-bound review batches and decision register are prepared. Current
production evidence, golden runs and technical acceptance remain outstanding.

## Backup evidence added

The supplied backup has now been verified and restored to an isolated read-only
database. Full CHECKDB completed without reported errors. See the
[restore evidence](discovery/backup-restore-2026-09-22.md) for provenance, actual
counts, relationship checks and archive boundaries. Historical data and local
restore evidence are now available; current live access, the original DDL file,
workbook, golden outputs and owner acceptance remain outstanding.

The inventory below records the initial evidence pass before that backup arrived.

## Mapping and workbook evidence added

The [mapping and reconciliation pass](discovery/mapping-and-reconciliation-2026-09-22.md)
now provides source-unit candidates, exact time-pattern counts, sanitized structural
fixtures and a complete hashed workbook snapshot with row-level dry-run results.
The earlier workbook retrieval failure is resolved. Moscow timezone is now owner-confirmed; status decoding is deferred. Interval
meaning, current-production drift, golden outputs and owner acceptance remain open.

## Evidence currently available

Historical initial-pass inventory follows. Statements about workbook retrieval
below describe that earlier pass; later workbook capture/reconciliation evidence
and the decision workspace supersede them for current planning.

| Evidence | Current finding | What it does not establish |
| --- | --- | --- |
| Documented DDL baseline | `09-vzljot-mssql-schema.md` records original hash, object counts, relationships and procedure behavior | Original `script.sql` is absent from this workspace; its bytes have not been reverified in this discovery pass |
| Reference generator source | Public repository cloned and pinned to `6ae07434a7e3eba1d82e02f6745fd67a4c9d0d72`; source hashes retained in `discovery/generator-source-manifest.json` | This is not proof of the executable/configuration deployed at the organization, nor report parity |
| Sheet field catalogue | `11-uute-sheet-field-map.md` defines the primary `A:AR` fields and `AS:AZ` exclusions | Fresh workbook snapshot, cell coverage, matching report and owner approval are absent |
| Workbook link | Web retrieval failed in this pass | Failure does not establish whether the workbook is private, absent, or inaccessible by other authorized methods |
| Application fixtures | Synthetic inventory/readings tests exist | Synthetic fixtures cannot establish production relationships, archive semantics or supported device coverage |
| Live access | No connection configuration or DBA discovery export supplied in the workspace | No server was contacted; versions, permissions, schema drift, counts, retention and backups remain unverified |

The reference clone is under ignored `artifacts/discovery/report-generator`.
It was inspected as source only, without running its build or application.
Original files and unsanitized evidence belong in restricted local artifact
storage, not the source repository. Do not put credentials into this dossier.

## Reproduce original DDL verification

Run from the project root, preserving the original file bytes:

```sh
python3 tools/discovery/verify_ddl.py /absolute/path/to/script.sql
```

The offline tool computes SHA-256, byte count, UTF-16 BOM presence and decoded
line count without executing SQL or printing its contents. Exit codes: 0 for
an exact documented baseline match, 1 for mismatch, 2 for unreadable input.
The expected hash is
`0e4b0449dc8b5269efb3167308094293c52bce6b88f139f56dda286da0d7a5e9`.
Retain its JSON output with the original artifact. A changed export is separate
evidence; do not alter the expected hash merely to make validation pass.
This byte hash is not a canonical live-schema fingerprint. The latter requires
complete metadata visibility and a versioned canonicalization algorithm.

Verifier tests: `python3 -m unittest discover -s tools/discovery -p 'test_*.py'`.
Four tests cover changed bytes, wrong encoding, truncated UTF-16, and the rule
that matching a static file never approves a live capability.

## Reference-generator compatibility findings

All source observations below refer to the pinned commit, not an unversioned
branch. The SQL-procedure comparison refers to the existing documented DDL
analysis; it must be rechecked when the original export is available.

| Concern | Pinned Java reference | Documented SQL procedure | Required decision/evidence |
| --- | --- | --- | --- |
| Encoding | UTF-8 via `Files.newBufferedWriter`; explicit CRLF | Unicode/UTF-16 output | Retain raw output bytes from each installed generator; owner selects compatibility contract |
| Row order | Archive query explicitly orders by `SourceTime` | No archive `ORDER BY` | Compare actual files and agree on ordering |
| Number/null formatting | Trims values, expands scientific notation to plain decimal, maps null/blank to dash | SQL conversion behavior needs golden evidence | Include null, zero, small/large numbers and dash cases |
| Device support | Six template keys, including ТСРВ-024М (СИ-1 only); СПТ943 key is specifically СПТ943 ТВ1+ТВ2 | No active ТСРВ branch; additional СПТ943 and СПТ943.1 aliases documented | Inventory actual type names and deployed binaries before defining supported combinations |
| Period semantics | Inclusive `SourceTime BETWEEN`, JDBC date parameters and per-type terminal-hour exclusion | Inclusive filtering plus exclusions | Retain exact input dates/timezone and boundary rows; do not reuse these rules for normalized interactive readings |
| Failure handling | Catches failures per equipment item | No per-device isolation documented | Retain successful and failed-item expectations |
| Filename handling | Additional invalid-character replacement and empty-name fallback | Spaces/dots replacement documented | Cover collisions and exact expected visible filenames |

Pinned sources:
- [ReportGenerator.java](https://github.com/anarchistische-ecke/report-generator/blob/6ae07434a7e3eba1d82e02f6745fd67a4c9d0d72/src/main/java/com/example/report/ReportGenerator.java)
- [ReportTemplates.java](https://github.com/anarchistische-ecke/report-generator/blob/6ae07434a7e3eba1d82e02f6745fd67a4c9d0d72/src/main/java/com/example/report/ReportTemplates.java)
- [EquipTemplate.java](https://github.com/anarchistische-ecke/report-generator/blob/6ae07434a7e3eba1d82e02f6745fd67a4c9d0d72/src/main/java/com/example/report/EquipTemplate.java)

## Collection work packages

Each package needs a capture timestamp, installation/environment identifier,
collector, source/version, artifact SHA-256, redaction description and reviewer.
Use an authorized read-only account or a DBA-supplied export. The application
integration flags remain disabled while evidence is collected.

### A. Installation, schema and access — DBA / Vzljot administrator

Collect product/build and deployment version, installed official API documents,
licensed capabilities, SQL engine version/edition, compatibility level,
collation, isolation settings and server timezone. Collect schema-only metadata
for columns/types/nullability, keys, indexes, FKs, cascade behavior, triggers
and procedure definitions. Record missing metadata visibility explicitly: absent
results under restricted permissions are not proof that objects do not exist.

Compare with the DDL baseline and classify every difference. Review the effective
permissions of separate read and future write accounts. Exclude `Equip.Password`
and connection credentials/settings from sampled data. Do not execute the TGK01
procedure as a discovery query: it writes files on the server.

### B. Identity and UUTE binding — DBA + operational owner

Provide counts and sanitized representative relationships for Address, Node,
MeasureScheme, NodeEquip, Equip, EquipType, EquipTypeModification and Scheme.
Preserve referential consistency when sanitizing. Cover no attachment, one
attachment, multiple attachments, multiple schemes at one address, nullable
scheme attachment and inactive/ended schemes.

Explicitly check NodeEquip pair uniqueness, cross-node scheme attachments,
modification/type mismatches, duplicate normalized serials and dangling helper
rows. Record whether each workbook row represents Node, MeasureScheme or a
reviewed combination. Names and row positions are matching clues, never IDs.
Record the retained source coordinate, candidate IDs, disposition
(matched/ambiguous/unmatched/duplicate/excluded), reason and reviewer per row.
No ambiguous row becomes an approved binding automatically.

### C. Reading semantics — Vzljot specialist + DBA

For every production device-type/scheme combination, record the exact type/GUID,
archive table, owner key, time column and timezone, interval meaning, units,
channel mapping, quality/status interpretation, indexes, count/retention and
sample provenance. Preserve examples of SQL NULL, numeric zero, missing interval,
flagged numeric value, duplicate-time possibilities and date/hour boundaries.
Compare representative queries against the desktop/API display. No channel
mapping or unit can be accepted from a table name alone.

### D. Workbook baseline — workbook owner + operational owner

Retain and hash the complete original workbook snapshot (including formulas and
raw values), but map only `Текущее состояние УУТЭ` / gid 0. Reconcile all populated
primary cells against the `A:AR` catalogue, document `J` as spacer and exclude
`AS:AZ` from entity creation. Check headers, merged/formula cells, date types,
status variants and helper content without changing the workbook. Produce the
row-level matching/disposition report described in B. Review field ownership and
wireframes with staff. BA:BD IDs and application tabs are not written during
this discovery pass.

### E. Backup and restore — DBA / infrastructure owner

Retain backup identity/time, scope, integrity checks, protected storage location,
owner and recovery policy. Obtain evidence of an actual isolated restore and
post-restore checks. A successful backup job or file presence alone is not proof
of restore success. Live desktop edit behavior for RowVersion/edit metadata and
trigger effects must be established from existing evidence or later approved
isolated tests, not experimental production writes.

### F. Golden report bundle — reporting owner

Supply deployed generator version/commit or binary hash, sanitized effective
configuration, exact device set, dates/timezone and matching source input rows.
Keep raw output files, filenames, byte hashes and errors/manifest for all present
supported type/scheme combinations, including empty and boundary cases. Include
representative device XLSX and verification-import inputs/results. Document which
reference wins where Java and SQL outputs differ; Phase 0 gathers fixtures,
while two-cycle replacement parity belongs to the later reporting phase.

## Capability decision register

| Capability | Current decision | Evidence required to change it |
| --- | --- | --- |
| Inventory read | Unverified; live integration disabled | A + B, reconciled counts/relationships and approved read path |
| Readings read | Unmapped; live integration disabled | A + C, per-combination mapping and sampled reconciliation |
| Metadata / verification edits | Disabled | A + E, allowlisted fields, concurrency behavior, isolated tests and later Phase 3 acceptance |
| Attachment changes | Disabled | A + B + E, complete dependency/trigger behavior and later Phase 3 acceptance |
| Address/node hierarchy mutation | Out of v1 scope | No enablement through this discovery |
| Sheet import/synchronization | Disabled | B + D and reviewed ownership/matches, then staged Phase 2 rollout |
| TGK01 compatibility | Unverified | C + F and explicit compatibility decisions; later two-cycle parity |

The project owner will review business bindings. Technical/DBA approvers have not
yet been named. Required acceptance record: capability,
installation/fingerprint, evidence artifact IDs/hashes, supported scope, unresolved
exceptions, decision, named technical/product owners and approval timestamp.
An empty signature field, this document, or a passing synthetic test is not approval.

## Next executable step

Hand the prepared [DBA package](../tools/discovery/dba/README.md) to the DBA through
the organization's normal channel and receive current schema/identity/channel
evidence. Review the private binding batches with the project owner. The workbook
snapshot already exists and does not need to be recollected merely to repeat this
step; retain its age when comparing with current identities. Obtain the original
DDL if available, deployed-generator provenance, trusted golden files and named
technical reviewers. Run the offline intake and comparisons, then record concrete
capability decisions. Phase 0 cannot be marked complete yet.
