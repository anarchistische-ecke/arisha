# Reviewed УУТЭ baseline import — 4 November 2026

## Current state

The reviewed importer is deployed and verified within the
[V19 operational-profile release](operational-profiles-2026-11-04.md); production
data has now been populated by the owner's explicitly approved
[live rollout](native-data-rollout-2026-11-04.md): 182 reviewed УУТЭ bindings,
40 addresses, 386 nodes, 2,247 devices, 2,269 attachments and 385 schemes. FULL
native refresh is active. The import receipt, preserved original inputs,
182 paginated register rows and 182 matching History events reconcile. A fresh
encrypted post-import backup and the actual populated FULL restore pass
(443.89 seconds; one committed import verified against preserved originals;
production unchanged and temporary resources removed). The fresh populated
standalone bundle also passes its actual archived bootstrap in 489.12 seconds
using fully verified updated recovery-tools source. No vendor or Google Sheets write was enabled. One changed old approval,
225 unresolved content rows and 652 excluded source rows remain outside the import.

The earlier V18 deployment completed at `2026-11-04T11:52:49.941540+00:00`, image
`49336a7a0c01df94940194506a5e3f19ca06ae9bfc7714734a5ccef69dca6fff`,
source `2bcdf63fa829b87b3b7f553dafb9ac19c05c53f7`. Authenticated verification
confirmed the retained administrator account, readable original password-reset
audit, import permission and unchanged pilot counts. All six public static assets
matched the verified release. A fresh encrypted backup completed at
`2026-11-04T11:55:45.917770+00:00`; the actual archived bootstrap restored the
application in isolation and removed its owned resources (446.99 seconds).

The first native FULL compatibility drill stopped when the isolated application
could not read its synthetic production permit/trust context. Its original logs
are retained under `artifacts/releases/baseline-import-native-full-20261104/`.
The fixture now sets runtime-readable directory/file permissions independently
of the operator umask. The fresh `baseline-import-native-full-20261104-r2`
drill passed all four phases in 172.78 seconds: candidate, candidate restart,
fallback and candidate return. Retained FULL state hashes agree, guard probes
passed, source calls were forbidden and all owned resources were removed.
Compatibility record SHA-256:
`0adda2986414c0252b9e480b8d416da66bc5e63ffc4d07b352c1b55f9cd45c50`.
Neither drill changed production ownership or topology; synthetic compatibility
does not approve actual source scope or create production business mappings.

A fresh read-only discovery capture completed on Linux at
`2026-11-04T02:36:15.169012+00:00`. It contains 40 addresses, 386 nodes, 2,247
devices, 2,269 attachments, 385 schemes, 95 scheme definitions, 352 types and 85
TGK01 rows. This diagnostic capture does not claim transactional consistency or
approve channel, time, quality or reporting semantics.

Revalidation against the original retained workbook, identities, review packet
and owner decisions found **182 unchanged unambiguous approvals and one approval
requiring review**. The latter has changed candidate and bound-source context;
its current binding fails structural validation. The previous October result
of 183 unchanged approvals is historical and must not authorize this row now.
No replacement decision or approval timestamp was generated. The other 225
unresolved content rows and 652 excluded source rows remain outside this import.

Private Linux evidence, relative to `/home/appserver/vzljot-operations`:

- `artifacts/discovery/current-20261104-onboarding/`
- `artifacts/discovery/review-20261104-onboarding/`
- Revalidation SHA-256:
  `5003a9521a79ab8fd0c5c6733ebc0c7b9ed9a9f440578dc437dff2fdbff984c8`

Raw workbooks, identities, decisions and plans remain on Linux. This record
contains aggregate results only.

## Import contract

`tools/discovery/prepare_uute_import.py` validates the original input hashes and
decisions, reproduces the retained reconciliation, regenerates current row
evidence, and independently recomputes continuity before preparing a private
plan. All 44 A:AR header checks must be present and compatible with the field
map; a binding approval cannot override an incompatible workbook layout.
It includes only unchanged approved rows. It never creates approvals,
publishes source topology or calls the import API. The inventory input must be
an actual published pointer with `installationId`, `generation`, `ownerEpoch`,
`contentHash` and `schemaFingerprint`; the tool does not invent that pointer.

The input arguments are `--old-report`, `--old-identity`, `--old-packet`,
`--decisions`, `--current-identity`, `--current-report`, `--current-packet`,
`--revalidation`, `--workbook`, `--inventory`, `--output` and optionally
`--field-map`. Outputs are a new private directory containing `plan.json`,
`summary.json` and private `inputs.json` with original input paths/hashes for the
[source-preservation step](baseline-source-preservation-2026-11-04.md).
Existing evidence is never overwritten.

The administrator previews the plan with
`POST /api/v1/administration/uute-imports/preview`. Applying it uses
`POST /api/v1/administration/uute-imports`, an `Idempotency-Key`, the unchanged
preview digest and a fresh same-session proof for `inventory.import` obtained
through the existing password reauthentication endpoint. Both methods require
an active administrator with `inventory.import`; the apply operation rechecks
the actual account/session under the shared account-management lock.

An import requires existing FULL ownership and the exact publication generation,
epoch, schema fingerprint and content hash. It rechecks the selected active
device/node/attachment/scheme relationships, calculator serials and exact reviewed
node/device/type/address-ancestry/scheme context under the shared publication
lock. A newer generation pointer cannot authorize changed reviewed context.
It cannot turn PILOT ownership into FULL, overwrite an
existing business binding, or import only the successful half of a blocked batch.

Business IDs derive from installation/node/scheme identity. Workbook coordinates
and the legacy ordinal remain provenance. Reference values project into the
existing registry, with all A:AR cell types, raw values and formula caches retained
in the private receipt. AS:AZ helpers are rejected; J must remain empty and has
no displayed projection. Formulas are never executed. Operational, issue and
calculated cells are retained as evidence; their workflow import and recomputed
values remain separate unfinished work under the delivery plan.

Each binding, original external reviewer/time/reason, immutable import receipt,
History event, outbox event and consumed proof commit together. Repeating the
same key/plan returns the persisted receipt without duplicating data or consuming
another proof. A changed plan with that key is rejected. Runtime database grants
allow receipt INSERT/SELECT and deny UPDATE/DELETE/TRUNCATE; row triggers also
reject mutation. External decisions are not attributed to the importing account.
Hash validation provides evidence continuity, not independent authentication of
an external reviewer.

Supported import events appear in the shared History workspace for readers of
the inventory, with filters for УУТЭ, import event and changed reference state.
The shared event projection includes node identity, source row, reviewed state
and import receipt ID. Private cell contents, external reviewer details and
workbook hashes remain outside the History response. Existing personal view and
export events retain their owner-only boundary.

The account audit reader also accepts the historical `activeSessions` field name
from the owner-requested SSH password recovery. The original immutable event is
preserved.

## Verification and remaining acceptance

The targeted PostgreSQL run passes 58 tests with zero failures or skips across
the importer, existing inventory publication, account administration and History. Import
coverage includes HTTP authorization/CSRF, fresh action-specific proofs, changed
publication and relationship rejection, raw cell preservation, stable IDs,
idempotent retries, immutable receipts, revoked/demoted actors, and full rollback
after an injected outbox failure. Six plan-builder regressions pass, including
mixed unchanged/changed approvals, tampered evidence and incompatible headers.
The History regression verifies cross-user visibility of the supported business
event while rejecting private source/reviewer fields and unrelated events.

Initial source `b806862` passes full gate
`20261104T025256Z-bigwork-verify-1ad8aefa50aa`: 378 backend tests with no skips,
151 discovery tests, 328 operations tests, 123 frontend tests and 15 browser
tests. Final source `2bcdf63fa829b87b3b7f553dafb9ac19c05c53f7` passes full gate
`20261104T110333Z-bigwork-verify-8d879aef3d00`: 379 backend tests with no skips,
152 discovery tests, 328 operations tests, 124 frontend tests and all 15 browser
tests. Its 555 source files and six static assets are bound into the release.

Linux candidate `artifacts/releases/baseline-import-candidate-20261104-r2/`
is `BUILT_VERIFIED_NOT_DEPLOYED`, image
`sha256:49336a7a0c01df94940194506a5e3f19ca06ae9bfc7714734a5ccef69dca6fff`,
application JAR SHA-256
`d6262535ded51b97ebbd60a1862f35d38688259c374c6645cbdd4c0899be5cee`.

The consistent read-only native capture at
`artifacts/discovery/native-inventory-20261104-onboarding/` passed all five
projections, with snapshot SHA-256
`9e41c1c3443cd8e7ea696dd2ddd230575dd27f5225a529be2a6430147c4f82b6`.
The retained-data rehearsal seeded its topology into a disposable source-disabled
database under a separate installation identity. It did not exercise or authorize
production native publication. Its plan cannot be reused for production.

Final rehearsal `artifacts/releases/baseline-import-rehearsal-20261104-r3/execution.json`
passes in 203.01 seconds: 182 reference profiles, every paginated register row and
detail, all original cell values and approval instants, safe retry, 182 History
events and 182 matching outbox events reconcile. The app then runs the current
production image `b6a5e078…` against those imported rows and returns to the
candidate. Every row/detail and complete retained business/provenance/History/
outbox/ownership/pointer digest remains unchanged in both phases. The candidate
again returns the original idempotent receipt, and shared History exposes exactly
the 182 imports without private metadata. All disposable resources were removed.

The first rehearsal's final assertion compared equivalent UTC timestamp
spellings (`Z` and `+00:00`); that failed verification record remains retained.
A fresh corrected run reconciled exact instants before the final three-phase
rehearsal. No source cell or original review file was rewritten to pass a check.

Read-only release preflight passes at
`artifacts/releases/baseline-import-preflight-20261104/`. Seven operation/schema
dependencies were hash-checked against verified source and installed with prior
files retained under `artifacts/releases/baseline-import-operator-20261104/`,
while holding backup, monitor and collector locks. No runtime image, source
configuration or ownership changed during tool installation. Encrypted production
upgrade, fallback and exact-restore preparation completed at
`artifacts/releases/baseline-import-preparation-20261104/`. Deployment is
`artifacts/releases/baseline-import-application-20261104/execution.json`, status
DEPLOYED_VERIFIED, and actual archived-bundle recovery passed at
`artifacts/releases/baseline-import-bundle-exercise-20261104/exercise.json`.
The original build record is retained unchanged; the verified deployed alias is
`artifacts/releases/baseline-import-deployed-20261104/`.

Native FULL scope/date policy and source/operator acceptance remain distinct
from the old binding approvals. Production activation/import must follow a
concrete reviewed rollout; this implementation does not record those decisions.
The full readiness plan, including operational workflows, Sheets coexistence,
guarded source changes, reporting parity and departmental handover, remains open.
