# Issue workflow and search verification — 5 November 2026

The issue workflow is merged into main at `aa487ad`. The current release candidate
is the exact tested `d935020…` source and saved Linux image `424ff5b7…`; the
[6 November technical upgrade record](native-image-upgrade-2026-11-06.md) contains
the final full gate, byte identity, direct native rollback and encrypted retained
recovery evidence. Fresh populated release preparation is running; production
still uses V19 with complete read-only inventory and 182 reviewed УУТЭ records.
The earlier candidates, failures and passing gates below remain historical
evidence. Older drill cleanup claims cover declared resources; the final native
and encrypted drills additionally verify named/anonymous mounted volumes absent.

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

Read-only [issue summaries and linked registers](issue-rollups-2026-11-05.md) are
also implemented: exact counts, a bounded five-issue preview, the seven W/AD:AI
concepts, latest resolved result, УУТЭ/device scope distinction, retained personal
layouts and links to explicitly filtered issue lists. Summary reads do not change
source/operational/history state and unavailable observations do not become zero.

## Evidence

- 434 backend tests, zero skips; actual PostgreSQL runtime-role boundary passes.
- 153 discovery and 338 operator tests; security and verification-tool stages pass.
- 157 frontend tests, API generation, lint, build and packaged runtime checks pass.
- All 17 real-backend Chromium flows pass, including the complete issue lifecycle,
  work log, assignment, decimal material quantity, verified resolution/reopening,
  concurrent edit recovery, rejected draft-close, drag confirmation, and searching
  the same issue by both INC and UUID to reopen its card.
- 608 committed source files and six static assets are bound into the evidence;
  `workspace-comparison.json` is MATCH with no source changes during the gate.

The gate evidence stays in the issue development worktree under
`artifacts/verification/20261105T013550Z-bigwork-verify-ae04e78759bd/`.
Tests use disposable synthetic data, with real external source access disabled.

## Saved-image rollback and first expanded load

The saved V20 image `0b821be7…` passes the native FULL restart/current-V19
fallback/V20-return drill in 202.97 seconds. Synthetic issue creation, edit, work
log, resolution and reopening use authenticated commands. All four phases retain
identical topology/control/reading and issue hashes, including six immutable
command receipts, six History events, six outbox rows, three transitions and one
work log. After returning to V20, original-response retries and stale-write
rejection pass. The private Linux proof is
`artifacts/releases/issues-native-full-20261105-r2/compatibility.json`; owned
resources are removed. The first attempt used an undersized synthetic edit key;
its evidence is retained and the operator key was corrected before the passing run.

Operator source `5a86179` also passes its full gate
`20261105T030835Z-bigwork-verify-323ee5c3be83` (434 backend, 153 discovery,
341 operator, 157 frontend and 17 browser workflows). The runtime source remains
`422ad608…`; these operator changes do not silently replace the saved image.

The first expanded representative load uses 25 accounts, twice the measured
source topology (4,494 devices, 772 nodes, 80 addresses, 770 schemes), 816
synthetic УУТЭ and an adverse distribution of 2,928 synthetic imported issues.
All 1,000 actual issue commands, 250 create retries, 250 comments/transitions,
3,178 final issues and linked History/outbox rows reconcile. All 25 inventory and
25 31-day reading workbooks reconcile. Inventory and issue reads meet their
latency targets, but issue writes/retries fail the two-second p95 target
(2.30–2.58 seconds). This is a failed performance gate, not deployment approval.
The Linux proof is
`artifacts/releases/issues-representative-load-20261105/representative-load.json`.
The shared account-administration fence removes serialization between distinct
operators while retaining exclusive account/session rows and exclusive account
administration. Two real PostgreSQL concurrency tests prove independent progress,
admin exclusion and denial after a waiting actor is demoted. Source
`922544e5cdedfa0465f0d0ec519632240d13461e` passes full gate
`20261105T032440Z-bigwork-verify-06835ddcdbda`: 436 backend tests without skips,
153 discovery, 341 operator, 157 frontend, 17 browser workflows, 612 source files
and six static assets. The new Linux image `e9e6466d…` is built/saved from that
exact source. Its repeated native FULL rollback/return proof passes in 199.49
seconds at `artifacts/releases/issues-native-full-20261105-r3/compatibility.json`,
with identical four-phase hashes and all owned resources removed.

The revised image also passes the retained-source baseline/OPS/issue rehearsal in
242.54 seconds at
`artifacts/releases/issues-retained-rehearsal-20261105-r2/execution.json`. All 182
register rows and detailed bindings, 8,008 source cells and original approval
instants, import receipt/History/outbox, manual OPS profile and replay, and the
new issue's six commands/work log/three transitions survive restart, current-V19
fallback and V20 return. Shared import History and original response retries pass.
This rehearsal uses retained real source data on Linux with source access disabled;
it does not simulate a new owner approval or native source publication. The first
attempt had an incorrect retained-review directory; it failed before import and
its owned resources were removed. The corrected repeat passes. The revised load repeats all data/command/workbook reconciliation successfully.
Edit/comment/transition/retry p95 now passes (1.27–1.69 seconds), while creation
(2.29 seconds) and the device register (2.16 seconds) still miss the target. This
second failure is retained at
`artifacts/releases/issues-representative-load-20261105-r2/representative-load.json`.

Source `a8174da640b174fb8c52583a9b0075349dd9d893` additionally shares relation-read
locks while preserving exclusive publication/import fencing, and aggregates active
attachment membership once for device filters. A real concurrent publication test
proves creation waits and rechecks a binding changed to ambiguous before allowing
any issue. Its full gate `20261105T040857Z-bigwork-verify-80ef7e2560f1` passes
437 backend tests without skips, 153 discovery, 341 operator, 157 frontend and 17
browser workflows; all 612 source files and six static assets match. The resulting saved image `359c34c2…` passes native FULL restart/fallback/return
in 344.10 seconds (`artifacts/releases/issues-native-full-20261105-r4/compatibility.json`)
and the complete retained-data baseline/OPS/issue rehearsal in 393.26 seconds
(`artifacts/releases/issues-retained-rehearsal-20261105-r3/execution.json`). These
non-performance drills ran alongside one another, with independent confined
resources; all owned resources were removed. Their elapsed times are not load
measurements. The third representative load runs separately afterward and
reconciles every command/retry and all 50 workbooks. All issue routes pass p95
(creation 1.916 seconds; edit/comment/transition/retry 1.530–1.892 seconds), while
the device register remains above target at 2.133 seconds. Its failed proof is
retained at `artifacts/releases/issues-representative-load-20261105-r3/representative-load.json`.

Review of the harness then found that its warm-up belongs to the worker-disabled
process, which is restarted before measuring. Operator source `97485f3` adds an
isolated two-key export-claim gate and warms the exact measured process after
restart. Both queues must retain all 25 jobs until warm-up completes; the gate
connection is then removed before interactive measurement. Cold readiness time and
post-restart warm-up route metrics are reported separately. The 25-account request
mix, latency targets, actual generation-overlap requirements and all data oracles
remain in force. Earlier cold-start/load failures are retained; the warm-load
repeat cannot be described as proof of a cold first-page two-second target.
This changes operator code only; the saved runtime remains `359c34c2…` from
`a8174da…`.

Disk capacity was recovered by removing two exact unused Maven cache entries from
earlier builds today and 37 older entries whose three parent steps match this
project's Docker build. Each entry was separately checked as reclaimable and
unshared; no broad prune was used. Runtime image/container/volume inventories were
identical before and after cleanup. Saved application/fallback images, source
archives, recovery bundles, database volumes and today's latest build cache remain.
The two records show 327,204,864 and 4,049,317,888 bytes recovered; free space after
the second cleanup is 6,518,804,480 bytes before the next isolated load.

## Verified warm-load repeat on the saved candidate

Operator source `97485f365fab37bc791f4dfd8bc79da5bec48477` passes full gate
`20261105T045334Z-bigwork-verify-16cc5f438710` with 437 backend tests without skips,
153 discovery, 341 operator, 157 frontend, 17 browser workflows, 613 source files
and six static assets. Its only differences from runtime source `a8174da…` are
the export-claim gate and representative-load operator; application sources are
identical and the saved runtime was not rebuilt.

The actual saved image passes the warm 25-account representative exercise in
438.31 seconds at
`artifacts/releases/issues-representative-load-20261105-r4/representative-load.json`.
All 20 measured routes pass (250 requests each). Device-register p95 is 1.971
seconds; issue create/edit/comment/transition/retry is 1.874/1.911/1.949/1.947/1.686
seconds. Other issue reads are 1.380–1.529 seconds. The 31-day reading route is
2.189 seconds against its five-second target. Maximum runtime connections is 10.
These are narrow margins on this server, not a claim of spare capacity.

All 1,000 commands and 250 original-response retries reconcile to exactly 250 new
issues, 250 comments, 250 transitions, 1,000 History events, 1,000 linked outbox
rows and immutable command receipts; the final corpus contains 3,178 issues.
All 25 full-inventory and 25 31-day reading workbooks reconcile and actual export
generation overlaps interactive work. Both queues remained at 25 pending jobs
through post-restart warm-up; claim fences and their named isolated connection
were removed before measurement. Readiness/startup took 31.02 seconds and warm-up
latencies remain separately reported (including UUTE detail at 2.048 seconds).
Earlier cold-start/load failures remain failed evidence. All temporary resources
are removed and production was not changed.

Eight installed operator dependencies match the exact verified checkout; hashes
and all three latest private proof hashes are recorded in
`artifacts/releases/issues-load-operator-20261105/final-inputs.json`. Only sanitized
aggregate/hash summaries are retained on the Mac. Final live read-only checks
show V19 image `b63fb1da…`, 40 addresses, 386 nodes, 2,247 devices, 182 reviewed
bindings, one retained import, FULL ACTIVE generation 419, no source error,
44-second source age and healthy app. There is no production issue table yet.

## Remaining work

A Linux candidate is built/inspected/saved from this verified source, but not
deployed. Revised-image native FULL and retained-baseline/OPS/issue restart and
fallback checks pass. The first expanded load found a write-latency failure; the
latest image's warm-load repeat passes; guarded permit upgrade and populated
recovery evidence remain before release. The live native permit is still bound to the verified
V19/V18 image pair; this gate does not authorize replacing it with an unverified
image or silently broadening source scope.

Reviewed historical operational/issue baseline normalization, Sheets event capture,
projection/conflict handling, guarded source changes, reading/report parity and
full-host/human acceptance remain part of the original readiness plan. No historical
fault cell is silently turned into a current issue and no Sheet/vendor write was
enabled by this implementation.

The native image upgrade must carry forward the existing explicit owner decision
and original reviewer/time for the unchanged complete/source-local policy. The
current permit is bound to `b63fb1da…/49336a7a…`; the verified candidate/fallback
pair is `359c34c2…/b63fb1da…`. Existing preparation deliberately rejects simply
substituting a new image into the old review packet. A strict technical upgrade
path must verify the original approved packet/decision/retirement and source
identity, identical policy/projection and the new native proof; preserve the
original scope/date decision hash; and record operator/image-binding evidence
separately. Authenticated pause/resume and release preflight must still validate
the actual audited control. This is unfinished engineering, not a request to
repeat the owner's already supplied scope approval.
