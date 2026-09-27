# Domain and data model

## 1. Modeling rules

- PostgreSQL primary keys are UUIDs.
- Vzljot integer IDs are stored as immutable external identifiers and are
  unique within their entity type and Vzljot installation.
- Google row numbers and names are never identifiers.
- All instants are `timestamptz` in UTC. Business dates without time use `date`.
- Mutable aggregate roots have a non-null integer `version`.
- User-facing enumerations have stable English codes and Russian labels.
- Source text from imports is retained even when mapped to a controlled value.
- Audit JSON stores only domain values, not secrets or full reading payloads.

## 2. Entity relationship overview

```mermaid
erDiagram
    VZ_ADDRESS ||--o{ VZ_NODE : contains
    VZ_NODE ||--o{ VZ_MEASURE_SCHEME : contains
    VZ_NODE ||--o{ DEVICE_ATTACHMENT_INTERVAL : receives
    VZ_DEVICE ||--o{ DEVICE_ATTACHMENT_INTERVAL : attached
    VZ_NODE ||--o{ UUTE_BINDING : identifies
    VZ_MEASURE_SCHEME o|--o{ UUTE_BINDING : refines
    UUTE_BINDING ||--|| UUTE_REFERENCE_PROFILE : describes
    UUTE_BINDING ||--|| OPERATIONAL_PROFILE : has
    UUTE_BINDING ||--o{ ISSUE : has
    VZ_DEVICE o|--o{ ISSUE : concerns
    APP_USER o|--o{ ISSUE : assigned_to
    ISSUE ||--o{ ISSUE_COMMENT : contains
    CHANGE_EVENT }o--|| APP_USER : actor
    REPORT_PROFILE ||--o{ REPORT_SCHEDULE : schedules
    REPORT_PROFILE ||--o{ REPORT_RUN : executes
    REPORT_RUN ||--o{ REPORT_ITEM : contains
    REPORT_RUN ||--o{ ARTIFACT : produces
    UUTE_BINDING ||--o| SHEET_BINDING : maps
    ISSUE ||--o| SHEET_BINDING : maps
```

`CHANGE_EVENT` uses a polymorphic `entity_type` and `entity_id`, so it is not
shown as a foreign key to every audited entity in the diagram.

## 3. Identity and authorization

### `app_user`

| Field | Meaning |
| --- | --- |
| `id` | Application UUID |
| `username` | Unique case-insensitive login |
| `display_name` | Name shown in audit/history |
| `password_hash` | Argon2id result |
| `enabled` | Login permitted |
| `force_password_change` | Required at next login |
| `failed_login_count` | Throttling/lockout input |
| `locked_until` | Temporary lock expiration |
| `password_changed_at` | Password lifecycle audit |
| `created_at`, `updated_at`, `version` | Record metadata |

Roles use `role` and `user_role`. Role codes are `VIEWER`, `OPERATOR`,
`DEVICE_MANAGER`, `REPORT_MANAGER`, and `ADMINISTRATOR`.

`user_google_identity` optionally maps one normalized Google Workspace email to
one local user. It is used only for audit attribution, not authentication.

Application sessions store a random-token hash, user ID, created/last-seen/
expires timestamps, IP/user-agent audit fields, and revocation time.

## 4. Vzljot reference model

### `vzljot_installation`

Represents the configured production system and stores:

- logical installation code;
- product version when discoverable;
- database product/version/edition;
- schema fingerprint;
- last capability discovery and last successful connection;
- read/write kill-switch state;
- recognized mapping version.

Only one active installation is expected in v1, but the key prevents accidental
mixing of external IDs if another environment is added.

### `vz_address_ref`

Stores the latest searchable snapshot:

- installation and external address ID;
- parent external ID;
- name and canonical full path;
- source hash;
- source update/observation times;
- active/last-seen flags.

### `vz_node_ref`

Mirrors the allowlisted `Node` identity and state:

- external node ID and nullable external address/consumer IDs;
- name, type, note, coordinates, and hidden flag;
- source `RowVersion`, canonical source hash, and observation metadata;
- active/last-seen flags.

The source uniqueness rule is `(AddressId, Name)`. A node is a container and is
not silently relabelled as a UUTE.

### `vz_measure_scheme_ref`

Mirrors the distinct `MeasureScheme` entity:

- external measure-scheme ID and required external node/scheme-definition IDs;
- optional external `NodeEquip` attachment ID;
- name, active interval, seasonal/exclusion fields, and display metadata;
- source `RowVersion`, canonical source hash, and observation metadata;
- active/last-seen flags.

The source uniqueness rule is `(NodeId, Name)`.

### `vz_node_equip_ref`

Mirrors each current `NodeEquip` row with its external attachment, node, and
equipment IDs plus source hash/observation metadata. The source makes
`(NodeId, EquipId)` unique but does not make `EquipId` unique.

### `uute_binding`

Provides the reviewed application meaning of a UUTE. It references exactly one
node and optionally one metering scheme, retains the mapping source/reviewer,
and can be marked ambiguous or inactive. Sheet import and operational profiles
must not bind to an unreviewed node/scheme guess.

### `uute_reference_profile`

Stores protected compatibility/reference values imported from the existing
`Текущее состояние УУТЭ` tab that are not reliably owned by Vzljot:

- legacy display ordinal, contract number, settlement center, ЖЭС, and РСО;
- raw Sheet address and the ГУП ТЭК, 2К, and ЕИРЦ/ERP address aliases;
- 2К heat-center type;
- raw calculator number, `СИ` code, and calculator-type text used during
  reviewed matching;
- retained raw-import JSON and source coordinates;
- version and projection metadata.

These fields support matching, compatibility display, filtering, and export.
They are never external identifiers and are protected in the Sheet after the
baseline is approved. Canonical address, node, scheme, device, and attachment
identity still comes from the reviewed Vzljot reference model.

### `vz_device_ref`

Stores the allowlisted current snapshot:

- external equipment ID;
- name and normalized search name;
- serial and normalized serial;
- external type and modification IDs/names;
- last and next verification dates;
- source hash and observation metadata;
- active/last-seen flags.

Current placement is obtained from `vz_node_equip_ref`, not a column on
`vz_device_ref`.

### `vz_tgk01_selection_ref`

Mirrors each `EquipTGK01` helper row separately: source helper `ID`, nullable
external `EquipID`, serial, configured/actual scheme, and actual type text. The
source does not make `EquipID` unique, so these rows must not be flattened into
one report field set on `vz_device_ref`.

`normalized_serial` follows the current generator’s compatibility rule:
Unicode NFKC, uppercase, whitespace removal, and canonicalization of visually
confusable Cyrillic characters to their Latin equivalents.

## 5. Attachment history

`device_attachment_interval` represents an observed or commanded `NodeEquip`
relationship interval rather than a log message:

| Field | Meaning |
| --- | --- |
| `id` | Attachment-interval UUID |
| `device_id` | Device reference UUID |
| `node_id` | Attached Vzljot node reference UUID |
| `source_node_equip_id` | External `NodeEquip.Id` while the relation exists |
| `uute_binding_id` | Optional reviewed UUTE presentation binding |
| `valid_from` | Business-effective installation instant |
| `valid_to` | Business-effective removal instant, null while current |
| `observed_after` | Earliest possible time for an externally detected attachment |
| `observed_at` | Time the attachment was known to the application |
| `precision` | `EXACT` or `POLLING_DETECTED` |
| `source` | SPA, Vzljot desktop, import, administrator correction |
| `opening_event_id`, `closing_event_id` | Linked audit evidence |

For an approved exact SPA attachment change, affected intervals close/open at
the requested `effectiveAt`. For externally detected changes, business time is
not invented; the observation interval is displayed.

Only one open interval may exist for the same device/node pair. The application
must retain multiple observed open intervals when the source contains them, so
history and snapshots do not conceal anomalies. The business invariant is at most
one current node per device (owner clarification, 22 September 2026); successful
reassignment must leave exactly the selected destination. Enforce this in command
preconditions/postconditions, not a snapshot constraint that rejects real source
anomalies. Detect more than one current attachment as requiring review. Closing
old links after a confirmed correction must not rewrite their observed history.

## 6. Operational profile

`operational_profile` is one-to-one with a reviewed `uute_binding` and contains:

- operational state code;
- readiness code;
- portal-loaded tri-state (`YES`, `NO`, `UNKNOWN`);
- communication state and optional signal value/unit;
- optional qualitative signal label retained independently of numeric dB;
- access/intercom notes;
- keys-with-team and keys-on-site states/notes;
- sanitary and lighting notes;
- project/admission state;
- optional primary-admission-act date and retained raw value;
- heat-supply source and work-principle values not reliably owned by Vzljot;
- RSO output/input application numbers and dates;
- inspection dates and commissioning comment;
- raw-import JSON;
- `version`, created/updated actor and timestamps.

Controlled dictionaries are stored in lookup tables with stable codes,
Russian labels, active flags, and display order. Administrators may add or
deactivate issue categories and procurement values. Core state-machine codes
cannot be deleted or renamed.

## 7. Issues

### `issue`

| Group | Fields |
| --- | --- |
| Identity | ID, human-readable sequence number |
| Relation | Reviewed UUTE binding, optional device |
| Classification | Category, priority, state |
| Ownership | Assignee user |
| Work | Description, required action, work result |
| Dates | Detected, due, resolved |
| Materials | Requirement text, equipment/quantity, procurement state |
| Resolution | Resolution summary, verification result |
| Origin | SPA, Sheet baseline, Sheet live, import |
| Concurrency | Version, created/updated actor and timestamps |

Priorities are `LOW`, `NORMAL`, `HIGH`, and `CRITICAL`.

An issue may be resolved only when `resolution_summary` is non-empty.
Reopening clears `resolved_at` but retains the prior resolution in history.
Deleting issues is not supported; erroneous issues are cancelled with a reason.

### `issue_comment`

Comments are append-only and contain author, body, timestamp, source, and
optional work-log flag. V1 does not include binary attachments.

### `issue_transition`

A normalized transition row stores from/to state, actor, reason, and time. The
same operation also creates a generic change event for unified history.

## 8. Audit and command model

### `change_event`

| Field | Meaning |
| --- | --- |
| `id` | Globally unique event UUID |
| `entity_type`, `entity_id` | Audited aggregate |
| `event_type` | Stable machine-readable action |
| `source` | `SPA`, `GOOGLE_SHEETS`, `VZLJOT_DESKTOP`, `IMPORT`, `SCHEDULED_JOB`, `ADMIN_CORRECTION` |
| `precision` | `EXACT`, `TRIGGER_OBSERVED`, `POLLING_DETECTED` |
| `actor_user_id` | Local actor when known |
| `external_actor` | Google identity or external label when known |
| `occurred_at` | Exact/trigger-observed time |
| `observed_after`, `observed_at` | Detection interval for polling |
| `effective_at` | Optional business-effective time |
| `reason` | Required for controlled mutations |
| `before_json`, `after_json` | Canonical allowlisted state |
| `changed_fields` | Ordered field-code array |
| `correlation_id`, `batch_id`, `command_id` | Traceability |
| `created_at` | Insert time |

The application role may insert and select events but has no update/delete
grant on the table.

### `change_command`

Stores:

- idempotency key and request hash;
- command type and target;
- expected application version and Vzljot fingerprint;
- requested before/after, effective time, and reason;
- actor and re-authentication evidence timestamp;
- state (`PENDING`, `EXECUTING`, `SUCCEEDED`, `FAILED`, `NEEDS_REVIEW`);
- external attempt/result data;
- verification result and linked event.

Reusing an idempotency key with the same request returns the original result.
Reusing it with a different request returns a conflict.

## 9. Sheet synchronization model

### `sheet_binding`

Maps a stable application entity to spreadsheet ID, sheet/tab ID, stable record
ID, and current row location. Row location may change and is refreshed during
reconciliation.

### `sheet_sync_event`

Stores the Apps Script event ID, record ID, base application version, field
code, old/new raw values, trigger time, optional Google identity, processing
state, and linked change event.

Event IDs are unique. Duplicate delivery is acknowledged without reapplying the
change.

### `sheet_sync_conflict`

Stores the base value/version, current application value/version, incoming
Sheet value, field owner, discovery time, and resolution. Resolutions are:

- keep application;
- accept Sheet;
- enter a third corrected value.

Resolution creates an audited application mutation and a new Sheet projection.

## 10. Reporting model

### `report_profile`

A versioned immutable definition containing:

- code and display name;
- profile version;
- supported device type/scheme mappings;
- header labels and parameter values;
- output encoding/line-ending/file-naming rules;
- period behavior;
- active flag and superseding profile.

Editing a profile creates a new version. Existing runs retain the prior version.

### `report_schedule`

Contains profile, enabled flag, timezone, run rule, reporting-period rule,
optional device filter, creator, and next run. The UI previews the next three
periods before saving.

### `report_run`

Stores profile version, exact parameters, requested/generated times, user or
schedule source, state, item counts, manifest hash, and failure summary.

### `report_item`

One row per device with external ID, source identity snapshot, output filename,
state, row count, artifact/hash, and sanitized error.

### `artifact`

Stores type, retained relative path, size, SHA-256, media type, creation time,
retention deadline, and owning run/job. It never stores an arbitrary absolute
path supplied by a user.

## 11. Bulk verification model

A bulk update is a job with:

- immutable uploaded artifact hash;
- import format/settings;
- preview counts;
- per-row normalized input and match result;
- confirmation user/time and re-authentication time;
- one child change command per matched device;
- output artifacts for missing/skipped/error rows.

Preview states are `VALID`, `MISSING`, `AMBIGUOUS`, and `INVALID`.
Execution is allowed only when the uploaded artifact and preview hash still
match the confirmed job.

## 12. Retention

- Change events and command records: indefinite.
- Attachment intervals and issue transitions: indefinite.
- Report artifacts: five years by default.
- Report metadata and hashes: indefinite.
- Bulk source/output artifacts: five years by default.
- Sessions: purge 90 days after expiration/revocation.
- Completed Sheet event payloads: retain one year; linked audit events remain
  indefinitely.
- Temporary/interrupted artifacts: purge after 24 hours.
