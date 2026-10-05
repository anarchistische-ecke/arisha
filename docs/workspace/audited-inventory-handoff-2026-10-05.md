# Audited fixture handoff and refresh recovery — 5 October 2026

The fixture ownership service now requires an `InventoryHandoffReview` descriptor
for a PILOT-to-FULL handoff. Its canonical policy hash binds the installation UUID,
projection fingerprint, source-evidence hash, application and compatible rollback
image hashes, compatibility-evidence hash and the fixed mapping/scope/date/rollback
policies. Hash inputs must be complete lowercase SHA-256 values. The descriptor's
version is explicitly `inventory-fixture-handoff-v1`; supplying hashes is not
proof that referenced evidence was reviewed or that an image is compatible.

The scope remains the complete bounded topology-v1 projection, including hidden,
excluded and multiple-attachment records, with 10,000 rows per group. Native local
timestamp values remain in the source payload; displayed verification/scheme dates
use the local date part without inventing a timezone or UTC conversion. The only
recovery policy provided here is to pause full refresh and retain FULL ownership,
then use a separately verified compatible application image. There is no reverse
FULL-to-PILOT operation or authorization to run a legacy pilot-only image.

## Transactional control and audit

V14 creates an initially empty `inventory_activation_control` table. It never
backfills decisions for existing installations or changes their owner, reading
pointer or runtime counters. A fixture handoff holds the shared installation/owner
locks, checks the expected PILOT epoch, advances the FULL epoch, writes History
and its linked outbox message, then stores ACTIVE control linked to that audit ID.
All writes share one PostgreSQL transaction. Any audit/outbox/control failure
rolls back the ownership change as well.

The audit retains before/after owner, epoch and control state, policy hash and
the technical descriptor. It records an application principal's user ID when one
is present and rejects required password rotation. Mock fixture principals remain
explicitly labelled `FIXTURE_PRINCIPAL`, with no invented person ID. Credentials,
free-form reasons, user names, vendor rows and session secrets are not serialized.
The fixture methods still require `integrations.manage`; no new HTTP route exists.

Pause and resume require the current expected epoch and the existing descriptor's
policy hash. They each advance the epoch. Pause retains FULL ownership and every
published topology/reading row, pointer, payload and success observation; it stops
new manual, due and low-level fixture attempts. An older captured result cannot
publish at the new epoch or overwrite its failure status. Already executing source
calls retain the bounded worker's physical-return and interruption behavior; pause
does not forcibly cancel a JDBC call.

Resume accepts the identical descriptor and returns to ACTIVE at a new epoch.
It does not revive an old timer registration or certify an old snapshot as current.
A newly registered timer must pin the resumed epoch; a successful full capture in
that epoch is still required before another pilot reading refresh can publish.
Existing durable counters survive; subsequent admission uses the established epoch
and lease rules. Different evidence/image hashes require a future explicit policy
replacement workflow, rather than silently changing a paused installation's review.

## Refresh admission and integrity

Admission and publication validate control against its immutable linked audit:
entity/installation, source, precision, epoch, state, policy hash, projection
fingerprint and exact technical metadata. A changed or missing control record
returns `INVENTORY_ACTIVATION_CONFLICT`. Deleting control cannot fall back to an
unreviewed fixture once the handoff audit exists. A valid paused record returns
`INVENTORY_REFRESH_PAUSED`. The fixture status reader reports PAUSED or
ACTIVATION_CONFLICT explicitly; neither is presented as fresh inventory.

Validation runs while holding the shared ownership locks. Publication additionally
rejects a captured projection fingerprint different from the reviewed fingerprint
before any domain mutation. Legacy low-level synthetic publication fixtures with
no handoff audit retain their test primitive; that exception remains confined to
`SYNTHETIC_FIXTURE` and is not an activation path for native SQL sources.

## Verification and production boundary

Seven additional PostgreSQL regressions cover bound handoff/audit/outbox records,
pause/resume and late publication, review drift, changed/deleted/forged control,
capture fingerprint drift, atomic rollback of all three transitions, concurrent
pause and actor/password-rotation handling. Two descriptor regressions cover hash
binding and invalid evidence. Existing coexistence epoch and permission tests now
exercise the audited transitions; migration coverage proves no approvals are
fabricated. Full-gate results are recorded in the readiness plan.

The ownership/coordinator/publisher/scheduler remain under
`verification & !production`; real-source labels are refused. This increment is
source verification only. Production on `homeserver-ts` retains V13 and its existing
inventory-diagnostics image. V14 must be migrated with the maintenance role during
a future application release; it has not been applied to production here.

Before a live handoff, the production driver still needs reviewed source scope and
date semantics, actual evidence/provenance validation, binding to the running image,
verified compatible rollback images and a stopped/retired legacy-process policy.
Operator authorization/reauthentication, production configuration and physical
source outage/reconciliation/load evidence also remain required. This descriptor
does not provide these approvals. Wider ingestion remains disabled and Phase 1
remains unaccepted.

## Subsequent deployment

The later [source-admission release](../../deploy/homeserver.md#source-admission-release--5-october-2026)
includes this verified source and applies V14 as empty production storage.
Fixture handoff/scheduling beans remain excluded from production; deployment
does not approve live handoff or widen ingestion. The earlier source-retention
assessment above describes its original verification point.
