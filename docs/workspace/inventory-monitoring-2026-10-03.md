# Inventory health monitoring — 3 October 2026

The local operations monitor now checks broader inventory publication health in
addition to the pilot, services, backup and disk checks. This closes an observation
gap before governed FULL activation; it does not enable a publisher, scheduler,
ownership transfer, vendor write or UUTE import.

## Health contract

One PostgreSQL statement observes publication ownership and snapshot state at a
consistent local database snapshot. Every FULL owner requires a valid current
snapshot, including when pilot automatic refresh is disabled. Existing wider
snapshot state without a FULL owner also alerts. An inactive installation with
neither a FULL owner nor snapshot state does not claim an enabled integration.

The query returns only aggregate counts under these fixed reason codes:

| Code | Condition |
| --- | --- |
| INVENTORY_PUBLICATION_OWNER_CONFLICT | Wider state exists without a FULL owner |
| INVENTORY_NEVER_REFRESHED | FULL owner has no state or no successful publication |
| INVENTORY_OWNER_EPOCH_MISMATCH | Published state belongs to an obsolete ownership epoch |
| INVENTORY_CLOCK_INVALID | Attempt, success or completion is over 30 seconds in the future, or capture times are reversed |
| INVENTORY_REFRESH_FAILED | Current epoch records a refresh failure |
| INVENTORY_SNAPSHOT_INVALID | Successful state lacks a positive generation, valid hashes or matching capture/completion evidence |
| INVENTORY_REFRESH_STALE | Last successful publication is at least 180 seconds old |

Ownership and epoch checks precede success/error checks. A new attempt or retry
does not renew the last successful observation. Raw error text, installation IDs,
source payload and entity names are never selected. The Python parser rejects
unknown keys and invalid counts and reports a fixed invalid-status code. The
monitor uses the existing local PostgreSQL access; it does not connect to SQL Server.

Pilot monitoring now also warns at 180 seconds rather than 300. This is an early
operations threshold: the pilot's scheduled interval remains two minutes and the
application's existing freshness labels are unchanged. A one-minute cron cadence
plus two bounded 15-second subprocess probes leaves approximately 30 seconds of
headroom inside the five-minute target. The SQL statement timeout is five seconds.
This budget assumes a functioning host scheduler and excludes intentionally
deferred checks; it is not proof of remote alert delivery or host-wide recovery.

## Durable alerts and deferred checks

The monitor lock covers both collection and status writes, preventing overlapping
invocations from publishing an older observation after a newer one. Raised and
cleared transitions remain durable in the private status/event files and journal.

A held backup lock marks service/source checks deferred and preserves their
existing alerts. A database outage or failed/malformed probe also preserves the
alerts for checks that could not complete. Backup/disk checks still run. Deferred
checks without existing failures report DEFERRED, rather than OK. An alert clears
only after its check runs successfully and observes recovery. Restarts retain this
behavior through persisted status, not in-memory state.

## Verification and use

The complete gate passed 224 backend tests with zero skipped database suites, 130
discovery tests, 22 operations tests, 110 frontend tests and 12 Chromium scenarios,
plus PostgreSQL role, security-tool, verification and generated-contract checks.
Evidence: `artifacts/verification/20261002T214830Z-bigwork-verify-4edac0fffeec`.
The source bytes in the hash-checked temporary checkout match the committed tools.

The Linux-only drill applies the real V1–V12 SQL migrations to its own pinned
PostgreSQL container, with no network or published ports. It runs the same query
and durable transition writer against synthetic state. It checks missing/wrong
ownership, epoch changes, failed publication, incomplete evidence, future time,
backup deferral and an actual stop/start outage of its disposable database.
Its optional real-time mode measures a stalled successful snapshot despite new
attempt timestamps and a subsequent successful recovery, using almost the worst
phase of the one-minute cadence. It removes only its own container/volumes. It
never reads production rows, source credentials, Compose configuration or SQL Server.

Run on Linux from the project directory, choosing a new evidence directory:

```sh
python3 tools/operations/inventory_health_drill.py --realtime \
  --evidence-directory artifacts/operations/inventory-health-drill-UNIQUE
```

Evidence directories are private, immutable per run and contain a verification
report, transition journal, status and command log. Application image, schema and
source configuration need no change for this tools-only increment. The existing
once-per-minute cron entry picks up the published monitor.

## Remaining work

Governed production refresh scheduling, bounded retries and durable attempt/lease
metrics remain implementation work. Mapping/scope/date-projection acceptance and
rollback policy still gate FULL activation. The drill verifies local observation
and transition behavior; it does not prove live vendor-outage detection, wider
ingestion recovery, source reconciliation, representative load performance or
remote escalation. Those checks must follow the reviewed runtime implementation.
Phase 1 remains unaccepted, with zero wider production publications and zero UUTE
imports at this increment.

## Measured result and deployment

The real-time Linux drill passed: stale detection took **239.667 seconds**,
and recovery was observed in **60.221 seconds**. The failed-success period kept
receiving new attempt timestamps, demonstrating that retries cannot hide an old
snapshot. Both intervals are below five minutes. The result is synthetic local
publication evidence, not a live SQL Server or full production ingestion outage.

Source `a532d874bfbc953cd1ad964d89927f9321b06c9a` is installed on `homeserver-ts`.
The aggregate health SQL SHA-256 is
`18c0ba9476332235b3ab83f05eab2d6de3e0b05950b2cc2b87ecfd050864a264`.
The saved Linux release directory is `artifacts/operations/inventory-monitor-20261003/`,
with original monitor/test copies, a hash-checked source overlay, incremental Git
bundle, complete gate evidence and private fast/real-time drill reports. The
real-time report is `health-realtime-20261003/verification.json`. Both disposable
containers/volumes and the temporary Linux build checkout were removed.

The deployment check at 00:57:17 Moscow reports MONITOR_DEPLOYED_VERIFIED. The
one-minute cron invocation at 00:57:01 observed OK with no deferred checks or
failures. Live monitor/backup-hash and trusted HTTPS readiness checks passed.
The application was not restarted; its inventory-ownership image remains on V12,
PILOT epoch zero, 168 selected readings and one active device. Wider snapshot state
and UUTE bindings remain zero. Pilot refresh succeeded at 00:55:24 with no error,
and History UPDATE/DELETE remain denied. No runtime/source permission changed.
