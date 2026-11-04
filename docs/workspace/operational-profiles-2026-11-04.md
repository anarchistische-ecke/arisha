# Operational УУТЭ profiles — 4 November 2026

## Scope and deployment state

This V19 release implements manual operational-profile editing for an active
УУТЭ with a reviewed binding. Source `0c0b1a95f218027e6b9a652a17b34a91d8b2bc9e`
passes the full gate and its saved Linux image is deployed and verified.
Production is V19 with **182 reviewed business УУТЭ records** after the
[explicitly approved full inventory/import rollout](native-data-rollout-2026-11-04.md). The initial-import empty state now has an explicit API
warning and explains why connecting Vzljot does not populate the business register;
a zero-result search after import retains the ordinary filtered-empty message.

All 22 OPS fields from the A:AR field map are editable through the УУТЭ card:
work principle, heat source, primary admission act date, operational state, portal
state, access and key-location notes, sanitary/lighting notes, signal
description/value, communication and project state, readiness/reason, РСО
application numbers/dates, inspection dates and commissioning comment.
Reference identity, ISSUE, CALC and
AS:AZ helper fields cannot be changed through this endpoint. Historical workbook
operational cells remain retained evidence; they are not silently promoted into
current operational values. Application-date comparison is computed from the
current dates. Source timestamps are not converted into an inferred timezone.

## Edit, dictionary and audit contract

GET/PATCH `/api/v1/uutes/{id}/operational-profile` use the shared УУТЭ version.
`operations.edit`, an active actual account/session, expected version, an
idempotency key and a reason are required to edit. Profile, version, immutable
command receipt, History and outbox commit together. A retry with the same actor,
key and body returns the original committed profile; a different body is rejected.
Revoked/demoted sessions cannot edit or read a replay receipt. Reference fields
and original workbook evidence remain unchanged.

The editor preserves the user's draft on conflict and presents old, current and
draft values. It requires explicit choices for overlapping edits, retains other
concurrent changes, then allows a deliberate save against the new version. It
warns before discarding a dirty draft and clears in-memory drafts on unmount.
Unknown network outcomes retain the original idempotency key for retry.

The administrator's operational dictionaries support create, rename and retire
through `dictionaries.manage`. Codes are stable; labels are normalized for
uniqueness within a dictionary. Retiring a value preserves existing references
but prevents new selections. Known operational/readiness/portal/work-principle
values are seeded from the field map; communication/project dictionaries
start empty for actual organizational choices. Portal values remain YES/NO/UNKNOWN.

Shared and embedded УУТЭ History display operational edits, reasons, versions and
the dictionary labels captured at the time of each event. A later dictionary
rename cannot rewrite the meaning of earlier history. Nested label metadata is
projected through a bounded allowlist. V19 runtime grants deny modification of
committed command receipts, and row triggers reject UPDATE/DELETE.

## Reviewed import context

The next importer additionally carries the exact reviewed node name, device
name/serial/type, leaf-to-root address ancestry, and scheme name/definition/local
start. Preview and apply compare these to the actual published cache, independently
of the supplied generation/content pointer. Supplying a newer pointer cannot
make an old reviewed address or device context eligible. The private plan builder
derives this context only from the identity whose continuity was revalidated.
Fractional source-local time precision is preserved. GUID-only source details
remain part of retained external review evidence; this does not claim a new
transactional vendor capture or authorize outstanding business decisions.

## Verification and remaining work

Targeted backend verification passed 55 tests with no skips, including stale
source context despite a current publication pointer, local timestamp precision,
atomic rollback, revoked roles/sessions, dictionary retention, idempotent replay,
concurrent writers and the HTTP conflict contract. The complete gate
`20261104T161621Z-bigwork-verify-9b3e55d2d3ab` passed **401 backend tests with
zero skips, 153 discovery tests, 337 operator tests, 135 frontend tests and 16
Chromium workflows**, plus database role boundaries, security/tool checks, API
generation, lint, production build and packaged-runtime contract. Source
comparison is MATCH. The actual browser edit/conflict flow preserves the draft,
retains unrelated concurrent changes, explicitly resolves overlap and displays
all three committed edits in the card and shared History. The card stays open
after save while its registry and embedded history refresh; conflict values and
the choice control fit the narrow side panel.

Release-source preparation binds all 573 committed source files and six static
files to that gate. The verified saved-image Linux build is
`artifacts/releases/operational-profiles-candidate-20261104/`, image
`b63fb1da5b52bf1008577a796c0df9373efadfb32dc790e5baac01edd3982967`, JAR
`84fc12dedc433dc6c4e989eaa53c5c6671001609eeb667729e6c9526c465f184`.
All six static files match. Seventy operator/discovery/schema files were checked
against that source, with changed files installed under backup/monitor/collector
locks and previous copies retained. Existing Linux Git ignore rules were preserved
while adding the private-baseline exclusion.

The Linux retained-data rehearsal
`artifacts/releases/operational-profiles-rehearsal-20261104-r2/execution.json`
passed in 178.63 seconds. It exercised all 182 currently eligible mappings,
strict reviewed-source context, every paginated row/detail, original cells and
approval instants, immutable receipts, shared History and an operational edit
with leading-zero application number and safe retry. It then ran the current
production V18 image and returned to V19. All business/evidence/operational
tables and audit/outbox hashes survived; the exact operational profile and its
retry receipt were readable after return. The fixture's original V18-only schema
assertion was updated to require V19, using a fresh report; its initial failed
record is retained. All disposable resources were removed. This rehearsed
retained source data in isolated services, not the native publisher or production
activation, and recorded no new owner decisions.

Encrypted production preparation completed at
`2026-11-04T16:59:55.248254+00:00` under
`artifacts/releases/operational-profiles-preparation-20261104/`. Its candidate
upgrade, fallback/return and fresh exact-image recovery proofs passed.
Deployment completed at `2026-11-04T17:06:39.539205+00:00` in 339.99 seconds;
`artifacts/releases/operational-profiles-application-20261104/execution.json`
is DEPLOYED_VERIFIED. Schema V19, trusted HTTPS, role boundaries and all six
static assets were verified; existing mounts/configuration/trust were preserved.

Authenticated administrator verification passed using the existing account and
unchanged password. Its original password-recovery audit is readable, the
initial-import warning is present, all 17 seeded dictionary entries are available
and the operational History filter works. The verification session logged out.
The live scope remains zero business УУТЭ and one active pilot device.

A fresh encrypted backup completed at `2026-11-04T17:09:18.741014+00:00`, status
VERIFIED_LOCAL. The deployed alias is
`artifacts/releases/operational-profiles-deployed-20261104/`; the original
BUILT_VERIFIED_NOT_DEPLOYED build record remains unchanged. The fresh standalone
recovery bundle is packaged under `backups/recovery-bundles/operational-profiles-20261104/`.
Its actual archived bootstrap exercise passed in **441.05 seconds** under
`artifacts/releases/operational-profiles-bundle-exercise-20261104/`, scope
ISOLATED_BUNDLE_BOOTSTRAP, production unchanged and owned restore resources
removed. The preserved-baseline verifier ran successfully against the current
zero-import database.
The first launcher invocation rejected an unsupported positional argument before
starting an exercise; the corrected invocation uses `--operation exercise` and
reuses the already verified bundle. Original operator logs are retained.

This release does not activate wider inventory or import the 182 eligible
business rows into production. Isolated recovery evidence does not complete the
remaining full-host exercise, business-data acceptance or departmental handover.

The exact deployed V19 image also passed its four-phase FULL inventory
compatibility drill in 177.82 seconds, with the V18 image as fallback and source
calls forbidden. Fresh deployed-adapter capture and full-identity revalidation
are retained on Linux. The [concrete data rollout proposal](native-data-rollout-2026-11-04.md)
is ready for the separate owner scope/date decision; its template remains DEFER.

This does not complete Phase 2. The operational registry's full status/filter
workflow, historical OPS normalization/import, issue lifecycle, assignments,
comments, materials/procurement, Sheets shadow/conflict reconciliation, guarded
source changes and reporting parity remain to be implemented and accepted under
the delivery/readiness plans. FULL activation and actual baseline import are
separate actions with current source/business evidence. The
[source-preservation tool](baseline-source-preservation-2026-11-04.md) is
implemented and covered by the full gate. Original source artifacts
must be staged into the encrypted-backup-covered private directory before an
actual production import; a successful database import alone does not prove that
the original workbook and review packet have been preserved for recovery.
