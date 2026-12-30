# Bounded pilot capture and source failure rehearsal — 7 October 2026

The pilot now uses a single bounded capture worker in addition to the existing
nonblocking refresh and SQL admission. Individual five-second statements cannot
bound the complete archive/topology capture, which may execute many queries.
`PilotCaptureExecutor` limits the caller's complete source-capture wait to sixty
seconds using monotonic time, with one source invocation and no queued workers.
It applies to manual and scheduled pilot refreshes and both seven/thirty-one-day
configured periods. The default is fixed; no new activation/configuration setting,
source ID, period expansion, vendor write or schema migration is introduced.

The bound covers source capture only. PostgreSQL attempt recording and transactional
publication remain on the caller thread and retain their existing database and
ownership safeguards. Before successful capture completes within the deadline,
no snapshot publication runs. Workers do not inherit caller thread-local session
or transaction context and cannot write status or publish through the coordinator.
After a timeout, a cancelled future cannot publish a late return, including when
a completed result reaches a descheduled caller after its deadline.

A timeout interrupts the worker and returns `PILOT_CAPTURE_TIMEOUT`. Physical
source return, including JDBC cleanup, is required to release its slot. A driver
that ignores interruption therefore cannot spawn replacement calls; later admitted
attempts return `PILOT_CAPTURE_BUSY`. The existing SQL semaphore also retains its
slot until connection/resource cleanup. The first still-active coordinator returns
`PILOT_REFRESH_BUSY` without changing status or counters; after that caller has
timed out, a new admitted capture-busy refusal is recorded as a failed attempt.
A permanently stuck source needs process recovery before new work can run.
Shutdown wakes waiting callers, refuses new capture and interrupts source work;
it does not wait indefinitely for or forcibly kill a Java source thread.

Caller interruption preserves the interrupt flag. Source exceptions retain only
bounded PILOT/VZLJOT reason codes, with fixed public text and no raw cause or
suppressed diagnostic; unexpected runtime/errors become `PILOT_CAPTURE_FAILED`
and null captures `PILOT_SNAPSHOT_INVALID`. Publication/database failures retain
the existing coordinator behavior, including the original database exception and
suppressed status-write failures. Failure outcomes/statuses retain the last good
reading pointer and source/history/outbox data. Only a newly captured, successfully
committed snapshot clears the error and failure streak. Physical return alone is
not recovery.

## Synthetic verification

Eight executor checks cover deadline/worker bounds, ignored cancellation,
replacement refusals, interruption, shutdown, sanitized errors, missing results,
no inherited caller context and completion after caller descheduling. Six existing
metric/admission checks continue to verify status/meter accounting and database
failure preservation with the new capture path.

Three actual PostgreSQL integration cases use the default sixty-second production
executor and a synthetic gateway. The timeout case retains the complete prior
pointer/success/snapshot/reading/device/history/outbox state, preserves readable
values, rejects five replacement attempts, joins physical source return and proves
late data cannot publish. A new capture then succeeds and clears failure status.
Other cases rehearse connection/schema/unit/hour refusals and an actual PostgreSQL
publication-trigger failure, with full rollback and recovery. The final publication
case changes device identity fields before the rejected insert, so the registry,
History/outbox and reading transaction must roll back together.

The integration executes the actual host `SOURCE_HEALTH_SQL` over PostgreSQL and
feeds its result to the actual Python monitor parser before/after failures and
recovery. This uncovered valid PostgreSQL timestamps with short fractional seconds
that Python 3.9 rejects. `age_seconds` now pads one-to-six-digit fractions to six
digits without changing the instant. A regression covers UTC/Z/Moscow offsets and
the original stale threshold; naïve/malformed dates and clock limits still refuse.

Two actual Microsoft JDBC network tests use owned IPv4 loopback endpoints, with
no SQL Server, application image or production/vendor connection. They exercise
refused connections and a socket that receives real TDS prelogin but remains
silent. Calls finish within asserted fifteen-second bounds; competing probes
return BUSY within one second and admission is released after physical failure.
Read callbacks never execute and public exceptions expose no endpoint/credentials.
These are transport-failure checks, not successful vendor authentication or a
real-source capture/recovery compatibility claim.

The focused thirty-three checks pass without skips. The retained rehearsal uses
the actual 60,000 ms deadline: timeout at 60,017 ms and successful new capture plus
host classification in 144 ms. The public synthetic PostgreSQL container is
independently confirmed absent. Evidence:
`artifacts/deployment/pilot-capture-proof-20261007/focused-verification.json`.

The default-deadline timeout rehearsal runs in the ordinary full gate; no test
only timeout override substitutes for the production bound. The focused numbers
are local observations, not measurements of a Linux cron cadence or a saved image.
The final gate validates the additional registry/history rollback assertions and
exact source package; its terminal evidence is recorded below.

Actual Linux saved-image/driver/SQL Server source-specific fault and recovery
measurements, five-minute host detection over its real cadence, the pending warmup
build and all-fifty month-sized workbooks, release/recovery installation integration
and external owner/host/remote dependencies remain open in the execution ledger.
No SSH or production connection is part of this increment.


## Final committed evidence

Implementation `38f7a98cb57150365d729cfc3861eb9f4ceb5d2c` passes final full gate
`20261007T103216Z-bigwork-verify-f6ca3c642b24`: 364 backend tests (zero skips),
307 operations, 119 frontend, 14 Chromium, 146 discovery, three security and six
verification checks, plus actual PostgreSQL role boundaries, OpenAPI generation,
lint and build. Independent workspace comparison matches every tested name and
hash: 528 source files and three served frontend files, with no source mutation
during the gate. The stronger changed-device/History/outbox/reading rollback case
passes in this final gate. Its default-deadline measurement is 60,011 ms and
new-capture/host-parser recovery 151 ms.

The actual source CLI completed before independent Git/gate/archive validation.
`artifacts/deployment/pilot-capture-source-proof-20261007` reconciles all 528
committed members, three frontend hashes and twenty current recovery tools,
including the updated monitor. Source archive SHA-256:
`616d2f03e06d5af19090b65305a4f438aae49fa92541bf7fd0523696d0de34cf`;
Git bundle SHA-256:
`7beb8ccc6fa681704deced463e5e17d9ddfaaae4ccdac233a9ecbd8b9644b253`;
verification archive SHA-256:
`46f12d9a759ffe80f103ec83fc09141a0b61e406257bbfbe37e49058ed1cd4bf`.
The independently audited focused-report SHA-256 is
`cbbbe67f542a47826c033bd50eefababd097c1317ae67d5e000f99b7af8842d9`.
Focused/full-gate synthetic PostgreSQL containers are independently confirmed absent.

This closes the local bounded pilot-capture implementation and failure rehearsal.
It does not close actual Linux saved-image/driver/SQL Server recovery, measured
host cadence, pending representative workbooks, release/recovery integration or
external acceptance. Those and all other open ledger rows remain required; the
full goal remains active and no production connection was attempted.

## Scheduled read contention

The 20 December 2026 review found 18 automatic refresh failures with
`VZLJOT_READ_BUSY` in the previous week. This code means the local read slot
was occupied before a SQL connection could open. The scheduled path now waits
250 ms and retries admission up to 20 times inside the same capture worker
and 60-second deadline. It records one attempt and at most one publication.
Manual admission still fails immediately. SQL failures, invalid snapshots
and publication errors receive no retry. Interrupts stop the wait.

The FULL inventory timer logged eight read-slot refusals in the same window.
It uses the same bounded admission wait within its existing capture deadline.
Each retry uses the same reviewed projection. Manual inventory, fixtures,
connectivity probes and reporting keep their existing admission behavior.
`InventoryProductionRefresh.java` and `VzljotSqlAdmission.java` are protected.
The rollout operator must obtain a decision on the exact source changes and
compatibility evidence before preparing the production image permit.

For future rollouts, compare a week of sanitized scheduler reasons, pilot
and FULL freshness and failed attempts with the pre-release observations.
Confirm that both lanes publish fresh data before handover.

### First week after rollout

Release `0a79f86` went live on 20 December with the reviewed changes.
During the next seven days, neither scheduler logged a read-slot warning.
The FULL failure count remained unchanged across 9,939 additional
successful refreshes. All 10,070 available samples showed fresh pilot and
FULL data. The ten missing observations were deliberate backup deferrals.
See the [production measurements](../../deploy/homeserver.md#scheduled-refresh-results)
for the observation window and counter limits.
