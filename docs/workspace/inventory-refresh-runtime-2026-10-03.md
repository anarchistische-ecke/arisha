# Durable inventory refresh coordination — 3 October 2026

This increment adds durable attempt accounting, leases and retry admission to the
wider inventory fixture coordinator. The source adapter, ownership handoff,
publisher and coordinator remain under `verification & !production`. No automatic
production source caller, production scheduling flag or HTTP route is registered.
The later [explicit fixture scheduler](fixture-inventory-scheduling-2026-10-04.md)
exercises automatic due/retry admission in disposable fixtures only. Mapping,
capture-scope/date-projection and rollback-policy review still gate live activation.

## Admission and deadlines

`refreshDueFixture` performs at most one due attempt per invocation. A successful
publication schedules the next attempt 60 seconds after completion. Manual
`refreshFixture` may refresh sooner after success, but both paths respect an active
lease and failed-attempt retry deadline. Neither path sleeps or loops over retries.
Both require `integrations.manage`, a pre-existing `SYNTHETIC_FIXTURE` installation,
FULL ownership and no ambient PostgreSQL transaction. A deferred scheduled tick
returns an empty result without invoking the supplied capture; a deferred manual
call returns `INVENTORY_REFRESH_DEFERRED`.

Admission, ownership epoch and attempt registration use the same installation
advisory/row locks as publication. The capture runs after the short admission
transaction commits, without holding a PostgreSQL transaction. Two processes
competing for the same installation cannot claim the same active lease.
Independent installations keep independent coordination state.

Each claim has a fixed 120-second lease. Publication checks its current token,
ownership epoch and deadline before changing references and again after writing
the complete snapshot. A capture or publication reaching the deadline cannot
commit topology, History, outbox, attachment intervals, the snapshot pointer or
success accounting. Those writes share one transaction. A superseded attempt
cannot overwrite a newer worker's failure or success.

Lease expiry fences database publication. The subsequent
[bounded capture worker](bounded-inventory-capture-2026-10-04.md) limits caller waits
to sixty seconds and keeps timed-out source invocations in occupied slots until
they physically return. It requests interruption but cannot force termination of
an uncooperative driver. The SQL adapter retains its connection/query limits.
Production scheduling still needs physical source-outage evidence and review of
this lease budget against representative capture and publication times before activation.

## Failures, crash recovery and counters

Failures retain the last successful snapshot and its observation time. Retry
deadlines are persisted at 15, 30, then at most 60 seconds after failure completion.
Manual calls cannot bypass this backoff. A later success resets the failure streak
and retains the cumulative counters. Arbitrary driver/source exceptions become
`INVENTORY_REFRESH_FAILED`; only fixed inventory/Vzljot reason codes are retained.
A secondary status-write failure remains a sanitized suppressed exception.

After a crash, a tick observing an expired lease records exactly one abandoned
attempt as a failure and schedules its retry. It does not capture on that same
tick. Repeated status/failure calls cannot count an already completed attempt again.
If PostgreSQL is unavailable, no new capture is admitted. An unrecorded completion
is recovered from the persisted lease when PostgreSQL becomes available.

V13 adds one constant-size `inventory_refresh_runtime` row per installation. It
stores the current attempt token/epoch/start/deadline, next due time, last completion
and duration, failure streak and cumulative started/success/failure/expired/
superseded counters. Counters survive application restarts. Epoch changes fence
old attempts, reset the retry streak at the next claim and retain lifetime counters.
The low-level fixture `begin` primitive can deliberately supersede a claim for
fencing tests; permission-checked coordinator methods use due admission.
Backward clock movement prevents new claims and publication rather than renewing
a lease or writing negative durations.

The permission-checked `runtimeFixture` reader exposes times and counters, excluding
the token and source identities/errors/payload. These are durable diagnostic values,
not a registered production Micrometer collector or remote alert delivery. V13
does not fabricate counters for pre-migration snapshots. The migration adds no
source grant, ownership transfer or pilot reading-pointer change.

## Verification and remaining work

Disposable PostgreSQL coverage checks competing workers, exact retry/cadence
boundaries, restart persistence, abandoned-lease recovery, late capture and late
publication rollback, obsolete tokens/epochs, backward clocks, permissions and
real-source refusal. Existing snapshot/outbox rollback and pilot coexistence tests
also exercise V13. Production plus verification still cannot register these beans.
Full verification evidence is recorded in the readiness plan.

Next implement the governed production driver, reviewed configuration/handoff and
rollback audit, production diagnostics/collection and operational retry handling.
Source reconciliation, representative load and five-minute live outage/recovery
measurements follow activation review. Initial source verification did not deploy
this increment; V13 is now included in the production diagnostics release. Its
deployment/recovery evidence is recorded in the readiness plan and
[deployment record](../../deploy/homeserver.md). The fixture coordinator remains
absent in production. Wider ingestion, UUTE import and Phase 1 acceptance remain open.
