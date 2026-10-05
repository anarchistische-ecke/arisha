# Audited activation diagnostics — 5 October 2026

Production read-only diagnostics now include V14 activation control. Previously,
a recent snapshot could appear FRESH after its audited control was paused,
altered or deleted. The application, Linux monitor and local metrics collector
now distinguish `PAUSED` / `INVENTORY_REFRESH_PAUSED` from
`ACTIVATION_CONFLICT` / `INVENTORY_ACTIVATION_CONFLICT`.

The observation order is owner conflict, activation conflict, valid pause, then
snapshot epoch/clock/error/evidence/age checks. Pause therefore takes precedence
over the deliberately retained publication's old epoch. Resume advances the owner
and requires a publication in that epoch before FRESH can return. A current-epoch
snapshot outside the reviewed projection fingerprint is a conflict. Counters and
runtime evidence remain independent aggregate observations; these queries never
repair control, recover a lease, start a source call or change publication data.

The monitored scope includes FULL owners, wider snapshots, control records and
installations with handoff History. Deleting control and publication cannot make
an audited installation disappear from monitoring. A PILOT installation without
any wider/audited state still contributes no scope.

## Audit and policy checks

A shared packaged SQL predicate checks the immutable linked History entity,
installation, event type, source, precision, epoch, state, policy hash, projection
fingerprint and exact review metadata. Only handoff/resume events can describe
ACTIVE, and only pause events can describe PAUSED. It also validates the fixed
fixture policy/version and evidence/image hash shapes, and recomputes the canonical
policy SHA-256 from the descriptor. A matching but forged History/control pair
with an unrelated policy hash is refused by both fixture admission and diagnostics.

The predicate is loaded from `inventory/activation-audit.sql` in the application
and from the same committed resource by host tools. The aggregate SQL mirror is
contract-tested against the application statement. Each query remains a bounded,
local, read-only aggregate; only fixed counts/reason codes/age leave PostgreSQL.
The application and collector disable JIT locally for the diagnostic transaction;
the monitor uses the same setting only in its short-lived psql session. Global
PostgreSQL, role and ordinary application-query defaults are preserved. Freshly
restored sparse tables can otherwise trigger expensive JIT compilation of the
audit expression despite having no wider scope. The statement guard remains
five seconds; connection acquisition is not an end-to-end deadline.
No IDs, policy hashes, review JSON, names, raw errors or source rows become metric
labels or collected values. Actuator permissions and the five-second cache remain.

The current descriptor is explicitly fixture-only. A native installation with
FULL ownership and no reviewed control, or with a synthetic fixture descriptor,
reports activation conflict. This is not a production approval mechanism; a
future governed driver must add its reviewed policy and authorization boundary.
Supplied hashes still do not prove the referenced evidence was approved or that
an image is safe after a real FULL handoff.

## Host history and recovery

`vzljot.inventory.health` adds fixed `paused` and `activation_conflict` states.
The collector stores both fields on new observations and continues to reject
incomplete/private/invalid current payloads. Old SQLite observations remain intact:
reading an exact prior payload shape reports the new fields as null (unknown),
not zero. A partial/malformed new shape is rejected, and legacy payloads cannot
be written as current observations. No SQLite schema migration or fabricated
historical backfill is needed.

The Linux monitor persists the two fixed alerts across backup/database deferral,
and clears them only after a successful observation. A controlled pause remains
an operations warning; it does not become fresh inventory or an inferred failure
of source capture.

The disposable health drill now applies V14 and exercises actual PostgreSQL
monitor/collector parity and transition persistence. The encrypted restore's
`--inventory-metrics` exercise adds synthetic immutable audit/outbox/control rows,
checks pause across a real restored-app restart, rejects forged/deleted control,
requires a current-epoch publication after resume, and rejects fingerprint drift.
The runtime role executes the exact monitor/collector SQL in read-only transactions.
Durable counters are retained. Only the disposable fixture is removed; its
append-only History remains until the entire restored database is destroyed.
Source connections and automatic refresh remain disabled throughout the restore.

The final gate passed 279 backend tests with zero skips, 110 frontend tests,
12 Chromium scenarios, 130 discovery and 42 operations tests. Evidence:
`artifacts/verification/20261005T123634Z-bigwork-verify-e8c3c076d0ba`.
The corrected saved-image encrypted restore passed on Linux in 208.22 seconds,
including audited-control restart and monitor/collector parity. The
[deployment record](../../deploy/homeserver.md#audited-activation-diagnostics-release--5-october-2026)
records source/image hashes, live verification and the retained initial JIT-timeout
attempt. Wider ingestion remains disabled; the governed live driver/configuration,
owner-reviewed scope/date semantics, FULL image rollback, legacy-process retirement
and live outage/reconciliation/load remain open.
