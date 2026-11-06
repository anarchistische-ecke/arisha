# Structured issue workflow — development record

The V20 backend and SPA for product scope section 5.6 are merged into main.
The [6 November release record](native-image-upgrade-2026-11-06.md) supersedes the
early verification and remaining-release statements below. Saved image `424ff5b7…`
is deployed on V20 after guarded populated recovery, live migration, HTTPS/static
verification and authenticated source-refresh resumption.

## Implemented backend

- Stable UUID and human sequence number, reviewed УУТЭ relation and optional
  currently attached device; issue creation cannot create source references.
- Typed description, action/result, priority, local calendar dates, materials,
  equipment/positive quantity and controlled category/procurement values.
  Administrators can populate the two new dictionaries; no legacy business
  values or mappings are invented.
- Exact OPEN/PLANNED/IN_PROGRESS/BLOCKED/RESOLVED/CANCELLED graph in both Java and
  PostgreSQL. Resolution requires a summary and timestamp. Reopening clears the
  current resolution while immutable transition history retains the old result.
  Cancellation requires a reason and cannot be reopened through an invented edge.
- Versioned create/edit/transition/comment commands with actual active-session
  and database-role checks, source-publication lock for device relation checking,
  explicit assignment permission, bounded input and same-key response replay.
  Changed-body key reuse and stale versions are rejected; conflict responses
  contain the current issue for draft recovery.
- Atomic issue, normalized comment/transition, History, outbox and command
  receipt transactions. Domain state is not inferred into the operational profile.
- Append-only comments, transitions and receipts, no issue deletion, and runtime
  grants that deny destructive access independently of row triggers.
- Bounded issue list, comments and transitions with filter-scoped cursors.
  List filters cover УУТЭ/device, assignee, priority, state, category, ЖЭС/РСО,
  inclusive due-date range and known/missing/overdue dates. Search treats `%`
  literally. Overdue uses the Moscow calendar and excludes resolved/cancelled work.
- Bounded assignee lookup preserves disabled historical assignees while refusing
  new assignment to unavailable accounts. The list returns summaries rather than
  every long description and work log.
- Shared issue History with captured dictionary/assignee labels. Later renames
  do not rewrite earlier label meaning. Metadata projection excludes unapproved
  nested keys. External author uncertainty is representable without making up a
  local author; manual application comments require a local author.
- Authenticated HTTP endpoints for list/detail, commands, comments, transitions,
  assignees and issue History. Unsupported deletion returns 405 rather than a
  misleading internal error. No DELETE endpoint is exposed.

## Verification

Targeted verification passed **42 tests, zero skips**, including the existing
11 operational-profile and seven shared-History regressions. It exercises actual PostgreSQL migration,
the complete graph, immutable rows, source relation/field validation, nullable
external authors, original retry snapshots, revoked sessions/demoted accounts,
concurrent writers, outbox rollback, literal search, pagination scope, due-date
boundaries, retired dictionaries, historical labels and metadata privacy.
HTTP checks cover authentication, CSRF, viewer restrictions, current-resource
conflicts, shared History and method-not-allowed deletion. A separate disposable
PostgreSQL probe executes the actual provisioning file and verifies runtime
SELECT/INSERT/UPDATE for working issue fields and mutation denial for evidence.

Local evidence is under the main workspace's ignored `artifacts/development/`:
`issue-api-history-20261104.log`, `issue-api-r3-20261104.log`,
`issue-service-r2-20261104.log` and the targeted role probe. All 24 targeted recovery
installation tool tests also pass. Real production datasets were not used in Mac tests.

## SPA and API contract

OpenAPI and generated TypeScript cover the issue commands, reads, filters,
nullable authors and original command-response semantics. The working SPA replaces
its placeholder with a filtered table and board of the same paginated result.
The board explicitly displays its page coverage. Dragging a card opens the normal
reason/resolution form and cannot write before confirmation; keyboard users open
that form through the card. Creation selects a reviewed УУТЭ and optional current
device. Readers see the linked records, structured fields, local dates, comments,
work logs, normalized state timeline and before/after History. Google Sheets
remains visibly disconnected rather than claiming synchronization.

Edits send only changed fields. A conflict keeps the original draft and requires
an explicit choice for overlapping changes, preserving unrelated server values
when rebasing. Transition and comment conflicts require explicit version review.
Lost responses freeze editable inputs and retry the same body and idempotency key.
Drafts stay in memory; leaving/closing/reloading warns before discarding them.
Assignment uses bounded staff lookup; issue details return the assignee's display
name. Retired dictionary values remain visible on existing records. Administrators
can manage both issue dictionaries with the existing audited dictionary UI.

All **148 frontend tests** pass, including 13 focused issue checks covering
conflicts, lost responses, resolution verification, work-log rebasing, filtered
board coverage, drop confirmation, reader controls and navigation guards.
The 42-test PostgreSQL regression also passes after the assignee-name projection.
A new real-backend Chromium workflow covers creation, assignment, decimal quantities,
comments, blocking/resuming, verified resolution, reopening, concurrent editing,
draft-close protection, board drag confirmation and narrow-screen screenshots.
The first full gate passes all **425 backend tests with zero skips**, the real
runtime-role boundary and discovery checks. It stops at the monitor's deliberate
V19 schema-review guard. V20 creates only application-owned issue tables/functions
and issue-only triggers; it does not change the publication/control/runtime tables
read by health queries. The synthetic monitor/collector rehearsal is now reviewed
through V20 and refuses missing or newer migrations. Its actual-PostgreSQL check
must include V20. The first failure evidence is retained under
`artifacts/verification/20261104T200659Z-bigwork-verify-263e1ad4ab3c/`.
The next gate passes the backend, operator, frontend and first 16 browser checks.
The issue browser first exposed exact-label lookups that included existing control
text. Those locators now use textbox/combobox roles with accessible names. No
application data was changed to satisfy the test. The issue inspector now uses
the established padded header/body layout and readable labels on narrow screens.
All **17 real-backend Chromium workflows pass** in the fresh synthetic environment
`artifacts/verification/issue-browser-eee539971b/` (26.5 seconds), including the
complete issue lifecycle, concurrent change recovery, original-key retries through
API regressions, work log, assignment and drag confirmation. Desktop and 390px
screenshots were inspected. This browser-only run does not substitute for a fresh
full gate on the final issue source.

## Remaining delivery work

Global search now has a bounded ISSUE group using persisted UUID/INC identity,
description and linked address/device context. Closed issues and inactive historical
relations remain discoverable. Results carry application update time, labelled
«Изменено»; selecting a result opens/reopens the issue card by UUID on the same page.
Literal wildcard behavior, bounded results, stable tie-breakers and exclusion of
work-log/command payloads are covered by actual PostgreSQL tests. The updated
focused suite passes **51 backend tests with zero skips** and all **149 frontend
tests** pass. The browser flow now additionally opens the same issue by INC and UUID.
A new complete gate is required for this final search source.

[Registry/card rollups and scoped navigation](issue-rollups-2026-11-05.md) are
implemented with a read-only batch API and exact counts. Their full gate is pending.
Representative load checks and full release verification remain.
The source workbook's historical issue fields are still retained provenance;
their reviewed baseline import/normalization, Sheet bridge, event consumption,
shadow projection and conflict reconciliation remain part of the readiness plan.
V20 image/schema rollback and recovery compatibility must be demonstrated before
its release; this development work does not expand the V19 release's guards.
