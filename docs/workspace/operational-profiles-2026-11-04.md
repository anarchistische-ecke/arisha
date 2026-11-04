# Operational УУТЭ profiles — 4 November 2026

## Scope and deployment state

This V19 candidate implements manual operational-profile editing for an active
УУТЭ with a reviewed binding. Source `0c0b1a95f218027e6b9a652a17b34a91d8b2bc9e`
passes the full gate and has been prepared for Linux image build; it is not
deployed. Production is V18 with zero
business УУТЭ records. The initial-import empty state now has an explicit API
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
files to that gate. The saved-image Linux build uses
`artifacts/releases/operational-profiles-candidate-20261104/`; encrypted upgrade,
fallback and recovery checks must pass before a runtime image switch. This does
not activate wider inventory or import the 182 eligible business rows.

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
