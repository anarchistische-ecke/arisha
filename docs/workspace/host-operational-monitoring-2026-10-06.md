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

## Verified Linux run and production installation

Source `168a531b8b787dd10d565cc23d3efed0f696e943` passed full gate
`20261006T004434Z-bigwork-verify-6464d6b7ef87`: 331 backend tests with zero skips,
119 frontend, 14 Chromium, 146 discovery and 114 operations checks, plus contract,
lint/build/security/runtime-role checks. Source comparison is MATCH. All 86 Linux
exercise source members match the gate's retained hashes.

The actual saved V16 image `f3dba0b` passed fourteen integration checks through
twenty-six physical CLI commands in 289.28 seconds, completing at
00:48:22 UTC on 6 October. Database pause detection took 1.04 seconds; stopped-app
sample detection took 180.48 seconds. Independent transition timestamps bound
database recovery at 3.71 seconds and application-telemetry recovery at 33.15
seconds after their raised observations. These are isolated process-failure
measurements, not live vendor-outage or representative load evidence.

Linux retains `artifacts/releases/host-monitoring-20261006-attempt3/`, including
thirteen host samples, all command logs, complete transition history and the
independent verifier. Repeated queue observations produced exactly one RAISED and
one CLEARED transition across process failures, restart and backup deferral.
Failure/deferral samples have null values. Missing V16 tables retained inventory/
pilot observation and explicitly unknown application metrics.

| Evidence | SHA-256 |
| --- | --- |
| `integration.json` | `64ec6d54d12838bcacae2114c7a98bb6edfb2bf9c362d6655d7c96f4a5991cc0` |
| `independent-verification.json` | `c1b11eb39f6ed9d21ca88b22e2e50be1624ad33f4fd4daf208b9f2edb8e40182` |
| `history.sqlite3` | `b54188ae596236b28ec469007e9cdf52198141a5a34dab294b769d8dece1f938` |
| `transitions.jsonl` | `09de4cc748f32facdd6e0e00b7cca6f12b653ec16d2402a090c5b35e42206874` |

The independent audit rechecked fourteen verdicts, twenty-six log hashes/outcomes,
thirteen samples, exact source hashes and original saved archive/daemon identity.
Prefix `vzljot-restore-920329a22d26`, all its containers/networks/volumes, private
configuration and temporary image links are absent. Both earlier failed fixture
attempts also removed their private resources/links. Their evidence is retained;
the final fixture adds explicit Docker health probes because these belong to
production Compose, not to the saved image.

The six tested Python files are now TOOLS_DEPLOYED_VERIFIED on `homeserver-ts`,
with prior sources and a consistent prior SQLite snapshot retained under
`artifacts/releases/host-monitor-tools-20261006/prior-installed/`. Installation
held backup/monitor/collector locks, and initial collection plus backup-hash
monitor returned OK. Source bundle, the full gate archive, all three isolated
source trees and hash manifests remain on Linux.

The unchanged minute cron then published an OK aggregate at 00:52:01.955548 UTC
and an OK monitor observation at 00:52:01.614686 UTC. The native V16 sample was
00:51:29.271117 UTC; both watchdogs found fresh valid data. Independent production
verification at 00:52:30.350075 UTC reconfirmed healthy original image `f3dba0b`,
168 current pilot readings and zero FULL owners, native controls or active UUTE
bindings. Actual disabled-registration release preflight passed with zero FULL
installations. Native registration and external delivery remain disabled.

Installation report SHA-256 is
`6e9f6f2199545af633dd89615ec69c88dc6805916f50b9b5e2eb2f7eb0578a6a`;
production verification SHA-256 is
`cf443bb1e308e9fc1ad0de109a7eba3da3da1140dfa4537a23a91d1d3f1bf175`.
This closes host aggregate/history/alert integration and its isolated process
failure/recovery checks. Representative source failures/load, concurrent workbook
generation, bootstrap/release tooling and external dependencies remain in the
[full execution ledger](remaining-engineering-goal-2026-10-05.md).
