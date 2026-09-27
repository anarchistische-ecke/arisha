# System architecture

## 1. Architectural style

The platform is a modular monolith: one React SPA and one Spring Boot process,
backed by PostgreSQL and connected to Vzljot/MSSQL and Google Sheets.

The monolith is divided into domain modules with explicit public interfaces.
Modules may call another module’s public application service or publish an
in-process domain event. They must not read another module’s tables directly.

This structure provides:

- one deployment and one operational runbook;
- local transactions for application-owned data;
- a single audit model and security boundary;
- clear extraction points if scale later justifies a separate service;
- no distributed-service complexity at the current workload.

## 2. Runtime view

```mermaid
flowchart TB
    subgraph Client["Employee workstation"]
        Browser["Browser"]
    end

    subgraph VM["Internal Linux VM"]
        Proxy["TLS reverse proxy"]
        App["Spring Boot application"]
        SPA["React static assets"]
        PG["PostgreSQL"]
        Files["Report artifact volume"]
        Backup["Backup job"]
    end

    subgraph Vz["Existing Vzljot environment"]
        VApi["Supported Vzljot API"]
        MSSQL["Microsoft SQL Server"]
        Desktop["Vzljot desktop client"]
    end

    subgraph Google["Google Workspace"]
        Sheet["UUTE workbook"]
        Script["Bound Apps Script"]
    end

    Browser -->|HTTPS| Proxy
    Proxy --> SPA
    Proxy -->|/api| App
    App --> PG
    App --> Files
    App -->|API-first mutations| VApi
    App -->|read queries and approved write gaps| MSSQL
    Desktop --> MSSQL
    App -->|Sheets API| Sheet
    Script --> Sheet
    Backup --> PG
    Backup --> Files
```

The reverse proxy serves the SPA and forwards `/api` to Spring Boot. The
application is the only component allowed to access PostgreSQL, MSSQL, Sheets,
or artifact storage from a user request.

## 3. Backend modules

| Module | Responsibility | Owns PostgreSQL data |
| --- | --- | --- |
| Identity and access | Accounts, roles, sessions, password lifecycle, permission checks | Users, role grants, sessions, login audit |
| Inventory | Address/node/metering-scheme/device/attachment read model, reviewed UUTE bindings, search, saved views | Vzljot snapshots, snapshot hashes, UUTE bindings, saved views |
| Readings | Normalized live archive queries and reading exports | Export job metadata and short cache metadata only |
| Operations | UUTE operational profile and controlled dictionaries | Operational profiles and dictionary values |
| Issues | Structured issue lifecycle, comments, assignments, material fields | Issues, comments, transitions |
| History | Append-only events and entity timelines | Change events and event payloads |
| Device changes | Previews, idempotent commands, verification, reconciliation | Change commands and attachment intervals |
| Reporting | Report profiles, schedules, jobs, generator compatibility, artifacts | Profiles, schedules, runs, items, artifacts |
| Sheet bridge | Baseline import, event consumption, projection, reconciliation, conflict resolution | Bindings, checkpoints, events, conflicts |
| Vzljot integration | Capability registry, API adapter, MSSQL read/write adapters | Capability and schema fingerprint records |
| Administration | Health summaries, integration controls, dictionaries, retention actions | Settings and administrative audit |

### 3.1 Module dependency rules

- Identity may be used by every module.
- History exposes an append-only event writer and timeline reader.
- Inventory exposes distinct stable references for Vzljot addresses, nodes,
  metering schemes, equipment, and `NodeEquip` attachments. Operations and
  Issues reference a reviewed application UUTE binding and never infer one from
  a display name.
- Device Changes depends on Inventory, History, and the Vzljot integration
  interface.
- Reporting and Readings depend on the Vzljot read interface, not its SQL
  implementation.
- Sheet Bridge calls Operations and Issues as an external command source; it
  never writes their tables.
- Vzljot adapters do not contain UI, role, or workflow decisions.
- No module imports a concrete adapter from another module. Spring wiring
  selects adapters at startup according to discovered capabilities.

## 4. Frontend structure

The SPA is divided by user-facing capability rather than backend table:

- shell and navigation;
- authentication and account;
- inventory;
- addresses, nodes, and UUTEs/metering schemes;
- devices and readings;
- operational workflow and issues;
- history;
- reports and exports;
- administration and integration health.

Shared frontend layers provide:

- generated OpenAPI client;
- authenticated request/session handling;
- query caching and invalidation;
- table/filter primitives;
- date/time and Russian localization;
- permissions and route guards;
- problem-details rendering;
- background-job progress through server-sent events.

The browser never contains MSSQL, Google, report-storage, or other integration
credentials.

## 5. Data ownership and freshness

| Information | Authoritative source | PostgreSQL representation | Normal freshness |
| --- | --- | --- | --- |
| Address hierarchy | Vzljot | Search/read-model snapshot | Five minutes |
| Node identity | Vzljot `Node` | Search/read-model snapshot | Five minutes |
| Metering-scheme identity | Vzljot `MeasureScheme` | Search/read-model snapshot | Five minutes |
| UUTE mapping | Reviewed application binding to node/scheme | Authoritative binding | Immediate |
| Device identity/configuration | Vzljot | Search/read-model snapshot | Five minutes; immediate after SPA write |
| Current device attachment | Vzljot `NodeEquip` | Current relation snapshots plus historical intervals | Five minutes; immediate after SPA write |
| Readings | Vzljot MSSQL | No durable copy | Live query; result cache up to 60 seconds |
| Operational profile | PostgreSQL | Authoritative row | Immediate |
| Issues | PostgreSQL | Authoritative rows | Immediate |
| Audit history | PostgreSQL | Authoritative append-only events | Immediate or next external poll |
| Sheet cells | Mixed by field ownership | Binding/projection plus sync events | One to two minutes |
| Report definition/run | PostgreSQL | Authoritative | Immediate |
| Report file | Artifact volume | Metadata and hash | Immediate after generation |

Every response using a snapshot includes `sourceUpdatedAt`. Detail screens show
a stale banner when the snapshot is older than ten minutes or the last refresh
failed.

## 6. Consistency model

### 6.1 PostgreSQL transactions

Application-owned mutations are committed atomically with:

- the domain row update;
- its version increment;
- the immutable change event;
- an outbox record for follow-up projection or integration work.

Outbox dispatch is at-least-once. Consumers are idempotent by event UUID.

### 6.2 Cross-database Vzljot changes

PostgreSQL and Vzljot cannot participate in one reliable distributed
transaction. Device edits use a recoverable command:

```mermaid
sequenceDiagram
    participant UI as SPA
    participant API as Device Change module
    participant PG as PostgreSQL
    participant VZ as Vzljot gateway

    UI->>API: request preview
    API->>VZ: read current state
    VZ-->>API: state and fingerprint
    API-->>UI: before/after preview
    UI->>API: execute with expected fingerprint and idempotency key
    API->>PG: create PENDING command
    API->>VZ: re-read and compare
    API->>VZ: mutate in one supported operation/transaction
    API->>VZ: verify result
    API->>PG: record event and SUCCEEDED result
    API-->>UI: verified result
```

If the process stops after the external mutation, the reconciliation worker
compares current Vzljot state with the command’s before and intended-after
snapshots:

- intended state present: mark succeeded and create the missing event;
- original state present: mark failed/retryable;
- neither state present: mark `NEEDS_REVIEW` and prevent automatic replay.

Commands in `NEEDS_REVIEW` require an Administrator. The system never assumes
that an unconfirmed retry is safe.

### 6.3 Optimistic concurrency

Every mutable application resource has an integer `version`. APIs require
`expectedVersion`; stale requests return HTTP `409` with the current
representation and conflicting fields.

Vzljot-backed edits additionally use a fingerprint made from the specific
allowlisted source values being edited. Unrelated reading arrivals do not
invalidate the fingerprint.

### 6.4 External Vzljot changes

The Inventory scheduler first reads changed-object hints from
`SystemDataEvent`, then polls the affected allowlisted records and periodically
performs a complete reconciliation. A five-minute canonical snapshot comparison
remains the authority because `SystemDataEvent` stores only the latest marker
per table/object and is not history. A confirmed difference creates:

- updated current snapshot;
- `VZLJOT_DESKTOP` change event;
- `POLLING_DETECTED` precision;
- `observedAfter` equal to the prior successful poll time;
- `observedAt` equal to the detecting poll time;
- unknown actor.

If several fields differ, one event contains the coherent record-level diff.
`NodeEquip` changes also close/open attachment intervals using observation
precision. The marker’s `SYSDATETIME()` value is retained as source evidence
but is not treated as UTC or an exact human-action time without live server
timezone and session attribution evidence.

## 7. Background jobs

The first deployment runs one application instance. Scheduled work uses
PostgreSQL advisory locks so a future second instance cannot duplicate jobs.

Job types:

- Vzljot reference synchronization;
- Vzljot external-difference detection;
- Sheet event consumption;
- Sheet full reconciliation;
- report generation;
- report schedule expansion;
- reading/device exports;
- bulk verification preview and execution;
- interrupted-command reconciliation;
- artifact retention;
- health and backup verification.

Common states are `QUEUED`, `RUNNING`, `SUCCEEDED`, `PARTIAL`, `FAILED`, and
`CANCELLED`. Jobs persist progress, heartbeat, requesting user, parameters,
result summary, and sanitized failure details.

Only queued jobs may be cancelled immediately. A running report/export may stop
at the next device boundary; a running Vzljot mutation cannot be cancelled
between its external write and verification.

## 8. Reading query architecture

`ReadingsProvider` accepts:

- source identity: external equipment ID or external metering-scheme ID;
- discovered device family or scheme GUID;
- requested channels;
- inclusive start and exclusive end instants;
- resolution (`RAW_HOURLY` or supported aggregate);
- page/limit or export sink.

It returns normalized series plus:

- source table/mapping version;
- source freshness;
- units;
- quality flags;
- query warnings.

Concrete mappings are allowlisted per recognized Vzljot schema fingerprint.
Table or column names never come directly from request parameters.

Device archive tables are keyed by `(EquipId, TimeStamp)`; dynamic scheme
archives are keyed by `(MeasureSchemeId, TimeStamp)`. `Table_CurVal_Params`
uses a separate current-value key. The complete structural inventory is in the
[Vzljot MSSQL schema reference](09-vzljot-mssql-schema.md).

Interactive requests have statement timeouts and row limits. Requests exceeding
the interactive threshold become export jobs. A short in-memory cache uses
device, period, channels, and mapping version as its key and expires within 60
seconds.

## 9. Report artifact architecture

Report files are written to a run-specific temporary directory on the artifact
volume. After all device items finish:

1. calculate SHA-256 for every output;
2. write a manifest with profile version, parameters, source device IDs, item
   outcomes, and hashes;
3. create the ZIP archive;
4. atomically move final artifacts into the retained directory;
5. commit artifact metadata and final run state.

Temporary files from an interrupted run are removed by a retention job after 24
hours. Downloads are streamed through the authenticated backend; the artifact
volume is not directly exposed by the reverse proxy.

## 10. Availability and degraded modes

| Failure | User-visible behavior | Mutations |
| --- | --- | --- |
| MSSQL/Vzljot unavailable | Cached inventory with stale banner; readings/reports unavailable | Vzljot edits disabled |
| Vzljot schema unrecognized | Reads limited to capabilities verified safe | All Vzljot writes disabled |
| PostgreSQL unavailable | Service returns unavailable | None |
| Google API unavailable | SPA remains authoritative; sync lag warning | SPA operational edits allowed and queued for Sheet projection |
| Apps Script event missing | Full reconciliation later discovers value difference | Conflict rules still apply |
| Artifact volume unavailable | Existing metadata visible; downloads/generation fail | No report output finalized |
| Background worker stalled | Health warning and stale job heartbeat | Interactive PostgreSQL operations continue |

Sheet projection retries are safe because each write includes record ID and
version. Vzljot mutations are not placed in an offline queue.

## 11. Performance targets

At twice the measured production dataset and 25 concurrent users:

- inventory and detail API p95 at or below two seconds;
- 31-day reading view p95 at or below five seconds;
- normal filter changes show cached/previous content while loading;
- Sheet changes normally consumed within two minutes;
- external Vzljot changes detected within five minutes;
- background report/export work does not exhaust the interactive JDBC pool.

Use separate bounded connection pools for interactive MSSQL reads, report reads,
and restricted writes.
