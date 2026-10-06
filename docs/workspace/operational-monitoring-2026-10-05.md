# Local operational monitoring — 5 October 2026

This implements the actionable broader-monitoring engineering in the
[execution ledger](remaining-engineering-goal-2026-10-05.md): application aggregates,
bounded history, an administrator dashboard and durable operational transition
delivery to an isolated simulated destination. It introduces no issue workflow,
employee notification consumer, Sheet conflict processing or report orchestration.

## Observation and access

The administrator workspace reads these HTTPS API endpoints:

- `GET /api/v1/administration/operations/current`
- `GET /api/v1/administration/operations/history?limit=30`
- `GET /api/v1/administration/operations/alerts`

All require an authenticated principal with `integrations.manage` and a freshly
checked enabled administrator account without required password rotation. Revoked
roles and stale sessions cannot retain access. There are no public aggregate,
history, receipt or control endpoints. Unavailable database observations return
503 `OPERATIONAL_DATA_UNAVAILABLE`; they never manufacture healthy zero counts.

Each observation includes fixed HTTP request/5xx counters, cumulative mean and
Micrometer window maximum duration; JVM heap, threads, uptime, start time and
available process CPU; reading/inventory queue and running counts, completed
outcomes over the last day, oldest ages and stale heartbeats; pending outbox count
and age; existing fixed inventory health gauges. An absent or nonfinite metric is
unavailable, with no numerical value. No source calls are made. HTTP routes, tag
values, source/connection data, actors, job IDs, selection/filter inputs, paths and
exception strings are excluded. Alert UUIDs identify local delivery attempts only.

HTTP errors open when the counter increases within one JVM, or when a first/new
JVM has already recorded errors. JVM start time distinguishes process changes
even when counters or uptime happen to match. A following unchanged counter
recovers the incident. Intentional inventory pause is displayed without an alert.
An unavailable inventory diagnostic makes overall state UNKNOWN. Other detected
conditions make it WARNING; OK describes these local checks, not source/business
readiness or approval of wider ingestion.

Queue aggregates read active jobs or last-day completed jobs using V16 partial
indexes. Collection uses one read-only repeatable-read transaction and bounded
queries. Sampling writes its aggregate and incident transitions atomically under
a PostgreSQL advisory transaction lock. A nonadvancing clock refuses publication.

## Bounds, history and scheduling

V16 stores at most 20,160 samples and removes samples older than 14 days. Samples
are at most 8 KiB before JSON storage; the database additionally limits the stored
representation. History pages have 1–100 rows with an exclusive timestamp cursor.
Stored timestamps must agree with their payload/cursor, keys/reason codes must be
fixed, and numbers/ages must be finite and nonnegative; invalid retained data
returns unavailable. Insertions after the first page do not enter older pages.

The defaults are one sample every 60 seconds, alert polling every five seconds and
dashboard refresh every 30 seconds. Sampling and alert polling each have their
own single-thread scheduler. The existing application scheduler retains its
separate single thread. A blocked export cannot starve either operational lane;
a blocked destination cannot starve sampling, and a blocked sample cannot starve
delivery. Database query/transaction deadlines still govern observations. This
is scheduling isolation, not evidence of the representative five-minute failure
detection target, which remains a separate failure/load exercise.

The UI bounds requests to 15 seconds, discards stale responses and aborts on
unmount. Failed refreshes show UNKNOWN rather than a retained healthy badge.
History and delivery failures remain visible independently. Tables scroll within
the panel at narrower widths.

## Durable operational delivery

Each fixed reason code keeps a durable active flag and episode generation.
OPENED/RECOVERED events are unique by code/generation/transition. Repeated samples
do not create duplicate transitions. A claim leases one due event for five
minutes with a new token. Expired or superseded tokens cannot acknowledge a newer
claim. One physical dispatcher invocation remains occupied until its destination
returns, even when its logical lease expires.

Failures store only `DELIVERY_FAILED` and retry exponentially from two seconds,
capped at one hour. The simulated sink commits a unique receipt separately from
the delivery acknowledgement; loss of acknowledgement can retry without another
destination effect. No real transport or recipient is configured or contacted.

An unavailable destination retains the latest ten episodes per code (up to twenty
pending transitions); older pending generations become visibly SUPERSEDED and
lose their claim. Superseding never counts as delivery. Delivered/superseded
events expire after 14 days and additionally retain at most 1,000 closed rows;
their simulated receipts expire with them. Current incident state remains.

## Operator settings and remaining integration

`OPERATIONS_SAMPLING_ENABLED=true` and
`OPERATIONS_ALERT_DESTINATION=DISABLED` are the production defaults. DISABLED
retains pending transitions without delivery. SIMULATED is available for isolated
validation and records local receipts only; the dashboard labels this explicitly.
Other destination values refuse application startup. Compose and environment
examples expose these settings. Changing them follows the ordinary release
procedure and introduces no native inventory activation.

The application database holds history, incidents and receipts, so database/app
unavailability requires the existing independent Linux host monitor. The new
HTTP/JVM/job aggregates are not yet integrated into that host collector. Linux
isolated V16 upgrade/restart/database-artifact recovery is verified below.
Production release/new-backup recovery is verified below. Host history/alert
integration and representative failure/load evidence remain open. Real recipient credentials and actual external
delivery are external dependencies. Recovery preserves database/artifact pairs
using the Linux-only storage policy; private captures, backups, keys and real
images never leave Linux.

The final full gate `20261005T204014Z-bigwork-verify-4942dbf9ffc4` passed 331 backend
tests with zero skips, 119 frontend tests and 14 real-backend Chromium checks,
plus 146 discovery and 57 operations checks. Its tested source matched the
worktree. PostgreSQL tests cover privacy, stale-worker recovery/deduplication,
HTTP error windows, receipt/acknowledgement loss, lease fencing, destination outage
bounds, keyset history, retention, revoked access and observation/transaction
failure. A separate scheduling test physically blocks the other execution lanes.

The 6 October Linux V16 candidate exercise passed actual V14-to-V16 migration,
repeated app restarts and a second database/artifact restore. A separately aged
queued export produced one OPENED and one RECOVERED stale-queue transition with
two unique simulated receipts. History and delivery state survived restart;
all four operational tables matched the stopped-app recovery pair before restart,
and receipt count remained unchanged after recovery and resumed generation.
Anonymous/viewer access was denied. The one-second sampling/simulated settings
applied only to the disposable app, whose resources/plaintext were removed.
Production release/new-backup verification is complete below; independent host
integration and representative failure/load remain open; see the
[Linux recovery evidence](restore-image-validation-2026-10-05.md).

Production now runs DEPLOYED_VERIFIED V16 image `f3dba0b`. Actual minute samples
were stored with OK local state, and all three served frontend files matched the
verified dashboard build. Privileged anonymous requests were denied; production
external delivery remains DISABLED. The new encrypted production point passed
exact-image recovery in 393.74 seconds with retained history, both stale-queue
transitions and two unique simulated receipts across restart/database-artifact
recovery. The simulation and one-second sampling existed only inside the exercise.
The independent host monitor returned OK after final cleanup. Host HTTP/JVM/job
history integration and representative failure/load still require engineering;
real external delivery remains a separate dependency.

## Independent Linux host integration — 6 October 2026

The [host integration](host-operational-monitoring-2026-10-06.md) is now
TOOLS_DEPLOYED_VERIFIED on homeserver-ts. Actual native HTTP/JVM/job/outbox
aggregates and delivery counts enter bounded independent history and fixed
local monitor transitions. Fourteen isolated checks through twenty-six physical
CLI commands passed, including database pause, app stop/restart, 180-second
stale-sample detection, retained incidents and deduplicated recovery. Independent
source/log/history/image/cleanup verification passed. Production minute samples
and monitor are OK; existing V16 image, configuration and disabled external
delivery are unchanged. This supersedes the earlier open host-integration status.
Representative source/load work and real destination access remain separate.
