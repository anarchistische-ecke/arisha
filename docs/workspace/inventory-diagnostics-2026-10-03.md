# Production inventory diagnostics — 3 October 2026

Production now registers read-only Micrometer inventory diagnostics independently
of the fixture-only source writer. Access uses the existing authenticated Actuator
boundary: `integrations.manage`, completed password rotation and a live session.
Viewer/anonymous access is denied and logout revokes it. Public health probes and
the pilot refresh path remain independent.

## Collection contract

Metric access collects a single local PostgreSQL aggregate with a five-second
statement timeout and a read-only transaction. Concurrent metric reads share a
five-second cache measured with a monotonic clock. Registration/discovery does
not query the database; there is no background capture or new scheduler. Database
connection acquisition still follows the application's existing pool settings;
the statement timeout is not an end-to-end request-time guarantee.

Only aggregate counts and maximum snapshot age leave the database. No installation
ID/code, attempt token, device/source data, stored error text or credentials are
selected. All tags are fixed `state` or `outcome` values. The query covers every
FULL owner and any installation with wider snapshot state. A PILOT installation
without wider state contributes no monitored scope.

Ownership, epoch, never-published, clock, failure, invalid-evidence, stale and fresh
classification follows the local monitor's order. Staleness begins at 180 seconds
since successful publication. New attempts cannot hide an old success. Additional
aggregates expose missing runtime evidence, runtime epoch/clock mismatch, current
leases and expired leases. Diagnostics never recover a lease or repair state.

| Metric | Meaning |
| --- | --- |
| `vzljot.inventory.diagnostics.available` | 1 after successful aggregate collection, 0 after failure |
| `vzljot.inventory.monitored`, `full.owners` | Required wider scope and FULL owner counts |
| `vzljot.inventory.health{state}` | Mutually exclusive publication health counts |
| `vzljot.inventory.runtime.missing`, `runtime.epoch.mismatch`, `runtime.clock.invalid` | Absent or incompatible current attempt evidence |
| `vzljot.inventory.leased`, `lease.expired` | Current-epoch active and abandoned lease counts |
| `vzljot.inventory.consecutive.failures` | Maximum current-epoch failure streak |
| `vzljot.inventory.attempts{outcome}` | Summed durable started/succeeded/failed/expired/superseded counts in monitored scope |
| `vzljot.inventory.snapshot.age` | Maximum success age in seconds for FULL-owned current-epoch snapshots; unknown if none |

Durable counters are gauges of PostgreSQL values rather than process-lifetime
counters; they survive restart. Removing an installation or monitoring scope can
reduce a total. An unavailable query clears cached domain values to NaN and sets
availability to zero. It does not return old healthy values or fabricate zero
failures. Missing success evidence and future/obsolete success times give unknown
age. The cache expires five seconds after collection completes. Values reflect
the query's observation time; collection/connection latency adds to their age.

## Verification and deployment

The full gate exercises actual PostgreSQL aggregation, stale publication despite
new attempts, lease expiration, durable counters after reader reconstruction,
missing scope/evidence, ownership/epoch conflict, invalid hashes/future times and
permission/logout boundaries. Unit checks cover cache sharing, failure clearing
and recovery. Production plus verification registers diagnostics while all wider
fixture writers remain absent.

The optional encrypted restore flag `--inventory-metrics` requires `--metrics`.
It verifies trusted-HTTPS aggregates against disposable FULL fixture state, checks
stale and failed publication and counters across an actual restored application
restart, removes the fixture and verifies logout denial. It refuses a backup with
existing monitored FULL scope rather than assuming a safe fixture target. It never
changes production rows, source settings or the original encrypted backup.

Release and recovery identities are recorded in the readiness plan and deployment
record. V13 adds attempt storage but activates no writer. Wider ingestion remains
disabled until mapping/scope/date projection and production handoff/rollback are
reviewed. A metrics collector, remote escalation, the governed runtime driver,
representative reconciliation/load and live five-minute outage/recovery evidence
remain open. Phase 1 remains unaccepted.

## Subsequent audited control coverage

The [5 October activation diagnostics](activation-diagnostics-2026-10-05.md) add
PAUSED and ACTIVATION_CONFLICT ahead of snapshot health checks, shared canonical
policy/audit validation, audited-scope retention and restored-app pause/control
recovery checks. The current native pilot remains outside wider monitored scope.
