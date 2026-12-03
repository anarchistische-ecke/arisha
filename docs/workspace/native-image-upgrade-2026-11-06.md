# Native image upgrade and issue recovery — 6 November 2026

V20 is deployed and healthy on image `424ff5b7…`, application source `d935020…`.
The guarded apply passes in 421.02 seconds after populated encrypted
upgrade/fallback/return (1,365.18 seconds) and fresh exact V19 restore (308.76
seconds). Migration, runtime roles, original-root HTTPS and all six static assets
pass. FULL is ACTIVE epoch 9 with scheduling resumed and a successful new source
capture. All 182 reviewed details and summaries reconcile, and business hashes
and all 8,008 original cells are unchanged. No production test issue was created.
Source/date scope, original owner decision and password remain unchanged.

## Technical approval carry-forward

`inventory_image_upgrade.py` validates the original approved packet, decision,
retirement, readonly permit and saved image proof. It requires the original
candidate as the verified new fallback, identical installation/projection/source
identity, and unchanged source-reading/publication machinery reconciled against
both complete-gate source archives and their Git bundles. It changes only three
permit values: candidate image, fallback image and compatibility-proof hash.
Original approval/source/retirement hashes are preserved. Upgrade records are
operator evidence, not new owner decisions.

Release preflight/preparation support `--upgrade`, reject mixed decision modes,
and pin transitive original source/proof/archive dependencies through execution.
Recovery bundles require the new upgrade and production-permit modules.

Source `cc3d830e30d3cd2395a23dc1d38bf3c48a2b5006` passes full gate
`20261105T055622Z-bigwork-verify-0ec34c99a520`: 437 backend tests without skips,
153 discovery, 351 operator, 157 frontend, 17 browser workflows, 617 source files
and six static assets. The saved-image synthetic CLI exercise passes in 450.41
seconds at `artifacts/releases/image-upgrade-native-cli-20261105/upgrade-verification.json`.
It rejects unrelated images, the old paused review and an active replacement
review; authenticated resume/pause on the current image establishes the new
review, after which new image, fallback and return preflights pass with unchanged
retained data and exactly four ownership events. This creates no production
approval or activation.

## Review of protected source changes

When a candidate changes protected inventory files, use
`tools/operations/inventory_source_change_review.py` on Linux with the staged
candidate, saved fallback, and encrypted upgraded-database rehearsal. The
packet pairs each changed path and its before/after hashes with both verified
source commits and image identities. It also binds the validated recovery point,
rehearsal report hash, schema contracts, and HTTPS trust root.

```sh
python3 tools/operations/inventory_source_change_review.py \
  --root /path/to/private/staging \
  --candidate artifacts/releases/<candidate> \
  --fallback artifacts/releases/<saved-fallback> \
  --report artifacts/releases/<compatibility-exercise>/restore-verification.json \
  --recovery-point <encrypted-archive-name> \
  --output artifacts/releases/<fresh-owner-review>
```

Recheck the retained packet against the exact saved releases and rehearsal
before owner review:

```sh
python3 tools/operations/inventory_source_change_review.py \
  --root /path/to/private/staging \
  --candidate artifacts/releases/<candidate> \
  --fallback artifacts/releases/<saved-fallback> \
  --verify artifacts/releases/<owner-review>/packet.json
```

Verification returns `OWNER_REVIEW_PACKET_VERIFIED` with the packet hash and
protected-file count. It checks rehearsal timing as of the recorded completion.
Release preparation still requires fresh exact-recovery evidence.

The packet status remains `OWNER_REVIEW_REQUIRED`. The operator retains the
authorized owner's decision separately under `artifacts/releases`. The decision
uses version `inventory-protected-source-decision-v1` and action
`APPROVE_PROTECTED_SOURCE_CHANGES`. Its `packetSha256` and
`nativeCompatibilitySha256` fields identify the exact packet and independent
native FULL compatibility report. It also contains `reviewer`, `reason`, and
an offset-aware `decidedAtUtc` after both rehearsals complete. The record uses
the existing operator-installed approval trust model.

To check the retained record, add `--decision artifacts/releases/<decision>.json`
and `--native-compatibility artifacts/releases/<native-full-proof>.json` to the
`--verify` command. The returned hashes can be used to bind the operator's
`inventory-production-image-upgrade-v3` record. Keep the existing
`original` or `previous` reference and add `protectedReview` with `packet`,
`packetSha256`, `decision`, and `decisionSha256`. Pass the v3 record as
`--upgrade` and the FULL report as `--compatibility` to permit preparation
and release preflight. Preflight rechecks the protected source delta, original
scope and source identity, installation, fallback, and native FULL evidence.
Release execution pins the packet, decision and rehearsal report. The
historical decision can be revalidated after its backup rotates. Live release
preparation still performs fresh compatibility and exact recovery from
distinct backup points.

## Combined candidate and retained data

Saved Linux image `cf64de68…` has the same application JAR bytes as `359c34c2…`;
its source is the combined `cc3d830…` revision. Seventy-six installed operator,
discovery and role-check files were reconciled against that tested source.
Five older files were preserved and replaced; all 49 non-test operator files
match release preparation's exact source contract.

The image passes native FULL restart/fallback/return in 371.89 seconds and the
retained-data baseline/OPS/issue rehearsal in 419.72 seconds. Its warm 25-account
load passes in 441.62 seconds, including all 1,000 commands, 250 retries, 3,178
issues and 50 reconciled workbooks. Device-register p95 is 1.996 seconds; issue
writes are 1.605–1.709 seconds. These are narrow margins; cold first-page latency
is not proven below two seconds. Prior failures and cold/warm-up metrics remain.

A supplemental private Linux operator then passes encrypted PostgreSQL logical
recovery in a 318.57-second retained-data exercise. It encrypts a nonempty issue
lifecycle, verifies streaming decryption hashes, recreates the confined database
and restores from the encrypted dump. All 182 reviewed details, 8,008 original
cells/approval instants, manual OPS state/replay, six issue commands, work log,
three transitions, History/outbox links and original response retries survive.
Migration contracts and runtime evidence privileges also pass. This is a
nonempty logical-database proof, not full-host replacement acceptance. Raw data,
keys, dump and encrypted recovery material remain on Linux.

## Cleanup defect and correction

The old drill removed containers without Docker's `-v`, which leaves image-created
anonymous volumes. A fresh empty-schema probe reproduced the PostgreSQL volume
surviving teardown; only that exact proven probe volume was removed afterward.
Thus older `resourcesRemoved` claims cover declared resources, not a complete
anonymous-volume audit. Their data/rollback results remain evidence, but teardown
must not be described more broadly than verified.

Source `d9350202bdb16b3af8d0e2972927f8ec6fb2710e` removes anonymous volumes with
owned containers, remembers all mounted volumes across replacements, verifies
all named/anonymous mounts absent after teardown, and distinguishes Docker
unreachability from absence. It does not globally prune volumes or delete an
unattributed residual. A fresh fixed probe proves the complete volume inventory
is unchanged before/after and its mounted PostgreSQL volume is absent.

The native compatibility proof now pins the container-volume audit. CLI fixture
copying and upgrade dependency pinning include it. The complete gate passes
437 backend tests without skips, 153 discovery, 355 operator, 157 frontend and
17 browser workflows, with 617 source files and six static assets, at
`20261105T222909Z-bigwork-verify-8699e16fadca`.

## Current release state

New saved image `424ff5b7…` is built from `d935020…`. Its entire immutable root
filesystem, JAR and runtime configuration match the measured `cf64de68…` image;
only `org.opencontainers.image.revision` differs. Workload/role inputs also match.
The explicit identity record links the original measured image/proof and states
that it is not a new performance measurement. Direct new-digest native FULL
restart/fallback/return passes in 356.43 seconds. The encrypted retained-data
repeat passes in 513.64 seconds, including one issue, one work log, three
transitions, six immutable commands/events/outbox rows, all 182 reviewed records
and 8,008 original cells. Both drills publish verified named/anonymous volume
cleanup audits; Docker reachability is checked and no global prune is used.

The final source is merged into main at `aa487ad`. The deployed-image provenance
is the exact tested `d935020…` revision rather than the merge commit.

The earlier production permit was prepared but never activated: it preserved
approval hash `ff9def47…` and changed only the three technical binding fields.
An initial preparation stopped on the artifact-only path restriction before any
live change; the corrected record uses the retained readonly permit whose bytes
match the deployed copy exactly. That earlier candidate/permit will not be
activated after the cleanup fix.

The final permit is `48fc1812…`; its technical record is `1fb5f142…`, native
compatibility proof `77c8c77f…` and original owner decision `ff9def47…`.
Exactly the three technical binding fields change. Thirty-three original policy,
source and proof inputs (73,151,229 bytes) are also retained with a hash manifest
under `deploy/private-native-policy/1fb5f142…/`, inside encrypted configuration
backup scope. Two immutable image archives remain separately retained. Automatic
relocation of the complete approval chain on a replacement host is not proven.

The first private handoff helper stopped before its first transition because it
computed the policy from a review lacking installation/projection fields. The
environment and ACTIVE epoch 1 were verified unchanged; the unused staging files
and helper are retained. The corrected helper reconstructs those fields and its
hash was checked against the original permit before the successful retry.

Authenticated pause/resume/pause had established the replacement technical image
review at FULL PAUSED epoch 4 for preparation. On the owner's pause, the original
configuration and review were restored, resuming FULL at epoch 5. The interrupted
preparation is explicitly marked cancelled at owner pause, not a passing proof;
owned restore containers, networks and temporary directories were removed.
After resumption, fresh private operator records at `issues-live-rollout-20261106-v3`
and the guarded rebind establish PAUSED epoch 8. Fresh preparation at
`issues-preparation-20261106-resumed` does not reuse the interrupted proof or
overwrite old operator records. The pre-release read-only business fingerprints
include all bindings, original import rows/decisions/cells, reference profiles and
operational profiles/receipts.

Private deployment evidence is `issues-deployment-20261106/execution.json`;
preparation is `issues-preparation-20261106-resumed/preparation.json`. At the
11:34 UTC check the inventory is 40 addresses, 386 nodes, 2,247 devices, 2,269
attachments and 385 schemes, generation 2,081 with no error and five-second source
age. The technical permit `48fc1812…` and original decision `ff9def47…` remain
bound. Authenticated administrator access, all 182 details and both rollup batches
pass before and after resuming refresh; the issue register is empty as expected.
Public HTTPS and the six served assets also match the tested release.

A fresh V20 encrypted point `20261106T112259.606054Z.tar.gz.age` is verified on
Linux and the app recovers healthy. Standalone bundle
`backups/recovery-bundles/issues-v20-20261106` and its actual archived bootstrap
pass in 532.25 seconds, using operator source `c70950e…` and the exact deployed
image. V20 migration contract, runtime roles, original preserved baseline,
HTTPS, frozen/retried exports, jobs, History and operational receipts pass;
temporary containers/networks are removed. This is isolated archived recovery,
not replacement-host/human acceptance. The separate
[public refresh ownership correction](status-refresh-ownership-2026-11-06.md)
checks FULL inventory and independent pilot readings together; its final source
is `c70950e…`, with unchanged application/frontend sources and static assets.
That operator's full gate passes 437 backend tests without skips, 153 discovery,
362 operator, 157 frontend and 17 browser flows, with 652 source files and six
static assets. Source-bound installation passes: FULL inventory and independent
pilot readings both report healthy. The prior 3,550-minute history prefix is
hash-verified unchanged; no historical observations were rewritten.

The private handoff helper's `restore-original` recovery is now restricted to
schema V19. Synthetic control-flow checks prove V20 is rejected before any
configuration write or transition, while V19 recovery still works. After V20
migration, a fallback to the verified `b63fb1da…` image must retain permit
`48fc1812…` and its V20/current-V19 verified pair; do not reactivate the original
V19/V18 permit. The helper version used for rollout is retained separately.

Final external checks at 12:00 UTC verify all six assets, readiness UP and all
public component states UP. Host monitoring has one remaining warning:
`DISK_80_PERCENT`, with approximately 5.22 GB free after the archived exercise.
Exact unused project build-cache closures were removed after validating their
ancestry and unshared/reclaimable state; critical runtime and mount identities
were preserved. Historical image/proof archives and unattributed volumes remain.

The [backup staging correction](backup-configuration-budget-2026-11-06.md)
is now deployed from fully verified source `a76f323…`. Capture and admission
share the bounded configuration input set, measuring 72 files / 82,666,384 bytes
and optional status-history/WAL bytes while retaining the existing four-copy
multiplier, overhead and 1 GiB free reserve. A fresh encrypted backup finishes
`VERIFIED_LOCAL` at 12:41 UTC; post-backup external HTTPS, all assets, readiness
and public component checks pass. The application image is unchanged. The
already exercised V20 standalone bundle still retains `c70950e…` operator tools;
repackaging it with this guard remains separate work. Disk capacity remains open.
The later bounded cache cleanup preserves all saved archives, volume identities,
loaded recovery images and the application's runtime. Fourteen unused image
cache copies are unloaded, one archive reload is verified, and 22 exact unshared
project JAR/chown build-cache entries are reclaimed. Observed free space rises
by 2.05 GB to about 7.11 GB. The full monitor at 13:04 UTC has no deferred checks
and retains only `DISK_80_PERCENT`; external assets/readiness/status still pass.

Broader readings/report parity, Sheets
coexistence, guarded vendor edits, human/full-host acceptance and the
rest of the readiness plan remain open.
