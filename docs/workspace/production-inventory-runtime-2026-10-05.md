# Governed production inventory runtime — 5 October 2026

The bounded refresh engine now has a separate native production registration.
`VZLJOT_INVENTORY_ENABLED` defaults to false. Ordinary production, including
production plus verification profiles, still registers no full publisher, native
source, scheduler or operator endpoint. The explicitly enabled path requires a
pinned read-only permit before startup; an enable flag alone cannot start it.

## Registration and deployment trust

`VZLJOT_INVENTORY_PERMIT_FILE` is an absolute, nonsymlinked local file mounted
read-only for the application user. Its SHA-256 must equal
`VZLJOT_INVENTORY_PERMIT_SHA256`. The file is bounded to 64 KiB, duplicate-key JSON
is refused, and the exact version/field set, topology-v1 policy and row limits
must match. Fixture descriptors, deferred scope/date decisions, PILOT-only
compatibility and running legacy processes are refused.

The permit binds one installation UUID, candidate projection fingerprint, native
source evidence, scope/date decision, compatible FULL rollback evidence and legacy
retirement evidence hashes. The source identity binds configured host, port,
database, SELECT principal and truststore bytes, excluding passwords. SQL must
be enabled with the matching identity; the PostgreSQL installation must be labelled
Microsoft SQL Server with reads enabled and source writes disabled.
`VZLJOT_INVENTORY_RUNNING_IMAGE_SHA256` must be one of the permit's explicitly
bound application/compatible-rollback image identities.

The file is a trusted operator deployment artifact, not an authenticated owner
signature. Runtime hash/shape checks do not establish truth of assertions in a
forged operator file or prove a Docker image identity supplied through environment.
Host-side evidence validation and actual saved/running-image checks are required
before installing it. `tools/operations/inventory_production_release.py` now
reconstructs a permit from revalidated source/decision, FULL image pair/state-file
evidence, actual Docker identities, retired-process record and source/truststore
binding. Deployment preflight also reads canonical FULL control/audit and rendered
Compose environment/mounts, refusing an ACTIVE control, unreviewed image, mismatched
image pin, changed/writable permit or source configuration. See the
[Linux operator procedure](../../deploy/INVENTORY.md).
Runtime operator authentication is an additional boundary.
A real permit cannot be generated from the current deferred owner template;
production activation remains unavailable until all referenced evidence exists.
New native captures bind actual deployed SQL configuration/truststore identity into
their policy; both captures must match. Older unbound review packets remain valid
historical evidence, but are refused as runtime permits.

Every admission and publication rechecks the pinned permit and source truststore.
A changed/deleted/writable/symlinked file or changed source configuration refuses
work without reverting to fixture behavior. Fixture APIs retain their synthetic
source guard, even when the common engine is registered for native production.

## Operator control

The opt-in API is under `/api/v1/administration/inventory/{installation}`. Status
requires integrations.manage and exposes local state, policy hash and projection
fingerprint. Handoff, pause, resume and manual refresh require CSRF, an explicit
expected owner epoch, a reason and a one-use session-bound password proof for
inventory.handoff, inventory.pause, inventory.resume or inventory.refresh.
Current account/session/role state is checked under the same lock order as staff
administration. Revocation, expired sessions, changed roles and password rotation
override a cached principal or proof. Proofs and credentials are excluded from
request rendering and response payloads.

Handoff requires an existing PILOT owner at the expected epoch and no control row.
Ownership advances to FULL with its epoch, immutable application History, outbox
and ACTIVE control in one PostgreSQL transaction. No native owner is inferred or
backfilled. Source failure, missing control or permission failure cannot perform
an implicit transfer. A failed History/outbox/control write rolls back the owner
and proof consumption.

Pause advances the epoch, retains FULL ownership, publication, reading pointer
and durable counters, and fences old attempts. Its audit preserves the original
review descriptor. Resume requires PAUSED at the expected epoch; a newly installed
reviewed permit may replace the descriptor while retaining the source identity.
The new epoch requires a fresh successful publication. There is no FULL-to-PILOT
rollback operation. An application-image rollback must use a separately verified
compatible image and preserve FULL ownership.

## Capture, scheduling and diagnostics

One explicitly named native gateway uses the existing SQL connection admission,
TLS/SELECT bounds and five-query SNAPSHOT projection. The common engine retains
one call per installation, two global worker slots, a monotonic sixty-second
caller deadline, durable leases/cadence/backoff and atomic source History,
attachment intervals, outbox and topology publication. A timeout never frees a
slot before physical source return; late results cannot publish after pause,
resume, lease expiry or epoch change. Capture runs outside PostgreSQL transactions
and without inherited user/transaction thread-local state.

With `VZLJOT_INVENTORY_SCHEDULE_ENABLED=true` (default when native registration is
enabled), one timer checks due admission each second. It captures nothing while
PILOT-owned or paused, shares durable two-minute cadence and bounded failure
backoff with manual refresh, prevents timer overlap and stops admission on shutdown.
The flag can be false for an operator-controlled manual-only registration.

Read-only diagnostics and Linux monitoring now distinguish canonical fixture and
native audit descriptors. Native control requires a real application actor,
nonfixture metadata, exact descriptor hashes and the matching source label/read/
write gates. Both share the existing immutable-link, state/epoch/fingerprint and
canonical policy-hash checks. A fixture review cannot become native approval by
changing a database label. These diagnostics inspect stored audit consistency;
they do not authenticate deployment evidence or silently enable capture.

## Verification status

The full gate passed at
`artifacts/verification/20261005T144328Z-bigwork-verify-2f7c03d6ef42`:
298 backend tests with zero skips, 110 frontend tests, 12 Chromium checks,
contract/lint/build, discovery/operations/security checks and PostgreSQL role
boundaries. The tested workspace hash comparison is MATCH.
Twelve native-path integration tests use production registration, actual PostgreSQL
transactions and authenticated HTTP controls with a synthetic source and pinned
permit in a disposable schema. They cover source binding, default-off admission,
CSRF, mandatory epochs, revoked roles/password rotation, wrong/expired/consumed/
foreign-session proofs, immutable audit/outbox rollback, timer cadence, pause/resume,
late publication fencing and retained topology/counters/reading pointer after failures.
Six permit tests cover changed bytes, writable/symlinked/duplicate/oversized inputs,
candidate/rollback identity and source truststore binding. No production credentials
or live handoff are used. Enabled full-packet Linux prepare/preflight integration
is now verified by the [actual CLI exercise](native-cli-integration-2026-10-06.md);
broader requirements remain in the
[engineering execution ledger](remaining-engineering-goal-2026-10-05.md).
Deployment now runs the verified operational V16 image `f3dba0b`, with native
registration disabled; see the [recovery record](restore-image-validation-2026-10-05.md).
The separately saved
baseline from committed source `f577c68` is image
`sha256:bccda47cc88aa56b6eef829187e83336255c3d10c43d8660ab86247a13594930`,
archive SHA-256 `d7c2ff1cb09fd23a17c39c56e65904f320f6fb20c85497e4099297191edd2206`,
retained only on Linux at `artifacts/releases/native-runtime-baseline-20261005`.
Its three static files matched the gate, native classes/default-off configuration
were inspected in a never-started container, and no image was deployed. The host
guards have 15 passing tests. The updated full gate passed at
`artifacts/verification/20261005T183308Z-bigwork-verify-9d01877cd97b` with the same
298 backend/110 frontend/12 Chromium counts, 146 discovery and 57 operations
tests, zero backend skips and workspace comparison MATCH. The native source
binding/permit/mount/image guards and success/failure CI retention are included.
At that point FULL pair validation remained open. An attempted baseline PILOT restore did not
start: SSH to homeserver-ts became unavailable after the successful build. No
restore helper was uploaded or remote restore job dispatched; no deployment,
source capture, ownership or private environment change was performed.

The [6 October native FULL pair drill](native-full-rollback-2026-10-06.md) now
passes candidate/restart/rollback/return with actual `f3dba0b`/`bccda47` images,
authenticated native ownership/pause, retained topology/history/outbox/counters/
reading pointer and selected workbook verification in 176.70 seconds. It also
executes Linux source/image/file guard refusals and the actual running permit
tamper guard. All exercise resources were removed and healthy narrow production
was independently reconfirmed. These synthetic controls do not approve the source.

The separate complete-packet CLI integration now passes nineteen real Linux
commands in 417.67 seconds: prepare, enabled candidate/rollback/return/epoch-four
preflight and thirteen expected refusals. Actual Compose/SQL/native controls were
used, including authenticated resume/pause. All copied-command sources, log/state
bytes, unchanged saved archives and resource/private-root cleanup were independently
verified. Production remains healthy with native registration disabled. The new
full gate passes 331 backend (zero skips), 119 frontend, 14 Chromium, 146 discovery
and 95 operations checks; source comparison is MATCH.
