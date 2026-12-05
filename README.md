# Vzljot Operations Platform

This repository contains the approved design documentation and the first
implementation increments for a Russian-first web application that unifies work
performed in Vzljot SP4, the `Текущее состояние УУТЭ` Google Sheet, and the
existing TGK01 report generator.

The current executable increment provides the Spring Boot modular foundation,
PostgreSQL/Flyway safety schema, database-backed local sessions, and the React
application shell. It also includes read-only address/UUTE and device
registries, cursor-paginated inventory APIs, and detail inspectors that keep
Vzljot `Address`, `Node`, `MeasureScheme`, `Equip`, and `NodeEquip` identities
explicit. The registry exposes exact ЖЭС/РСО/type and inclusive next-verification filters,
with known/unknown dates, saved-view restoration and matching filtered XLSX.
The UUTE reference workspace has a mandatory frozen identity block and saved
collapsible calculator/reference/node/scheme/provenance groups; operational
groups still depend on their modules.
The header's **Глобальный поиск** searches saved addresses, reviewed
UUTEs and devices, with stable-ID navigation, observation/provenance labels,
keyboard shortcuts and retry feedback. Issue search awaits the issue module.
External Vzljot and Google integrations remain disabled by default
pending the Phase 0 discovery and sign-off described in the delivery plan. No
live-system changes are performed.

The Phase 1 increments add the normalized readings API and a Russian
readings workspace with period/channel selection, charts, and paginated tables.
It also includes durable background CSV/XLSX export jobs, progress/cancellation,
authenticated downloads, SHA-256 integrity verification, and retention cleanup.
Open **Фоновые задания** (the clock button in the header) to inspect your
exports or all employees' exports without reopening device cards. The nonmodal
tray filters state, paginates and refreshes persisted progress automatically.
Queued cancellation requires author/admin export rights; downloads retain their
separate permission and file integrity/retention checks. The tray currently lists
reading exports only. Authenticated events invalidate the tray/panel's API reads;
reconnect always resyncs and polling remains a fallback. Streams recheck current
session/role state without extending idle expiry. Imports, reports, commands,
integration and conflict events remain pending.
The `dev` profile serves explicitly labelled synthetic readings for the two
fixture heat calculators. Production supports the documented allowlisted historical SPT940 pilot; broader
schema/channel discovery and approval remain open. See the
[implementation status and verification record](docs/12-implementation-status.md)
for delivered behavior and remaining work.

All inventory readers can open **Состояние интеграций** from the overview or
sidebar. It shows effective connector gates, snapshot age, and explicit
synthetic/mixed data labels. Configuration flags never imply a working live
connection. Administrative evidence and schema fingerprints remain restricted
to administrators. A separate administrator-only SQL connection probe is available;
wider live data adapters remain pending.
A [broader inventory snapshot foundation](docs/workspace/inventory-snapshots-2026-10-02.md)
is verified against fixtures, with atomic publication and retained attachment
history. Its coordinator/publisher are absent in production; native source
projection/consistency/local-conversion checks now have [native SQL Server
evidence](docs/discovery/native-inventory-mapping-2026-10-03.md). Mapping/scope review
and governed production ownership handoff/rollback remain required before activation. The [shared writer boundary and independent pilot
reading pointer](docs/workspace/inventory-ownership-2026-10-02.md) are implemented;
explicit handoff remains fixture-only. The [local operations monitor](docs/workspace/inventory-monitoring-2026-10-03.md)
now checks wider ownership/epoch and publication health, preserves alerts during
deferred checks, and passed a synthetic timed failure/recovery drill. The
[fixture refresh coordinator](docs/workspace/inventory-refresh-runtime-2026-10-03.md)
now retains attempt counters, leases and retry deadlines in PostgreSQL. The
[production diagnostic metrics](docs/workspace/inventory-diagnostics-2026-10-03.md)
read aggregate ownership/publication health and durable counters without capturing
source data. Production scheduling, a metrics collector and reviewed wider activation remain pending.

The supplied `VzljotSp` SQL Server DDL has now been reconciled with the design.
The documentation distinguishes Vzljot addresses, nodes, metering schemes,
equipment, and node-equipment attachments and records the verified archive and
TGK01 mappings.

Start with [the documentation index](docs/README.md).

## Repository layout

- `backend/` — Java 21 / Spring Boot API and workers.
- `frontend/` — React / TypeScript SPA built with Vite.
- `openapi/` — API source contract used to generate frontend types.
- `compose.dev.yml` — local PostgreSQL only; it does not connect to Vzljot.

## Deploy on Linux with Vzljot on Windows

See the [two-server deployment runbook](deploy/README.md) and
[role separation and recovery runbook](deploy/HARDENING.md). `compose.prod.yml`
runs the application, its own PostgreSQL database, and an HTTPS proxy on Linux.
The separate Microsoft JDBC connection reaches Windows SQL Server over a fixed
LAN TCP port with certificate validation. An administrator-only diagnostic checks
login and database identity. The optional [SPT940 pilot](deploy/PILOT.md) imports up to three selected devices
and a seven-day temperature snapshot for browsing and CSV export. It is disabled
by default; wider source mappings and live polling remain pending.

## Test the restored local SQL Server copy

For `vzljot-sql-local-20261020`, use the [local preview runbook](tools/local/README.md).
It runs the built application at http://127.0.0.1:8080 with a separate persistent
PostgreSQL database, validated read-only SQL Server access, the actual restored
inventory and three historical SPT940 reading snapshots. This is separate from
the synthetic development setup below.

## Run locally

Prerequisites are Java 21+, Maven 3.9+, Node 22+, npm, and Docker.

1. Start PostgreSQL: `docker compose -f compose.dev.yml up -d`.
2. Copy `.env.example` to `.env`, replace the bootstrap password, and export
   the values into your shell. The application never reads `.env` implicitly.
3. Start the API: `cd backend && mvn spring-boot:run -Dspring-boot.run.profiles=dev`.
4. In another shell, run `cd frontend && npm install && npm run dev`.
5. Open `http://127.0.0.1:5173` and sign in with the bootstrap account. The
   first login requires an immediate password change.

PostgreSQL 18 uses the volume mount at `/var/lib/postgresql`. If port 5432 is
already in use, set `POSTGRES_PORT` for Compose and use the same port in
`POSTGRES_URL` for the API. Existing databases from an older major version
require a reviewed upgrade or restore; changing a mount is not a database
upgrade.

The `dev` profile applies a repeatable, synthetic inventory fixture so the
registries can be exercised without production data. The fixture uses reserved
UUIDs, removes only its own rows before reinserting them, and intentionally
includes one device with two current `NodeEquip` attachments to verify that the
application preserves source ambiguity.

Both inventory registries provide previous/next navigation through 50-row
server pages. Search and filter changes reset to the first page. Failed loads
can be retried, and explicit record buttons open the detail inspectors.
The device **Размещение** filter includes **Одна привязка** and
**Конфликт размещения** to isolate single links and multiple active NodeEquip
links. **Привязан** still includes all devices with at least one link. These
filters identify records for review and do not modify source attachments.
Personal saved views retain applied search, filters, row density, optional column visibility, order, and widths separately for each
registry. Select a view and choose **Применить** to restore it; creating, renaming,
updating, and deleting views are available to inventory readers. Views are private
to their owner and protected against stale updates from another tab. Mark a view
**По умолчанию для этого реестра** to apply it when that registry opens. A delayed
default never replaces filters after you start interacting with the registry.
Checkboxes select up to 500 records across pages. The header checkbox affects
only the visible page; the selection review lists records from every selected
page and can reopen their cards. Selection survives detail/readings navigation
and clears on applied filter/view changes or leaving the registry. Open **Вид таблицы**
to choose compact (default) or comfortable rows and hide optional columns. Identity
and selection columns remain visible. Layout edits retain selection and pagination;
save a personal view to reuse them. Older views restore compact rows with all columns.
Use the arrow buttons to reorder optional columns and the width sliders (80–600 px)
to resize them. Identity columns keep their position and width before optional columns.
Hidden columns retain their order and width when shown again. Bulk inventory actions
and additional sort fields remain pending.
Both registries can now switch ascending/descending order: UUTEs by address,
devices by name. Sorting restarts pagination while preserving selected records.
Saved views retain the direction; older views default to ascending.

To inspect readings, open **Приборы**, choose **Тепловычислитель СПТ943** or
**Тепловычислитель ВКТ-7**, and select **Показания · график и таблица**. The
fixture covers the 31 days before API startup, ending at the previous hourly
boundary. Its gaps, nulls, zeros, and quality flags are intentional. It is
generated in memory and never stored as a PostgreSQL archive.

Users with `readings.export` can apply a period of up to 366 days and select
an export format and create the export. All pages of that period are included; the chart's 31-day limit
does not apply to the export. The device's export panel shows recent jobs and
downloads. CSV files retain source labels, units, timestamps, and quality flags.
XLSX uses the same durable job and authenticated artifact path. A global job center
remains future work.

**История** opens a paginated timeline of pilot device observations and your own
saved-view and export operations. Filter by object type, source, event, actor,
Moscow date interval, changed field and time precision; expand an event to compare
before/after values. Personal operations remain private to their actor, including
for administrators and after a saved view is deleted. Device observations show
detection time and the previous publication without inventing an exact Vzljot
change time or source actor. Source coverage remains limited to the pilot; issues,
Sheet events and guarded commands will enter the timeline when implemented.

`ARTIFACT_DIRECTORY` selects the writable artifact volume (`./artifacts` relative
to the backend working directory by default). Back it up with PostgreSQL.
`EXPORT_RETENTION_DAYS` defaults to 1826 days. Queued exports can be cancelled;
running single-device exports finish without mid-file cancellation. Interrupted
jobs fail after five minutes without a heartbeat and are never replayed blindly.

Full verification (macOS, Linux or WSL; Java 21+, Maven 3.9+, Node 22+, Python 3.9+ and Docker):

```sh
python3 tools/verification/verify.py
```

This is the release/CI gate. It creates its own PostgreSQL 18.6 container and
loopback application, runs every backend/database suite, discovery tests,
verification-gate tests, frontend lint/tests/build, an OpenAPI generated-type
comparison and Chromium authentication tests. Missing or skipped database suites
fail the gate. Browser scenarios use the repository synthetic inventory only
in the disposable verification database. It installs locked npm dependencies and the Playwright Chromium
runtime (including OS dependencies on Linux), so first execution needs network
access and may need the host's normal package-install privileges.

Each run uses random disposable credentials and cleans up its own application
process and container. Existing development databases/volumes are not used.
Reports and logs are retained under ignored `artifacts/verification/`; browser
failure traces can contain disposable test credentials, so treat diagnostics as
private. The GitHub Actions `Full verification` workflow invokes the same command
on pushes and pull requests and retains failure diagnostics for seven days.
Branch protection must be configured once a remote repository is available.

For quicker development feedback only:

```sh
(cd backend && mvn verify)
(cd frontend && npm run lint && npm test && npm run build)
python3 -m unittest discover -s tools/discovery -p 'test_*.py'
```

Run these commands from the repository root. The backend command without
`TEST_POSTGRES_URL` skips the database suites and is **not full verification**.
To target an explicitly selected disposable PostgreSQL database, set
`TEST_POSTGRES_URL`, `TEST_POSTGRES_USER` and `TEST_POSTGRES_PASSWORD`; database
suites create and remove unique schemas. The full gate supplies these automatically.

Authentication now commits failed-login counters/audit before returning a
rejection. Five failed passwords lock the account for 15 minutes; the fifth
attempt returns 401, subsequent attempts return 429 without extending the lock,
and expiry starts a new failure sequence. Successful login clears the counter.
A required password change is enforced by the API: the user may inspect the
session, change password or log out; other API requests return
`403 PASSWORD_CHANGE_REQUIRED`, including for administrators. Password changes
rotate the session and revoke every older session atomically.

The bootstrap administrator is created only when the database has no users and
`BOOTSTRAP_ADMIN_ENABLED=true`. Disable it after initial provisioning. Never
commit `.env`, credentials, production data, or generated artifacts.
