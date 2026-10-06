# Independent host application monitoring — 6 October 2026

This connects the V16 application aggregates to the independent Linux collector
and durable host monitor. It is the remaining host integration in the
[monitoring contract](operational-monitoring-2026-10-05.md), not an employee
notification consumer or a wider source activation.

## Collection and privacy

The existing minute collector reads the latest committed `operational_telemetry`
sample and bounded pending/retrying/due delivery counts from local PostgreSQL.
Inventory, pilot and application observations share one read-only repeatable-read
transaction under `vzljot_runtime`, with five-second statement, two-second lock
and fifteen-second subprocess deadlines. It makes no HTTP scraping or vendor call.

Application values include fixed HTTP request/error/duration aggregates, JVM
heap/thread/start/uptime/CPU metrics, reading/inventory queue outcomes and ages,
pending outbox count/age, inventory classifications and fixed reason codes. The
host keeps the application sampling timestamp, database-computed age and payload;
the payload timestamp must match its database key. SQL selects only aggregates:
delivery IDs, recipients, actors, jobs, source names/records, tags, request paths,
filters, credentials and exception strings are excluded.

The parser rejects unknown/duplicate keys, oversized UTF-8 input, invalid finite
numbers, booleans used as counters, inconsistent metric availability, invalid
timestamps and disagreement between state/reasons/queue/inventory aggregates.
Unavailable metric values and omitted nullable ages stay unknown. A cumulative
HTTP error count is not a new incident: the host bridges the application's
persisted per-process sampling-window reason.

For a recovery database without V16 telemetry tables, psql chooses a literal
query branch before PostgreSQL resolves those table names. Inventory and pilot
remain observable, and application telemetry is explicitly null/unknown. Historical
samples predating this host integration also read with null application telemetry.
Neither path fabricates healthy zeros.

## Watchdog and transitions

Application sample age combines the database observation with elapsed host time.
A sample at least 180 seconds old raises `APP_TELEMETRY_STALE`; an absent native
sample raises `APP_TELEMETRY_MISSING`; unavailable host history/application metrics
raise `APP_TELEMETRY_UNAVAILABLE`. A clock over thirty seconds ahead raises
`APP_TELEMETRY_CLOCK_INVALID`. The existing collector watchdog independently
detects failed, stale or corrupt host collection. Existing service probes still
detect stopped applications/databases even while their last samples are fresh.

Fresh application reason codes become fixed `APP_` host codes, such as
`APP_EXPORT_QUEUE_STALE` and `APP_HTTP_SERVER_ERRORS`. Missing, stale, failed or
clock-invalid observations preserve earlier application incidents. An unavailable
inventory diagnostic or HTTP-error/process-start metric also defers recovery of
earlier application incidents. A held backup lock preserves both incidents and
earlier telemetry warnings without manufacturing a new failure.

The private host status and transition files survive each collector/monitor
process. Repeated observations create no duplicate RAISED/CLEARED transitions.
Recovery clears an incident only after a successful fresh observation. Delivery
uses the existing local journal; real external recipients/transports remain an
external dependency. V16's durable retry/receipt simulation remains separate.

## Storage and deployment

The aggregate input is capped at 16 KiB. The existing owner-only SQLite history
retains at most fourteen days/20,160 samples and 16,384 pages of 4096 bytes
(64 MiB excluding transaction journals). Capacity pressure retires oldest samples
transactionally until a new sample fits; it can shorten retained history. Other
write failures roll back pruning and leave prior history intact. Tests exercise
actual SQLite capacity exhaustion, rollback, row/time limits and private paths.

Host collection failure records UNAVAILABLE/null; backup suspension records
DEFERRED/null. Neither retains old healthy values. This host-local history remains
outside the application database/artifact encrypted recovery set.

Install `operational_metrics.py` with the upgraded `metrics_collector.py` and
`monitor.py`, preserving the saved prior versions and holding backup/collector/
monitor locks. Existing `.env.production`, minute cron entries, application image,
roles, certificates and source flags require no change. Collect once, inspect
`python3 tools/operations/metrics_collector.py --summary`, run the monitor and
verify the next scheduled sample. A tools rollback must restore collector and
monitor together: older parsers cannot read new application fields in history.
Keep the new tools during an application rollback to preserve unknown-state
observation and the existing inventory checks.

## Repeatable isolated exercise

Run only on Linux, with an existing saved V16 release and a new evidence directory:

```sh
python3 -u tools/operations/host_monitoring_drill.py \
  --release artifacts/releases/operational-readiness-candidate-20261006 \
  --report-directory artifacts/releases/host-monitoring-UNIQUE
```

The exercise validates actual saved archive/daemon identity, migrates a generated
private database through V16 as the migration role, reapplies runtime grants and
boots the unmodified UID-10001 image. Generated Compose labels select only its
own app/database/proxy, with real PostgreSQL and readiness health checks. Its
proxy publishes loopback trusted HTTPS; the app/database stay on an internal
bridge. Native source registration, SQL access, pilot refresh, export workers,
outbox delivery and external alerts are disabled in this private configuration.

Actual collector and monitor subprocesses verify fresh native aggregates, missing
V16 tables, aged synthetic queue state and transition deduplication. A real
database pause/unpause tests bounded failure and recovery. A real app stop keeps
the database/host alive until the 180-second telemetry watchdog; minute observations
must detect it within five minutes. App restart, a held private backup lock and
observed queue cancellation verify preserved incidents and deduplicated recovery.
Synthetic backup metadata exercises monitor plumbing only; it is not an encrypted
backup/recovery claim. Each CLI invocation is a fresh process.

The final report retains exact command/log/source hashes, detection durations,
private history and transitions. It is VERIFIED only after generated resources
and private configuration are removed. Real images, certificates, captures,
records, backups and keys stay on Linux. This exercise does not prove a live
vendor outage, representative concurrent load, complete host loss or external
alert delivery; those remain separately scoped work.
