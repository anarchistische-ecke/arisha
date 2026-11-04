# Reviewed УУТЭ baseline import — 4 November 2026

## Current state

Production remains the V17 limited pilot: zero business УУТЭ bindings, one active
device, one node, two addresses and no schemes. Public access and a working login
do not populate the business register. The V18 importer described here is under
verification; production has not been migrated or populated by this work.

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
`--field-map`. Outputs are a new private directory containing `plan.json` and
`summary.json`. Existing evidence is never overwritten.

The administrator previews the plan with
`POST /api/v1/administration/uute-imports/preview`. Applying it uses
`POST /api/v1/administration/uute-imports`, an `Idempotency-Key`, the unchanged
preview digest and a fresh same-session proof for `inventory.import` obtained
through the existing password reauthentication endpoint. Both methods require
an active administrator with `inventory.import`; the apply operation rechecks
the actual account/session under the shared account-management lock.

An import requires existing FULL ownership and the exact publication generation,
epoch, schema fingerprint and content hash. It rechecks the selected active
device/node/attachment/scheme relationships and calculator serials under the
shared publication lock. It cannot turn PILOT ownership into FULL, overwrite an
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
The public event projection includes node identity, source row, reviewed state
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
tests. The subsequent header/History changes require their own complete gate.
Actual retained-data Linux rehearsal, saved-image compatibility and recovery
proof remain to be completed for the final candidate.
Native FULL scope/date policy and source/operator acceptance remain distinct
from the old binding approvals. Production activation/import must follow a
concrete reviewed rollout; this implementation does not record those decisions.
The full readiness plan, including operational workflows, Sheets coexistence,
guarded source changes, reporting parity and departmental handover, remains open.
