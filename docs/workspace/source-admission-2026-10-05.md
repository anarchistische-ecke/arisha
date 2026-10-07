# SQL source and pilot refresh admission — 5 October 2026

The deployed pilot and the fixture capture coordinator share the SQL connection
adapter. A Java monitor previously serialized reads/probes and whole pilot
refreshes by making subsequent callers wait for the active call. A stalled driver
could therefore leave additional request threads waiting without a deadline.

Each adapter/service instance now has one nonblocking admission slot. SQL reads
return HTTP 503 `VZLJOT_READ_BUSY` and connectivity probes return
`UNAVAILABLE / CONNECTION_BUSY` while another read or probe owns the slot. A
probe never opens a second connection to test a busy source. Nested reads also
refuse admission. An already interrupted caller gets `VZLJOT_READ_INTERRUPTED`
or `CONNECTION_INTERRUPTED`, preserving its interruption flag. Disabled
configuration takes precedence and does not connect.

The SQL slot remains occupied through statement/result/connection cleanup and
until the physical operation returns, even when a caller interrupts the worker.
Connection, setup, operation and cleanup failures release the slot on return.
The existing login (5 seconds), statement (5 seconds), lock (3 seconds) and
socket (10 seconds) settings remain. These driver settings are not an end-to-end
deadline; an admitted call can still stall. The fixture coordinator's separate
bounded wait and occupied-worker fence remain necessary. The offline
[bounded pilot capture](bounded-pilot-capture-2026-10-07.md) now adds the same
sixty-second caller wait/physical-return fence to pilot capture; publication
stays outside that deadline. Actual saved-image/source-failure measurements
remain required.

Pilot refresh returns HTTP 503 `PILOT_REFRESH_BUSY` while capture or publication
is active. `PILOT_REFRESH_INTERRUPTED` rejects an already interrupted caller.
These refusals do not start a PostgreSQL attempt, replace the active attempt's
status, increment the failure streak or record an admitted-operation outcome.
Existing selected data remains readable. Admitted failures retain existing status
and metrics behavior; subsequent requests can recover after physical completion.
Admission lasts through publication and outcome recording.

Both slots are local to one application instance. They do not establish global
coordination between processes or prove five-minute source detection. No wider
inventory caller, scheduler, handoff approval or source write is enabled by this
change. Fixture-only beans remain excluded from the production profile. V14 adds
empty activation-control storage without backfilling an approval.

Regression tests cover a read that ignores interruption, probes blocked in
connection cleanup, nested reads, failed connection/setup/operation/cleanup,
interruption preservation, and pilot capture/publication contention without
attempt/status/metric mutation. The full gate passed 273 backend tests with zero
skips, 110 frontend tests and 12 Chromium scenarios, plus discovery, operations,
role, security and contract checks. Evidence:
`artifacts/verification/20261005T111752Z-bigwork-verify-fe87359b58ac`.
See the [Linux release record](../../deploy/homeserver.md#source-admission-release--5-october-2026)
for saved images, encrypted recovery and V14 compatibility within the current
PILOT-owned scope. Future FULL handoff/image rollback remains separately gated.
