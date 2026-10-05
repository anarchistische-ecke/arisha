# Inventory writer ownership and independent pilot readings — 2 October 2026

Each installation has a durable PILOT or FULL inventory owner and an ownership
epoch. Both publishers hold the same installation advisory transaction lock and
owner-row lock before changing references. Captures still run outside PostgreSQL
transactions. A full attempt records its owner epoch; publication and failure
status reject obsolete epochs as well as obsolete attempt tokens/generations.
Full publication updates the installation fingerprint/mapping/connection observation
in the same transaction as topology, History, outbox, intervals and its pointer.
An epoch change clears prior successful-capture evidence at the next attempt;
old data stays retained but cannot authorize new pilot readings.

While PILOT owns its installation, its existing bounded topology/history refresh
continues. Under FULL ownership it publishes only immutable reading snapshots and
the independent pilot_refresh_status.current_snapshot_version. It leaves installation
metadata, all five reference groups, native source payloads, observation timestamps,
History, outbox and attachment intervals untouched. Reading publication requires a
successful full snapshot in the current ownership epoch and matching active source
device identities, serials and type identities/names. Missing or changed identities
fail with PILOT_INVENTORY_NOT_READY; the prior reading pointer/data survive.
The stored pilot snapshot must also match the configured enabled device/period scope.
Reading lookup uses the pilot pointer and its fingerprint rather than the installation's
full-topology mapping version. Existing reading cursor/export version checks remain.
Historical raw values retain their existing UNKNOWN quality; no replacement-device
historical binding or new reading-channel semantics are inferred.

V12 backfills the existing pilot owner and preserves the exact selected reading
version by joining the old installation pointer to pilot_snapshot. It never chooses
an arbitrary latest capture. An unrecognized pointer remains null/unavailable. Existing
broader snapshot installations get FULL ownership at epoch zero. Unexpected broader
state/payload inside the legacy pilot installation aborts migration with a sanitized
owner-conflict error, rolling back the schema changes. The migration affects only
application PostgreSQL, never the vendor SQL Server.

A one-way fixture handoff requires integrations.manage, the current expected PILOT
epoch and a pre-existing SYNTHETIC_FIXTURE installation. Only disposable fixtures
may use the reserved pilot UUID for coexistence verification. Unknown and real SQL
Server sources fail before capture or ownership mutation. A missing FULL owner can
be initialized only for a labelled fixture; a missing PILOT owner can be initialized
only for the reserved installation without broader state/payload. The handoff,
broader coordinator/state/publisher and status beans require verification & !production.
They are absent with production, including production plus verification. There is
no production handoff endpoint, scheduler, flag or automatic broader capture caller.
Old application processes must be stopped before the migration/cutover: they do
not implement this shared boundary. Do not transfer a live installation to FULL
while a previous pilot-only application version is running or eligible for rollback.
Production handoff/rollback governance and audit remain part of future activation.

The later [audited fixture handoff](audited-inventory-handoff-2026-10-05.md)
requires an explicit bound descriptor, atomically links ownership/control to
History/outbox and provides pause/resume at new epochs while retaining FULL
ownership. It adds no reverse transition or production activation. The original
two-argument fixture handoff is replaced by the descriptor-taking method.

Fixture status distinguishes OWNERSHIP_PENDING, NEVER_PUBLISHED, FAILED, UNKNOWN
(future success time), STALE (at least 300 seconds since full success), and FRESH.
It returns sanitized reasons, ownership epoch, generation and attempt/success times.
Fresh pilot readings cannot make a stale/failed inventory status fresh. This read-only
fixture API is not a deployed monitoring signal, an outage alert or proof of the
five-minute production detection target. Durable production health, metrics,
scheduling/retries and permission-checked refresh remain to be implemented after
native source mapping/consistency review.

Disposable PostgreSQL tests exercise handoff before initial full publication, full
native payload preservation, independent reading API versions, identity mismatch/
retirement/scope refusal, reading insert rollback, failure/staleness/recovery,
ownership epoch fencing, and two concurrent writers waiting on the same transaction
lock. Upgrade tests run V11 then V12 with selected/unselected/unknown reading versions
and conflicting legacy state. Production profile and permission tests cover the
activation boundary. Full gate and deployment evidence are recorded in the plan.

Next: obtain native SQL Server 2012 projection/type/isolation evidence and review
source-local date/time semantics and capture scope, then implement governed
production activation and monitoring. The broader SQL adapter still requires existing
SNAPSHOT isolation and an approved projection fingerprint. No vendor writes, UUTE
binding import, unresolved mapping approvals, or wider production ingestion are
introduced. Operational/work modules, remaining column groups and compatibility XLSX
remain open. Phase 1 remains unaccepted.
