# Implementation status

Latest evidence: 2 October 2026 (live pilot; individual increments retain their
verification dates). See the [current readiness assessment](16-readiness-and-completion-plan.md).
This records implementation evidence, not
business acceptance or approval of any production integration.

## Authentication corrections and required verification

The two authentication defects identified in the 23 September assessment are
corrected. Login executes a separate transaction returning a success/rejection
outcome; rejection is raised only after committed failed-attempt/audit state.
A row lock serializes checks and counters for an existing account. The fifth
wrong password establishes the configured 15-minute lock and returns 401;
subsequent attempts return 429 without extending it. Expiry restarts the failure
sequence, and successful authentication clears it. Unknown/disabled/locked
attempts retain audit entries. Usernames are bounded to 120 characters and
request metadata is truncated to audit-column limits.

Password change now locks the account, updates its password, revokes previous
sessions, audits the change and creates the replacement session atomically;
it does not call the independently committed login flow. Unexpected database
failures roll back mutations, including session revocation and password changes.

The API authorization layer restricts forced-change sessions to session inspection,
password change and logout. All other API requests return
`403 PASSWORD_CHANGE_REQUIRED`, including administrator and reauthentication
requests. The SPA refreshes its authoritative session on that code and offers
logout from the password-change screen. OpenAPI and generated types include the
new response behavior and username bound. CSRF, Argon2 and session-cookie defaults
remain in place. No schema migration or integration enablement was introduced.

`python3 tools/verification/verify.py` is the required full gate. It provisions
an isolated PostgreSQL 18.6 container, runs every backend/database suite, discovery
and gate tests, frontend lint/tests/build, temporary-file OpenAPI type comparison
and real Chromium authentication tests. Required database suites may not be
absent, empty, failed or skipped. The GitHub Actions **verify** job invokes the
same command and is required on **main**, including for administrators. The first
[hosted run](https://github.com/anarchistische-ecke/arisha/actions/runs/47535952540)
passed with 542 backend tests and zero skips.
Lightweight `mvn verify` without `TEST_POSTGRES_URL` remains available but is not
accepted as full verification.

Measured verification on 24 September 2026: the full command passed with 78
backend tests and zero skips (including 41 PostgreSQL tests), 64 frontend tests,
84 discovery tests, 2 verification-gate tests and 3 Chromium browser tests.
Frontend lint/build and generated-contract comparison also passed. The runner
removed its disposable PostgreSQL container after completion. Local evidence is
retained in `artifacts/verification/20260924T072715Z-bigwork-verify-fd9162336498/`,
including `SUCCESS.txt`, stage logs and backend reports. The GitHub Actions
workflow is prepared locally; it has not been executed against a remote repository.

Regression coverage includes committed rejection audit, lock threshold/expiry,
concurrent failures, unexpected audit-write rollback, forced viewer/administrator
access, CSRF/roles, session rotation/revocation, idle/absolute expiry, disabled
accounts and the browser password-change/login/logout journey. These tests use
real PostgreSQL/session cookies, a controllable clock and concurrency latches.
Source-address throttling and compromised-password screening remain separate
work. Account-management UI/API were subsequently implemented; see the
1 October increment below.

## Phase 0 decision preparation

The [decision workspace](15-phase-0-decision-workspace.md) adds a separate DBA
export package, offline integrity/relationship/schema-drift checks, private
hash-bound owner review batches, a consolidated decision register and the selected
local Java generator's provenance/contract matrix. All 84 discovery tests pass.
The static DBA SQL and bounded queries for eleven archives passed read-only checks
on the retained isolated restore. Actual DBA-host ODBC authentication and fresh
production evidence remain unverified. No runtime adapter, mapping, integration
flag or source business data changed. Phase 0 remains open pending external
evidence and named acceptance decisions.

## Delivered foundation

- Spring Boot / PostgreSQL / Flyway application structure and local sessions.
- React application shell, login, forced first-login password change, logout.
- Read-only inventory APIs and UUTE/device registries with detail inspectors.
- Separate Address, Node, MeasureScheme, Equip, and NodeEquip identities.
- Development inventory fixture with deliberately ambiguous attachments.

## Readings increment

The API now exposes `GET /devices/{id}/reading-channels` and
`GET /devices/{id}/readings`, both requiring `readings.read`. OpenAPI remains
the source for frontend types.

- Queries use inclusive start, exclusive end, explicit-offset instants,
  allowlisted channels, `RAW_HOURLY`, and pages of 1–500 hourly slots.
- The interactive period is at most 31 days. Larger requests return HTTP 413,
  `READING_RANGE_REQUIRES_EXPORT`, and a `suggestedExport` query. The UI offers
  both a shorter chart period and a background CSV export for authorized users.
- Each row has a UTC timestamp and per-channel numeric value or explicit JSON
  null, plus `OK`, `NULL_VALUE`, `MISSING_TIMESTAMP`, or `DEVICE_FLAGGED`.
  Missing timestamps are explicit hourly slots, not numeric zero. Totals count
  slots, including missing ones. Flagged numeric values remain available.
- Cursors bind device, period, canonical channel set, resolution, and mapping
  version. Reusing a cursor after changing these parameters returns HTTP 422.
- Responses carry source kind, mapping version/table, source timestamp, units,
  interval, and warnings. Input errors return `application/problem+json`;
  method permission failures return HTTP 403 rather than HTTP 500.
- The Russian UI opens from the device inspector. Date inputs and labels use
  Moscow time regardless of browser timezone. Charts and tables show the same
  page; lines break at gaps, nulls, and flagged points. Each channel has its own
  labelled scale. Exact point values are available in the table and tooltips.
- Loading, empty, unsupported mapping, unavailable source, validation, and
  excessive-range states are handled. Superseded requests are cancelled and
  cannot replace newer results. Applying filters resets pagination.

## Background CSV export increment

Migration `V3__reading_export_jobs_and_artifacts.sql` adds persistent export jobs
and artifact metadata. Implemented endpoints:

- `POST /devices/{id}/reading-exports`: requires `readings.export`, CSRF, and an
  `Idempotency-Key`; returns HTTP 202 with the durable job. CSV is currently the
  only supported format, with a maximum 366-day range and explicit channels.
- `GET /devices/{id}/reading-exports`: latest 25 device jobs, newest first.
- `GET /jobs/{id}`: authoritative persisted state, progress, timestamps, source
  snapshot, query, sanitized failure, and completed artifact information.
- `POST /jobs/{id}/cancel`: creator or administrator can cancel a queued job;
  repeated cancellation is idempotent. Running single-device exports cannot be
  interrupted mid-file and return HTTP 409 if cancellation is requested.
- `GET /artifacts/{id}/download`: requires current `reports.download` permission,
  verifies retention, byte length and SHA-256, and streams a server-named
  attachment. Expired files return HTTP 410; missing/corrupt files return 503.

Application-service permission checks supplement the UI controls. User/role
state is checked again when queued work begins. All employees with reading
permission can inspect job metadata; users permitted to download artifacts can
download completed CSVs without export-creation permission.

Idempotency keys are scoped to the requesting user. Canonical request hashes
include the device, exact period, sorted/deduplicated channels, resolution, and
format. The same key and request return the same job, even after completion;
different parameters return `409 IDEMPOTENCY_KEY_REUSED`. PostgreSQL advisory
transaction locks serialize matching requests. A short claim transaction uses
an advisory lock and row locking; unique run tokens prevent stale workers from
updating or finalizing reclaimed/failed jobs. Stale running jobs fail after five
minutes without heartbeat and are not automatically rerun.

The worker reads at most 500 hourly slots per page and writes to a private
artifact directory. Final files are published with atomic rename, then artifact
metadata, final job state, and audit event commit together. If that database
commit has an uncertain result, the file is retained for reconciliation by
orphan cleanup rather than deleted immediately. Mapping-version changes after
queueing fail the job; no export silently switches to a different source.

CSV encoding is UTF-8 with BOM and CRLF. Headers include UTC and Moscow
timestamps, device identity, source kind/table/version/freshness, and selected
channel units. Each channel has separate value and quality columns. Null/missing
values are blank numerically, distinguished by their quality codes; actual
zeroes and flagged numeric values remain intact. Text cells use RFC 4180 quoting
and spreadsheet-formula neutralization. Synthetic provenance is included in
every data row; it is not presented as real Vzljot data.

The readings page includes applied-period export creation, job progress,
cancellation, download errors, file metadata, and retention state. Jobs are
polled every three seconds while active and every fifteen seconds otherwise.
Previously generated files remain accessible when current readings are
unavailable. The unused global job badge no longer asserts a false zero count.
XLSX, a global job center, and SSE job notifications are not implemented yet.

## Development source and production gate

`ReadingsProvider` is the boundary for a future reviewed Vzljot adapter.
`SyntheticReadingsProvider` is active only under `dev`. It accepts only the
reserved fixture installation UUID, its fingerprint and mapping version,
and these exact device UUID/external-ID pairs:

| Device UUID | Equip ID | Fixture label |
| --- | --- | --- |
| `50000000-0000-0000-0000-000000000001` | 1101 | СПТ943 |
| `50000000-0000-0000-0000-000000000003` | 1103 | ВКТ-7 |

These are UI test identities, **not verified vendor channel mappings**. The
source is named `synthetic.hourly`; its T1/T2/M1 values are generated in memory.
Its available window ends at API startup truncated to the hour and starts
31 days earlier. Within each UTC day, hour 03 is missing, M1 at 05 is null,
M1 at 07 is zero, and hour 09 has a synthetic quality flag. Outside the window,
requested hourly slots are marked missing. The startup boundary is part of the
mapping version so a changed fixture invalidates old cursors.

Without `dev`, `UnavailableReadingsProvider` returns HTTP 503 for existing
devices. Setting `VZLJOT_READ_ENABLED=true` does not bypass this gate. There is
no live archive connection, SQL selected by request input, PostgreSQL readings
copy, external mutation, or report-parity claim in this increment.

## Shared integration-health increment

`GET /integration-health` requires `inventory.read` and returns a sanitized
summary for every operational role. It exposes fixed connector/reason codes,
the response timestamp, and aggregate snapshot evidence. It does not expose
installation names, endpoints, credentials, schema fingerprints, or raw
capability evidence.

- Effective connector states distinguish `DISABLED` from `UNAVAILABLE`.
  Requested Vzljot/Sheet connections remain unavailable because live adapters
  are not implemented. Writes remain disabled even if the configuration record
  requests them. Historical capability rows cannot establish current health.
- Snapshot provenance is `EMPTY`, `SYNTHETIC`, `SNAPSHOT`, or `MIXED`. Synthetic
  records are identified by the reserved development installation UUID. The
  count covers active Address, Node, MeasureScheme, Equip, and NodeEquip rows;
  it is explicitly not a UUTE or device count.
- Freshness uses the oldest `observed_at` across those active records. More than
  600 seconds is stale; exactly 600 seconds is fresh. Future timestamps yield
  unknown freshness. Empty snapshots return explicit null timestamps. Source
  modification dates do not substitute for observation dates, and a recently
  observed row cannot hide older rows elsewhere in the snapshot.
- The overall state prioritizes an unavailable requested connector or unknown
  freshness, then stale snapshot, then disabled connectors. This baseline does
  not emit healthy states because no external connectivity is verified.
- The shell sidebar, overview, and inventory banners share a single polling
  hook. The accessible status page shows Moscow timestamps, provenance, reasons,
  and manual refresh. Requests time out after ten seconds; polling repeats
  thirty seconds after completion. Failed refreshes explicitly mark status
  unknown while retaining the last response. Retry/unmount aborts old requests,
  and late responses cannot overwrite newer state.
- The existing administrator endpoint retains its fields and adds installation
  version, mapping version, schema fingerprint, and historical discovery and
  successful connection timestamps. A synthetic installation never reports
  its fixture timestamp as a successful external connection. The admin UI
  distinguishes requested configuration from effective availability and exposes
  saved diagnostic evidence only to administrators.
- Overview placeholders no longer assert a missing snapshot, zero conflicts,
  or an empty audit log when those aggregates have not been implemented.

This is local evidence, not live monitoring: it performs no external probes,
does not record complete refresh attempts/failures, and does not establish
complete snapshot freshness. MSSQL pool/query metrics, Sheet lag/quota/conflicts,
queue/heartbeat metrics, and artifact-volume monitoring remain future work.
Production-size aggregate-query performance still needs measurement. No new
migration is required for this increment.

## Inventory navigation increment

The UUTE and device registries now expose the existing server-side cursor
pagination instead of stopping at the first 50 rows. Previous/next buttons show
the current page and disable unavailable navigation. Search or filter changes
reset the cursor history, including when returning to a previously used filter.
Only the submitted, trimmed search text changes the request.

List requests have loading, empty, failure, and retry states. Failed pages never
display rows from a previous request, and retry preserves the current cursor.
Requests time out after fifteen seconds. Superseded and unmounted requests are
aborted; late responses cannot overwrite the current filter or page.

Each row has an explicitly labelled record-opening button in addition to the
existing row interaction. Detail loads also support timeout, retry, cancellation,
and protection from late responses. Changing page or filters closes the detail
selection. Clicking the explicit button does not dispatch a duplicate request
through the row handler.

No backend contract or database migration changed. The existing ascending
address/name order remains in use; additional sorting,
and the richer spreadsheet-style grid remain pending. Pagination is over the
current read model, not an immutable snapshot of a concurrently changing registry.

## Personal saved-view increment

Implemented `GET /saved-views?resourceType=UUTES|DEVICES`, `POST /saved-views`,
`PUT /saved-views/{id}`, and `DELETE /saved-views/{id}?version=…` using the existing
V2 `saved_view` table. All require `inventory.read`; mutations also require CSRF.
Ownership comes only from the authenticated session. Another user's view is not
listed and returns the same 404 as an unknown view, including for administrators.

- Views retain applied search (`q`) and either UUTE `reviewState` or device
  `attached`. Unknown settings, cross-resource filters, invalid types, and
  unsupported values are rejected. `false` remains distinct from an absent filter.
  Cursors, permissions, source identities, and ownership cannot be saved as settings.
- Names are trimmed, limited to 200 characters, and case-insensitively unique
  per user/resource. Searches are limited to 300 characters. Each user may keep
  up to 50 views per registry. Resource type cannot change on update.
- Updates and deletion require the current version; stale requests return 409.
  User-row locks serialize quota/name checks and mutations. Domain changes,
  append-only before/after audit events, and outbox rows commit together. Outbox
  records contain owner/view IDs; future consumers must preserve this personal
  scope. This increment does not implement event delivery or shared views.
- The registry UI supports create, explicit apply, rename/update, delete, list
  refresh, and errors. Applying a view resets pagination even if its filters are
  identical to the current ones. Selecting a view does not apply it; automatic
  application is reserved for the configured default described below. Only submitted search text is saved; draft search
  input is not. Timeouts do not trigger automatic mutation retries: an uncertain
  outcome prompts a list refresh before trying again.

No migration was needed. Density and column ordering/resizing were added in later increments below; richer spreadsheet layouts remain pending.

## Default saved-view increment

The saved-view API now exposes `isDefault`, using V2's existing unique default
index. The optional mutation field creates a non-default view when omitted;
omission on update preserves the current flag. Explicit false removes the flag.
Deleting or unmarking a default does not nominate another view automatically.

Setting a new default clears the previous default only within the same owner and
registry. Both changes occur under the existing user-row lock, with domain,
before/after audit, and outbox writes in one transaction. Clearing the old default
increments its version and emits `SAVED_VIEW_DEFAULT_CLEARED`; an older tab cannot
subsequently overwrite it with its old version. Concurrent requests leave exactly
one default, with the last successfully serialized default request taking effect.
A failed replacement restores the original flag, version, and event history.

Both registries offer a default checkbox and label default entries in the view
selector. The default is applied once on initial successful loading, only if the
user has not interacted with the registry or started editing a view name. Clicks,
keystrokes, and draft input changes suppress a late default response. Manual list
refresh and save-triggered refresh never reapply it. Explicit apply remains
available. After saving a default, the list reloads to obtain the displaced
default's new version. Opening the registry anew allows its default to apply again.
No new migration, live integration, or external mutation is involved.

## Inventory multi-select increment

Both registries now support labelled row checkboxes and an indeterminate
page-header checkbox. The header affects only the currently loaded page; it
never implies selection of all matching server records. Stable application IDs
identify selections across pages, independently of display names and source IDs.

- Selection survives paging, failed page loads, inspector opening/closing, and
  a device's readings screen. Counts distinguish all selected records from
  those on the current page. It clears on applied search/filter changes,
  explicit saved-view application (even with unchanged filters), or leaving the
  registry. Editing an unsubmitted search does not clear it.
- A review panel lists selected records across pages, supports individual removal
  and clear-all, and opens each record through the existing detail API. Captured
  labels are explicitly described as selection-time labels, not current source
  evidence. Selection is transient frontend state; it is not stored in views or
  sent to a bulk API.
- At most 500 records may be selected. Individual additions stop at the limit;
  page selection is disabled if the whole remaining page would exceed it, so it
  never silently selects a partial page. Deselecting remains available.
- Native checkbox keyboard behavior is retained; Space on a focused row toggles
  selection without opening its inspector or scrolling the page. Repeated
  keydown events are ignored. Enter retains the existing inspector action.
- Browser review caught and corrected an inherited first-column width rule and
  a default-view checkbox width, keeping the checkbox column compact.

No backend contract or migration changed. Permission-checked bulk exports,
bulk verification, and external mutations are not introduced by this selection
baseline. They remain separate documented workflows.

## Saved-view density and column visibility increment

Both registries now provide **Вид таблицы** controls for compact (default) or
comfortable row spacing and optional column visibility. Layout changes preserve
selection, loaded records, filters, and pagination without fetching again. Reset
restores compact rows with all columns; saving or updating a personal view retains
its layout, and applying a view restores it together with its filters. Existing
views without layout settings restore the defaults.

The API accepts `density` (`COMPACT`/`COMFORTABLE`) and `hiddenColumns` through
the existing versioned, owner-scoped saved-view workflow. UUTE optional columns
are ordinal, ЖЭС, РСО, device count, and review state. Device optional columns are
serial, type/modification, placement, next verification, and attachment count.
The backend rejects unknown, duplicate, wrong-resource, non-string, and protected
column identifiers. Address/UUTE identity, Node and MeasureScheme columns,
device identity, and selection cannot be hidden. Device identity now stays sticky
when scrolling horizontally, like the UUTE address. No migration is required.

Verification includes database layout round trips and rejection without mutation,
frontend save/apply payloads, defaults for older views, matching empty-state column
spans, reset behavior, and selection retention in both registries. This increment
was verified with automated suites and the production build; no new browser
visual review was performed. Column order and widths were added in the following increment; richer spreadsheet layouts remain pending.

## Saved-view column ordering and width increment

Both registries now reorder optional columns using keyboard-accessible arrow
buttons and resize them through native width sliders (80–600 pixels). Selection
and identity columns stay in a fixed leading group; in the UUTE registry this
places address, Node, and MeasureScheme before ordinal and other optional fields.
The address/device identity column remains sticky during horizontal scrolling.
Widths are applied through a fixed table layout and column definitions shared by
headers and body cells; content wraps within the chosen width.

`columnOrder` stores each resource's five optional column IDs exactly once, or an
empty list for default order. `columnWidths` maps optional IDs to integer pixel
widths. The server rejects partial/duplicate/cross-resource orders, protected
columns, non-integers, and out-of-range widths. Omitted/null fields use defaults;
existing saved views remain compatible and no migration is needed. Hidden columns
retain their order and width; reset clears all personal layout settings. Edits do
not reload data or clear selections. Saved views retain the existing private,
versioned audit/outbox workflow.

Verification covers database and HTTP width round trips, API validation, saved-view
payloads/restoration, matching headers/body cells after reorder, actual column width
styles, hide/show retention, reset, and selection preservation in both registries.
Automated suites, lint, and the production build passed. No new browser visual
review was performed. Drag handles and resizing protected identity columns are not
part of this increment.

## Verification evidence

On 21–22 September 2026:

- `cd backend && TEST_POSTGRES_URL=jdbc:postgresql://127.0.0.1:55439/vzljot_operations mvn verify`:
  58 tests passed, including 25 PostgreSQL integration tests using disposable
  schemas. Tests cover value/quality
  distinctions, time boundaries, 31-day limit and export suggestion, channel
  validation, deterministic pagination, mismatched cursors, fixture identity
  gates, unavailable sources, authentication, permissions, JSON nulls, and
  structured HTTP input errors. Export coverage includes a 40-day/960-row CSV,
  concurrent idempotent requests and worker claims, request conflicts,
  cancellation ownership and state boundaries, stale-worker recovery, source
  changes, permission revocation, storage failure, retained hashes, CSV quoting
  and formula handling, path/symlink rejection, integrity checks, retention,
  service authorization, CSRF, and HTTP download headers. Without the test
  database environment variable, the 25 integration tests are skipped. Health
  coverage includes access control and diagnostic redaction, synthetic/mixed/
  empty snapshots, active-row filtering, freshness boundaries and clock skew,
  and enabled flags that cannot bypass unimplemented adapters or write gates.
  Saved-view tests cover private CRUD, optimistic conflicts, concurrent duplicate
  names, quotas, validation, permission/CSRF enforcement, and rollback of both
  the domain row and audit event when the outbox insert fails.
  Default-view coverage includes owner/registry isolation, displaced-view
  versions/events, legacy omission semantics, explicit removal and deletion,
  concurrent default requests, and complete rollback of failed replacement.
- `cd frontend && npm run lint && npm test && npm run build`: lint and build
  passed; 55 tests passed. Tests cover Moscow conversion, graph segmentation,
  value rendering, query/filter/pagination behavior, request cancellation,
  unavailable-source retry, excessive-range handling, retry-key reuse after an
  uncertain creation response, job polling, creator-only cancellation,
  viewer downloads, expired files, download errors, and the download helper's
  Blob/filename/error behavior. Health tests cover viewer navigation without
  requesting administrative evidence, polling and failure recovery, request
  timeouts, cancellation and late responses, and mixed/stale provenance labels.
  Eight inventory navigation tests cover both registries, cursor encoding,
  first/last page controls, filter resets and returning to old filters, trimmed
  search and superseded responses, retrying the same failed page, cancelling and
  reopening details, request timeouts, and unmount cancellation. Six saved-view
  tests cover explicit apply, preservation of false filters, create/update version
  handling, conflicts, deletion, list failure/cancellation, and resetting an
  unchanged filter from page two to page one.
  Six additional default-view tests cover initial application and delayed-response
  protection in both registries, no reapplication on refresh, and reloading the
  displaced view's version before its next update. Default-view validation used
  the automated backend/frontend suites, lint, and production build.
  Eight selection tests cover both registries, indeterminate/page-only controls,
  cross-page retention, detail/readings navigation, keyboard behavior, filter/view
  resets, page failures, clear-all, and the atomic 500-record limit. This
  frontend-only increment reran the full frontend suite, lint, and production
  build; the backend counts above are from the preceding default-view increment.
- Multi-select browser verification against the disposable development fixture
  confirmed four checked device rows, the visible/total count, row highlighting,
  and the expanded selection review. The preview was stopped and its temporary
  database and browser tab removed afterward.
- Saved-view browser verification against a disposable PostgreSQL instance
  exercised create, apply, rename/update, and delete. Applying a saved search
  restored the matching device list; database checks confirmed its settings,
  incremented version, and audit events. The temporary preview and database
  were removed after verification.
- Integration-health browser checks against a separate disposable PostgreSQL
  instance verified overview/sidebar navigation, synthetic provenance and Moscow
  timestamps, manual refresh, and the transition to stale in both page and
  sidebar after one observation was aged beyond ten minutes. Administrative
  diagnostics displayed the fixture fingerprint and mapping while correctly
  showing no confirmed external connection. The preview and test database were
  stopped and removed after verification.
- A separate local PostgreSQL 18.6 container applied all three existing
  migrations from an empty database for the readings increment; a subsequent
  fresh export test instance successfully applied V1, V2, V3, and the development
  fixture. HTTP smoke checks passed for login,
  first-password rotation, four-device inventory, 744 distinct paginated hourly
  slots, all four quality states, zero preservation, invalid inputs,
  unsupported devices, range errors, and logout. Export HTTP checks verified
  a completed 40-day job, identical replay, all 960 CSV rows, source and quality
  values, matching downloaded SHA-256, and conflicting-key rejection.
- Browser inspection against that instance verified device-to-readings
  navigation, the synthetic-source banner, Moscow period controls, chart gaps,
  flagged points, units, and the accessible readings table. Export browser
  inspection verified creation, queued status, automatic completion, persisted
  job display, and download controls. Although the in-app browser's download
  event observer timed out, the actual CSV was saved in Downloads. That saved
  file was inspected: all 168 hourly rows were present, synthetic provenance
  was retained, and its SHA-256 matched the artifact record. The disposable
  downloaded test file was removed after verification.
- The existing development Compose mount was corrected for PostgreSQL 18
  (`/var/lib/postgresql`); startup and migration execution were verified.

No production data, MSSQL, Google Sheets, or report-generator outputs were used.

## Operating and rollback notes

Run the application using the root README. Use the `dev` profile only with a
development database. Restarting the API regenerates the in-memory readings
window. A stale cursor can be recovered by reloading the page and selecting
the period again. Inspect the response problem code/correlation ID and source
metadata when diagnosing failures.

CSV exports require a persistent writable `ARTIFACT_DIRECTORY`, backed up with
PostgreSQL. `EXPORT_RETENTION_DAYS` defaults to 1826. Hourly maintenance removes
expired retained bytes while keeping metadata/hashes, and removes temporary or
unreferenced final files older than 24 hours. Do not expose the artifact
directory directly through the web server. Application logs carry job IDs and
sanitized result codes; Micrometer records `vzljot.reading.exports` counts and
`vzljot.reading.export.duration` by outcome.

To pause export processing while retaining queued jobs, set
`app.exports.worker-enabled=false` and restart; existing files can still be
downloaded. Re-enable to resume queued jobs. Stale running jobs become failed
when the worker resumes. After a failure, inspect the error code and source
snapshot, correct the cause, then create a new job with a new idempotency key.
Reusing the old key intentionally retrieves the old result.

For rollback, back up PostgreSQL and the artifact volume, pause processing,
and deploy a compatible API/SPA pair. V3 is additive; preserve its tables,
audit records, and files rather than dropping them. Validate migration-version
compatibility before deploying an older application. Old versions do not
provide export downloads. Production still uses the unavailable readings
provider until a reviewed live adapter is implemented. Preserve the PostgreSQL
18 mount correction. Do not delete or repurpose existing database volumes to
resolve a port or version mismatch.

## Phase 0 discovery evidence pass

The [discovery dossier](13-phase-0-discovery.md) records available evidence and
remaining collection packages. The public reference generator was pinned to
`6ae07434a7e3eba1d82e02f6745fd67a4c9d0d72` and inspected without execution;
source hashes are retained. Differences from the documented SQL procedure include
encoding, ordering and supported templates, requiring golden-output decisions.
An offline original-DDL hash/encoding/size verifier was added and its four unit
tests passed. The original DDL is absent from this workspace, workbook retrieval
failed through the web tool, and live access, production fixtures, restore evidence,
golden outputs and owner sign-offs remain outstanding. No live capabilities were
enabled and this pass does not complete Phase 0.

## Isolated backup discovery

The user-supplied August 2026 SQL Server backup has been hashed, verified, restored
in an isolated network-disabled container and set read-only. Full CHECKDB passed.
Counts and selected relationship/archive checks are recorded in the
[restore evidence](discovery/backup-restore-2026-09-22.md). The restored copy is
retained stopped for further discovery. Current production state and business
mappings remain unverified; no live integration or write capability was enabled.

## Single-destination attachment rule

Owner clarification on 22 September 2026 establishes at most one current node
attachment per device. Multiple Vzljot links are unwanted stale attachments. The
registry now labels such placement as a conflict instead of presenting one
address as authoritative; its inspector explains the anomaly and retains every
source link. Product, domain, integration, workflow and acceptance documents now
require reassignment to replace all prior links with exactly the selected
destination, preserving dependent schemes and other devices' links. Existing
destination links must not be duplicated. Unsafe dependency cases must block.

This change corrects the UI and future command contract; it does not implement
Vzljot writes or clean up the restored/source database. Existing snapshots and
history continue to retain all observed links. The 34 multi-attached devices in
the backup are remediation candidates, not automatic deletion targets.

## Archive mapping and workbook reconciliation discovery

The [mapping/reconciliation evidence](discovery/mapping-and-reconciliation-2026-09-22.md)
records six archive profiles (505 channel columns, 414 with usable catalogue unit
labels), exact GUID resolution for 18 dynamic scheme archives, and the conflicting
time conventions observed in TV7. Moscow timezone is owner-confirmed; quality decoding is deferred by the owner
and interval semantics remain unapproved. A sanitized structural test fixture preserves identities as aliases,
relationships, anomalies, nulls, zeroes and time offsets without retaining actual
floating measurements or original names/serials.

The complete workbook export was retrieved and hashed. A read-only dry run across
1,060 rows found 408 primary-data rows: 182 provisional matches, 163 ambiguities,
55 unmatched and 8 duplicate rows; 652 blank/helper-only rows were excluded. All
populated primary cells are accounted for by the field catalogue. The September
workbook is newer than the August backup; no matches were approved or imported.
Twelve discovery tests pass. The application runtime and integration flags remain
unchanged; private review evidence is retained under ignored artifacts storage.

## TV7 transitions and reconciliation review

[Follow-up evidence](discovery/tv7-and-exceptions-2026-09-22.md) confirms that all
eight sampled TV7 devices switch timestamp conventions within their histories.
Thirty sanitized transition pairs now protect against false gap detection based
on SourceTime alone; interval mapping remains unapproved. A private, searchable
HTML review groups the 226 unresolved workbook rows, including 32 hyphen-only type
differences and 10 model/circuit-specific differences, without promoting matches.
All 18 discovery tests pass; runtime mappings and external data remain unchanged.

## Complete device-hourly discovery coverage

The [expanded coverage pass](discovery/expanded-hourly-coverage-2026-09-23.md)
profiles all eleven device Present_Hour families in the restored schema: 830
channel columns, 691 usable catalogue unit labels, and full-table timestamp/count
evidence. Sanitized fixtures now cover 16 devices and 144 archive rows. A reusable
metadata-only publisher excludes private identities/values and preserves missing
metadata without granting approval. All 21 discovery tests pass. This completes
hourly structural profiling, not interval/quality approval or a live adapter.

## Per-device hourly continuity

The [continuity scan](discovery/hourly-continuity-2026-09-23.md) accounts for every
adjacent row in 296 device/table histories across all eleven hourly families.
Six candidate gaps affect four TSRV devices; 30 TV7 source-time switches retain
hourly Time continuity. A separate sanitized 36-pair fixture and aggregate report
preserve this distinction. Ninety devices of observed types have no archive rows;
this is inventory context, not inferred data loss or support approval. All 26
discovery tests pass. Channel-value completeness and numerical parity remain open,
along with the previously documented interval and workbook binding reviews.

## Channel value coverage

The [full channel occupancy scan](discovery/channel-value-coverage-2026-09-23.md)
counts stored null, zero and non-zero values across all 830 hourly archive columns,
with per-device counts retained privately. There are 155 entirely null columns,
464 partly null and 211 without nulls. Public aggregates contain no original
identities or readings. All 31 discovery tests pass. These counts establish
occupancy only; channel applicability, numerical parity, interval interpretation
and workbook identity reviews remain open. Status decoding remains deferred.

## Reference report template reconciliation

The [offline template audit](discovery/report-template-audit-2026-09-23.md) builds
16 supported plans from hash-verified pure classes in the pinned Java reference.
All 196 column-backed output positions exist in the restored schema; ten TV7
positions refer to entirely null channels. Two TSRV-024M scheme combinations stay
unsupported. Literal placeholders, source channels and date/hour slots remain
separate. All 36 discovery tests pass. This establishes structural evidence only;
trusted report bytes and approved device/scheme bindings are still needed for
numerical and format parity. No generator entry point or database was invoked.

## Report comparison tooling

The [report comparator](discovery/report-comparison-2026-09-23.md) now checks
individual TGK01 reference/candidate files for exact names/bytes, encoding/BOM,
line endings, headers, unit rows, row presence/order and cell differences. It
preserves blank/dash/zero distinctions and separates decimal spelling from value
changes. Invalid or duplicate-key reports cannot pass; matching files never approve
a baseline automatically. All 46 discovery tests pass using synthetic reports.
Trusted reference outputs remain necessary to establish actual report parity.

## Whole-run report reconciliation

The [run comparator](discovery/report-run-comparison-2026-09-23.md) now reconciles
complete report directories against declared filenames/schemes and run context.
It detects missing reports even when absent from both sides, unexpected outputs,
case-only renames and invalid items without skipping other comparisons. File and
manifest hashes are retained. All 53 discovery tests pass with synthetic reports.
Actual parity and provenance still require trusted generator runs; no baseline is
automatically approved by matching files.

## Workbook binding checks

The [reconciliation recheck](discovery/workbook-binding-checks-2026-09-23.md)
now flags duplicate workbook serials even when absent from the backup, retains
all duplicate row/attachment/scheme evidence, and requires the scheme's explicit
attachment to agree with the candidate device. Missing node/address evidence stays
ambiguous. The read-only recheck leaves 182 provisional matches and 226 unresolved
rows unchanged; all remain unapproved. All 58 discovery tests pass. The private
exception page includes attachment links and duplicate row references.

## Device placement conflict filters

The device registry now filters separately for exactly one active attachment and
multiple active attachments (placement conflicts). The API exposes attachmentState
UNATTACHED/SINGLE/MULTIPLE, with the same predicate applied to rows and totals.
Inactive links are excluded. Existing attached=true/false requests and saved
views remain compatible; mixing the two filter forms or using an unknown state
returns 422. Saved views preserve the new filter, and filter changes reset page
and selection. No attachment is changed or chosen as authoritative.

Verification: all 63 backend tests pass, including 29 PostgreSQL integration tests;
all 57 frontend tests, lint and production build pass. New tests exercise filter
partitions, pagination/search totals, inactive links, API validation, saved-view
validation, UI selection reset and legacy view restoration. PostgreSQL checks ran
against a disposable PostgreSQL 18.6 container with isolated test schemas. The
existing development volume could not start with the configured image layout and
was left unchanged. Live-source mappings and writes remain disabled.

## Registry ordering and cursor scope

UUTE/address and device/name registry ordering now supports ascending and descending
directions. Server pagination uses matching UUID tie-breakers, and new cursors are
bound to registry and direction. Mismatched cursors and unknown directions return
422; legacy unscoped ascending cursors remain accepted for ascending navigation.
The UI resets to page one on order changes while retaining selected identities.
Personal views persist direction, and older views restore ascending defaults.
The separate address-list endpoint still supports ascending order only.

All 69 backend tests pass, including 32 PostgreSQL integration tests. Tests cover
complete forward/reverse traversal, equal-name/address tie-breakers, cursor scope,
legacy cursor compatibility and saved-view validation. All 61 frontend tests,
lint and production build pass, including page-two sort changes, retained selection
and saved/default ordering. Verification used a disposable PostgreSQL 18.6 database;
no live Vzljot connection or data mutation was introduced.

## Next work in delivery order

1. Complete Phase 0 evidence: live capability/schema discovery, reviewed UUTE
   bindings, archive time/channel/unit/status semantics, sanitized fixtures,
   and owner sign-off.
2. Complete Phase 1: live snapshot ingestion and diff detection, reviewed live
   readings adapter, XLSX/device/inventory exports, live integration-health evidence,
   bulk inventory actions, and production-size performance tests.
3. Implement Phase 2 operational profiles, dictionaries, issues, immutable
   history, and reviewed Sheet baseline/import/conflict workflows.
4. Proceed to guarded Vzljot edits and TGK01/bulk utilities only through their
   documented capability and compatibility gates.

Phase 1 as a whole is not complete; synthetic verification cannot satisfy its
MSSQL reconciliation or production acceptance criteria.

## Read-only SPT940 pilot — 27 September 2026

Implemented an opt-in vertical slice for 1–3 explicit device IDs and up to seven
hour-aligned days: SQL Server 2012-compatible inventory/archive projections,
current t1/t2 unit/type checks, deterministic device/address/node/attachment IDs,
atomic PostgreSQL snapshot publication, snapshot readings with original Moscow
SourceTime labels, chart/table display and durable CSV export. Multiple source
attachments are preserved; business UUTE bindings are not inferred. Numeric
quality is UNKNOWN until vendor flags are decoded. Null, zero and missing rows
remain distinct. No SQL Server writes or procedures run.

Administrator UI supports a bounded SPT940 candidate list and explicit refresh.
Configuration alone does not imply a populated pilot. Failed refresh preserves
the old snapshot and records an unavailable state; old snapshots remain readable
with age warnings. Source changes invalidate cursors/queued exports rather than
mixing generations. Pilot capture is disabled by default and independently scoped.

Full verification passed: 97 backend tests with no skipped database suites,
67 frontend tests, discovery tests, lint/build, API contract comparison and three
browser tests (including disabled-pilot controls and connection-failure feedback).
Regression coverage includes duplicate/off-hour timestamps, unit mismatch,
atomic rollback, multi-attachment preservation, repeated refresh, snapshot changes,
CSRF/role enforcement, and pilot CSV generation/download. Test source rows are
synthetic; this is not live numerical acceptance.

The operator applied the explicit [column grants](../deploy/sql/pilot-read-grants.sql).
Live acceptance on 28 September 2026 selected Equip 413, Ивановская 34,
СПТ940 serial 2161, for 10 June 00:00 through 17 June 00:00 Moscow (end exclusive).
All 168 timestamps and 336 t1/t2 values matched exactly between a bounded direct
SQL reference query, the API (five pages), and the CSV download. Chromium login,
device card, two charts, 168 table rows and export download passed. Repeated
capture retained one immutable snapshot and 168 rows; an app recreation retained
both readings and the existing artifact with the same SHA-256. These are historical
June measurements, not evidence of current device collection. The inventory warning
now accurately says automatic refresh is disabled; manual pilot refresh is available.

See the [pilot runbook](../deploy/PILOT.md). Production Phase 0 acceptance remains
open: this narrow raw-value reconciliation does not approve interval-boundary
semantics, vendor quality flags, business UUTE bindings or vendor report parity.

Failure/recovery acceptance also passed: disabling only the app SQL connector
made refresh return 503 and integration status UNAVAILABLE, while cached readings
and the previously generated CSV remained accessible and unchanged. Restoring the
connector and refreshing returned PILOT status with 168 rows. Windows SQL Server
was never stopped. The temporary application validation account is now disabled,
its roles removed and sessions revoked; temporary credential files were deleted.
Audit records and export ownership remain intact.

## Shared reading export jobs tray — 1 October 2026

The header now opens a nonmodal tray for durable reading exports across devices.
Persisted own/all job pages support state filters, active counts, polling,
progress, author/admin queued cancellation and separately authorized downloads.
Keyset cursors bind the user and filters. Device labels are current references;
job parameters and provenance remain the stored snapshot. The same job card
and permission presentation are used in the device export panel. No SSE or
import/report/command job adapters are included.

The full gate passed 129 backend tests without skips, 84 frontend tests and five
Chromium scenarios, plus role/discovery/operations/contract checks. The release
is deployed on the homeserver and V8/readiness/unchanged pilot/audit boundaries
were checked. After connectivity returned, the saved new-image encrypted restore
report was confirmed PASS with job pages/logout checks and all existing HTTPS,
History, metrics and XLSX paths; its disposable resources/plaintext were removed.
An independent pilot alert was traced to certificate-directory permissions
changed during archive staging; traversal was restored without changing source
access or trust-store bytes. Phase 1 acceptance remains open. See the [deployment record](../deploy/homeserver.md) and
[current readiness plan](16-readiness-and-completion-plan.md).

## Authenticated reading-export events — 1 October 2026

Session-cookie SSE now supplies scoped refetch hints for committed reading-export
job, progress and artifact changes. Reconnect starts with resync; polling remains
available. Streams recheck current session, role, disabled-account and password
change restrictions without extending idle sessions, and close on revocation.
The browser refreshes its session and returns to login after another tab logs out.
Transactional revisions suppress rolled-back hints; lifetime, reconnect backoff
and connection limits bound resource use. Broader module events remain open.

The full gate passed 142 backend tests without skips, 89 frontend tests and six
Chromium scenarios, plus role/discovery/operations/contract checks. Commit
`7f3f0f6` is deployed as `job-events-20261001`; V9 and trusted readiness passed.
The new-image encrypted restore passed scoped SSE resync, committed job hints,
authoritative refetch, logout closure and reconnect denial through CA-validated
HTTPS, alongside History, job pages, metrics and all XLSX checks. Automatic pilot
refresh and the local monitor are healthy. See the [deployment record](../deploy/homeserver.md)
and [current readiness plan](16-readiness-and-completion-plan.md).

## Grouped inventory search — 1 October 2026

The header searches active saved addresses, reviewed UUTEs and active devices,
with grouped bounded results, stable identity navigation and observation/synthetic
labels. Search uses local PostgreSQL only, read-only repeatable snapshot queries,
three-second query limits and `inventory.read`. Literal wildcard characters,
inactive references and ambiguous bindings are handled explicitly. Ctrl/Command+K,
Tab/Enter, Escape, retry and superseded-request cancellation are available.
Address details include bounded node pages without inventing business UUTEs.
Device/UUTE cards can be reopened after closing the same result.

The full gate passed 149 backend tests without skips, 94 frontend tests and seven
Chromium scenarios, plus role/discovery/operations/contract checks. Browser tests
now seed the synthetic inventory only in their disposable database. A search
option in the HTTPS restore drill verifies canonical device/address identities,
query bounds, input validation and logout denial. Wider inventory grants, binding
imports, issue search, representative load and Phase 1 acceptance remain open.

Search commit `f0468e2` is deployed on the homeserver as
`global-search-20261001`. Production readiness, V9, unchanged pilot counts,
certificate readability and runtime audit grants passed; automatic refresh and
monitoring are healthy. Its new-image encrypted restore passed trusted-HTTPS
search and canonical device/address reconciliation, input validation and logout
denial, together with all prior History/job/SSE/metric/XLSX workflows and artifact
hashes. Temporary restore resources/plaintext were removed. See the
[deployment record](../deploy/homeserver.md).


## Administrator account management — 1 October 2026

Local staff accounts now have an administrator UI and API for creation,
display-name/role changes, enabling/disabling, temporary-password reset and
revoking all sessions. Lists and per-account audit use bounded keyset pages;
usernames remain immutable. `users.manage` is enforced at controller and service,
and mutation authority is rechecked against the current session/account under
transactional locks. Account administration is serialized to prevent mutual
administrator disable/demotion races. Self-disable, self-role changes and
self-reset are rejected; self-session revocation is allowed and ends the session.

Every mutation requires an explicit reason and a fresh five-minute,
session/action-bound `users.manage` reauthentication proof. Proof consumption,
account/version changes, session revocation, append-only History and outbox
publication commit together; a publication failure rolls all of them back.
Role/state changes revoke old sessions, as do reset and explicit revocation.
Creation/reset force password change before ordinary API access. Reset also
clears account lockout counters. Stale versions require refreshed information.
Responses, audit and request debug strings exclude passwords/proofs/session tokens.
The admin-only journal is separate from the shared operational History reader.

No migration beyond V9 or SQL Server access expansion is needed. The full gate
passed 159 backend tests without skips, 99 frontend tests and eight Chromium
scenarios, plus PostgreSQL role, discovery, operations, verification and contract
checks. Browser coverage performs the staff lifecycle with real cookies in a
separate context, confirms viewer denial and verifies audit/credential omission.
Evidence: `artifacts/verification/20261001T191243Z-bigwork-verify-ed0b4330ef86`.
The isolated encrypted restore now supports `--users` for the same lifecycle
through CA-validated HTTPS; deployment/recovery results are recorded in the
[deployment record](../deploy/homeserver.md).

Source-address authentication throttling, offline compromised-password rejection
and their remaining acceptance evidence are still open. This increment completes
the account-administration portion of work package 1, not the whole authentication
baseline or Phase 1. The
[current source-account recheck](discovery/application-permissions-2026-09-30.md#recheck--1-october-2026)
still matches the narrow 25-column pilot grant; read-only investigation is
authorized, while any application grant expansion needs the DBA rights decision.

The account-management increment is deployed on `homeserver-ts` as
`user-admin-20261001`. Its fresh Linux encrypted backup passed an isolated
CA-validated HTTPS restore with `--users`, exercising the complete temporary
staff lifecycle, old-cookie revocation, viewer denial and administrator audit
pages. Search, History, jobs/SSE, metrics and all XLSX paths also passed. Production
readiness, automatic pilot refresh and the local monitor are healthy. No staff
test account was created in production. Schema remains V9 and source grants
and UUTE import state are unchanged.


## Registry keyboard navigation and retained workspace — 2 October 2026

The shared Address/UUTE and Device tables support cell arrows, Page Up/Down within
the loaded page, Home/End, Enter detail opening and single-toggle Space selection.
Native modal details contain focus, initially focus their close button and close
with Escape/backdrop. Selection, primary identity and header remain visible while
scrolling. Returning from detail or readings preserves the cell, scroll, filters,
sort, layout, cursor page and selected records without a registry request.
The retained registry also avoids reapplying a saved-view default on return.
See the [interaction record](workspace/registry-navigation-2026-10-02.md).

Deployed `registry-navigation-20261002` from source `1b111d9` on `homeserver-ts`.
The final full gate passed 176 backend tests with no skips, 104 frontend tests and
10 Chromium scenarios. Evidence:
`artifacts/verification/20261002T003426Z-bigwork-verify-f5ea1e71e01f`.
All deployed frontend hashes match the browser-tested build. A fresh encrypted
backup passed exact-image trusted-HTTPS recovery of auth/account policy, exports,
search, History and jobs; cleanup and production monitor/readiness passed.
Production is V10 with the same narrow 168-reading/one-device pilot and zero
runtime UUTE bindings. The source read grants and authentication implementations
mentioned as open in earlier dated entries have since been completed; the
[current plan](16-readiness-and-completion-plan.md) records the remaining
acceptance and source-semantic gates. Full compatibility groups/reference/date
filters and broader atomic inventory ingestion remain open; Phase 1 is not
accepted by this workspace increment.


## Broader inventory snapshot foundation — 2 October 2026

The [snapshot contract](workspace/inventory-snapshots-2026-10-02.md) now has an
immutable bounded projection, a fixed allowlisted SQL Server adapter and an atomic
PostgreSQL publisher for addresses, nodes, devices, attachments and metering
schemes. Publication preserves inactive identities and recreated attachment
history, uses stable UUIDs and canonical content hashes, and commits source
observations/outbox/attachment intervals with the snapshot pointer. Failed or
superseded captures retain the last good snapshot. Raw local timestamps and
unknown actors/edit times remain explicit.

The SQL adapter requires existing database SNAPSHOT isolation and a reviewed
projection fingerprint; native SQL Server 2012 evidence and production semantic
approval are still pending. Publisher/coordinator/state beans exist only with
`verification & !production`, require a synthetic installation, reject the pilot
scope and expose no HTTP route or scheduler. Existing read flags cannot activate
this engine. V11 adds payloads and independent snapshot state and changes pair
uniqueness to current attachments so retired IDs can remain in history.

Verification passed the full gate with 201 backend tests, 104 frontend tests and
10 Chromium scenarios, then a final backend-only hardening check with 204 tests,
zero skips and the PostgreSQL role boundary again. Frontend/OpenAPI sources were
unchanged. Evidence: `artifacts/verification/20261002T012029Z-bigwork-verify-5f509ac6c253`
and `artifacts/verification/20261002T012407Z-inventory-final-backend`.

Next: remaining reference/date filters and reviewed Sheet-compatible column
groups, then native source mapping/consistency evidence and shared writer ownership
with the pilot before production health/scheduling and broader ingestion. UUTE
content review/import, wider reading semantics, measured detection/performance and
Phase 1 acceptance remain open.

Deployed `inventory-foundation-20261002` from source `097ad89` on `homeserver-ts`.
Production is V11, healthy with the same 168-reading/one-device pilot, zero UUTE
bindings and zero broader snapshot publications. Audit UPDATE/DELETE remain
denied. Predeployment recovery passed against the preceding image; a new encrypted
point passed exact-image trusted-HTTPS recovery of accounts/password/source limits,
exports, search, History, jobs/SSE and metrics. Temporary restore resources and
plaintext were removed; seven encrypted Linux-only backups remain. The release is
`DEPLOYED_VERIFIED`; see the [deployment and recovery record](../deploy/homeserver.md#inventory-snapshot-foundation-release--2-october-2026).


## Registry reference and verification filters — 2 October 2026

The [filter contract](workspace/registry-filters-2026-10-02.md) exposes exact
case-insensitive ЖЭС/РСО and device type, inclusive next-verification date bounds,
and known/unknown dates. Draft reference/date changes apply together; changed
filters reset cursor paging/selection. Reset clears filters and selection and
returns to page one while preserving layout/sort. Saved views retain applied
filters, restore controls/requests together and clear new fields for older views.
Filtered XLSX uses the same date/reference/placement predicates as list/count/pages.
Invalid dates/ranges/states and unknown dates mixed with bounds return 422.

The final full gate passed 210 backend tests with zero skips, 108 frontend tests
and 11 Chromium scenarios, plus roles, discovery, operations, security-builder,
verification and generated-contract checks. Evidence:
`artifacts/verification/20261002T101310Z-bigwork-verify-1d626c8244ee`.
Browser coverage includes a real date-filtered saved-view restore/download and
ЖЭС/РСО filtering; visual review corrected filter-row alignment. No schema change,
source read expansion or new UUTE mapping approval is part of this increment.

Next: extend the list's reviewed reference projection and implement the full
Sheet-compatible frozen identity block/collapsible groups. Operational groups
remain tied to their modules. Native source consistency/mapping evidence and
shared pilot writer ownership still gate broader live ingestion; Phase 1 remains
unaccepted.


Source `23389ca` is deployed as `vzljot-operations:registry-filters-20261002`.
The running image is healthy and its frontend hashes match the browser-tested
build. Fresh predeployment and exact-image postdeployment encrypted recovery
both passed trusted-HTTPS account/password/source-limit, exports, search,
History, jobs/SSE and metrics workflows; three artifacts verified in each drill.
The monitor is OK, temporary restore resources/plaintext were removed and seven
Linux-only encrypted backups remain. The release is `DEPLOYED_VERIFIED` at
10:26:26 UTC; see the [deployment and recovery record](../deploy/homeserver.md#registry-filter-release--2-october-2026).


## Sheet-style registry reference columns — 2 October 2026

The [column contract](workspace/registry-columns-2026-10-02.md) completes the
mandatory selection/№/ЖЭС/РСО/canonical address/UUTE block and available
read-only calculator, reference, node/scheme and provenance groups. Group controls
retain selection, filter/sort/cursor and the underlying page without a request.
Saved views retain groups and optional-column order/width/visibility; legacy
ordinal/ЖЭС/РСО layout settings normalize to the mandatory identity block.
Desktop identity stays visible during horizontal scrolling; headers remain
sticky during vertical scrolling.
Narrow panes retain every identity field but unfreeze all except selection so
right-hand fields remain reachable; the toolbar wraps rather than clipping.

The list projects the retained reference profile and review evidence in its
existing bounded query, without per-row detail or live source requests. Canonical
addresses remain separate from aliases; missing addresses show «Адрес не указан».
Leading zeroes and ambiguous calculator strings remain raw; no device match or
metering principle is inferred. No migration, source grant or UUTE import changed.
Operational/communication/access/work groups and compatibility XLSX remain open.

Source `1156611` passed the full gate: 212 backend tests with zero skips, 110
frontend tests and 12 Chromium scenarios, plus PostgreSQL role, discovery,
operations, security-builder, verification and generated-contract checks.
Evidence: `artifacts/verification/20261002T133628Z-bigwork-verify-2a0236791766`.
An identical hash-checked temporary checkout avoided the Mac build-directory
clean stall. Browser checks cover real group/saved-view persistence, a synthetic
50-row full frozen boundary, keyboard scrolling/selection/detail return and a
640-pixel window with reachable fields and toolbar dropdowns. Desktop and narrow
screenshots were inspected; the final gate includes the toolbar correction.

Next: harden pilot/wider-inventory writer coexistence and activation/health gates
against fixtures, then review native SQL Server isolation/projection/date/time
semantics before enabling broader inventory refresh. Operational profiles/issues
supply the remaining column groups; Phase 1 remains unaccepted.


The source is deployed as `vzljot-operations:registry-columns-20261002`; its
running image is healthy and all frontend hashes match the tested build.
Fresh predeployment and exact-image postdeployment encrypted recovery passed
trusted-HTTPS account/password/source-limit, search, History, jobs/SSE, metrics
and XLSX workflows. Three artifacts verified per drill; temporary restore resources
and plaintext were removed. Seven Linux-only encrypted backups remain. The monitor
is OK, pilot refresh continues without errors and broader ingestion remains disabled.
The release is `DEPLOYED_VERIFIED` at 13:48:27 UTC; see the
[deployment/recovery record](../deploy/homeserver.md#sheet-style-registry-column-release--2-october-2026).


## Inventory writer ownership and pilot reading pointer — 2 October 2026

The [ownership contract](workspace/inventory-ownership-2026-10-02.md) implements
one durable inventory owner/epoch per installation, shared transaction locking,
obsolete-capture fencing and a pilot reading pointer independent of full inventory
metadata. With FULL ownership, pilot refresh validates current device identities
and publishes readings without rewriting topology/native payloads/History/intervals.
Explicit one-way handoff and health/staleness inspection exist only for labelled
disposable fixtures with integrations.manage; production plus verification cannot
activate them. V12 preserves the exact legacy reading selection and refuses an
unexpected mixed legacy writer state. Production keeps PILOT ownership.

The next source work is native SQL Server 2012 projection/type/isolation evidence
and date/time/capture-scope review, followed by governed production handoff/rollback,
health/metrics/scheduling/retries and measured five-minute outage detection.
Operational/work modules, remaining registry groups, compatibility XLSX and reviewed
UUTE import remain open. This increment does not activate wider ingestion or accept
Phase 1. The full gate passed 224 backend tests with zero skips, 110 frontend tests and
12 Chromium scenarios, plus PostgreSQL role, discovery, operations, security-builder,
verification and generated-contract checks. Evidence:
`artifacts/verification/20261002T204503Z-bigwork-verify-457a694d5964`.
A hash-checked temporary checkout avoided the Mac build-directory clean stall.
The first backend run exposed unchanged installation mapping metadata in full
publication; its correction is included in the final successful gate.
Source `c5d1e6f` is deployed as `vzljot-operations:inventory-ownership-20261002`.
The release is DEPLOYED_VERIFIED at 21:03:51 UTC (3 October, 00:03 Moscow).
Fresh predeployment and exact-image postdeployment encrypted recovery passed;
a separately labelled previous-image compatibility exercise passed against V12
without changing the original backup/database. Three artifacts verified per drill.
The saved image is healthy, frontend hashes match the tested build, trusted HTTPS
and monitor/backup-hash checks pass, and temporary restore resources/plaintext are
removed. Seven encrypted Linux-only backups remain. Production retains PILOT
ownership at epoch zero, 168 readings, one active device, zero UUTE bindings and
zero broader snapshots; pilot refresh succeeded after cutover with no error.
History UPDATE/DELETE remain denied. See the
[deployment/recovery record](../deploy/homeserver.md#inventory-writer-ownership-release--2-october-2026).
Previous-image compatibility is limited to the present PILOT-owned deployment;
older pilot-only versions must not run after any future FULL ownership transfer.


## Native inventory mapping evidence — 3 October 2026

The [native review record](discovery/native-inventory-mapping-2026-10-03.md)
now provides SQL Server 2012/JDBC evidence for the exact deployed five-projection
inventory-topology-v1 mapping. Existing SNAPSHOT isolation is ON; all 29 expected
JDBC types matched. A read-only transaction validated 40 addresses, 386 nodes,
2,247 devices, 2,269 attachments and 385 schemes in about 0.287 seconds. No wider
PostgreSQL publication, source write, database-option change or new grant occurred.

A separate bounded transaction compared all four local datetime fields to SQL
ISO text. Every non-null value matched, nulls were preserved and all current
values were midnight. This establishes conversion fidelity, not stored timezone,
future date-only values or business verification semantics. The scope preserves
12 unattached devices, 34 devices with multiple attachments and 414 without a
modification; no UUTE binding is inferred. Original rows and credentials remain
Linux-only; only technical aggregates/hashes are in this documentation.

Next is governed production activation/handoff and durable health/metrics/retries,
with mapping/scope/date projection and rollback-policy review retained. Detection
under outages and representative performance still need measured production
criteria. Wider ingestion remains disabled; the running V12 pilot image is unchanged.
Phase 1 remains unaccepted. Full-gate and operational verification is recorded below.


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


## Ownership-aware local inventory monitoring — 3 October 2026

The [monitoring contract](workspace/inventory-monitoring-2026-10-03.md) adds a
read-only aggregate check of every FULL owner and wider snapshot state, including
missing/wrong ownership, obsolete epochs, failed/never-published snapshots, invalid
capture evidence and staleness despite newer attempts. Pilot and wider snapshot
operations warnings now use a 180-second success-age threshold to leave room for
the one-minute cadence and bounded probes inside the five-minute target. Deferred
backup/database checks retain existing alerts; they cannot claim recovery. Probe
collection and durable transition writes share one monitor lock. Source rows and
free-form errors are not selected.

The full gate passed 224 backend tests with zero skips, 130 discovery, 22 operations,
110 frontend and 12 Chromium checks plus every supporting stage. Evidence:
`artifacts/verification/20261002T214830Z-bigwork-verify-4edac0fffeec`. The Linux-only
drill exercises the exact query with actual V1–V12 migrations and synthetic state,
including a disposable PostgreSQL outage. This tools-only change enables no wider
source ingestion and changes no app image/schema. Next are governed runtime
scheduling/retries/attempt metrics, scope/date/rollback review and measured live
source outage/recovery and reconciliation. Phase 1 remains unaccepted.

The Linux real-time synthetic drill detected stale publication in 239.667 seconds
and recovery in 60.221 seconds at one-minute cadence, both below five minutes;
new attempts did not conceal the old success. This does not prove a live vendor
outage or full production ingestion recovery. Source `a532d87` is installed on
`homeserver-ts`; MONITOR_DEPLOYED_VERIFIED at 00:57:17 Moscow. Scheduled monitor
checks, live backup hash and trusted HTTPS readiness passed. The app was not
restarted and remains V12/PILOT epoch zero with 168 readings, one active device,
zero wider states/UUTE bindings and denied History UPDATE/DELETE. Private Linux
release/drill evidence is under `artifacts/operations/inventory-monitor-20261003/`.
Both disposable drill containers/volumes and the temporary Linux checkout were
removed. Existing encrypted image/schema recovery evidence remains applicable.
