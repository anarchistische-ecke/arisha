# Bounded inventory capture — 4 October 2026

The fixture coordinator now performs source capture through `InventoryCaptureExecutor`.
Manual and due attempts retain durable V13 admission, ownership/epoch fencing and
retry deadlines. The executor bounds each caller's capture wait to sixty seconds
using monotonic time and permits at most two active source calls per application
context, with one per installation and no pending queue. The sixty-second ceiling
fits inside the nominal 120-second publication lease; the existing publication
checks still enforce its actual deadline. This bounds capture waiting, not the
entire refresh operation including PostgreSQL admission and publication.

A timeout interrupts the source worker, returns `INVENTORY_CAPTURE_TIMEOUT` and
lets the coordinator record the failed attempt and retry deadline. The worker
cannot publish its late return through the coordinator. Its installation and
capacity slot stay occupied until the source invocation physically returns, even
if the source ignores interruption. A retry during that period reports
`INVENTORY_CAPTURE_BUSY` without invoking another source call. Saturated capacity
also refuses work immediately. A completed future is checked against elapsed time
again before returning, so a delayed caller cannot accept an expired result.

Workers are daemon threads with no inherited caller thread-local context. Source
capture runs outside the caller's PostgreSQL transaction and session context;
publication and failure accounting remain on the coordinator's caller thread.
Unexpected source failures become a fixed code without carrying the raw exception
or its cause. Null captures fail explicitly. Caller interruption preserves its
interrupt flag. Closing the executor rejects new work, interrupts active workers
and wakes waiting callers without waiting for an uncooperative source.

This does not forcibly terminate Java threads or prove JDBC cancellation. The
existing SQL query/login/socket limits remain necessary. A permanently stuck call
occupies one of the two slots until process termination. The bound is local to
one application context; ownership epochs and PostgreSQL leases continue to fence
publication across processes. Production scheduling still needs its reviewed
configuration, physical source/driver outage evidence and multi-instance policy.

The worker and coordinator require `verification & !production`. They remain
absent with production even when verification is also selected. No production
capture endpoint, scheduler, source capability approval, ownership transfer or
new activation setting is added. Existing permission, labelled synthetic-source
and no-ambient-transaction guards run before capture admission. No schema change
is required.

## Verification and production status

Nine worker regressions cover deadline expiry, delayed completed results,
non-overlap despite ignored interruption, global capacity refusal, recovery after
physical return, isolation of inherited context, shutdown, interruption, exception
privacy and limit validation. The PostgreSQL regression starts with a successful
publication, times out an uncooperative empty capture, rejects an overlapping
retry, proves no late retirement/History/outbox publication, then recovers with
correct durable success/failure counters and backoff. Existing lease expiry,
rollback, permissions, production-profile and pilot coexistence regressions pass.

The final full verification gate and source hashes are recorded in the readiness
plan. This is a source-verified increment, not an application deployment. Production
on `homeserver-ts` remains the inventory-diagnostics image with the deployed local
metrics collector, PILOT ownership and wider ingestion disabled. Mapping/scope/date
and rollback-policy reviews, the governed driver/handoff and representative live
outage/reconciliation/load measurements remain open. Phase 1 remains unaccepted.
