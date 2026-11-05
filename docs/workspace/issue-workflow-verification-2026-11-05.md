# Issue workflow and search verification — 5 November 2026

The isolated branch `codex/readiness-issues-20261104`, source
`b04a465727aaafbf4669c286d76325797f00486a`, passes the complete gate
`20261104T235700Z-bigwork-verify-33e8d951f681`. It is not deployed or merged into
the production release. Production remains the verified V19 image with complete
read-only inventory and 182 reviewed УУТЭ records.

## Verified behavior

The issue API, V20 schema, OpenAPI/generated types and SPA support creation on a
reviewed УУТЭ with an optional current device, controlled category/procurement
values, priorities, assignment, typed local dates, work/material fields, immutable
comments/work logs and the exact reasoned state graph. Resolution requires a result;
reopening clears current resolution while retaining historical evidence. Cancellation
is terminal. Actual account/session/permission checks, optimistic versions, immutable
idempotent receipts, History and outbox commit together.

The table and board use the same filtered paginated result. Board coverage is
explicit; dragging opens the normal transition form without committing a write.
Card forms retain drafts through conflicts, require choices for overlapping edits,
preserve unrelated current values and retry uncertain submissions with the same
body/key. Drafts stay in memory, with close/navigation/reload protection. Desktop
and narrow-screen screenshots have been inspected.

Global search adds a bounded ISSUE group with stable UUID/INC identity, bounded
description and linked address/device context. Closed issues remain discoverable
when source references become inactive. Literal wildcard handling, stable result
ordering and group limits are enforced. Work logs/command bodies are not search
payloads. Issue timestamps are application update times, shown as «Изменено».
Selecting an issue result opens and reopens its authoritative card by UUID.

## Evidence

- 427 backend tests, zero skips; actual PostgreSQL runtime-role boundary passes.
- 153 discovery and 338 operator tests; security and verification-tool stages pass.
- 149 frontend tests, API generation, lint, build and packaged runtime checks pass.
- All 17 real-backend Chromium flows pass, including the complete issue lifecycle,
  work log, assignment, decimal material quantity, verified resolution/reopening,
  concurrent edit recovery, rejected draft-close, drag confirmation, and searching
  the same issue by both INC and UUID to reopen its card.
- 601 committed source files and six static assets are bound into the evidence;
  `workspace-comparison.json` is MATCH with no source changes during the gate.

The gate evidence stays in the issue development worktree under
`artifacts/verification/20261104T235700Z-bigwork-verify-33e8d951f681/`.
Tests use disposable synthetic data, with real external source access disabled.

## Remaining work

Registry/card issue rollups and linked navigation, representative workflow/load
coverage, V20 saved-image/native FULL compatibility and populated recovery evidence
remain before release. The live native permit is still bound to the verified
V19/V18 image pair; this gate does not authorize replacing it with an unverified
image or silently broadening source scope.

Reviewed historical operational/issue baseline normalization, Sheets event capture,
projection/conflict handling, guarded source changes, reading/report parity and
full-host/human acceptance remain part of the original readiness plan. No historical
fault cell is silently turned into a current issue and no Sheet/vendor write was
enabled by this implementation.
