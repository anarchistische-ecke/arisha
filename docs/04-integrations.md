# Integration design

## 1. Integration principles

- Integrations are accessed through domain-oriented interfaces, not exposed SQL
  tables or vendor DTOs.
- Every capability has an explicit health state: available, degraded,
  unavailable, or disabled.
- Reads and writes use different credentials, connection pools, and permissions.
- Schema/table/column names are selected only from recognized server mappings.
- Integration failures are recorded without logging credentials, raw
  authorization headers, or sensitive connection strings.
- Mutations are verified by rereading the authoritative system.

## 2. Vzljot discovery gate

The supplied `VzljotSp` DDL completes the static relationship-discovery step for
its 17 August 2026 export. It confirms 225 tables, 157 foreign keys, 621
triggers, the core inventory path, the archive families, and the installed
TGK01 procedure. See the
[Vzljot MSSQL schema reference](09-vzljot-mssql-schema.md).

No Vzljot write capability is enabled until those definitions are fingerprinted
and rechecked read-only against the actual installation. A file export cannot
establish live data, permissions, server settings, product/API version, backup
state, or business semantics.

The discovery record must capture:

1. Vzljot product version and deployment type.
2. MSSQL server version, edition, database name, compatibility level, and
   collation.
3. Available official API endpoints, authentication method, documentation
   version, and licensed capabilities.
4. Stable IDs and relationships for `Address`, `Node`, `MeasureScheme`,
   `NodeEquip`, `Equip`, `EquipType`, `EquipTypeModification`, and `Scheme`.
5. Foreign keys, uniqueness constraints, triggers, and cascade behavior on
   every candidate write table.
6. Current row counts and representative records.
7. Reading-table mappings for each supported device type.
8. Report-related `EquipTGK01` fields and constraints.
9. Live behavior of integer `RowVersion` fields and the latest-marker
   `SystemDataEvent` table without changing vendor schema.
10. Backup ownership, last successful backup, and evidence of a test restore.

Discovery produces a signed-off capability matrix:

| Capability | Preferred path | Fallback | Initial state |
| --- | --- | --- | --- |
| Inventory read | Official API if complete | Read-only MSSQL query | Disabled until verified |
| Reading read | Official API if performant/complete | Read-only archive-table queries | Disabled until mapped |
| Device metadata edit | Official API | Restricted MSSQL transaction | Disabled |
| Device reassignment | Official API | Restricted MSSQL transaction | Disabled |
| Verification edit | Official API | Restricted MSSQL transaction | Disabled |
| Address hierarchy mutation | None in v1 | None | Permanently disabled |

The installed version and a canonical schema fingerprint are checked at
startup. An unexpected fingerprint disables write capabilities and raises an
administrative alert.

## 3. Vzljot gateway contract

The domain-facing gateway provides:

- inventory snapshot and entity lookup;
- device configuration fingerprint;
- reviewed UUTE-binding and underlying node/scheme eligibility check;
- normalized readings query;
- safe-field mutation preview and execution;
- attachment-change preview and execution;
- verification-date mutation;
- capability and health description.

The gateway never decides whether the caller has permission or whether a reason
is adequate. Those decisions belong to application services.

### 3.1 MSSQL read access

Use a dedicated login with `SELECT` permission only on the verified tables or
views required for:

- address hierarchy;
- nodes, metering schemes, and `NodeEquip` attachments;
- device type/modification and verification metadata;
- `EquipTGK01`;
- `SystemDataEvent` latest-change markers;
- supported device/scheme archive tables and current values.

The DDL confirms the following paths:

- `Address.AddressId` is the nullable self-reference;
- `Node.AddressId` points to an address and cascades on address deletion;
- `MeasureScheme.NodeId` is distinct from `NodeEquip` and has an optional,
  trigger-validated `NodeEquipId`;
- `NodeEquip` associates equipment and nodes with a unique
  `(NodeId, EquipId)` pair but no uniqueness on `EquipId` alone;
- `Equip.EquipTypeId` is a foreign key, while
  `Equip.EquipTypeModificationId` is validated by triggers;
- `EquipTGK01` selects report devices and metadata but does not declare an FK
  or uniqueness constraint on its nullable `EquipID`;
- device archives are keyed by equipment and dynamic scheme archives by
  metering scheme; neither set declares ownership foreign keys.

The export contains no views, so any use of projection views would require an
approved deployment outside the vendor schema or an explicit column-grant
strategy. Never grant or query sensitive fields such as `Equip.Password`.

Queries use prepared values, fixed allowlisted identifiers, bounded result
sets, statement timeouts, and `READ_COMMITTED` behavior. The export has
`READ_COMMITTED_SNAPSHOT ON`; live discovery must verify that setting before
relying on statement-level snapshot reads.

### 3.2 MSSQL write fallback

If the official API lacks an approved operation, the fallback adapter may write
only fields named in the signed-off capability matrix.

Requirements:

- a dedicated login without server/database ownership;
- grants limited to the exact required vendor tables/columns where MSSQL
  permits;
- one database transaction per logical mutation;
- row locks or equivalent precondition protection during read/compare/write;
- verification of affected row count;
- rollback on any mismatch;
- immediate reread after commit;
- no dynamic table or column names from HTTP input;
- no vendor schema additions;
- database backup and restore evidence before production enablement.

If least-privilege rights cannot be created, the direct-write capability remains
disabled until an explicitly approved security exception exists.

### 3.3 Attachment-change semantics

The UI may call this reassignment, but the vendor operation changes
`NodeEquip`, which attaches equipment to a `Node`; it does not write a UUTE ID
on `Equip`.

An attachment change:

1. resolves the reviewed destination UUTE binding to an existing active node
   and, when applicable, metering scheme;
2. reads every current `NodeEquip` row for the device, the target pair, and all
   dependent `MeasureScheme.NodeEquipId`/`MeasureSchemeParam.NodeEquipId` rows;
3. confirms every scheme attachment points to a `NodeEquip` row for the same
   node and prevents a duplicate `(NodeId, EquipId)` pair without assuming that
   source multiplicity implies a valid business state; multiple attachments are
   anomalies under the owner-confirmed single-destination rule;
4. previews removal of every prior attachment for this device except an existing
   selected destination, and addition of the destination only if absent; applies
   the complete replacement only through a verified vendor API or signed-off
   atomic MSSQL transaction. If dependencies cannot be preserved, execution is
   blocked for review rather than deleting dependent schemes;
5. verifies that exactly one attachment remains for this device, to the selected
   destination, and confirms that no dependent scheme or other device's
   attachments were changed or deleted;
6. refreshes affected inventory snapshots;
7. closes/opens PostgreSQL attachment intervals;
8. records one correlated change event.

No address, node, or metering scheme is created as a side effect. Directly
deleting a `NodeEquip` row is initially disabled because its delete trigger can
delete linked `MeasureScheme` rows.

The [disposable attachment rehearsal](discovery/attachment-rehearsal.md)
exercises the guarded transaction under attachment-only mutation grants.
It verifies the destination identity and protects unrelated attachments,
schemes, scheme parameters and nodes.

### 3.4 Device edit semantics

The backend validates a field against the capability matrix. Fields that are
safe in one Vzljot version may be read-only in another.

Serial/name changes must:

- normalize and check conflicts for warning purposes;
- preserve the exact user-entered value after validation;
- reread related report identity fields;
- display report filename or matching consequences in the preview.

Verification edits use date-only values. Interactive edits set exactly the
dates entered by the user. The bulk compatibility workflow separately preserves
the existing rule of moving the current “next” value into “last” before setting
the imported next date.

The corresponding source columns are `Equip.TimeLastChecking` and
`Equip.TimeNextChecking`, both nullable `datetime`. `Equip.RowVersion` is a
normal integer rather than SQL Server `rowversion`, and no automatic increment
is present in the export. A direct adapter must reproduce the live client’s
rules for `RowVersion`, `TimeLastEditUtc`, and `UserIdLastEdit`; otherwise the
capability remains read-only.

The [disposable restore rehearsal](discovery/verification-write-rehearsal.md)
verified the two-column update and its event marker under limited grants.
The operation left all three edit metadata fields unchanged. A supported
desktop edit on the installed build remains necessary to determine the
reviewed adapter contract.

## 4. Vzljot external-change detection

The scheduler reads the allowlisted current state every five minutes:

- address parent/name;
- node address/name and metering-scheme identity;
- device identity, type/modification, verification and report fields;
- the complete current `NodeEquip` attachment set.

Each canonical record is hashed after normalizing database representation, not
business meaning. A hash change triggers a field-level reread and diff.

Polling guarantees only:

- the old state was last observed at `observedAfter`;
- the new state was observed at `observedAt`.

It does not infer the desktop actor or choose an exact effective timestamp.
Temporary poll failures do not create changes; the next successful poll compares
with the last successful snapshot.

`SystemDataEvent` may narrow the next poll to changed objects. It is not an
audit source: its `(TableId, ObjectId)` primary key means later changes overwrite
earlier markers, and its triggers use server-local `SYSDATETIME()` plus a
session ID rather than a durable actor.

When an external difference conflicts with an in-progress application command,
the command goes to `NEEDS_REVIEW`.

## 5. Reading mappings

Mappings are versioned application configuration selected by discovered device
type and schema fingerprint.

Active compatibility sources from the installed TGK01 procedure:

| Accepted `EquipType.Name` | Hourly source |
| --- | --- |
| СПТ941.11 | `Table_SPT941_11_Present_Hour` |
| СПТ943, СПТ943 ТВ1+ТВ2, СПТ943.1 | `Table_SPT943_Full_Present_Hour` |
| СПТ944 | `Table_SPT944_Present_Hour` |
| ВКТ-7 | `Table_VKT_7_Present_Hour` |
| ТВ7 | `Table_TV7_Present_Hour` |

The DDL also contains `Natural` and `Present` Hour/Day/Month families for
SPT940, SPT941.11, SPT941.20, SPT943 Full, SPT944, TSRV-024M, TSRV-026M,
TSRV-043, TV7, TV7M, and VKT-7; TSRV-033/034 has Day/Month only. Eighteen
dynamic `Table_Scheme_G...` tables are keyed by `MeasureSchemeId`. These extra
tables are structurally available, not automatically product-supported.

Discovery must map live `EquipType.Name` and `Scheme.Guid` values, confirm
spelling, date boundaries, channel names, units, quality/status meanings,
indexes, row counts, and retention in production. Device archive keys are
`(EquipId, TimeStamp)`; scheme archive keys are
`(MeasureSchemeId, TimeStamp)`. Time filtering uses an explicitly mapped time
column such as `SourceTime`, never an assumption based only on column name.

The normalized response distinguishes:

- SQL `NULL`;
- a present numeric zero;
- a missing timestamp;
- an explicit device quality/status indicator;
- a literal dash used only in report output.

Interactive charts must not reuse the TGK output transformation that converts
missing values to `-`.

## 6. Google Sheets field ownership

The workbook is a secondary interface. PostgreSQL remains authoritative for
application-owned state.

Baseline source mapping is limited to the existing `Текущее состояние УУТЭ`
tab with `gid=0`. Other existing tabs are not imported or synchronized. The
exact `A:AZ` layout, `A:AR` field ownership, helper-area exclusions, controlled
normalization, and application-managed `BA:BD` columns are defined in
[the UUTE Sheet field map](11-uute-sheet-field-map.md).

### 6.1 Workbook layout

1. **`Текущее состояние УУТЭ`**
   - one bound row per UUTE;
   - Vzljot reference and computed issue summary columns protected;
   - designated operational columns editable;
   - hidden stable record/version/sync columns appended at `BA:BD`;
   - the existing `AS:AZ` helper area retained but excluded from entity import.
2. **`Issues`**
   - one row per issue;
   - stable issue ID and version;
   - structured editable fields;
   - reference/display columns protected.
3. **`_sync_events`**
   - hidden and protected;
   - append-only Apps Script event log.
4. **`_sync_config`**
   - hidden and protected;
   - schema version, managed column codes, and last projection metadata.

The last three tabs above are application-created operational structures. They
do not expand baseline mapping scope beyond `Текущее состояние УУТЭ`.

### 6.2 UUTE sheet ownership

Application-projected, read-only columns:

- stable UUTE/application/Vzljot IDs;
- canonical address and UUTE label;
- current device IDs/types/serials;
- calculated current issue summary;
- calculated data-freshness warning;
- application version and sync status.

The existing protected reference set is columns `A:I`, `K:L`, `R:S` after
baseline approval, with `J` excluded as a spacer. Canonical application values
may be shown beside retained raw matching aliases as specified in the field
map.

Two-way operational columns:

- explicit operational state;
- portal-loaded state;
- access/intercom and key notes;
- sanitary and lighting notes;
- signal/communication values;
- readiness;
- project/admission information;
- RSO input/output application numbers and dates;
- inspector dates;
- commissioning comment;
- only the additional `OPS` fields explicitly listed in the field map.

Legacy issue columns become read-only rollups after baseline migration. Issue
edits occur in `Issues`, avoiding an ambiguous mapping between several issues
and one wide UUTE row.

Specifically, `W` and `AD:AI` are baseline issue inputs/read-only rollups, `X`
and `AR` are calculated read-only fields, and `AS:AZ` is not synchronized.

### 6.3 Baseline import

The baseline process:

1. downloads and hashes a complete source snapshot;
2. stores the original file as a retained import artifact;
3. parses all rows without normalizing away raw values;
4. matches rows to UUTEs using a reviewed mapping based on address, calculator
   number, and other source identifiers;
5. classifies each row as matched, ambiguous, unmatched, or duplicate;
6. imports matched operational fields;
7. creates one baseline issue from populated legacy fault/action/material fields;
8. writes one baseline event per imported UUTE/issue;
9. reports unresolved rows for manual mapping;
10. writes stable IDs and versions only after approval.

No row is silently skipped. Import is repeatable in dry-run mode and
single-execution in production.

### 6.4 Apps Script event capture

An installable edit trigger appends:

- unique event ID;
- workbook/tab and stable record ID;
- managed field code;
- old/new raw values when available;
- base application version from the edited row;
- trigger-observed timestamp;
- Google editor email when available;
- range coordinates for diagnosis.

The trigger ignores unmanaged, protected, header, and event/config ranges.
It records multi-cell pastes as separate normalized field events sharing one
batch ID.

Google documents that API/script-driven edits do not invoke installable edit
triggers, preventing normal application projections from recursively producing
events. Identity may be unavailable; in that case the event remains valid with
an unknown Google actor.

The script does not call the internal backend, so the Linux VM does not need a
public webhook.

### 6.5 Backend synchronization

Every minute:

1. batch-read unprocessed `_sync_events`;
2. deduplicate by event ID;
3. resolve the stable record and field ownership;
4. compare the event’s base version with PostgreSQL;
5. validate and apply through the normal domain service, or create a conflict;
6. record history with `GOOGLE_SHEETS`/`TRIGGER_OBSERVED`;
7. project the authoritative result/version back to managed cells;
8. mark event result in the protected event log or checkpoint.

Every five minutes, a reconciliation compares managed ranges with the expected
projection. It repairs missed application projections and turns unexplained
editable-field differences into detected sync events/conflicts. It never
accepts a protected reference-field difference.

Retries use truncated exponential backoff and batched APIs. The service account
is granted only the workbook access required.

### 6.6 Conflict handling

No last-write-wins behavior is permitted.

A conflict screen displays:

- UUTE/issue and field;
- base value/version;
- current PostgreSQL value/version;
- incoming Sheet value;
- both timestamps and actors when known.

An Administrator chooses the application value, Sheet value, or a corrected
third value. Resolution is audited and projected to the Sheet.

## 7. Report-generator compatibility

The supplied SQL procedure is the structural reference for behavior installed
in `VzljotSp`; the existing repository remains the reference for its separate
generator, bulk-verification, and XLSX behavior. Where they differ, retained
production golden files and an explicit acceptance decision define the v1
contract.

### 7.1 TGK01

Preserve:

- equipment selection from `EquipTGK01` joined to equipment/type;
- iteration over every `EquipTGK01` row that inner-joins to `Equip` and
  `EquipType`, unless the new UI explicitly narrows the run before generation;
- duplicate helper rows can select the same equipment and overwrite the same
  equipment-name-derived file in the installed procedure;
- exact active type aliases: `СПТ941.11`; `СПТ943`, `СПТ943 ТВ1+ТВ2`, or
  `СПТ943.1`; `СПТ944`; `ВКТ-7`; and `ТВ7`;
- schemes СИ-1, СИ-4, and СИ-5;
- device-specific channel order and literal dash columns;
- inclusive source-time filtering and the existing device-specific terminal-
  hour exclusions;
- date format and report header markers;
- the installed procedure’s Unicode `CreateTextFile(..., True)` output, which
  must be golden-tested as UTF-16 rather than assumed to be UTF-8;
- the procedure’s observable null/blank and numeric conversion behavior;
- filenames produced by replacing spaces and dots in `Equip.Name` with
  underscores, while applying stronger storage/path safety outside the visible
  compatibility name;
- the currently hard-coded `СПТ-941` calculator-type header value.

The SQL queries have no `ORDER BY`, no explicit plain-decimal conversion, and
no per-device error isolation. These are documented limitations, not guarantees
to reproduce blindly. Golden files must determine required row ordering and
numeric formatting, while the new job runner isolates failures without changing
successful file content.

The web implementation moves configuration into immutable versioned report
profiles and does not use SQL Server OLE Automation or server-local file paths.
It must not change observable output until golden compatibility is accepted.

### 7.2 Device XLSX

Preserve:

- model;
- device modification;
- serial number;
- complete accounting-object path;
- last verification;
- next verification;
- address hierarchy traversal;
- A4 landscape printable formatting.

### 7.3 Bulk verification import

Preserve:

- CSV comma/semicolon support;
- quoted and multiline values;
- UTF-8 BOM support;
- `dd.MM.yy`, `d.M.yy`, `dd.MM.yyyy`, and `d.M.yyyy`;
- spreadsheet serial dates when received;
- whitespace/confusable-character normalization;
- name tie-break for duplicate normalized serials;
- missing/ambiguous/skipped/error reporting.

Add:

- XLSX input;
- dry-run preview;
- password re-authentication;
- one audited child command per updated device;
- immutable source/output artifacts.

## 8. Integration health

Administration exposes:

- last successful connection/poll/sync;
- current Vzljot version and schema fingerprint;
- enabled gateway capabilities and reasons for disabled ones;
- MSSQL pool usage and query failures;
- Sheet event lag, reconciliation time, conflict count, and quota errors;
- report queue depth and oldest heartbeat;
- artifact volume state.

Sensitive endpoint URLs, database names, usernames, and stack traces are not
shown to non-administrators.
