# API and user-interface design

## 1. API conventions

- Base path: `/api/v1`.
- JSON uses `camelCase`.
- Dates use ISO `YYYY-MM-DD`; instants use RFC 3339 UTC.
- IDs are UUID strings; external Vzljot IDs are explicitly named
  `vzljotAddressId`, `vzljotNodeId`, `vzljotMeasureSchemeId`,
  `vzljotNodeEquipId`, or `vzljotDeviceId`.
- List endpoints use cursor pagination and deterministic secondary sorting by
  UUID.
- Mutation requests carry `expectedVersion`.
- Recoverable commands use the `Idempotency-Key` header.
- Validation and errors use `application/problem+json`.
- Downloads use authenticated endpoints and safe server-generated filenames.
- OpenAPI is the contract source for the generated TypeScript client.

## 2. Common types

### Page

```text
items: T[]
nextCursor: string | null
totalEstimate: number | null
sourceUpdatedAt: instant | null
warnings: Warning[]
```

### Problem

```text
type: URI
title: localized short text
status: HTTP status
detail: localized explanation
code: stable machine code
fieldErrors: { field, code, message }[]
correlationId: UUID
currentResource: optional current representation for conflicts
```

### Mutable resource metadata

```text
version: integer
createdAt: instant
createdBy: actor summary
updatedAt: instant
updatedBy: actor summary
```

### Job summary

```text
id, type, state, progressCurrent, progressTotal
queuedAt, startedAt, finishedAt, heartbeatAt
requestedBy, resultSummary, warnings
```

Job states are `QUEUED`, `RUNNING`, `SUCCEEDED`, `PARTIAL`, `FAILED`, and
`CANCELLED`.

## 3. Endpoint groups

### 3.1 Session and account

- `POST /session/login`
- `POST /session/logout`
- `GET /session`
- `POST /session/change-password`
- `POST /session/reauthenticate`

Login creates a server-side session and secure cookie. Reauthentication returns
a short-lived proof bound to the session and permitted bulk command.

### 3.2 Inventory

- `GET /search?q=...&limit=5`
- `GET /addresses`
- `GET /addresses/{id}`
- `GET /addresses/{id}/nodes`
- `GET /nodes/{id}`
- `GET /metering-schemes/{id}`
- `GET /uutes`
- `GET /uutes/{id}`
- `GET /uutes/{id}/devices`
- `GET /devices`
- `GET /devices/{id}`
- `GET /saved-views`
- `POST /saved-views`
- `PUT /saved-views/{id}`
- `DELETE /saved-views/{id}`

List endpoints accept:

- `q`;
- stable sort fields/directions;
- cursor and limit;
- repeated filters for ЖЭС, РСО, type, state, readiness, communication,
  verification range, attachment, and issue state;
- requested column projection where useful.

Unsupported sort/filter fields return validation errors rather than being
inserted into SQL identifiers.

### 3.3 Readings

- `GET /devices/{id}/reading-channels`
- `GET /devices/{id}/readings`
- `POST /devices/{id}/reading-exports`

Reading requests include start, exclusive end, channels, resolution, cursor,
and limit. The response includes mapping version, source freshness, units,
quality flags, and gap warnings.

When an interactive limit would be exceeded, return `413` with code
`READING_RANGE_REQUIRES_EXPORT` and a suggested export request.

### 3.4 Operational profiles

- `GET /uutes/{id}/operational-profile`
- `PATCH /uutes/{id}/operational-profile`
- `GET /operational-dictionaries`

The patch accepts only named managed fields, `expectedVersion`, and an optional
reason. State/readiness changes require a reason; ordinary note corrections do
not.

### 3.5 Issues

- `GET /issues`
- `GET /issues/rollups?entityType=UUTE|DEVICE&ids=...`
- `POST /issues`
- `GET /issues/{id}`
- `PATCH /issues/{id}`
- `POST /issues/{id}/transitions`
- `POST /issues/{id}/comments`

Issue deletion is not exposed. Cancellation is a transition requiring a reason.
Resolution requires a summary and may include verification result.

### 3.6 History

- `GET /history`
- `GET /addresses/{id}/history`
- `GET /uutes/{id}/history`
- `GET /devices/{id}/history`
- `GET /issues/{id}/history`
- `GET /change-events/{id}`

Filters include event type, source, actor, date interval, changed field, and
precision. Responses expose before/after domain values and never password,
session, credential, or full reading payloads.

### 3.7 Device change previews and commands

- `POST /device-change-previews`
- `POST /device-change-commands`
- `GET /device-change-commands/{id}`
- `POST /device-change-commands/{id}/resolve` for Administrator review

Preview request:

```text
deviceId
changeType: METADATA | REASSIGNMENT | VERIFICATION
requestedChanges
effectiveAt
reason
```

Preview response:

```text
previewId
expiresAt
deviceVersion
vzljotFingerprint
before
after
effects
warnings
capabilityPath: API | MSSQL
```

Execution requires preview ID, unchanged requested values, expected version,
reason/effective time, and idempotency key. A preview expires after ten minutes
or any fingerprint change.

### 3.8 Reports and artifacts

- `GET /report-profiles`
- `GET /report-profiles/{id}`
- `POST /report-runs`
- `GET /report-runs`
- `GET /report-runs/{id}`
- `POST /report-runs/{id}/cancel`
- `GET /report-runs/availability`
- `GET /report-runs/{id}/manifest`
- `GET /report-runs/{id}/items/{selectionId}/download`
- `GET /report-runs/{id}/download`
- `GET /artifacts/{id}/download`
- `GET /report-schedules`
- `GET /report-schedules/{id}`
- `POST /report-schedules`
- `PUT /report-schedules/{id}`
- `POST /report-schedules/{id}/enable`
- `POST /report-schedules/{id}/disable`
- `POST /report-schedules/preview-periods`

The profile list returns the current version of each profile. A profile
version remains accessible by ID after it is superseded. Both routes require
`reports.run` or `reports.schedule`. TGK01 version 1 records the pinned Java
reference, file format, configuration keys and type/scheme support. Its
`SOURCE_REFERENCE` status means the catalog is based on source review.
The effective production configuration and output parity require verification.

Creating a run snapshots the chosen profile version and returns a job/run ID.
Changing a profile never modifies an existing run.

TGK01 comparison runs are available through the API on a deployment with
`TGK01_COMPARISON_ENABLED=true` and a configured read-only Vzljot SQL
connection. Send `Idempotency-Key`, `profileId`, inclusive calendar dates
`start` and `endInclusive`, and optional external `deviceIds` and
non-secret output `settings`. Omit the device list to use all matching
helper rows within the 200-item limit. The queue freezes the settings
and helper-row identities at submission. The worker reads the archive
rows during execution.

The owner can list, inspect and cancel their runs with `reports.run`.
Downloading also requires `reports.download`. The ZIP contains a
manifest with the run inputs, item outcomes and checksums. It preserves
successful files when other items fail. Item paths use helper IDs to
keep identical reference filenames distinct. The original filenames are
in the manifest. The manifest and successful item TXT files also have
individual download routes. Scheduled runs also record the schedule ID and original due time.

The schedule preview is available with `reports.schedule`. Send
`dayOfMonth` from 1 to 31, `runTime` in 24-hour HH:mm, and an IANA
`timeZone`. The API returns the next three monthly run times strictly
after the current time, including the local UTC offset. Short months
use their last day. If the local time falls in a daylight-saving gap,
the run moves forward by the gap. If it occurs twice, the earlier
instant is used. Each reporting period starts on the first day of the
previous local month and ends before the first day of the nominal run
month. The preview does not create a schedule or start a report.

Saving creates an owner-scoped disabled schedule with the selected
profile version, rule, equipment IDs and output settings. Updates and
enable or disable requests carry the displayed schedule version. Enabling
requires both scheduling and run permissions and a deployment with
`TGK01_COMPARISON_ENABLED=true`. Each due occurrence queues once and
records its original due time, even if a transient source problem
delays dispatch. Disabling stops future occurrences. Existing runs can
still be cancelled individually.

Registry ordering: `GET /uutes` sorts by address, and `GET /devices` by name.
Both accept `direction=asc|desc`, defaulting to ascending, with UUID tie-breakers
in the same direction. New cursors are bound to registry and direction; reusing
one across those boundaries returns 422. Previously issued unscoped ascending
cursors remain compatible only with ascending requests. Sorting returns the UI
to page one without clearing selected identities. Personal views retain direction;
older views restore ascending order. The separate address-list endpoint remains
ascending-only.

Device registry placement filters: `GET /devices?attachmentState=UNATTACHED|SINGLE|MULTIPLE`
counts active NodeEquip links as zero, one, or more than one. `MULTIPLE` identifies
placement conflicts for review; it does not select an authoritative location.
The older `attached=true|false` filter remains supported (any/no active links).
Supplying both filters or an unknown attachment state returns 422. Saved device
views retain either filter, and registry filter changes clear selection and reset
pagination. These filters operate on the retained source snapshot.

`GET /devices/export.xlsx` downloads at most 10,000 active devices from that same
local snapshot with the current registry search, attachment filter and sort. The
workbook includes stable application/Vzljot identifiers, source timestamps and
attachment counts; it marks the snapshot scope explicitly. The download requires
`inventory.read` and records an audit/outbox event with its row count and SHA-256.
It is a bounded immediate export; the planned background compatibility/device-list
exports remain separate work.

Device verification filters: `verificationFrom` / `verificationTo` are inclusive
next-verification local dates. `verificationState=DATED|MISSING` selects known or
unknown dates; MISSING cannot combine with bounds. Invalid dates/ranges/states
return 422 / `INVALID_VERIFICATION_FILTER` on both list and filtered XLSX endpoints.
Reference UI exposes exact case-insensitive ЖЭС/РСО and device type, and personal
views retain all these applied filters. See the [filter contract](workspace/registry-filters-2026-10-02.md).

`POST /devices/export.xlsx` accepts `{"deviceIds":[...]}` for 1–500 selected
active devices. The registry preserves this selection across pages and sends the
IDs with CSRF protection. The workbook contains exactly those current snapshot
records, ordered by name; a missing or inactive ID rejects the whole request
with 409, while an empty, duplicate or oversized selection returns 422. The
download requires `inventory.read` and records the output and canonical
selection hashes in the audit event. It remains an immediate local-snapshot
export, not the planned background compatibility export.

### 3.9 Bulk verification and exports

- `POST /bulk-verification-preview` returns a dry-run preview from the
  current application inventory snapshot. It requires `verification.bulk`
  and the normal session and CSRF protection.
- `POST /bulk-verification-jobs` saves the original upload and its preview and
  returns the job metadata and `Location`. Send an `Idempotency-Key` header.
  Repeating the same file and settings under that key returns the original job.
  Reusing the key for different input returns `409`.
- `GET /bulk-verification-jobs` lists the signed-in owner's latest 25 previews.
- `GET /bulk-verification-jobs/{id}` returns the owner's saved metadata.
- `GET /bulk-verification-jobs/{id}/rows` returns the saved preview.
- `GET /bulk-verification-jobs/{id}/source` downloads the exact original
  bytes with their SHA-256 in `X-Artifact-SHA256`.
- `POST /bulk-verification-jobs/{id}/execution-plans` prepares an immutable
  plan for the owner's saved preview and returns it with `Location`.
- `GET /bulk-verification-jobs/{id}/execution-plans/{planId}` returns that
  plan to its owner while it is valid.
- `POST /bulk-verification-jobs/{id}/confirm` records confirmation against an
  approved write contract when the capability is enabled.
- `GET /bulk-verification-jobs/{id}/execution-plans/{plan}/confirmation-availability`
  checks whether the selected plan has an approved write contract.
- `GET /bulk-verification-jobs/{id}/confirmations` lists the owner's latest 25
  confirmation receipts for the saved preview.
- `GET /bulk-verification-jobs/{id}/confirmations/{receipt}` returns the
  owner's permanent receipt.
- `GET /bulk-verification-jobs/{id}/confirmations/{receipt}/commands` lists the
  owner's per-device status and audit reference in upload row order.
- `POST /device-list-exports`
- `POST /inventory-exports`

Saved preview routes require `verification.bulk` and a session. Creation
also requires CSRF protection. Source files and row details expire after
the configured export retention period, which defaults to 1,826 days.
Rows and downloads return `410` after expiry. Job metadata stays available.

Plan creation requires CSRF protection, an `Idempotency-Key` header and a
JSON body with the saved `previewSha256`. The application rechecks the
retained upload with its original parsing settings against one current
inventory snapshot. A changed preview returns `409` and requires a new upload
and review. An identical retry returns the existing plan until it expires.
Reusing a key for a different preview or hash returns `409`.

Each ready row includes its source identity, source fingerprint, current
dates and proposed dates. The current next verification date becomes the
proposed last date. If the current next date is absent, the current last
date carries forward. The uploaded date becomes the proposed next date.
The response includes the original file, preview and plan SHA-256 hashes.
The plan is valid for ten minutes and access returns `410` after expiration.

Confirmation requires the exact plan ID and hash, a reason, an idempotency
key, CSRF protection and a one-use session proof for the reauthentication
action `verification.bulk.confirm:{planId}`. The application checks the
plan against the current inventory and records the approved write-contract
hash in the receipt. The proof, receipt and per-device commands commit
together. Owner retries with identical intent return the original receipt.
A different request using the same key, a second confirmation of the plan,
or a device with an active command or unresolved outcome returns `409`.
Receipts from before the command migration contain no commands.

The worker checks the current operator permission and approved contract before
calling the source adapter. A verified readback records success and one audit
event. A stale source, revoked permission or changed contract records a failure.
An uncertain outcome or expired attempt goes to manual review and holds the
device slot. PostgreSQL prevents an automatic retry of that attempt.

Administrators with `integrations.manage` can list the oldest 100 unresolved
commands at `GET /administration/verification-command-reviews`. Use the final
command ID as `afterId` to request the next page. To close a command,
send its disposition and reason to `POST /administration/verification-command-reviews/{id}`
with CSRF protection and a one-use proof for `verification.bulk.review:{id}`.
The approved adapter must verify the exact attempt through read-only evidence.
Inconclusive evidence leaves the command open. A confirmed applied attempt
records one audit event, while a confirmed unapplied attempt records a failed
result. Either verified result releases the device slot and creates one
immutable receipt. The original attempt remains available for audit. Repeating
the same decision by the same administrator returns the receipt.

In **Интеграции**, administrators open **Разбор изменений дат поверки**,
select a command and enter the decision, reason and current password.
If source evidence is unavailable or inconclusive, the pending command and
decision draft remain visible. Re-entry of the password is required on retry.
After successful review the screen shows the receipt and History event ID
when the decision confirms an applied change.

The capability defaults to disabled via `app.verification.confirmation-enabled`
and the current runtime has no approved write adapter. New confirmations
return `503`.

For the preview, send the file bytes directly as `text/csv` or as the
XLSX media type. Columns are equipment name, serial number and next
verification date. Set `hasHeader=true` to skip the first nonblank row.
For CSV, use UTF-8 and select `separator=comma` (default) or
`separator=semicolon`. Quoted multiline fields and a UTF-8 BOM are
supported. XLSX accepts one worksheet, including zero-padded numeric
serials and numeric Excel dates. Formula rows are flagged for review.
The limits are 1 MiB and 500 data rows.

The preview includes the upload hash, a hash of the returned preview
and one result per input row. A duplicate serial uses the exact
normalized equipment name as the tie-break. Repeated input for the same
device is marked invalid. The endpoint reads the local inventory
snapshot and performs no date updates.

### 3.10 Administration

- Users and role grants
- Dictionary values
- Vzljot capabilities and mutation kill switch
- Integration health
- Sheet conflicts and resolutions
- Job inspection/retry for explicitly retryable jobs

There is no endpoint for arbitrary SQL, arbitrary Vzljot field updates, direct
audit modification, or destructive address hierarchy operations.

## 4. HTTP behavior

| Situation | Status/code |
| --- | --- |
| Unauthenticated | `401` |
| Authenticated but not permitted | `403` |
| Resource absent or no longer active | `404` |
| Stale application version | `409 RESOURCE_VERSION_CONFLICT` |
| Stale Vzljot fingerprint | `409 VZLJOT_STATE_CONFLICT` |
| Sheet conflict | `409 SHEET_SYNC_CONFLICT` |
| Validation failure | `422` |
| Vzljot unavailable | `503 VZLJOT_UNAVAILABLE` |
| Write disabled after schema change | `503 VZLJOT_WRITE_DISABLED` |
| Duplicate identical idempotent request | Original status/result |
| Reused key with different request | `409 IDEMPOTENCY_KEY_REUSED` |
| Unexpected server error | `500` with correlation ID, no stack trace |

## 5. Server-sent events

`GET /api/v1/events` provides authenticated session-scoped events:

- job progress/state;
- report completion;
- export completion;
- integration degradation;
- conflict count changes relevant to Administrators.

Events contain IDs and summary data. The SPA refetches the authoritative
resource after an event rather than treating the stream as state storage.

## 6. Navigation and information architecture

The implementation layouts for the shared shell and every primary module are
defined in [Frontend module wireframes](10-frontend-wireframes.md). Those
wireframes are the layout/interaction contract; this document remains
authoritative for API behavior and functional requirements.

Primary navigation:

1. Обзор
2. Адреса и УУТЭ
3. Приборы
4. Неисправности
5. Отчеты
6. История
7. Администрирование, when permitted

The header contains global search, integration-health indicator, active jobs,
and user menu.

## 7. Screen specifications

### 7.1 Overview

Wireframe: [Overview module](10-frontend-wireframes.md#3-overview-module).

Show:

- counts by operational state and readiness;
- UUTEs with missing/recently stopped data;
- open critical/high issues and overdue work;
- verification dates approaching;
- latest report runs;
- integration freshness and unresolved sync conflicts.

Dashboard cards link to prefiltered list views. The dashboard does not
automatically change operational status.

### 7.2 Address/UUTE list

Wireframe: [Address and UUTE registry workspace](10-frontend-wireframes.md#4-address-and-uute-registry-workspace).
Sheet compatibility: [exact `Текущее состояние УУТЭ` field map](11-uute-sheet-field-map.md).

The grid supports:

- server-side filters/sorts;
- quick search;
- saved personal views;
- column visibility/order;
- row selection;
- export;
- status/readiness/issue indicators;
- source freshness.

Postal address and UUTE are separate columns. Rows are reviewed UUTE bindings,
not deduplicated postal addresses or an unreviewed assumption that `Node` and
`MeasureScheme` are the same record. Diagnostic columns may expose both source
IDs to authorized users.

### 7.3 UUTE detail

Wireframe: [UUTE detail workspace](10-frontend-wireframes.md#5-uute-detail-workspace).

Tabs:

- **Обзор**: identity, operational profile, warnings, Google link.
- **Приборы**: current devices with readings/verification summaries.
- **Неисправности**: structured issues and comments.
- **История**: event timeline and device attachment intervals.

Editing uses explicit forms, not in-grid free text for critical fields.

### 7.4 Device list and detail

Wireframes: [Device inventory and device detail](10-frontend-wireframes.md#6-device-inventory-and-device-detail).

The list provides selection and safe bulk actions. The detail page tabs are:

- summary/configuration;
- readings;
- attachments;
- issues;
- history.

The edit action shows only fields enabled by current Vzljot capabilities.

### 7.5 Reassignment flow

Wireframe: [Reassignment preview and command](10-frontend-wireframes.md#63-reassignment-preview-and-command).

1. User chooses “Переназначить”.
2. Current device identity and all `NodeEquip` attachments are fixed at the top.
3. Destination search lists reviewed active UUTEs and the existing Vzljot node
   each resolves to, with full address path.
4. User supplies effective date/time and mandatory reason.
5. Preview displays the complete old/new attachment set, dependent
   `MeasureScheme`/report warnings, and capability path. The new set contains
   exactly the selected destination; all other current links for this device
   are explicitly listed for removal. If safe removal cannot preserve dependent
   schemes, confirmation is unavailable and the reason is displayed.
6. Confirmation executes the idempotent command.
7. Success displays verified Vzljot state and history link.
8. Conflict displays the new current state and requires a fresh preview.

The device inspector currently supports the read-only steps. The
`POST /devices/{id}/reassignment-preview` endpoint requires
`device.reassign` and CSRF. Submit the reviewed destination UUTE ID,
effective time and reason. It returns retained and superseded attachments,
the proposed destination, and blocking schemes in the PostgreSQL snapshot.
The snapshot omits scheme-parameter references. With approved source review
enabled, Arisha compares all attached source IDs and node IDs with the
snapshot, then shows any scheme or parameter references on superseded links.
A failed read or changed attachment set requires another review. A preview
with verified dependencies and an approved write contract includes the plan
SHA-256.

`POST /devices/{id}/reassignment-confirm` requires `device.reassign`, CSRF,
an `Idempotency-Key`, the same destination, effective time and reason, and
the preview SHA-256. Issue the one-use session proof for
`device.reassign:{previewSha256}`. The service rechecks the source, local plan
and contract, then commits the proof consumption with a pending receipt.
A retry with the same key and intent returns the same receipt ID and its current
state. A changed intent or an already reserved device returns `409`. Read the
owner's receipt at `GET /devices/{id}/reassignment-commands/{receipt}`, or
read their 20 most recent commands for the device at
`GET /devices/{id}/reassignment-commands`.

The worker claims a pending command for one attempt and rechecks the account,
local plan and approved contract before calling the adapter. The receipt reports
`PENDING`, `EXECUTING`, `SUCCEEDED`, `FAILED` or `NEEDS_REVIEW`. Verified
source readback of exactly one destination link allows the worker to record
`SUCCEEDED` with the history event ID. The receipt includes a terminal outcome
and completion time. An uncertain source result or an expired attempt moves to
`NEEDS_REVIEW` and retains the device reservation.

The device inspector offers password confirmation when the reviewed preview
includes an approved plan hash. After a network error, submitting the same
visible preview reuses its request key with a fresh proof. Staff can reopen
their recent commands and refresh their status from the device card.
The inspector updates attachment details when the inventory snapshot refreshes.
A successful source write also creates a publication record. The owner can
see whether the FULL snapshot is pending, disagrees with the confirmed
link, or has published it. Only a capture that started after source
verification and contains exactly the confirmed link can mark it published.
The observation, attachment intervals and snapshot pointer commit together.

Administrators open **Проверка переназначений** under integration status.
`GET /administration/reassignment-command-reviews` lists unresolved attempts.
`POST /administration/reassignment-command-reviews/{id}` requires CSRF,
`integrations.manage` and a password proof scoped to
`device.reassign.review:{id}`. The adapter reads source evidence for the
original attempt. A verified result records the review and releases the
reservation in one transaction. Evidence of a committed reassignment
also produces the correlated history event. Inconclusive evidence keeps
the command open. The owner sees the resolved status and review time.

The active runtime keeps confirmation disabled pending an approved installed adapter.

There is no optimistic UI update for Vzljot-owned state.

### 7.6 Readings

Wireframe: [Readings module](10-frontend-wireframes.md#7-readings-module).

- Default period: last seven days.
- Presets: day, week, month, custom.
- Channel selector groups values by measurement system.
- Table and chart share the same normalized response.
- Gaps are visually distinct from zeros.
- Tooltip includes exact time, value/unit, and quality.
- Large ranges prompt a background export instead of freezing the page.

### 7.7 Issues

Wireframes: [Issues module](10-frontend-wireframes.md#8-issues-module).

List/board views filter by UUTE, device, assignee, priority, state, due date,
category, ЖЭС, and РСО.

The issue page contains structured fields, work log, state timeline, linked
UUTE/device, and a Sheet-sync indicator. Users cannot erase comments or
transitions.

Read-only issue summaries are available on both registers and cards. A page uses
one batch request (up to 100 distinct targets) with exact state/overdue counts,
bounded active text previews and a separately labelled latest resolution. Device
scope follows explicit issue links; general УУТЭ work is not inherited by all
attached devices. The УУТЭ issue group projects W/AD:AI concepts from structured
issues without modifying retained cells or operational profiles. Unavailable
summaries are distinct from zero; links open an explicitly scoped issue list.
See [the summary contract](workspace/issue-rollups-2026-11-05.md).


### 7.8 History

Wireframe: [Unified history module](10-frontend-wireframes.md#9-unified-history-module).

Timeline rows show:

- action and changed fields;
- actor/source;
- exact/observed time;
- reason;
- precision badge;
- expandable before/after comparison;
- command, batch, report, or Sheet-conflict link.

Externally detected events display “изменено между … и …” and do not show an
invented exact time.

### 7.9 Reports

Wireframe: [Reports module](10-frontend-wireframes.md#10-reports-module).

**Профили отчётов** shows the current TGK01 profile version, format and
reference device/scheme matrix.

**Сравнительные отчёты TGK01** in **Отчёты** lets authorized staff enter
the period, optionally supply external equipment IDs and format settings,
submit a comparison, and follow their recent runs. Use **Итоги** to
review item outcomes. Successful items can be downloaded as TXT, and the
manifest and ZIP are available separately. The run list and result
downloads remain available when comparison submission is disabled.

Report Managers and Administrators use **Отчёты → Предпросмотр
расписания TGK01** to calculate three local run times and their report
months. The form starts with the Moscow time zone. Preview the dates
before saving. **Мои расписания TGK01** shows saved schedules, next
occurrences, and edit and enable or disable actions. Automatic execution
uses the comparison queue.

- Select profile, period, saved filter or individual devices.
- Validate unsupported device/scheme combinations before starting.
- Show queued/running progress and per-device outcomes.
- Permit ZIP, manifest, individual file, and error-summary downloads.
- Schedule editor previews future run and reporting periods.
- Existing runs remain immutable.

### 7.10 Bulk verification

Wireframe: [Bulk verification module](10-frontend-wireframes.md#11-bulk-verification-module).

Report Managers and Administrators use **Отчёты → Массовая проверка дат
поверки**. Choose the CSV/XLSX file, mark whether it has a header, and
select the CSV separator if needed. **Проверить файл** saves the preview
and shows counts and paged rows with current and proposed dates. Use
**К изменению** or **Проблемы** to narrow the list. **Скачать проблемы** saves
the problem rows and both SHA-256 hashes as JSON. **Мои сохранённые проверки**
lists recent previews. Open one to see the saved rows and download the exact
upload with **Скачать исходный файл** before the displayed retention date.
Changing the file or its options clears the preview on screen.

1. Upload CSV/XLSX.
2. Parse and display valid/missing/ambiguous/invalid counts.
3. Review rows and download problems.
4. Use **Подготовить план изменений** to recheck the saved preview against
   the current inventory snapshot. Review the current and proposed last
   and next verification dates, plan expiry and plan hash.

The plan includes only ready rows. Source updates remain disabled.
When the write contract is available, enter a reason and reauthenticate to
submit the exact plan. Reopen a saved preview to see its recent confirmations
and per-device results. The results update while work is pending or under
review. Download the receipt and final results as JSON when every command
has finished.

### 7.11 Administration

Wireframe: [Administration module](10-frontend-wireframes.md#12-administration-module).

Sections:

- users and roles;
- dictionaries;
- Vzljot installation/capabilities and write kill switch;
- Google Sheet health and conflict queue;
- background jobs;
- backup/retention status.

Potentially dangerous controls require confirmation and a reason.

## 8. Localization and accessibility

- Russian labels and messages are the v1 default.
- Store machine codes independently of translated labels.
- Use locale-aware display for dates/numbers while sending ISO values to APIs.
- Provide keyboard navigation, visible focus, labelled controls, non-color
  status cues, and accessible table alternatives for charts.
- Minimum supported viewport is a typical 1280-pixel office desktop; narrower
  screens remain readable but are not the primary optimization target.

### Durable reading export formats

`POST /devices/{id}/reading-exports` accepts `format: CSV | XLSX`. Job responses
include the persisted format, including queued and failed jobs. Both formats
use the same bounded period, snapshot checks, claim/progress/cancellation,
retention, audit and authorized download workflow. A format change with the
same user/idempotency key returns a conflict. Legacy jobs remain CSV.

The XLSX sheet contains UTC and Moscow timestamp text, stable device identity,
source provenance, selected channel units, values and individual quality codes.
Nulls and missing timestamps are blank values with distinct quality codes; zero
is numeric. Values with more than 15 significant digits or a failed decimal
round trip through Excel's numeric representation are exact text. Source text
is never a formula. Streaming generation keeps only 100 workbook rows in memory;
compressed temporary sheets are removed on close, including failed jobs.

The workbook is a normalized readings export. It does not establish TGK01 or
device-list workbook compatibility or approve new channel/period semantics.

### Background jobs tray

`GET /jobs` lists the currently implemented durable reading exports under
`readings.read`. Default `scope=mine` can be changed to `all`, consistently with
shared per-device operational job metadata. State filters, user/filter-bound
keyset pages and scope-wide active counts read persisted state. The workspace
header opens a nonmodal tray with CSV/XLSX progress, queued author/admin
cancellation and separately authorized artifact downloads. It refreshes authoritative reads after event hints while open;
the session-scoped reading-export SSE slice is implemented, with polling retained for recovery.

The same tray lists device registry exports through `GET /inventory-export-jobs`
with `inventory.read`. Only integration administrators can list other staff's
registry exports.

`GET /report-runs/jobs` pages through the signed-in user's manual and scheduled
TGK01 comparisons under `reports.run`. Only `scope=mine` is accepted. It
returns up to 100 runs per request, newest first, with 25 by default. The
cursor belongs to the owner and state filter. The active count covers all
their queued and running comparisons, even when filtering for partial results.
Reports and registry exports refresh by polling. A user can cancel an active
comparison and, with `reports.download`, download a retained complete or
partial ZIP. Opening the tray never starts a comparison. The reports page
still uses the latest 25 runs from `GET /report-runs`.

### Implemented session-scoped reading-export events

`GET /events?scope=mine|all` uses the existing secure session cookie and
`readings.read`. Transactional collection revisions become visible only after
job/artifact mutations commit. `jobs-changed` contains type, scope, decimal-string
revision, optional last changed job ID and resync flag. Coalescing means the ID
is a hint, not a list of every changed job. The SPA refetches the API after each
hint and on every reconnect; `Last-Event-ID` is not a replay cursor. Streams send
heartbeat comments, expire after sixty seconds and admit at most four connections
per session / 128 per app process. Current roles, disabled account, forced password
change, idle/absolute expiry and logout are rechecked before frames and at two-second
intervals. Guard reads do not extend idle expiry. Terminal `access-revoked` contains
only a reason code, closes the stream and refreshes the SPA's session. Polling and
bounded reconnect backoff handle missed events/outages. Reports, imports,
integration and conflict events are still pending. No source write or broader
read capability is enabled.

### Implemented grouped inventory search

The workspace header searches the local read model under `inventory.read`.
`GET /search` accepts 1–120 non-control characters and at most ten results per
group (default five). It returns active addresses, active reviewed UUTE bindings
whose source node/address/scheme are active, active devices and persisted structured
issues (including closed issues and historical source relations). Names, address
paths, serials/contracts and exact UUID/source IDs are searchable within their
corresponding groups. SQL wildcard characters are literal text; results have
stable title/UUID order for references and updated-time/UUID order for issues,
explicit per-group `hasMore`, timestamps and synthetic provenance. Issue results
include their INC number, bounded description and linked address/device context;
private command bodies and work-log text are not search payloads. The four bounded
queries share a read-only repeatable
snapshot and have individual three-second query timeouts. No external connector
is called. Unimported approvals and uncreated historical issue cells create no
search results. Issue `observedAt` carries application updatedAt and is labelled
«Изменено» in the SPA; it is not presented as a Vzljot observation.

The Russian result panel debounces input, aborts superseded/closed requests,
ignores late responses and provides retry/empty/truncated feedback. Ctrl/Command+K
focuses search; Tab/Enter activate results and Escape closes the panel and returns
focus. Device/UUTE/issue results open existing authoritative cards by UUID, including
reopening the same card. Address results open an address detail page with paged
active nodes, clearly distinguishing nodes from reviewed business UUTEs.


## Local account administration

`users.manage` protects `/administration/users` and all account/audit children.
`GET` lists filter by login/name with `q` up to 120 characters; user and audit
pages default to 25 and allow 1–100 rows. Their keyset cursors bind the filter
or target account respectively. The account projection excludes credentials
and contains roles, enabled/forced-change/lock state, version and active-session
count. Only administrator account events are exposed in its journal.

`POST /administration/users` creates an enabled staff account with an
administrator-supplied temporary password and one or more existing roles.
`PUT /administration/users/{id}` changes display name, roles and enabled state;
usernames are immutable. `POST` children `reset-password` and `revoke-sessions`
reset a temporary password or revoke all sessions. Existing-account mutations
require `expectedVersion`; all mutations require `reason` and a one-use,
session-bound reauthentication proof issued for action `users.manage`.
Conflicts return 409 and invalid fields/cursors return 422. Missing/expired,
wrong-session/action or consumed proofs return 403. CSRF and current authority
are checked independently.

Creation/reset enforce password rotation. Role/state changes, reset and explicit
revocation invalidate old cookies. An administrator cannot disable/demote/reset
their own account; self-session revocation is allowed. All account changes and
audit/outbox writes are transactional. The UI presents affected roles/state,
requires confirmation and clears password fields after every submission. A
version conflict requires reopening refreshed information. The separate account
journal displays before/after state and reasons only to administrators.


Registry column implementation: the [Sheet-style reference layout](workspace/registry-columns-2026-10-02.md)
fixes №/ЖЭС/РСО/address/UUTE identities, exposes retained ReferenceProfile/review
evidence in GET /uutes and persists UUTE-only collapsedGroups. Legacy identity
layout preferences normalize safely; operational/work groups and compatibility
XLSX await their modules and reviewed data.
