# Local diagnostic history — 4 October 2026

`tools/operations/metrics_collector.py` collects inventory and pilot aggregates
once per minute on `homeserver-ts`. It reads local PostgreSQL state in a read-only
transaction under `vzljot_runtime`, with five-second statement, two-second lock
and fifteen-second process timeouts. It never contacts the vendor source or
activates ingestion. `inventory_metrics.sql` is checked byte-for-byte against the
application diagnostic SQL after normalizing Java indentation and the observation
time parameter.

Each sample contains the inventory ownership/publication classifications, maximum
current-epoch snapshot age, runtime lease/epoch/clock counts and durable attempt
counters. Pilot values are last-success age, a failure flag and a future-clock
flag. Missing ages remain null. Only the exact approved fields and finite,
nonnegative numbers/booleans are accepted; IDs, payloads, names, credentials and
raw error text are rejected and never persisted. A successful collection means
the query succeeded; its values can still report unhealthy ingestion.

History is `artifacts/operations/metrics/metrics.sqlite3`, with an owner-only
0700 directory and 0600 database. SQLite transactions atomically insert and prune
samples, retain at most 20,160 samples and fourteen days, and limit the database
to 16,384 pages of 4096 bytes (64 MiB, excluding temporary transaction journals).
Old pages are reused. Collection holds a nonblocking process lock; overlapping
runs skip and a non-increasing observation time cannot replace a newer sample.
A full or damaged store leaves the previous transaction intact; the independent
monitor detects invalid or aging evidence.

A query/validation failure records `UNAVAILABLE` with null values. An active
backup records `DEFERRED` with null values. Neither copies the preceding healthy
values. Each invocation reopens the database, so history survives process restarts.
The watchdog reads the latest committed row directly; there is no separate status
file that can diverge from history. Missing/corrupt history, a failed collection,
a sample at least 180 seconds old, or a clock more than thirty seconds ahead
produces a fixed monitor code. At a one-minute monitor cadence, the stale threshold
leaves headroom inside five minutes; this release has not measured a live
five-minute production outage. Backup deferral retains previous collector failures
until successful collection is observed. Existing service/source/backup checks
continue to run.

Enable with `METRICS_COLLECTOR_ENABLED=true` in `.env.production` and the named
`vzljot-metrics-collector` cron entry. The flag controls both collection and its
watchdog; it is a host operations setting and requires no application restart.
`python3 tools/operations/metrics_collector.py --summary` prints the latest safe
aggregate. It does not collect or require an administrator session. This bounded
host-local telemetry is not included in application database/artifact encrypted
backups. It supplies pilot/inventory history only: HTTP, JVM, pool, job and other
metrics, a dashboard, remote delivery and escalation remain separate work.

## Verification

The full gate passed 240 backend tests with zero skips, 110 frontend tests,
12 Chromium scenarios, 130 discovery tests, 36 operations tests and PostgreSQL
role/security/verification/generated-contract checks. Evidence:
`artifacts/verification/20261003T210103Z-bigwork-verify-b37ace2ca566`.
The saved file hashes exactly matched the workspace at gate completion.

The Linux synthetic PostgreSQL drill passed 17 scenarios through V13 using the
production role-grant script and actual collector query. It checked classification
agreement, read-only mutation denial, durable counters, expired leases, ownership
epochs, stale publications despite new attempts, private error omission, database
outage with null metric values and successful recovery. It left production and
vendor sources untouched and removed its container/volumes. Unit tests also
exercise failed-insert rollback of retention, row/time limits, malformed payloads,
clock reversal, concurrent-run exclusion, private storage and watchdog transitions.
This updates the drill's explicit schema review from V12 to additive V13.

Deployment evidence and scheduled-sample verification are recorded in
[the homeserver runbook](../../deploy/homeserver.md). Wider ingestion, mapping,
scope/date semantics and governed scheduling/handoff/rollback remain gated.

## Application aggregate integration — 6 October 2026

The [V16 host integration](host-operational-monitoring-2026-10-06.md) now adds
HTTP/JVM/job/outbox aggregates, native sample age and bounded delivery counts.
Older history/recovery schemas preserve application metrics as unknown. Current
input is capped at 16 KiB, with the same 64 MiB SQLite cap and maximum fourteen
days/20,160 rows. Capacity pressure transactionally retires oldest samples; other
failed writes leave the prior transaction intact. Unknown/stale samples preserve
prior application incidents. Fourteen actual Linux checks/twenty-six CLI commands,
independent hashes/cleanup and subsequent production minute collection/monitor
verification passed. The host tools are deployed; real external delivery and
representative source/load work remain separate.
