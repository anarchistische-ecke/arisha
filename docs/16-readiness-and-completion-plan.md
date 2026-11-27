# Project readiness and completion plan

The current assessment is dated 27 November 2026, Moscow time. Historical assessments
and implementation records remain in Git and the [deployment record](../deploy/homeserver.md).
The [delivery plan](07-delivery-and-verification.md) defines acceptance; this
summary does not substitute for owner or technical approval.

## Current position

The staff refresh-health release is deployed and healthy on the V20 schema on
`homeserver-ts`. It includes structured issues, comments and work logs,
assignment, lifecycle history, global search and registry and card summaries.
The [6 November release record](workspace/native-image-upgrade-2026-11-06.md)
contains the guarded populated recovery and live verification. All 182 reviewed
records and 8,008 original cells are retained. The latest refresh position is
recorded below.
The updated archived recovery exercise passes in 532.25 seconds. The measured
backup configuration guard is deployed. The host's latest scheduled encrypted
backup checksum and release staging-space check both passed on 26 November.

The root volume on `homeserver-ts` grew online by 16 GiB using free extents in
`vg0`. Free root filesystem space rose from 4.8 GiB to about 20 GiB and usage
dropped from 89% to 66%. The host monitor cleared the disk warning and confirmed
normal checks after the resize. The RAID1 array reported zero degraded members.

The [staff refresh-health release](workspace/staff-refresh-health-2026-11-06.md)
reports FULL inventory and independent pilot readings, their modes and freshness,
and the shared administration status. Source `64c9dac` passed the full gate with
458 backend tests, zero skips, 371 operator tests and 18 browser workflows. Saved
Linux image `7547a143…` passed isolated candidate restart, fallback to the live
`424ff5b7…` V20 image and return with the same retained inventory and issue state.
This initial candidate established the technical permit chain that carries
forward the original source and date approval.

A populated precheck restored the scheduled 26 November backup in isolation.
The candidate passed the quiescent restart check. Active sampling then pruned
operational telemetry, which the rollback verifier treated as retained data loss.
The rehearsal stopped before switching to the fallback. Production container
identities and sampled health remained stable. Commit `9122080` makes the guard
verify the operations age and count limits while protecting unexpired telemetry,
pending alerts, and retained business rows. A disposable PostgreSQL exercise
accepted expiry under the policy and rejected business-row loss. The revised
source passed 458 backend tests without skips, 375 operator tests and 18 browser
workflows. The rebuilt image `8deaae0a…` passed the four-phase native compatibility
rehearsal with V20 as the fallback. The repeat from the 26 November encrypted backup passed in
1,677.93 seconds. Candidate restart, V20 fallback and candidate return all
preserved retained business data, role boundaries, and durable workbook workflows.
The verifier accounted for 20 telemetry samples expired by policy. Temporary
resources were removed and production container identities matched before and
after the rehearsal.

The authenticated rollout passed its new populated candidate restart, V20
fallback and candidate return in 1,622.79 seconds. A second fresh encrypted
backup restored the exact V20 image in 378.21 seconds. Both exercises verified
the preserved source inputs for the committed import, database roles and two
durable workbooks. Production apply then stopped before a migration container
started. Docker Compose 2.26.1 rejected the `run --pull` option. The automatic
fallback left the app and proxy stopped because migration completion could not
be established from the apply journal. A read-only check matched the exact
original schema, roles, release override and container identities. The existing
V20 app and proxy restarted, and public HTTPS readiness and all six asset hashes
matched. The authenticated recovery restored the original FULL permit and active
scheduling at epoch 13. The host and public monitors showed both refreshes
healthy by 00:49 Moscow time. Post-recovery row hashes matched the pre-attempt
reviewed data, and the original import evidence verified again.

Commit `d8a091d` uses the pinned migration service's verified `pull_policy: never`.
The corrected source passes the full verification gate with 458 backend tests,
zero skips, 375 operator tests and 18 Chromium workflows. Its saved Linux image
`f295291c…` completed migration as `vzljot_migrator` under the production Compose
version in an isolated PostgreSQL project. The resulting schema matched live
V20 and all owned test resources were removed. The exact image passed isolated
native compatibility in 212.87 seconds and populated encrypted recovery in
1,680.20 seconds. The populated candidate restart, V20 fallback and candidate
return retained the reviewed inputs and left the live container identities
unchanged.

The authenticated rollout deployed `f295291c…` on 27 November at 02:19 Moscow
time. The populated compatibility and separate exact V20 recovery checks passed
in 1,653.89 and 358.77 seconds, respectively, from fresh encrypted copies.
The guarded apply verified the migration, runtime roles, trusted HTTPS and all
six static files. FULL ownership is active under the original source approval
at epoch 17. The FULL inventory and pilot-reading lanes report healthy automatic
refresh with separate three- and five-minute freshness windows. The original
182 reviewed bindings and the committed source inputs verified after the switch.
The public status page, readiness and all six public assets were independently
rechecked on 27 November.
The automatic 03:30 Moscow backup restored the exact deployed image in 410.47
seconds. The isolated exercise verified the original import, application roles
and two durable workbooks. It removed its temporary resources and preserved the
live application, proxy and database container identities.

The 59-minute refresh incident on 25 November affected both the FULL inventory
and pilot-reading lanes. Host logs record Vzljot read failures, and both lanes
later recovered. The underlying SQL Server or network cause remains open. The
separate diagnostics commit `52bd80d` records the failure phase, a fixed cause
category and validated SQLSTATE in operator logs. Real JDBC loopback tests
distinguished a timeout from a refused connection. Its full gate passed 459
backend tests with zero skips and 18 browser workflows. The combined diagnostics
and retention-verifier source `c979e93` passed the same gate with 375 operator
tests. It is available on the diagnostics branch for a later release.

The private owner review queue at `artifacts/discovery/review-20261126-owner-queue/`
on `homeserver-ts` puts the changed prior УУТЭ approval first and groups the
remaining 225 unresolved rows into 14 decision templates in total. It uses the
retained 4 November evidence and the original packet and row hashes. The 652
exclusions remain outside this queue. Decisions still require owner review and
revalidation against the active publication before import.

A separate read-only audit on 26 November reconciled all 182 existing imported
bindings, the 8,008 original cells, approval instants, and corresponding History
records. Their reviewed source relations and address, device and scheme context
matched published inventory generation 29,545. The audit used the last
publication while FULL refresh was paused for authenticated release preparation.

The 27 November owner-supplied sheet was reconciled against live FULL generation
29,573 using column F (`адрес`) and column L (`№ Вычислителя на УУТЭ`). Exact
serials plus corroborated street and building matched 235 of the 409 content
rows. Of those, 150 have an existing reviewed binding and 83 additional candidates
have one active device attachment and measurement scheme. The candidate groups
cover five of the 19 equipped Vzljot address records that lack a reviewed УУТЭ.
Four further records have unique-address serial candidates that need address
confirmation. One has a house-number conflict and nine have no candidate in this
sheet. The private review on Linux retains the actual row and relation evidence.

The project owner approved all 27 rows across the five matched address groups
on 27 November at 22:11 Moscow time. The approval and source snapshot are
retained privately on `homeserver-ts`. A fresh Sheet export and FULL publication
recheck confirmed the same address and serial values and the same active device
attachments and measurement schemes. The existing import remains at 182 rows
until the reviewed additive import is applied.

The November Google Sheet layout inserts content at X and shifts the final 21
headers by one column. Its D label and Q tally heading also differ from the
August layout. The workbook-import candidate `4d6faba` validates all 45 current
headers, retains the original A:AS coordinates and matches only F and L for this
layout. Tests cover additive import alongside the 44-column format and retention
of original values and approval evidence. The full gate passed with 459 backend
tests and no skips. The actual XLSX also passed the 45-header and 27-row checks
on Linux. This code is a separate candidate from the deployed staff refresh release.

The [operational-profile candidate](workspace/operational-profiles-2026-11-04.md)
adds versioned manual editing, controlled dictionaries, conflict resolution and
shared/embedded audit history. Its full gate (401 backend tests with zero skips,
153 discovery, 337 operator, 135 frontend and 16 browser workflows), saved Linux
image and retained-data import/operational fallback rehearsal pass. It is deployed
and verified on V19 following encrypted upgrade/fallback and exact recovery
preparation. Live administrator login, initial-import explanation, dictionaries,
History filter and six public assets pass. The subsequent approved live rollout
populates 182 business УУТЭ records and the complete read-only topology. A fresh deployed-image encrypted backup and actual archived
bootstrap exercise pass (441.05 seconds). The exact V19/V18 FULL compatibility
drill also passes (177.82 seconds). The
[original-source preservation step](workspace/baseline-source-preservation-2026-11-04.md)
retains the whole reviewed workbook and input evidence in the encrypted-backup
scope, and recovery rejects a committed import whose originals are missing.
These changes do not resolve pending business mappings or complete the issue,
Sheet coexistence, guarded source-write or reporting work.

The [concrete live data rollout](workspace/native-data-rollout-2026-11-04.md)
uses a fresh V19 consistent source capture and full identity revalidation:
40 addresses, 386 nodes, 2,247 devices, 2,269 attachments and 385 schemes;
182 prior bindings remain unchanged and one still needs review. Its separate
scope/date decision was explicitly approved by the owner and is retained separately
from the old identity matches. Authenticated FULL handoff/publication and the
182-row import are now applied. All 14 preserved source inputs were hash-verified
inside a fresh encrypted backup before import; pagination and 182 History events
reconcile. Native scheduling is active; vendor/Sheet writes remain disabled.
The populated-system restore passes in 443.89 seconds after correcting two old
pilot-only operator assumptions; one committed import is verified against its
preserved inputs and owned resources are removed. All 8,008 cells, original
approval instants and 182 outbox events reconcile. The corrected operator suite
passes 338 tests. Updated recovery-tools source `fa2da297faffe98df12810680851aefbc773e7e8`
passes the complete gate (401 backend, 153 discovery, 338 operator, 135 frontend,
16 browser workflows). Its fresh populated standalone bundle and actual archived
bootstrap pass in 489.12 seconds, with preserved originals, FULL controls and all
owned temporary resources removed. Full replacement-host acceptance remains open. These changes do not approve unresolved bindings or broader
reading/report/business semantics.

The [structured issue workflow, search and registry/card rollups](workspace/issue-workflow-verification-2026-11-05.md)
are implemented and merged into main. Earlier saved Linux
candidate `359c34c2…`, runtime source `a8174da…`, passes its full gate: 437 backend
tests without skips, roles, 153 discovery, 341 operator, 157 frontend and all 17
Chromium workflows; 612 source files and six static assets match. Native FULL
restart/current-V19 fallback/return passes in 344.10 seconds. The retained 182-row
baseline/OPS/issue rehearsal passes in 393.26 seconds, preserving all original
cells/approval instants, business rows and command/History/outbox evidence.

Earlier expanded load failures exposed unnecessary exclusive edit/relation locks
and a harness warm-up on the wrong process. The lock changes retain account and
publication exclusion, proven by actual concurrent demotion/publication tests.
Operator-only source `97485f3…` passes the same full gate with 613 source files
and warms the exact measured process while both export claim fences are held.
Its 25-account warm-load repeat passes in 438.31 seconds over twice measured
source topology, 816 synthetic УУТЭ and 2,928 seeded issues. All 1,000 issue
commands, 250 retries, 3,178 final issues and 50 workbooks reconcile. Device p95 is
1.971 seconds; issue writes 1.874–1.949 seconds; 31-day readings 2.189 seconds.
Margins are narrow. Earlier cold-start/load failures and separate warm-up/startup
metrics remain retained; a cold first-page two-second target is not proven.

The [technical upgrade and recovery record](workspace/native-image-upgrade-2026-11-06.md)
supersedes the earlier candidate for release. Final saved image `424ff5b7…` from
`d935020…` passes its full gate (437 backend without skips, 153 discovery, 355
operator, 157 frontend, 17 real-browser workflows, 617 source files and six static
assets). Its entire runtime filesystem/configuration matches the measured
`cf64de68…` image except the revision label. That image's 25-account warm load
passes in 441.62 seconds, including all commands/retries and 50 workbooks; device
p95 is 1.996 seconds and issue writes 1.605–1.709 seconds. This is recorded byte
identity, not a new performance measurement or a cold-first-page latency claim.
Direct final-digest native FULL restart/fallback/return passes in 356.43 seconds;
encrypted nonempty baseline/OPS/issue recovery passes in 513.64 seconds.

An anonymous-volume cleanup defect in older drills was reproduced and fixed.
Their business/rollback results remain evidence, but their cleanup claims cover
declared resources. The final native and encrypted retained-data drills verify
all their named and anonymous mounts removed and Docker reachable. No global
volume prune or deletion of an unattributed residual was performed.

The guarded technical upgrade preserves the original owner decision and changes
only candidate/fallback/proof bindings. Fresh populated V19-to-V20 migration,
candidate restart, V19 fallback and V20 return pass in 1,365.18 seconds; fresh
exact V19 restore passes in 308.76 seconds. The live guarded migration/image
switch passes in 421.02 seconds with runtime roles, HTTPS and all six assets.
Authenticated control is resumed at ACTIVE epoch 9 and scheduling is enabled.
At 11:34 UTC, generation 2,081 is error-free with five-second source age; complete
topology counts and all 182 detailed bindings, summaries, 8,008 cells and business
hashes reconcile. Public HTTPS passes. No production test issue was created.
The earlier owner-paused preparation remains incomplete and was not reused.
The fresh V20 encrypted point and its actual archived standalone bootstrap pass
(532.25 seconds), preserving the baseline and recovering V20 runtime roles,
HTTPS, exports/jobs and History. The exact deployed image is bundled with
verified operator source `c70950e…`. The public collector now checks independent
FULL inventory and pilot-reading refresh together, with earlier history retained.
Final external readiness, all six assets and all public component states pass.
The local monitor retains `DISK_80_PERCENT`. The
[backup staging correction](workspace/backup-configuration-budget-2026-11-06.md)
now measures the actual 82.7 MB configuration and optional status-history WAL,
sharing capture's bounded input validation. Source `a76f323…` passes the complete
gate (437 backend, 153 discovery, 369 operator, 157 frontend, 17 browser flows;
660 source files / six assets). Source-bound operator installation and a new
encrypted point at 12:41 UTC pass; external HTTPS/assets/readiness and all public
components pass at 12:48 UTC. The previously exercised standalone V20 bundle
still contains `c70950e…` tools; a new bundle with the guard is not yet claimed.
Subsequent bounded cleanup unloads 14 archive-backed unused project images and
removes 22 exact unshared JAR/chown build-cache entries, preserving loaded
recovery images, archives, volumes and application runtime. One archived image
reload passes. The cache cleanup recovers 2.05 GB, leaving about 7.11 GB free;
monitor utilization remains 85.46%. At 13:04 UTC only `DISK_80_PERCENT` remains
with no deferred checks; backup hash and external HTTPS/assets/status checks pass.

The [reviewed УУТЭ baseline importer](workspace/reviewed-uute-baseline-import-2026-11-04.md)
remains live within V20. Its earlier retained-data rehearsal, fallback/return and
archived-bundle recovery pass. The current 182-row import uses the actual FULL
publication pointer and preserves original approval instants. The earlier
183-unchanged result remains historical; the changed approval is not imported.

The [public service-status release](workspace/public-service-status-2026-11-04.md)
remains available within V20. The login indicator refreshes automatically and opens a
separate page with overall/component availability, recorded minute checks and
7/30/90-day history. Its independent collector, encrypted history snapshot,
application rollback/return and archived-bundle restore were verified. History
starts on 4 November; earlier periods remain unknown. Existing acceptance gates
below remain in effect.

Public access is configured at
[arisha.188-143-156-30.sslip.io](https://arisha.188-143-156-30.sslip.io/), preserving
LAN access and established forwarding rules. The
[public-access record](workspace/public-access-arisha-2026-11-03.md) covers trusted
HTTPS, authentication boundaries and the fresh encrypted configuration/certificate
backup. Its IP-based hostname changes if the ISP address changes; public access
does not close source/business, departmental or full-host acceptance gates.

The [3 November Linux execution](workspace/linux-readiness-resume-2026-11-03.md)
is complete within the approved engineering scope: V17 is deployed with verified
migration, saved-image fallback/return, current-image 31-day load and all fifty
workbooks, actual SQL/cron failure recovery, broader host monitoring, and an
archived-source encrypted recovery-bundle exercise. The existing seven-day
read-only pilot and disabled native FULL ownership are preserved. Source/business
review, real recipient delivery, reference/report parity, hosted CI protection,
and clean-host/reboot/browser/support acceptance remain open.

The application supports a supervised, read-only SPT940 pilot with manual and
opt-in automatic refresh.
It is not yet ready to replace department-wide Vzljot, workbook or reporting
workflows. Phase 0 is open and Phase 1 is partial.

The live pilot covers Equip 413, 10–17 June 2026 Moscow (end exclusive): 168 hourly
rows and 336 t1/t2 values matched direct SQL, the paginated API and CSV. This is
historical data. Vendor quality remains UNKNOWN, business UUTE bindings are not
inferred, and wider channel/time/report semantics still need review.

## Screenshot priorities and remaining work

| Priority | Current evidence | Remaining completion criteria |
| --- | --- | --- |
| 1 — Deployment and recovery | Separate PostgreSQL runtime/migration roles; runtime audit insert/select grant applied and checked on Linux; committed source; pinned image bases and saved Linux releases; daily encrypted Linux backups with seven-copy/seven-day/15 GB retention; isolated DB/artifact/application recovery including CA-validated HTTPS login, protected inventory and logout; export-storage readiness check; local service/backup/disk/pilot monitor with persisted transition events and journal notices | Full-host recovery and human/browser trust exercise, remote alert delivery and escalation, reviewed wider-scope RTO/RPO acceptance and hosted CI/branch protection. The user explicitly replaced off-server backups with Linux-only storage; off-server protection is not claimed. |
| 2 — Current discovery and business mapping | Both source logins verified for exactly 9,445 read columns on 103 tables; retained metadata and 792 bounded rows across eleven hourly families pass intake; fresh 4 November identities retain 182 unchanged original approvals and identify one changed approval requiring review | Review the changed prior approval, resolve 225 pending UUTE content rows and review exclusions, supply product/build and consistency evidence, approve channel/unit/time/quality semantics using current samples and desktop examples, and obtain trusted generator/golden evidence. |
| 3 — Read-only foundation | Registries with a frozen №/ЖЭС/РСО/address/UUTE identity block and saved collapsible reference groups, cell keyboard navigation and preserved focus/scroll/filter/selection when returning from details or readings, saved views, selection/sorting, exact ЖЭС/РСО/type and inclusive next-verification filters with known/unknown dates and matching XLSX, grouped global search with address/device/UUTE detail navigation, pilot charts/table, durable CSV/XLSX reading exports with shared filtered/paginated jobs tray and session-guarded SSE refetch hints, bounded current-snapshot device XLSX download including exact selected-device bulk export, and observed device/attachment history on each pilot refresh; opt-in two-minute automatic refresh for the same allowlisted pilot | Reviewed wider-inventory five-minute failure detection and automatic refresh; supported device families; reference-workbook compatibility and reviewed wider inventory exports; complete workspaces, notifications for additional modules and wider integration metrics. |
| 4 — Accept Phase 1 | Narrow pilot numerical/browser/restart/failure checks passed; isolated two-times-source-size device, address and node inventory/detail load passed the two-second p95 target with 25 authenticated accounts | Reviewed scoped source reconciliation and representative business distributions; all Phase 1 exit criteria and owner acceptance. Current Linux synthetic UUTE/31-day/concurrent-export performance passes; source semantics and acceptance remain separate. |
| 5 — Operational workflows | V20 is live with versioned manual operational profiles, controlled dictionaries, structured issues, comments/work logs, assignment, exact transitions, draft/conflict recovery, unified History, global search and read-only register/card summaries. Complete gate, representative warm load, populated upgrade/fallback, live deployment and archived V20 recovery pass. Transactional outbox remains disabled until a real consumer exists | Reviewed historical OPS/issue normalization, staff acceptance, real outbox consumers and alert delivery. |
| 6 — Google Sheets coexistence | Original field map and reconciliation/review tooling; approved 182-row live baseline import with all 8,008 original cells, decisions and source inputs retained and recovered | Stable Sheet IDs/versions, staging event capture and processing, shadow projection, conflicts, reconciliation and no-loop recovery, followed by scoped two-way pilot acceptance. |
| 7 — Guarded device changes | Source writes remain disabled | Preview, concurrency/idempotency, reauthentication, verification/recovery and safe reassignment tested against a restored source database. |
| 8 — Reporting and handover | Export job infrastructure and offline report-comparison tools | TGK01 profiles/schedules/bulk utilities, two reporting cycles of parity, monitoring/manuals/support ownership and departmental UAT. |

## Current-source evidence

The authentication baseline now includes staff administration, committed
five-failure account locks, enforced password rotation and PostgreSQL-backed
source limits across usernames, plus offline common/compromised-password checks
for all new credentials. Both are deployed on 2 October; see
[login source throttling](#login-source-throttling--2-october-2026) and the
[offline policy record](security/password-policy-2026-10-02.md). These close the
two remaining authentication implementation items identified after staff
administration. Departmental/security acceptance, reviewed Argon2 deployment
parameters and named corpus-refresh ownership remain operations work. The shared
pilot/wider-inventory writer boundary, independent reading pointer
and fixture handoff/health gates are implemented; see the
[ownership contract](workspace/inventory-ownership-2026-10-02.md). Native SQL Server projection/isolation/local-conversion evidence now passes; see
the [3 October review record](discovery/native-inventory-mapping-2026-10-03.md).
Ownership-aware local health monitoring is implemented; see the
[monitoring contract](workspace/inventory-monitoring-2026-10-03.md). Fixture-gated
durable attempt counters, leases and retry admission are now implemented; see the
[refresh runtime contract](workspace/inventory-refresh-runtime-2026-10-03.md).
The fixture coordinator now uses a
[bounded capture worker](workspace/bounded-inventory-capture-2026-10-04.md) with
a sixty-second wait limit and no overlapping replacement for a stuck source call.
Read-only production diagnostics are implemented; see the
[metrics contract](workspace/inventory-diagnostics-2026-10-03.md). Bounded local
[metric history and a collector watchdog](workspace/local-metrics-collector-2026-10-04.md)
are implemented for pilot/inventory aggregates. Explicit opt-in
[fixture scheduling](workspace/fixture-inventory-scheduling-2026-10-04.md)
now exercises automatic due/retry coordination with pinned ownership epochs.
An [audited fixture handoff and pause/resume control](workspace/audited-inventory-handoff-2026-10-05.md)
now binds publication to an immutable policy descriptor and preserves FULL
ownership during refresh recovery.
Nonblocking [source and pilot admission](workspace/source-admission-2026-10-05.md)
now refuses concurrent calls without queuing behind a stalled SQL read or pilot
publication, retaining the slot until physical completion.
[Audited activation diagnostics](workspace/activation-diagnostics-2026-10-05.md)
now expose pause/control conflict consistently in application metrics and Linux
monitoring, using a shared canonical policy/audit check.
A Linux-only [native scope/date review preflight](workspace/native-inventory-handoff-review-2026-10-05.md)
now binds captured evidence and saved-image bytes into an explicit review packet.
Next is governed production refresh scheduling and handoff,
retaining explicit scope/date-projection and rollback-policy review gates. The full frozen identity
block and available
reference groups are implemented; see the [column contract](workspace/registry-columns-2026-10-02.md).
Reference/next-verification filters now cover
registries, saved views and filtered XLSX; see the
[filter contract](workspace/registry-filters-2026-10-02.md). Broader inventory snapshots are implemented against fixtures;
native execution is verified, while mapping/scope review and production ownership
handoff/rollback governance still gate activation. Registry navigation and retained
workspace context are deployed; see the
[workspace interaction record](workspace/registry-navigation-2026-10-02.md).
Discovery/business decisions continue in parallel and still gate wider runtime
ingestion.

The separate discovery login succeeded on 29 September. The query-version-3
bundle contains 10,304 column rows, 630 visible module definitions, 2,246 devices,
386 nodes, 385 schemes, 85 TGK01 selections and 907 channel definitions. Integrity
and identity relationships pass; schema comparison finds no changes against the
retained baseline. One device serial number differs. TGK01 had no baseline.
See the [capture and review record](discovery/current-source-2026-09-29.md).

Current evidence and the regenerated binding review stay on Linux. At the
29 September capture, the application account was unchanged. Metadata collection does not establish archive sample
coverage, transactional consistency, application-account review or business approval.
The [30 September application-account comparison](discovery/application-permissions-2026-09-30.md)
shows historical pilot-grant coverage within its visible tables. The subsequent
[2 October access verification](discovery/source-read-verification-2026-10-02.md)
closes the expanded operational read-grant step for both actual accounts.

After initially deferring the current UUTE binding review on 30 September, the
project owner explicitly authorized approval of the unambiguous matches.
All 183 sole-candidate bindings are now recorded and validated on Linux, retaining
both node and scheme identities. This is bulk owner authorization, with no claim
of individual manual row inspection. The 225 unresolved content rows remain
pending. No application import or source write was performed.

## Unchanged acceptance constraints

The refreshed review compares the September 22 workbook with September 29 source
identities: 408 content rows (183 matches now owner-approved, 225 unresolved) and
652 excluded evidence rows without a new owner exclusion decision. The workbook
itself has not been refreshed. The approvals are bound to the retained packet and
input hashes; changed evidence requires revalidation and review of changed rows.
Import and live capability approval remain disabled. The
[current owner review handoff](discovery/current-owner-review-2026-09-30.md)
records the private review path and validation command. Multiple attachments
remain explicit.

Initial supported report families extend beyond SPT940. Do not extrapolate the
pilot's temperature coverage or raw timestamp interpretation to other families.
Numerical golden outputs, exact input periods/configuration and deployed generator
provenance remain required. Two reporting cycles impose a calendar dependency.

Engineering can continue against reviewed/synthetic fixtures while external
credentials and decisions are supplied. Configuration flags, successful deployment,
a complete set of capture files or passing synthetic tests do not approve a live
capability or close a delivery phase.

## Verification and operations

The 30 September full gate passed 110 backend tests with zero skipped database
suites, frontend lint/tests/build, contract comparison, discovery/operations tests
and Chromium checks. Added storage checks cover concurrent probes, low-space and
invalid/symlinked directories, readiness 503 on a real filesystem failure,
independent liveness and recovery without revealing filesystem details publicly.

The 03:30 Moscow Linux backup ran successfully on 29 September. It retained three
archives totaling about 167 KiB before the deployment backup. Mac backup storage,
keys, hourly tasks and recovery images remain removed. Current backup policy and
restore procedures are in the [hardening runbook](../deploy/HARDENING.md).

The 30 September same-server encrypted restore exercise also passed the restored
proxy's CA-validated HTTPS readiness, temporary-account login, protected inventory
and logout. The latest backup was 707 seconds old at the final exercise start;
encrypted archive verification, decryption and workflow completion took 52 seconds. These are measured drill
results, not a promise for a full-host disaster or production-scale recovery.

The device snapshot XLSX release is now live on `homeserver-ts`. Its predeployment
and postdeployment encrypted backups verified, and the postdeployment isolated
restore passed an authenticated workbook download through CA-validated HTTPS.
Production readiness and the local monitor are healthy. This confirms the bounded
current local snapshot export only; it does not resolve deferred UUTE decisions or
complete the wider inventory and reporting acceptance work.

The registry can now export exactly 1–500 selected active devices across pages.
The server checks the entire selection against one snapshot and fails a stale
request instead of omitting rows. The deployed release passed the full gate and
an isolated encrypted restore with an authenticated selected-device XLSX POST.
This is still a pilot-scope, immediate download; durable compatibility export
and wider reviewed inventory remain open.

An [isolated 25-account load exercise](performance/device-inventory-load-2026-09-30.md)
on the production host measured 250 requests each for device list/detail,
address list/detail, nodes at an address and node detail against 4,492 active
devices, 774 addresses and 773 nodes. All six p95 latencies met the two-second
target. The fixtures are synthetic. UUTE and 31-day readings load targets
remain open; the deployed V16 pilot snapshot has a seven-day schema limit.
The offline [V17 capacity implementation](workspace/thirty-one-day-readings-2026-10-07.md)
now supports thirty-one-day synthetic snapshots; Linux performance and reviewed
live source-period evidence remain required.

## Observed pilot inventory changes — 30 September 2026

Successful pilot refreshes compare the previous and newly published device state
in the same PostgreSQL transaction. A changed serial, name, type, attachment,
node label or address path creates an append-only event. An unchanged refresh
creates none; failed publication rolls back events with the inventory. The device
inspector shows the latest 50 observations. Its source actor and exact change
time remain unknown. A record absent from the pilot scope is labelled as no
longer observed, never as proof of deletion in Vzljot. The same allowlisted
pilot can now refresh automatically every two minutes when
`VZLJOT_PILOT_AUTO_REFRESH_ENABLED=true`. Failed cycles retain the last good
snapshot and surface an unavailable integration state. Wider inventory coverage
and measured five-minute detection under failures remain open.

## Shared History writer — 30 September 2026

Pilot inventory observations, saved-view changes and reading-export events now
pass through one transactional History writer. Each new change event has a linked
outbox message containing its event ID. The writer joins the enclosing domain
transaction; a publication failure leaves neither the event nor its outbox row.
This is a write boundary only: no outbox dispatcher or downstream consumers are
running yet, and the device inspector still shows pilot observations only.

The production role script now removes runtime `UPDATE` and `DELETE` rights on
`change_event` after applying broad grants. The full gate exercises the actual
script in a disposable PostgreSQL database as `vzljot_runtime`, checking audit
append/read, outbox maintenance and denied audit mutation, truncation, trigger
changes, schema changes and migration-role escalation. The isolated restore
drill checks the same audit denials. The grant was applied on `homeserver-ts` on
30 September; effective rights are SELECT/INSERT only, runtime UPDATE/DELETE
attempts fail, and application readiness remained UP.

Deployed migration V5 and the dispatcher add lease recovery and scheduled retries.
The database integration tests cover rollback after a failed consumer, retry
backoff, stale-claim recovery and idempotent redelivery. Dispatch remains disabled
in production because no real consumer is registered; pending events are not
marked delivered merely because the dispatcher exists.

## Pilot refresh instrumentation — 30 September 2026

The service now records manual and automatic refresh outcomes and elapsed time
in the application Micrometer registry. Consecutive failures reset only after
successful transactional publication. Snapshot age measures seconds since the
last successful publication observed by this application process; it remains
unknown (NaN) until that process publishes successfully and does not measure
archive recency. Counters and failure streaks restart with the process.

Database failures while recording an attempt also count as failed refreshes.
If recording the failure status fails too, the original exception is retained
with the status-write exception suppressed. Metric tags contain only the fixed
success/failure outcome, with no device identities or source error details.

This increment does not provide remote alert delivery, durable failure counts,
a metrics collector, or measured five-minute detection evidence. The instrumentation is deployed on `homeserver-ts` as
`pilot-metrics-20260930`.

Verification passed with 115 backend tests and zero skipped database suites,
PostgreSQL role checks, discovery/operations checks, frontend lint/tests/build,
OpenAPI comparison and Chromium. Local evidence:
`artifacts/verification/20260930T162910Z-bigwork-verify-5b3b3fa684ed`.
Regression coverage includes publication failure, recovery after repeated source
failures, and simultaneous attempt/status persistence failure.

Administrator diagnostic access is now implemented through Actuator metrics.
Session authentication covers protected Actuator routes; health probes remain
independent. Diagnostic routes require `integrations.manage` and completion of
any required password change. HTTP integration tests verify anonymous/viewer
denial, administrator metric reads and revocation after logout. The encrypted
restore drill includes equivalent CA-validated HTTPS checks with `--metrics`.

The deployed release and fresh Linux encrypted recovery point passed an isolated
restore with trusted HTTPS metric discovery/detail reads by a temporary
administrator, anonymous/viewer denial and logout revocation. Both XLSX paths
also passed. Production readiness and the local monitor are healthy. See the
[deployment record](../deploy/homeserver.md) for release and backup identities.

## Durable reading XLSX — 30 September 2026

Reading exports now accept CSV or XLSX through the existing durable job path.
Migration V6 defaults previous jobs to CSV and permits the new artifact type.
Format is stored independently of parameters and is part of the idempotency
hash. Streaming XLSX preserves timestamps, units, source provenance, blanks,
zeroes and quality codes; precision-sensitive decimals are retained as text.
The UI selects the format and labels each job/download accordingly.

The existing source scope and period constraints apply. Wider live inventory,
reviewed channel/time meanings, compatibility exports and TGK01 parity remain
open. The release is deployed on `homeserver-ts` as `reading-xlsx-20260930`.
Its fresh encrypted backup passed an isolated trusted-HTTPS restore that
created and downloaded a durable reading XLSX and reconciled every row/value/quality
against the restored pilot API, then denied download after logout. External
SQL Server connections and automatic refresh were disabled in the restore.
Production readiness and the monitor are healthy.

The full gate passed 120 backend tests without skipped database suites, role
checks, discovery/operations checks, frontend lint/tests/build, OpenAPI comparison
and Chromium. Evidence: `artifacts/verification/20260930T170231Z-bigwork-verify-7889a2731075`.
XLSX regressions compare all 960 rows of a 40-day synthetic export to the API,
exercise precision/underflow text fallback and streaming, format idempotency
conflicts, stale source rejection, download permissions/headers, corruption and
retention. This synthetic period does not expand the live pilot's seven-day scope.

## Shared History reader — 30 September 2026

The shared History API and Russian workspace now list existing pilot device
observations alongside the current user's saved-view and export operations.
Filters cover object/source/event, self or unknown actor, Moscow observation-date
interval, changed field and precision. Keyset pagination is tied to the user and
filters; refresh starts at the newest page. Deleted saved views retain their
before-values. Administrators also see only their own personal operations.

Responses project allowlisted values and export summaries, excluding credentials,
unknown aggregate schemas and reading payloads. External events return no exact
source change time. Their previous successful publication is an observation
reference, not a guaranteed lower bound on source mutation time. The screen
preserves unknown actor/time labels and the absence-versus-deletion distinction.
Migration V7 adds timeline indexes without changing existing event records.

The full gate passed 126 backend tests with no skipped database suites, 78
frontend tests, role/discovery/operations/contract checks and four Chromium
scenarios. A 1280-pixel browser scenario compared actual saved-view before/after
values and verified history denial after completed logout. Evidence:
`artifacts/verification/20260930T202359Z-bigwork-verify-5fb0d59efc0a`.
Verification ran from an identical temporary source checkout after the original
Maven clean stalled on a build-output directory. The added database suite exposed
cached test pools exhausting disposable PostgreSQL; the gate now bounds cached
Spring contexts while preserving normal pool sizes and required database tests.

This completes the reader for currently emitted events. Wider inventory,
operational/issue/Sheet/command timelines, attachment-interval reconstruction and
History export remain open. No reviewed UUTE import or external write is enabled.

The reader is deployed on `homeserver-ts` as `history-reader-20260930`.
Production readiness and the local monitor are healthy. The new Linux encrypted
recovery point passed an isolated trusted-HTTPS restore with owner-only History,
deleted-view before-values, keyset pagination and logout denial, alongside metrics
and all XLSX paths. See the [deployment record](../deploy/homeserver.md).

## Shared export jobs tray — 1 October 2026

This Phase 1 increment exposes the existing durable reading export
jobs through a shared header tray and `/jobs` page API. Own/all scopes, state
filters, keyset pagination and active counts use persisted state. Metadata is
shared with readers, matching the existing per-device jobs contract; cancellation
and download preserve their separate permissions. The tray is nonmodal and polls
while open, with explicit loading/error feedback and authoritative refresh after
cancellation races. Imports, reports, commands and authenticated SSE remain open.
V8 adds an owner/pagination index only. Wider inventory and UUTE binding import
remain gated by source permissions and reviewed mapping; this increment expands
no source access or capability.

The full gate passed 129 backend tests with no skipped database suites, 84
frontend tests, role/discovery/operations/contract checks and five Chromium
scenarios. Equal-timestamp keysets survive new submissions without duplicates;
cursors reject changed user/scope/state. Reader/forced-password boundaries,
completed artifact metadata, status counts, stale UI responses, polling,
cancellation conflicts, author/admin actions and viewer downloads are covered.
The 1280-pixel tray was visually checked and stays open during workspace
navigation; Escape returns focus and completed logout revokes API access.
Evidence: `artifacts/verification/20260930T205811Z-bigwork-verify-3e7ff6e8f06a`.
The first gate reached passing backend/frontend tests but caught a test-only
TypeScript option mismatch during build; it was fixed and the full gate reran.

The tray release is deployed on `homeserver-ts` as `export-jobs-20261001`.
After connectivity returned, its saved new-image restore report was confirmed:
PASS, including own/shared job keyset pages and logout denial, trusted HTTPS,
History, metrics and all XLSX paths (63.03 seconds; backup age 67.53 seconds).
No disposable restore process/container/network/volume/plaintext directory remained.
The active image and production readiness still matched the release. A separate
pilot refresh alert identified a rollout permission mistake: archive staging
changed `deploy/certs` to `0700`, blocking the non-root app's public trust store.
Directory traversal was restored to `0711` without changing certificate bytes,
source grants or private file modes. Staging must preserve existing directory
permissions; see the [deployment record](../deploy/homeserver.md).

## Authenticated reading-export events — 1 October 2026

This package 5 increment adds session-cookie `/events` to the
existing reading-export tray/panel. Transactional collection revisions coalesce
committed job/progress/artifact changes into scoped ID-only refetch hints;
rollback publishes no revision. Every connection/reconnect starts with resync,
without claiming replay. The frontend retains periodic reads, bounded retry
backoff and explicit session refresh after revocation. Session expiry, current
roles, disabled accounts and forced password change are rechecked without keeping
idle sessions alive. Streams are bounded by lifetime and per-session/process
connection limits. Wider report/import/integration/conflict events and broader
reviewed source access remain open.

The full gate passed 142 backend tests without skipped database suites, 89
frontend tests and six Chromium scenarios, plus role/discovery/operations/contract
checks. Real HTTP streams covered owner/shared hints, reconnect resync, revoked/
expired/disabled/forced-change sessions, role loss, connection limits and 25
concurrent sessions (about two seconds to deliver one committed invalidation).
Rollback and artifact-retention signaling passed. Browser access returned to login
after another tab logged out. A pagination unit test was stabilized to wait for
the next button to become enabled; all checks then reran successfully. Evidence:
`artifacts/verification/20261001T120405Z-bigwork-verify-10b60b8ca2aa`.

After directory traversal was restored, automatic pilot refresh succeeded and
the local monitor returned OK. The prior jobs release's restore is now closed
out; final release/deployment identities are recorded in the deployment runbook.

The event release `7f3f0f6` is now deployed on `homeserver-ts` as
`job-events-20261001`. V9, runtime audit grants, certificate readability and
CA-validated production readiness passed; automatic pilot refresh succeeded.
The database retains 168 current pilot readings, one active device and zero
imported UUTE bindings. The monitor returned OK with no failures.
The postdeployment encrypted recovery point
`20261001T121747.722914Z.tar.gz.age` passed an isolated trusted-HTTPS restore,
including scoped SSE initial resync, committed export hints, authoritative
refetch, logout stream closure and denied reconnect. History, own/shared jobs,
metrics, both device XLSX paths, reading XLSX reconciliation and three artifact
hashes also passed. The exercise took 66.68 seconds; backup age was 49.71 seconds.
This closes the reading-export SSE increment, while the wider Phase 1 criteria
and the unresolved owner/DBA/source decisions above remain open.

## Grouped inventory search — 1 October 2026

This package 6 workspace increment replaces the disabled header search with a
bounded grouped search of saved addresses, reviewed UUTE bindings and devices.
Stable UUIDs open the authoritative address page or existing device/UUTE card;
address nodes remain distinct from business bindings. Results expose stored
observation time and synthetic provenance, literal wildcard handling and an
explicit truncation/refinement message. The read-only repeatable snapshot,
query timeouts, permissions and central forced-password gate bound API access.
Keyboard shortcuts, late-response cancellation, retry/empty states and reopening
the same card are implemented. Issue matches await the issue module.

The full gate passed 149 backend tests without skipped database suites, 94
frontend tests and seven Chromium scenarios, plus role/discovery/operations/
contract checks. The result panel was visually checked at 1280 pixels. Evidence:
`artifacts/verification/20261001T134324Z-bigwork-verify-ae12baed4c51`.
The gate now installs the synthetic inventory only into its disposable browser
verification database. Earlier attempts exposed a security-test context ordering
problem and an empty browser fixture; both were corrected before the full rerun.
This provides implementation/fixture evidence; broader workspace completeness,
representative search/readings/export load and Phase 1 owner acceptance remain open.

The search release `f0468e2` is deployed on `homeserver-ts` as
`global-search-20261001`. Trusted readiness, V9 validation, certificate access,
unchanged pilot counts/audit grants and automatic refresh passed; the monitor
is OK. Recovery point `20261001T135044.713069Z.tar.gz.age` passed an isolated
trusted-HTTPS restore with bounded grouped search, canonical device/address
identity, blank-input rejection and anonymous/logout denial, alongside all
existing History/jobs/SSE/metrics/XLSX checks. Three artifact hashes verified;
the exercise took 66.87 seconds with a 58.5-second-old backup. Disposable resources
and plaintext were removed. See the [deployment record](../deploy/homeserver.md).


## Administrator accounts — 1 October 2026

The administration screen now creates staff, assigns the existing roles, changes
names/state, resets temporary passwords and revokes sessions. It includes an
admin-only before/after journal. All changes require current-password
reauthentication, a reason and confirmation; stale versions and replayed proofs
fail. Account/authority changes revoke old sessions. Self-disable/demotion/reset
are blocked and competing administrator changes are serialized. Creation/reset
require password rotation at next login. This closes the account-management
UI/API item in work package 1. Source-address throttling was subsequently
implemented on 2 October (below); offline compromised-password policy and
department-wide acceptance remain open.

The full gate passed 159 backend tests without skipped database suites, 99
frontend tests and eight Chromium scenarios, with real staff login/rotation,
role/state changes, reset, revocation and audit. Evidence:
`artifacts/verification/20261001T191243Z-bigwork-verify-ed0b4330ef86`.
Deployment and encrypted recovery evidence are retained in the
[deployment record](../deploy/homeserver.md).

The application's source account was rechecked on 1 October. Full identity and
channel queries still return SQL Server permission error 229; its 25 readable
pilot columns remain unchanged. Continued read-only investigation is authorized.
The remaining access gate concerns DBA-reviewed application rights and any
missing grants; channel/time/quality semantics and business mapping remain
separate decisions. See the [permission record](discovery/application-permissions-2026-09-30.md#recheck--1-october-2026).

Account management is deployed as `user-admin-20261001`. The fresh encrypted
recovery point passed the isolated account lifecycle and admin audit checks
through trusted HTTPS, alongside existing search, History, jobs/SSE, metrics and
all XLSX workflows. Production and the local monitor are healthy. This verifies
same-server recovery under the user's Linux-only backup policy; acceptance gaps
listed above remain open.


The owner's request for broader project read access now has a concrete
[SSMS grant handoff](discovery/source-read-access-handoff-2026-10-01.md).
It covers explicit operational/catalog and known telemetry columns for both
existing source users, with schema/effective-right checks and rollback. It passed
107 discovery tests and a separate synthetic SQL Server permission exercise.
The first prepared revision awaited production execution; the old narrow
source-access assessment was current at that point.
The first SSMS attempt on 2 October rolled back with error 50007. Both source
users inherit EXECUTE on SSMS diagram helpers from `public`; the corrected
handoff denies those named helpers only to the service users and retains
vendor/write rejection. The owner subsequently supplied `READ_GRANTS_VERIFIED`
with 103 tables. Both actual JDBC logins now pass complete live scope checks.

## Applied source read grants and fresh evidence — 2 October 2026

Each account can read exactly 9,445 explicit columns across 103 tables, with no
extra table reads, source DML, vendor execution or administrative rights. All
103 empty SELECTs succeed and all eight diagram helpers have EXECUTE denied.
Full identity/channel captures succeed and agree between accounts. There are
2,247 devices, one more than 29 September, with no schema changes or changes
to existing inventory rows. Both accounts return identical 72-row bounded
SPT940 samples for the existing pilot. The production monitor is OK.

The [verification record](discovery/source-read-verification-2026-10-02.md)
retains private Linux paths, hashes and remaining evidence. Source access is
complete for the handed-off operational scope. At the initial verification,
other family samples and binding revalidation were pending. Product/consistency
evidence, channel/time/quality approval and wider ingestion remain open. No runtime ingestion flags or mapping
approvals changed; the application still publishes its narrow pilot.

## Current samples and approval continuity — 2 October 2026

The [next discovery increment](discovery/current-samples-and-binding-continuity-2026-10-02.md)
collected 72 stored rows for one corroborated device in each of eleven hourly
families: 792 total. The complete new bundle passes integrity and relationship
checks with no schema drift. Sampling is bounded and requires an enabled owner/key
index; raw values remain private on Linux and semantic mappings remain unapproved.

The new approval continuity tool validates original hashes, reconstructs the
retained workbook reconciliation and checks current candidate/context evidence.
All 183 original approvals remain unchanged and unambiguous; no reconciliation
row changed. It creates no new owner decisions or import. Current private review
HTML/templates are refreshed; 225 content rows and 652 exclusions remain pending.
126 discovery tests pass on both Mac and Linux, including the new regressions.

Next evidence work is channel/unit/time/interval and limited-quality review,
the unresolved UUTE rows, product/build and consistency evidence, field ownership,
deployed generator provenance and numerical golden outputs. Phase 0 and wider
runtime ingestion remain open; no source-write capability is enabled.

## Login source throttling — 2 October 2026

The source-address item in work package 1 is implemented and deployed on
`homeserver-ts` as `vzljot-operations:login-source-20261002`. V10 stores a shared
budget of 60 login attempts in a five-minute window. All usernames and successful,
unknown, disabled and rejected logins consume it. Reservations commit before
password hashing and survive application restarts and later authentication
rollback. Exhausted sources receive HTTP 429 / `LOGIN_SOURCE_THROTTLED` with a
committed audit outcome, no new session and no account failure increment. Blocked
requests do not extend the window; the existing account lock remains independent.
The expiring table stores address hashes and has bounded maintenance.

Caddy discards client RFC `Forwarded` headers and supplies its own
`X-Forwarded-For`; the controller uses Spring's resolved remote address. The
backend remains private to Compose. Users behind one NAT share the budget;
configuration and rollback details are in the
[hardening runbook](../deploy/HARDENING.md#login-source-limits).

The full gate passed 164 backend tests without skips, 99 frontend tests and eight
Chromium scenarios, with role, discovery, operations and contract checks. Five new
database regressions cover shared username budgets, concurrent reservation,
committed rejection, exact expiry, service recreation, cleanup, HTTP/session
behavior and invalid configuration. A recovery drill exposed queued SSE job
hints preceding logout revocation; the checker now validates allowed queued
hints and still requires revocation within its deadline. Sixteen operations tests
passed after that correction, including rejection of extra hint payloads and
missing revocation. The application inputs did not change for the drill fix.

The prior release's encrypted recovery point passed isolated HTTPS restoration.
The new release's recovery point `20261001T230024.176037Z.tar.gz.age` passed with
`--login-source --users --search --history --jobs --events`, metrics and all XLSX
paths. Forged address headers could not bypass a seeded limit; the same block
survived an actual isolated application restart, then an expired window allowed
login. The complete encrypted exercise took 93.83 seconds with a 35.43-second-old
backup and three verified artifacts. All fixtures and mutations stayed in the
disposable restored database, whose containers/networks/volumes/plaintext were
removed. Seven encrypted copies remain under the existing Linux-only policy.

Production is V10, with 168 current pilot readings, one active device and zero
imported UUTE bindings. Runtime throttle DML works; shared History
`change_event` UPDATE/DELETE remain denied. Trusted HTTPS readiness and the local monitor returned OK; automatic
pilot refresh succeeded. The release is `DEPLOYED_VERIFIED`; identities are in
the [deployment record](../deploy/homeserver.md#login-source-limit-release--2-october-2026).
Offline password screening was subsequently implemented on 2 October (see the
policy record above). Departmental acceptance, the 225 pending UUTE content rows,
reading semantics and wider ingestion/reporting remain open.

## Offline password screening — 2 October 2026

Work package 1's offline password-policy implementation is now deployed as
`vzljot-operations:password-policy-20261002` on `homeserver-ts`. Bootstrap
provisioning, administrator creation/reset and personal password change share
one 12–1024-Unicode-code-point policy and bundled index of 999,996 distinct
common-password hashes. Exact matches return 422 / `PASSWORD_COMPROMISED`;
password checks make no network calls. Corpus checksum/size/order/uniqueness are
verified at startup, with missing/corrupt resources preventing startup. Unicode,
case and leading/trailing whitespace are preserved; malformed or all-whitespace
values are rejected. Existing login credentials are not revalidated or changed.
The [policy record](security/password-policy-2026-10-02.md) documents source,
license, finite coverage, memory cost, maintenance and recovery.

The full gate passed 176 backend tests without skips, 99 frontend tests and
eight Chromium scenarios, plus roles, discovery, operations, security-builder
and contract checks. Regressions cover corpus corruption and exact lookup,
Unicode boundaries, bootstrap rejection, preserved account/password/session/
forced-change state and unused administrator proofs on policy denial. Browser
rotation rejects a known common twelve-character password before accepting a
replacement with the original session intact until successful rotation.

The new encrypted recovery point `20261001T233559.669245Z.tar.gz.age` passed
isolated trusted-HTTPS recovery with `--password-policy --users --login-source`,
search, History, jobs/SSE, metrics and all XLSX paths. Creation, reset and rotation
denials preserved account/session/proof state; accepted replacements succeeded.
External source connections were disabled in this disposable app. The encrypted
exercise took 98.47 seconds with a 34.4-second-old backup; three artifacts verified
and all disposable containers/networks/volumes/plaintext were removed. Seven
encrypted Linux-only copies remain under the existing retention policy.

Production remains V10 with 168 current pilot readings, one active device and
zero imported UUTE bindings. Shared History `change_event` UPDATE/DELETE remain
denied; automatic pilot refresh succeeded and readiness/monitor checks returned
OK. The release is `DEPLOYED_VERIFIED`; identities and rollback evidence are in
the [deployment record](../deploy/homeserver.md#offline-password-policy-release--2-october-2026).
The next implementation track is broader read-only inventory/workspace support.
Departmental/security acceptance, corpus-refresh ownership, the 225 pending UUTE
content rows, reading semantics and wider production ingestion/reporting remain
open.


## Registry navigation — 2 October 2026

Deployed source `1b111d94bc4736410a90da2beb8cc7c182d94f08` as
`vzljot-operations:registry-navigation-20261002` on `homeserver-ts`.
Address/UUTE and Device tables now support arrow navigation, viewport-sized
Page Up/Down, Home/End, Enter to open and Space to select without key-repeat
selection. Detail panels are native modal dialogs with an explicit initial close
button focus, contained focus and Escape/backdrop closing. The selection and
primary identity columns and table header stay visible while scrolling.

Returning from a detail or device readings restores the cell and table/document
scroll while retaining filters, sort, layout, cursor page and selection. The
registry stays mounted while readings are visible; returning makes no new list
request and does not reapply a default saved view. A focused cell remains visibly
outlined even after clicking the return button. Keys operate within the loaded
page; server paging remains explicit. See the
[interaction contract and remaining scope](workspace/registry-navigation-2026-10-02.md).

The final full gate passed 176 backend tests with no skips, 104 frontend tests and
10 Chromium scenarios, plus PostgreSQL role, 126 discovery, 16 operations, three
security-builder, two verification and contract checks. Evidence on Mac and Linux:
`artifacts/verification/20261002T003426Z-bigwork-verify-f5ea1e71e01f`.
Browser coverage includes both fixture registries, focus/selection/native-control
behavior and a full 50-row browser fixture with a real disposable-backend detail,
frozen identity, both scroll directions and readings return. All three deployed
frontend files match the browser-tested build byte for byte.

The predeployment encrypted point `20261002T002722.593009Z.tar.gz.age` passed
prior-image recovery (94.54 seconds; backup age 34.66 seconds). The new point
`20261002T004248.990991Z.tar.gz.age` passed exact-image trusted-HTTPS recovery
with password policy, staff lifecycle, persistent login limits, search, History,
jobs/SSE, metrics and all XLSX paths. Three artifacts verified; the encrypted
exercise took 91.29 seconds with a 34.33-second-old backup. Disposable resources
and plaintext were removed; seven encrypted Linux copies remain.

The release is `DEPLOYED_VERIFIED`, with healthy trusted HTTPS and monitor OK.
Production remains V10, 168 current pilot readings, one active device and zero
imported UUTE bindings. Shared History UPDATE/DELETE remain denied and automatic
refresh succeeded at 00:43:43 UTC. No new migration, mapping approval or wider
source capability was added. Release/image hashes and rollback evidence are in
the [deployment record](../deploy/homeserver.md#registry-navigation-release--2-october-2026).

Next: implement the broader allowlisted inventory gateway and atomic snapshot
refresh against fixtures, then complete reference/date filters and the reviewed
Sheet-compatible frozen identity/column groups. Business/source-semantic review
still gates activation of wider production ingestion; this increment does not
accept Phase 1.


## Broader inventory snapshot foundation — 2 October 2026

The [snapshot contract](workspace/inventory-snapshots-2026-10-02.md) now has an
immutable bounded projection, a fixed allowlisted SQL Server adapter and an atomic
PostgreSQL publisher for addresses, nodes, devices, attachments and metering
schemes. Publication preserves inactive identities and recreated attachment
history, uses stable UUIDs and canonical content hashes, and commits source
observations/outbox/attachment intervals with the snapshot pointer. Failed or
superseded captures retain the last good snapshot. Raw local timestamps and
unknown actors/edit times remain explicit.

The SQL adapter requires existing database SNAPSHOT isolation and a reviewed
projection fingerprint; native SQL Server 2012 evidence and production semantic
approval are still pending. Publisher/coordinator/state beans exist only with
`verification & !production`, require a synthetic installation, reject the pilot
scope and expose no HTTP route or scheduler. Existing read flags cannot activate
this engine. V11 adds payloads and independent snapshot state and changes pair
uniqueness to current attachments so retired IDs can remain in history.

Verification passed the full gate with 201 backend tests, 104 frontend tests and
10 Chromium scenarios, then a final backend-only hardening check with 204 tests,
zero skips and the PostgreSQL role boundary again. Frontend/OpenAPI sources were
unchanged. Evidence: `artifacts/verification/20261002T012029Z-bigwork-verify-5f509ac6c253`
and `artifacts/verification/20261002T012407Z-inventory-final-backend`.

Next: remaining reference/date filters and reviewed Sheet-compatible column
groups, then native source mapping/consistency evidence and shared writer ownership
with the pilot before production health/scheduling and broader ingestion. UUTE
content review/import, wider reading semantics, measured detection/performance and
Phase 1 acceptance remain open.

Deployed `inventory-foundation-20261002` from source `097ad89` on `homeserver-ts`.
Production is V11, healthy with the same 168-reading/one-device pilot, zero UUTE
bindings and zero broader snapshot publications. Audit UPDATE/DELETE remain
denied. Predeployment recovery passed against the preceding image; a new encrypted
point passed exact-image trusted-HTTPS recovery of accounts/password/source limits,
exports, search, History, jobs/SSE and metrics. Temporary restore resources and
plaintext were removed; seven encrypted Linux-only backups remain. The release is
`DEPLOYED_VERIFIED`; see the [deployment and recovery record](../deploy/homeserver.md#inventory-snapshot-foundation-release--2-october-2026).


## Registry reference and verification filters — 2 October 2026

The [filter contract](workspace/registry-filters-2026-10-02.md) exposes exact
case-insensitive ЖЭС/РСО and device type, inclusive next-verification date bounds,
and known/unknown dates. Draft reference/date changes apply together; changed
filters reset cursor paging/selection. Reset clears filters and selection and
returns to page one while preserving layout/sort. Saved views retain applied
filters, restore controls/requests together and clear new fields for older views.
Filtered XLSX uses the same date/reference/placement predicates as list/count/pages.
Invalid dates/ranges/states and unknown dates mixed with bounds return 422.

The final full gate passed 210 backend tests with zero skips, 108 frontend tests
and 11 Chromium scenarios, plus roles, discovery, operations, security-builder,
verification and generated-contract checks. Evidence:
`artifacts/verification/20261002T101310Z-bigwork-verify-1d626c8244ee`.
Browser coverage includes a real date-filtered saved-view restore/download and
ЖЭС/РСО filtering; visual review corrected filter-row alignment. No schema change,
source read expansion or new UUTE mapping approval is part of this increment.

Next: extend the list's reviewed reference projection and implement the full
Sheet-compatible frozen identity block/collapsible groups. Operational groups
remain tied to their modules. Native source consistency/mapping evidence and
shared pilot writer ownership still gate broader live ingestion; Phase 1 remains
unaccepted.


Source `23389ca` is deployed as `vzljot-operations:registry-filters-20261002`.
The running image is healthy and its frontend hashes match the browser-tested
build. Fresh predeployment and exact-image postdeployment encrypted recovery
both passed trusted-HTTPS account/password/source-limit, exports, search,
History, jobs/SSE and metrics workflows; three artifacts verified in each drill.
The monitor is OK, temporary restore resources/plaintext were removed and seven
Linux-only encrypted backups remain. The release is `DEPLOYED_VERIFIED` at
10:26:26 UTC; see the [deployment and recovery record](../deploy/homeserver.md#registry-filter-release--2-october-2026).


## Sheet-style registry reference columns — 2 October 2026

The [column contract](workspace/registry-columns-2026-10-02.md) completes the
mandatory selection/№/ЖЭС/РСО/canonical address/UUTE block and available
read-only calculator, reference, node/scheme and provenance groups. Group controls
retain selection, filter/sort/cursor and the underlying page without a request.
Saved views retain groups and optional-column order/width/visibility; legacy
ordinal/ЖЭС/РСО layout settings normalize to the mandatory identity block.
Desktop identity stays visible during horizontal scrolling; headers remain
sticky during vertical scrolling.
Narrow panes retain every identity field but unfreeze all except selection so
right-hand fields remain reachable; the toolbar wraps rather than clipping.

The list projects the retained reference profile and review evidence in its
existing bounded query, without per-row detail or live source requests. Canonical
addresses remain separate from aliases; missing addresses show «Адрес не указан».
Leading zeroes and ambiguous calculator strings remain raw; no device match or
metering principle is inferred. No migration, source grant or UUTE import changed.
Operational/communication/access/work groups and compatibility XLSX remain open.

Source `1156611` passed the full gate: 212 backend tests with zero skips, 110
frontend tests and 12 Chromium scenarios, plus PostgreSQL role, discovery,
operations, security-builder, verification and generated-contract checks.
Evidence: `artifacts/verification/20261002T133628Z-bigwork-verify-2a0236791766`.
An identical hash-checked temporary checkout avoided the Mac build-directory
clean stall. Browser checks cover real group/saved-view persistence, a synthetic
50-row full frozen boundary, keyboard scrolling/selection/detail return and a
640-pixel window with reachable fields and toolbar dropdowns. Desktop and narrow
screenshots were inspected; the final gate includes the toolbar correction.

Next: harden pilot/wider-inventory writer coexistence and activation/health gates
against fixtures, then review native SQL Server isolation/projection/date/time
semantics before enabling broader inventory refresh. Operational profiles/issues
supply the remaining column groups; Phase 1 remains unaccepted.


The source is deployed as `vzljot-operations:registry-columns-20261002`; its
running image is healthy and all frontend hashes match the tested build.
Fresh predeployment and exact-image postdeployment encrypted recovery passed
trusted-HTTPS account/password/source-limit, search, History, jobs/SSE, metrics
and XLSX workflows. Three artifacts verified per drill; temporary restore resources
and plaintext were removed. Seven Linux-only encrypted backups remain. The monitor
is OK, pilot refresh continues without errors and broader ingestion remains disabled.
The release is `DEPLOYED_VERIFIED` at 13:48:27 UTC; see the
[deployment/recovery record](../deploy/homeserver.md#sheet-style-registry-column-release--2-october-2026).


## Inventory writer ownership and pilot reading pointer — 2 October 2026

The [ownership contract](workspace/inventory-ownership-2026-10-02.md) implements
one durable inventory owner/epoch per installation, shared transaction locking,
obsolete-capture fencing and a pilot reading pointer independent of full inventory
metadata. With FULL ownership, pilot refresh validates current device identities
and publishes readings without rewriting topology/native payloads/History/intervals.
Explicit one-way handoff and health/staleness inspection exist only for labelled
disposable fixtures with integrations.manage; production plus verification cannot
activate them. V12 preserves the exact legacy reading selection and refuses an
unexpected mixed legacy writer state. Production keeps PILOT ownership.

The next source work is native SQL Server 2012 projection/type/isolation evidence
and date/time/capture-scope review, followed by governed production handoff/rollback,
health/metrics/scheduling/retries and measured five-minute outage detection.
Operational/work modules, remaining registry groups, compatibility XLSX and reviewed
UUTE import remain open. This increment does not activate wider ingestion or accept
Phase 1. The full gate passed 224 backend tests with zero skips, 110 frontend tests and
12 Chromium scenarios, plus PostgreSQL role, discovery, operations, security-builder,
verification and generated-contract checks. Evidence:
`artifacts/verification/20261002T204503Z-bigwork-verify-457a694d5964`.
A hash-checked temporary checkout avoided the Mac build-directory clean stall.
The first backend run exposed unchanged installation mapping metadata in full
publication; its correction is included in the final successful gate.
Source `c5d1e6f` is deployed as `vzljot-operations:inventory-ownership-20261002`.
The release is DEPLOYED_VERIFIED at 21:03:51 UTC (3 October, 00:03 Moscow).
Fresh predeployment and exact-image postdeployment encrypted recovery passed;
a separately labelled previous-image compatibility exercise passed against V12
without changing the original backup/database. Three artifacts verified per drill.
The saved image is healthy, frontend hashes match the tested build, trusted HTTPS
and monitor/backup-hash checks pass, and temporary restore resources/plaintext are
removed. Seven encrypted Linux-only backups remain. Production retains PILOT
ownership at epoch zero, 168 readings, one active device, zero UUTE bindings and
zero broader snapshots; pilot refresh succeeded after cutover with no error.
History UPDATE/DELETE remain denied. See the
[deployment/recovery record](../deploy/homeserver.md#inventory-writer-ownership-release--2-october-2026).
Previous-image compatibility is limited to the present PILOT-owned deployment;
older pilot-only versions must not run after any future FULL ownership transfer.


## Native inventory mapping evidence — 3 October 2026

The [native review record](discovery/native-inventory-mapping-2026-10-03.md)
now provides SQL Server 2012/JDBC evidence for the exact deployed five-projection
inventory-topology-v1 mapping. Existing SNAPSHOT isolation is ON; all 29 expected
JDBC types matched. A read-only transaction validated 40 addresses, 386 nodes,
2,247 devices, 2,269 attachments and 385 schemes in about 0.287 seconds. No wider
PostgreSQL publication, source write, database-option change or new grant occurred.

A separate bounded transaction compared all four local datetime fields to SQL
ISO text. Every non-null value matched, nulls were preserved and all current
values were midnight. This establishes conversion fidelity, not stored timezone,
future date-only values or business verification semantics. The scope preserves
12 unattached devices, 34 devices with multiple attachments and 414 without a
modification; no UUTE binding is inferred. Original rows and credentials remain
Linux-only; only technical aggregates/hashes are in this documentation.

Next is governed production activation/handoff and durable health/metrics/retries,
with mapping/scope/date projection and rollback-policy review retained. Detection
under outages and representative performance still need measured production
criteria. Wider ingestion remains disabled; the running V12 pilot image is unchanged.
Phase 1 remains unaccepted. Full-gate and operational verification is recorded below.


The final full gate passed 224 backend tests with zero skips, 130 discovery tests
(including native-probe compilation/serialization and privacy boundaries), 110
frontend tests and 12 Chromium scenarios, plus PostgreSQL roles, operations,
security-builder, verification and generated-contract checks. Evidence:
`artifacts/verification/20261002T212141Z-bigwork-verify-826b7d0551b9`.
A hash-checked temporary source checkout avoided the Mac build-directory clean
stall. The final collector/probe bytes match the native v2 evidence hashes.
Backend/frontend/OpenAPI and the production image were unchanged; no application
migration or new image deployment is needed for this diagnostic increment.


Operational verification at 00:27:39 Moscow on 3 October passed trusted-HTTPS
readiness (200) and monitor/backup-hash checks. Production remains the unchanged
inventory-ownership image on V12, PILOT epoch zero, 168 readings and one active
device, with no pilot error, zero UUTE imports and zero broader snapshot states.
Pilot refresh succeeded at 00:27:21 Moscow. History UPDATE/DELETE remain denied.
All temporary native adapter/driver/credential directories were removed. The
new diagnostic source is committed as `e70c035`; its tested scripts and evidence
are retained on Linux. This is source-evidence publication, not an app deployment.


## Ownership-aware local inventory monitoring — 3 October 2026

The [monitoring contract](workspace/inventory-monitoring-2026-10-03.md) adds a
read-only aggregate check of every FULL owner and wider snapshot state, including
missing/wrong ownership, obsolete epochs, failed/never-published snapshots, invalid
capture evidence and staleness despite newer attempts. Pilot and wider snapshot
operations warnings now use a 180-second success-age threshold to leave room for
the one-minute cadence and bounded probes inside the five-minute target. Deferred
backup/database checks retain existing alerts; they cannot claim recovery. Probe
collection and durable transition writes share one monitor lock. Source rows and
free-form errors are not selected.

The full gate passed 224 backend tests with zero skips, 130 discovery, 22 operations,
110 frontend and 12 Chromium checks plus every supporting stage. Evidence:
`artifacts/verification/20261002T214830Z-bigwork-verify-4edac0fffeec`. The Linux-only
drill exercises the exact query with actual V1–V12 migrations and synthetic state,
including a disposable PostgreSQL outage. This tools-only change enables no wider
source ingestion and changes no app image/schema. Next are governed runtime
scheduling/retries/attempt metrics, scope/date/rollback review and measured live
source outage/recovery and reconciliation. Phase 1 remains unaccepted.

The Linux real-time synthetic drill detected stale publication in 239.667 seconds
and recovery in 60.221 seconds at one-minute cadence, both below five minutes;
new attempts did not conceal the old success. This does not prove a live vendor
outage or full production ingestion recovery. Source `a532d87` is installed on
`homeserver-ts`; MONITOR_DEPLOYED_VERIFIED at 00:57:17 Moscow. Scheduled monitor
checks, live backup hash and trusted HTTPS readiness passed. The app was not
restarted and remains V12/PILOT epoch zero with 168 readings, one active device,
zero wider states/UUTE bindings and denied History UPDATE/DELETE. Private Linux
release/drill evidence is under `artifacts/operations/inventory-monitor-20261003/`.
Both disposable drill containers/volumes and the temporary Linux checkout were
removed. Existing encrypted image/schema recovery evidence remains applicable.

## Durable inventory refresh coordination — 3 October 2026

The [runtime contract](workspace/inventory-refresh-runtime-2026-10-03.md) adds V13
constant-size PostgreSQL attempt accounting, a 120-second lease, 60-second due
cadence after success and 15/30/60-second persisted failure backoff. Permission-checked
manual and due-tick fixture calls share admission; capture runs outside PostgreSQL
transactions. Expired captures and publications cannot commit domain changes or
success accounting. Abandoned leases are counted once and retried on a later tick.
Counters and retry deadlines survive application restart; obsolete tokens/epochs
cannot alter newer state. No legacy counters are inferred.

The increment remains fixture-only, absent with production even when verification
is enabled. It registers no automatic source caller or HTTP route. The local
monitor's existing publication-age checks remain applicable, but production metrics
collection, the governed scheduler and ownership handoff/rollback are still open.
Mapping/scope/date-projection review, live source outage/recovery measurements and
representative reconciliation/load continue to gate wider activation. No source
write or UUTE import occurs, and Phase 1 remains unaccepted.

The full gate passed 234 backend tests with zero skips, 110 frontend tests and
12 Chromium scenarios, plus PostgreSQL role, 130 discovery, 22 operations,
security-builder, verification and generated-contract checks. Evidence:
`artifacts/verification/20261002T221846Z-bigwork-verify-f8bed6cee8dc`.
The ten new PostgreSQL regressions cover concurrency, due/retry boundaries,
restart persistence, crash recovery, late capture/publication rollback, token/epoch
fencing, clock reversal and authorization/source activation gates. Existing
coexistence recovery tests now honor the persisted retry deadline. The first run
found one remaining immediate-retry expectation; the final full run passed.
Tested implementation file hashes match this workspace and are retained with the
evidence. At this initial source-verification point the increment was not deployed;
the production diagnostics release below subsequently includes V13 while retaining
PILOT ownership and disabled wider ingestion.

## Production inventory diagnostics — 3 October 2026

The [diagnostic contract](workspace/inventory-diagnostics-2026-10-03.md) adds
administrator-only read-only Micrometer aggregates over FULL ownership, snapshot
health, maximum success age, runtime evidence/leases and durable attempt counters.
One five-second-timeout PostgreSQL statement selects only counts/age; metric reads
share a five-second monotonic cache. Collection failure makes domain values unknown
and availability zero, without returning old healthy values. No new source caller,
production writer, activation flag or ownership transfer is registered.

The full gate passed 240 backend tests with zero skips, 110 frontend tests and
12 Chromium scenarios, plus PostgreSQL role, 130 discovery, 25 operations,
security-builder, verification and generated-contract checks. Evidence:
`artifacts/verification/20261002T224353Z-bigwork-verify-cafc73e6b20c`.
The production-profile boundary, actual aggregate SQL, stale publication despite
new attempts, missing/wrong ownership/epochs, invalid evidence, durable counters,
cache failure/recovery and authenticated metric/logout behavior are covered.
The optional encrypted recovery drill now reconciles inventory aggregates against
disposable FULL state and counters across a real restored-application restart.

Source `a8c96d3` is deployed on `homeserver-ts` as
`vzljot-operations:inventory-diagnostics-20261003`. V13 migrated with the app
stopped under the backup lock; runtime grants were reapplied. Fresh predeployment
and exact-image postdeployment encrypted recovery passed trusted-HTTPS account,
password/source-limit, search, History, jobs/SSE, metrics and XLSX workflows.
The new aggregate/counter checks passed across a real restored-app restart.
Three artifacts verified per drill. A separately labelled prior-image/V13
compatibility exercise also passed without changing original encrypted bytes or
the database dump. Compatibility remains limited to the present PILOT-owned scope.

The release is DEPLOYED_VERIFIED at 01:59:48 Moscow on 3 October. The saved image
is healthy; all three frontend hashes match the full-gate build. Trusted HTTPS,
monitor/backup integrity and the exact aggregate under the real runtime role pass.
Production retains PILOT epoch zero, 168 readings, one active device, zero wider
snapshots/runtime rows and zero imported UUTE bindings. History UPDATE/DELETE
remain denied. Temporary recovery resources/plaintext and the Linux build checkout
are removed. Seven Linux-only encrypted backups remain. See the
[deployment/recovery record](../deploy/homeserver.md#production-inventory-diagnostics-release--3-october-2026).

Mapping/scope/date projection, governed production scheduling/handoff/rollback,
a metrics collector, live source outage/recovery and representative reconciliation/
load remain open. Wider ingestion is disabled and Phase 1 remains unaccepted.

## Bounded local diagnostic history — 4 October 2026

The [collector contract](workspace/local-metrics-collector-2026-10-04.md) adds
once-per-minute pilot/inventory aggregate history, fourteen-day/20,160-sample
retention, a 64 MiB SQLite database cap and an independent stale/failure watchdog.
The exact application aggregate runs as the real runtime role in a read-only
transaction. Failed and backup-deferred samples contain null values; source IDs,
payloads and raw errors are excluded. Existing monitor failures survive deferral.

The full gate passed 240 backend tests with zero skips, 110 frontend tests,
12 Chromium scenarios, 130 discovery tests and 36 operations tests, plus the
role/security/verification/contract checks. Evidence:
`artifacts/verification/20261003T210103Z-bigwork-verify-b37ace2ca566`.
A Linux synthetic drill passed 17 scenarios through V13, including runtime-role
mutation denial, actual SQL/counters/lease/epoch checks and database outage/recovery.
Its disposable container/volumes were removed.

This completes the host-local collector for pilot/inventory diagnostics. Broader
HTTP/JVM/job metrics, remote alerts, live source outage/recovery and representative
reconciliation/load remain open, alongside the governed production driver and
ownership handoff/rollback and mapping/scope/date review. Telemetry is local and
outside the application encrypted recovery set. Wider ingestion remains disabled
and Phase 1 remains unaccepted.

The tools-only release `9e6cb7d` is DEPLOYED_VERIFIED on `homeserver-ts`.
Initial collection and two subsequent cron runs persisted successfully, about
one minute apart. Trusted HTTPS, backup integrity and the monitor pass; the
application image and V13 pilot scope are retained. Source/file hashes match and
temporary verification resources are removed. See the
[deployment record](../deploy/homeserver.md#local-metrics-history-release--4-october-2026).

## Bounded source capture prerequisite — 4 October 2026

The [capture contract](workspace/bounded-inventory-capture-2026-10-04.md) adds
a monotonic sixty-second caller deadline, two active source slots, one call per
installation and immediate capacity refusal without a pending queue. Timeout and
interruption do not release a slot until its source invocation physically returns.
Late results cannot publish through the coordinator; failures and busy retries use
the existing durable counters and backoff. Shutdown wakes callers and rejects new
captures. The worker does not inherit caller session/transaction thread-local state.

The final full gate passed 250 backend tests with zero skips, 110 frontend tests,
12 Chromium scenarios, 130 discovery and 36 operations tests, plus PostgreSQL
role, security, verification and generated-contract checks. Evidence:
`artifacts/verification/20261003T212610Z-bigwork-verify-e924bd5d794a`.
Saved implementation hashes match this workspace. Nine worker regressions and a
PostgreSQL timeout/retry/recovery regression cover uncooperative sources, late
completed results, saturation, shutdown, privacy, publication preservation and
durable counters. The initial run found a missing test import; the final gate
includes that correction and the additional delayed-caller deadline regression.
Temporary gate checkouts and services were removed.

This source increment remains verification-only and is not deployed as an
application image. `homeserver-ts` retains the healthy inventory-diagnostics image
and local metrics collector. No ownership transfer, source grant or schema change
is introduced. A permanently stuck driver still occupies a bounded slot until
process termination; forced cancellation and cross-instance source concurrency
are not claimed. The governed production driver, reviewed handoff/rollback,
mapping/scope/date review and live outage/reconciliation/load evidence remain
open. Wider ingestion stays disabled and Phase 1 remains unaccepted.

## Explicit fixture refresh scheduling — 4 October 2026

The [scheduling contract](workspace/fixture-inventory-scheduling-2026-10-04.md)
adds opt-in independent timers for one or two explicitly registered synthetic
installations. Startup validates FULL ownership and the expected epoch; due
admission checks the epoch again under the publication locks. Timers share durable
cadence/backoff and the bounded capture worker, carry no user session, prevent
overlap, survive ordinary failures and stop admitting ticks on shutdown. Missing
providers, invalid registrations and real-source labels fail closed. Production
plus verification cannot register the scheduler even when its setting is enabled.

The governed live driver, reviewed configuration and audited ownership handoff/
rollback remain open, together with mapping/scope/date review and representative
live outage/reconciliation/load evidence. This prerequisite introduces no schema
change or live source caller. Wider ingestion stays disabled and Phase 1 remains
unaccepted.

The full gate passed 256 backend tests with zero skips, 110 frontend tests,
12 Chromium scenarios, 130 discovery and 36 operations tests, plus PostgreSQL
role, security-builder, verification and generated-contract checks. Evidence:
`artifacts/verification/20261004T181203Z-bigwork-verify-545782cb39d9`.
Five scheduler regressions and the PostgreSQL scheduled-publication regression
passed. Tested implementation hashes match this workspace; only documentation
was edited during verification. Temporary gate services and the checkout were
removed. This is source verification; the production image remains the existing
inventory-diagnostics release.

Source `821d241` and full-gate evidence are retained and hash-verified on Linux
under `artifacts/releases/fixture-scheduling-20261004/`, with status
`SOURCE_VERIFIED_NOT_DEPLOYED` at 13:29:46 Moscow on 5 October. The full source tar
is independently usable; the incremental bundle requires the retained bounded-
capture commit `5da14a9`. The configured Tailscale SSH proxy timed out during
transfer; the LAN route succeeded using the existing configured host-key alias
and strict verification. No SSH configuration was changed.

Fresh trusted HTTPS readiness and anonymous metric denial, monitor and encrypted-
backup integrity checks passed. The app is healthy on the existing image and V13,
with 168 selected pilot readings and zero FULL owners, wider snapshots or runtime
rows. No application restart, ownership transfer or live activation was performed.
See the [source-retention record](../deploy/homeserver.md#fixture-scheduling-source-retention--5-october-2026).

## Audited fixture handoff and refresh recovery — 5 October 2026

The [handoff contract](workspace/audited-inventory-handoff-2026-10-05.md) adds
a bound technical descriptor, V14 initially empty activation control and atomic
ownership/History/outbox transitions. Permission-checked pause/resume preserve FULL
ownership and published data, increment epochs to fence old attempts/timers and
require unchanged review evidence for resume. Admission/publication validate the
control record against its immutable audit; changed/deleted/forged control and a
captured fingerprint outside the descriptor fail closed. Fixture status explicitly
reports PAUSED and ACTIVATION_CONFLICT. No production writer or source caller is
registered, and no real-source or business approval is inferred from supplied hashes.

The full gate passed 265 backend tests with zero skips, 110 frontend tests and
12 Chromium scenarios, plus 130 discovery and 36 operations tests, PostgreSQL
roles, security-builder, verification and generated-contract checks. Evidence:
`artifacts/verification/20261005T104914Z-bigwork-verify-43f9110462cf`.
Seven additional PostgreSQL regressions and two descriptor regressions cover
transactional rollback of handoff/pause/resume, competing transitions, scope/evidence
binding, changed/deleted/forged control, fingerprint drift, publication preservation,
epoch fencing and actor/password-rotation handling. All 44 targeted PostgreSQL
tests also passed before the full gate. Tested implementation hashes match; only
documentation changed during the gate. Temporary verification resources were removed.

This is a source-verified prerequisite. V14 is not applied to production; the
existing V13 pilot deployment continues. Real source evidence/provenance review,
running-image and compatible-rollback binding, legacy-process retirement, production
operator authorization/configuration and measured live source outage/reconciliation/
load remain open. The pause path is refresh recovery, not proof of an application
image rollback. Wider ingestion remains disabled and Phase 1 remains unaccepted.

Source `55e44db` and full-gate evidence are retained and hash-verified on
`homeserver-ts` under `artifacts/releases/audited-handoff-20261005/`, status
`SOURCE_VERIFIED_NOT_DEPLOYED` at 13:54:43 Moscow. The complete source tar is
independently usable; its incremental bundle requires the prior retained
documentation commit `281996f`. Trusted HTTPS readiness and anonymous metric
denial, monitor and encrypted-backup integrity checks passed. The running app
remains healthy on the inventory-diagnostics image and V13, with 168 selected
pilot readings, no activation-control table, zero FULL owners/wider snapshots/
runtime rows and denied History UPDATE/DELETE. No application restart or
production migration occurred. See the
[source-retention record](../deploy/homeserver.md#audited-handoff-source-retention--5-october-2026).

## Nonblocking source and pilot admission — 5 October 2026

The [admission contract](workspace/source-admission-2026-10-05.md) replaces
unbounded Java monitor queues with immediate busy/interrupted responses. One
SQL slot covers reads/probes through physical return and connection cleanup;
one pilot slot covers capture/publication/outcome recording. Refused refreshes
do not overwrite the active attempt or inflate failure/outcome metrics. Driver
limits remain; this is per-instance admission, not an end-to-end deadline or
multi-process coordination. No wider ingestion is enabled.

The full gate passed 273 backend tests with zero skips, 110 frontend tests,
12 Chromium scenarios, 130 discovery and 36 operations tests, plus PostgreSQL
roles, security-builder, verification and generated-contract checks. Evidence:
`artifacts/verification/20261005T111752Z-bigwork-verify-fe87359b58ac`.
Eight new regressions cover interruption-ignoring reads, connection cleanup,
connection/setup/operation/close failure recovery, nested admission, interrupted
callers and pilot capture/publication contention. Tested implementation hashes
match; only documentation changed during the gate. Temporary gate resources were
removed. The Linux image is deployed as `source-admission-20261005`, with V14
empty activation-control storage. Fixture writers/scheduling remain excluded from
production. Predeployment exact-image encrypted recovery and a separately labelled
prior-image/V14 compatibility drill passed before cutover; the latter used only a
disposable database and unchanged original backup. Compatibility covers the present
PILOT-owned scope, not a future FULL handoff. See the
[release record](../deploy/homeserver.md#source-admission-release--5-october-2026)
for measured recovery and final live evidence. Wider ingestion remains disabled;
governed driver/configuration, reviewed mapping/scope/date policy, FULL handoff/
rollback evidence and measured live outage/reconciliation/load remain open.
Phase 1 remains unaccepted.

The release is `DEPLOYED_VERIFIED` at 14:37:34 Moscow. Postdeployment exact-image
encrypted HTTPS recovery passed in 134.61 seconds with three verified artifacts;
the saved prior-image/V14 preflight passed before cutover. Trusted HTTPS readiness,
anonymous metric denial, monitor/backup hashes and tested frontend hashes pass.
Production retains 168 selected readings, one active device and PILOT epoch zero,
with empty activation control and no wider snapshots/runtime rows/UUTE bindings.
History UPDATE/DELETE remain denied. Temporary restore/build resources were
removed; seven Linux-only encrypted backups remain.

## Audited activation diagnostics — 5 October 2026

The [activation-diagnostics contract](workspace/activation-diagnostics-2026-10-05.md)
adds PAUSED and ACTIVATION_CONFLICT ahead of snapshot health in production metrics,
the Linux monitor and local collector. A shared audit predicate validates event
kind, immutable linkage, fixed policy and canonical descriptor hash. Missing or
forged control, unreviewed current-epoch fingerprints and fixture approval on a
native source cannot appear FRESH. Audited/control scope remains monitored even
when publication/control evidence disappears. Old metric history retains unknown
new fields without backfilling zeros. Pause/conflict alerts survive deferral.

The full gate passed 279 backend tests with zero skips, 110 frontend tests,
12 Chromium scenarios, 130 discovery and 42 operations tests, plus PostgreSQL
roles, security-builder, verification and generated-contract checks. Evidence:
`artifacts/verification/20261005T123634Z-bigwork-verify-e8c3c076d0ba`.
Six new PostgreSQL regressions cover pause/resume visibility, control drift/deletion,
synthetic/native and fingerprint refusal, canonical hash forgery, and audited scope
retention and transaction-local JIT restoration. A real disposable PostgreSQL operations drill validates monitor/collector
parity and transitions through V14, including eight audited-control scenarios.
Legacy-history and alert-deferral regressions pass. Tested implementation hashes
match; only documentation changed during the gate. Temporary gate resources were
removed. There is no new migration, production writer or source caller.

The encrypted restore's inventory-metric exercise now checks synthetic audit/
control pause across a real restored-app restart, altered/deleted control, resumed
publication epoch/fingerprint fencing and exact read-only monitor/collector parity.
The initial Linux restore exposed JIT compilation exceeding the diagnostic
statement guard; a runtime-role probe with JIT disabled passed in 0.274 seconds.
The correction disables JIT only within diagnostic transactions/sessions, preserving
ordinary/global defaults, and retains failed-attempt evidence. Corrected source
`16978cf3e6acc28f6d1b7237add04219fd298622` is deployed on `homeserver-ts` as
`activation-diagnostics-20261005`, verified at 15:52:31 Moscow. Exact saved-image
encrypted HTTPS recovery passed in 208.22 seconds with three verified artifacts
and all expanded audit/control restart and parity checks. Trusted HTTPS readiness,
anonymous metric denial, fresh collector, monitor, backup hashes and all three
frontend hashes pass. Production remains V14, PILOT epoch zero, with 168 selected
readings, one active device, empty control and no wider snapshots/runtime rows or
UUTE bindings. History UPDATE/DELETE remain denied. Temporary recovery/build
resources were removed; seven Linux-only encrypted backups remain. The
[deployment record](../deploy/homeserver.md#audited-activation-diagnostics-release--5-october-2026)
contains saved-image/source hashes and retained initial-attempt evidence.

Governed live driver/configuration, reviewed mapping/scope/date policy, FULL image
rollback/legacy-process retirement and measured live outage/reconciliation/load
remain open. Wider ingestion stays disabled and Phase 1 remains unaccepted.


## Native handoff review preflight — 5 October 2026

The [review contract](workspace/native-inventory-handoff-review-2026-10-05.md)
prepares a Linux-only owner packet from current/prior native topology and date
evidence plus a hash-checked saved production image. It requires complete matched
projections, consistent capture, exact bounded counts and zero local-date
conversion mismatches. Changes are compared by external identity; only aggregate
counts, hashes and fixed policies leave the private inputs. Every packet fact
and input hash is recomputed during review revalidation.

The review template defaults to DEFER. A recorded scope/date decision binds the
exact packet and policy and requires a reviewer, reason and offset timestamp.
Validation checks structure/evidence binding without authenticating the reviewer
or authorizing a driver. PILOT restore evidence cannot satisfy FULL image rollback.
Production source/installation binding, driver implementation, FULL rollback,
legacy-process retirement, operator authorization and measured live outage/
reconciliation/load remain open. No migration, writer, scheduler or source access
is introduced by this review tool; wider ingestion remains disabled and Phase 1
remains unaccepted.

The full gate passed 279 backend tests with zero skips, 110 frontend tests,
12 Chromium scenarios, 145 discovery and 42 operations tests, plus PostgreSQL
roles, security-builder, verification and generated-contract checks. Evidence:
`artifacts/verification/20261005T132130Z-bigwork-verify-3313df2cf5e0`.
Fifteen new regressions cover hash/image/capture binding, structural decisions,
policy/fact tampering, native failure, date mismatch, identity comparisons,
immutable/private storage and path/JSON/privacy refusal. Tested source hashes
match; only documentation was changed afterward. Gate resources were removed.

A fresh native capture on `homeserver-ts` at 16:20:28 Moscow used the exact healthy
activation-diagnostics image and existing SELECT permissions. SNAPSHOT/type and
local-date checks passed: 40 addresses, 386 nodes, 2,247 devices, 2,269 attachments
and 385 schemes; 12 devices are unattached and 34 multiply attached. No projected
row changed since 3 October and all date mismatches remain zero. The private
hash-bound review packet and deferred template are retained on Linux under
`artifacts/discovery/native-handoff-review-20261005-v1/`; no owner decision was
fabricated. Fresh HTTPS readiness/anonymous denial, collector, monitor and backup
hash checks passed at 16:26:34 Moscow. Production retains V14, 168 readings, one
active device, PILOT epoch zero and no FULL owners/wider/control/runtime/UUTE rows;
History UPDATE/DELETE remain denied. Seven Linux-only encrypted backups remain.
See the [source/evidence record](../deploy/homeserver.md#native-handoff-review-preflight--5-october-2026).
This increment changes no application image or production source caller.


Source `2c99987` and all gate evidence are retained and hash-verified on Linux,
status `SOURCE_VERIFIED_NO_IMAGE_CHANGE` at 16:30:41 Moscow. All 410 deployed source
members matched the complete source archive; the installed read-only review tool
matches the tested bytes and the packet revalidated. Temporary preparation source
was removed. The current application image remains unchanged and healthy. The
scope/date decision is pending; the deferred template is not an owner decision.


## Remaining engineering execution — 5 October 2026

The user requested completion of all currently actionable engineering, excluding
later-phase issue workflows, notifications, Sheet conflict processing and report
orchestration against fixtures. The full scope and completion evidence are tracked
in the [execution ledger](workspace/remaining-engineering-goal-2026-10-05.md).
Work includes default-off native refresh/handoff, FULL image rollback evidence,
representative failure/load checks, broader monitoring, recovery tooling, durable
inventory exports and CI/release automation. Review and external-access dependencies
remain explicit; they do not prevent implementation or disposable verification.
The [production runtime contract](workspace/production-inventory-runtime-2026-10-05.md)
records the first implementation increment. Its full gate passed with 298 backend
tests and zero skips, 110 frontend tests and 12 Chromium checks. Host-side permit
construction and FULL saved-image rollback evidence remain open; live native
activation remains disabled and requires the existing review gates.

The Linux [inventory operator procedure](../deploy/INVENTORY.md) now covers
revalidated evidence-to-permit preparation, actual saved/Docker image identity,
FULL PAUSED ownership/audit preflight and rendered Compose permit/source/mount
checks. New captures bind configured endpoint/principal/truststore identity into
their reviewed policy; historical unbound packets cannot prepare a runtime permit.
The updated full gate `20261005T183308Z-bigwork-verify-9d01877cd97b` passed 298
backend tests (zero skips), 110 frontend tests, 12 Chromium checks, 146 discovery
and 57 operations tests. A native baseline image from committed `f577c68` is saved
and inspected on Linux; it has not been deployed or FULL rollback certified.
The encrypted baseline PILOT restore could not start after SSH became unavailable.
The live ownership and registration remain unchanged; independent local engineering
continues.


## Durable inventory XLSX queue — 5 October 2026

The inventory export deliverable now has a durable immutable snapshot queue and
background workbook worker, exact selected/applied-filter inputs, current requester
permissions, cancellation fencing, same-snapshot retry without extended expiry,
verified downloads and registry/jobs-tray UI. V15 separates inventory exports from
reading jobs/files so older compatible images cannot claim them. The existing
immediate inventory workbook contract is shared, with a separate provenance sheet
for durable requests. No native source activation or later-phase report/workflow
module is introduced.

The full gate `20261005T194225Z-bigwork-verify-54cb27ef930a` passed 315 backend tests
with zero skips, 115 frontend tests and 13 real-backend Chromium checks, plus
146 discovery and 57 operations checks. Fifteen new PostgreSQL export cases
include frozen rows after live registry changes, transactional audit/outbox failure,
current permissions, interrupted recovery, download integrity/expiry, pagination,
25 simultaneous admission requests and serialized global/worker limits. Chromium
creates, cancels and retries an actual job with unchanged snapshot hash/time/expiry.
This does not substitute for representative concurrent generation/load, Linux
release/restart/backup recovery or reference workbook parity. The release is not
deployed; homeserver-ts SSH access currently times out. Live wider ingestion and
Phase 1 acceptance remain deferred. The [export contract](workspace/durable-inventory-exports-2026-10-05.md)
and [execution ledger](workspace/remaining-engineering-goal-2026-10-05.md) retain
these remaining requirements.

## Operational application telemetry — 5 October 2026

V16 adds bounded fixed HTTP/JVM/job aggregates, fourteen-day history, durable
operational incident/transition state and an idempotent simulated receipt sink.
The administrator dashboard shows current checks, keyset history and delivery
status. Sampling and delivery each retain a dedicated single execution thread;
blocked exports or destination work cannot starve the other operational lanes.
Unknown metrics and database failures remain visibly unavailable. No source,
actor, job-selection, route/tag or exception payload enters telemetry. A first
sample or changed JVM start time still detects new HTTP errors after restart.
External delivery remains disabled by default and no later-phase business
notification/workflow module is implemented.

Full gate `20261005T204014Z-bigwork-verify-4942dbf9ffc4` passed 331 backend tests
with zero skips, 119 frontend tests, 14 real-backend Chromium checks, 146 discovery
and 57 operations checks. Fourteen PostgreSQL monitoring cases and two scheduler
isolation cases cover failures/recovery, privacy, permissions, transaction rollback,
lease/acknowledgement fencing, bounded retry/deduplication, retention and invalid
history. Browser evidence covers actual aggregates and tables at normal/narrow
widths. Linux deployment/restart/recovery, integration with the independent host
collector and representative failure/load remain open. This increment does not
complete the broader monitoring or overall execution objective; see the
[monitoring contract](workspace/operational-monitoring-2026-10-05.md) and
[execution ledger](workspace/remaining-engineering-goal-2026-10-05.md).

## Exact recovery and candidate upgrade scopes — 6 October 2026

An attempted native-baseline restore was correctly refused because its candidate
image differs from the current backup's deployed-image identity. Recovery tooling
now keeps that strict default while supporting an explicit pinned candidate
upgrade exercise. Both scopes validate actual saved/loaded content; upgrades also
bind retained source/Git/verification/static evidence. The original encrypted
backup manifest remains unchanged. Reports distinguish exact recovery from
candidate upgrade and revalidation occurs again immediately before boot. Owned
process groups wait for cleanup on timeout/termination. See the
[recovery/image contract](workspace/restore-image-validation-2026-10-05.md).

Full gate `20261005T205801Z-bigwork-verify-b8bdf1851f8f` passed 331 backend tests
with zero skips, 119 frontend, 14 Chromium, 146 discovery and 71 operations checks.
The fourteen additional operations tests verify image/source/path tampering,
default refusal, explicit upgrade scope and process-group interruption. Actual
Linux upgrade verification and reproducible bootstrap/recovery remain open.

The final Docker projection fix passed full gate
`20261005T211236Z-bigwork-verify-46dd2023ca4e` with 331 backend tests (zero skips),
119 frontend, 14 Chromium, 146 discovery and 73 operations checks. Linux built
and saved distinct V16 candidate `f3dba0b` from `c42aa9e`; its three static members
match the verified manifest and it remains undeployed. The native baseline
`bccda47` passed an actual pinned PILOT candidate upgrade from original encrypted
backup image `017ae67`, with three artifacts verified in 228.54 seconds and
completed resource/plaintext cleanup. Production and the host monitor remain
healthy on the original V14 image. V16 migrations/export/monitoring recovery,
native FULL four-state rollback, representative failure/load, host monitoring
integration and reproducible bootstrap remain required; the execution goal is
not complete.

## V16 candidate recovery verification — 6 October 2026

Actual Linux candidate `f3dba0b` passed its isolated encrypted PILOT upgrade in
414.13 seconds. The pinned migration entry point ran as the migration role and
advanced V14 to V16. Queued export restart, same-snapshot retry after a registry
change, two reconciled workbooks, a second database/artifact restore and resumed
pending generation passed. Operational history, stale-queue OPENED/RECOVERED
transitions and two simulated receipts survived restart/recovery without duplicate
delivery. Existing trusted-HTTPS/account/History/jobs/SSE/search/metrics/workbook
checks and three original artifacts passed. All raw records, dumps and workbook
bytes stayed on Linux and the generated resources/plaintext were removed.

Recovery tools `57d89c9` passed full gate
`20261005T220013Z-bigwork-verify-d8404de705a4`: 331 backend tests with zero skips,
119 frontend, 14 Chromium, 146 discovery and 86 operations checks, MATCH.
The first attempt's settings-file permission failure was corrected and its
failure evidence retained. Production remains healthy on V14/image `017ae67`,
168 readings, one active device and no FULL/runtime/control/snapshot rows; host
monitor is OK. Production V16 deployment/new-backup verification, native FULL
four-state rollback, representative failure/load, host monitoring integration,
bootstrap/release automation and external acceptance still remain. See the
[recovery contract](workspace/restore-image-validation-2026-10-05.md) and
[execution ledger](workspace/remaining-engineering-goal-2026-10-05.md).

## Operational V16 production release — 6 October 2026

Image `f3dba0b` is DEPLOYED_VERIFIED on homeserver-ts at 01:41:51 Moscow.
Fresh predeployment backup/exact recovery passed on the prior `017ae67` image in
212.38 seconds. Cutover applied V15/V16 as the migration role, retained newer
recovery tools and certificate permissions, and disabled bootstrap-admin creation.
Native registration, outbox consumers and external delivery remain disabled.
Trusted HTTPS, all three served static-file hashes, privileged anonymous denial,
runtime role boundaries, actual operational sampling and a new narrow-pilot refresh
passed. Production retains 168 current readings, one active device, PILOT epoch
zero and zero active UUTE bindings/FULL/runtime/control/snapshot rows.

The new encrypted production backup passed exact-image recovery in 393.74 seconds
with all original HTTPS/workbook checks, queued/frozen export restart/retry, two
reconciled workbooks, a second database/artifact restore, resumed pending generation
and retained operational history/two deduplicated simulated receipts. All exercise
resources/plaintext were removed; final health and monitor are OK. Real backups,
keys, records, captures and images remain Linux-only. Native FULL four-state
rollback, representative failure/load, independent host integration, bootstrap/
release automation and external acceptance remain in the full execution ledger.


## Native FULL saved-image rollback — 6 October 2026

The [actual native FULL drill](workspace/native-full-rollback-2026-10-06.md)
passed in 176.70 seconds with unmodified saved V16 `f3dba0b` and native baseline
`bccda47` images. Authenticated production-profile native handoff/pause created
real application audit/control rows in a disposable synthetic database. Before,
candidate restart, rollback and candidate return retained identical complete
state-file hashes for FULL PAUSED ownership, topology including hidden/excluded/
multiple/inactive links, attachment history, source/native History/outbox,
durable counters and the independent pilot reading pointer. Each phase verified
protected inventory, source History and all selected-workbook values over trusted
HTTPS. Source/image/obsolete/writable/symlink refusal and actual mounted-permit
tamper refusal passed. No vendor call or real owner decision occurred.

Saved archive/daemon identities and all state-file bytes were revalidated after
cleanup; all generated containers/networks/volumes and temporary fixtures were
absent. Independent production checks reconfirmed healthy V16, 168 readings,
zero FULL owners/control/active UUTE rows, disabled native registration and an
OK backup-hash monitor. Linux proof SHA-256:
`bd45be66897ca606e2752c3050b309107bcc86b91fbd3185fbddac78f7ecf029`.

Full gate `20261005T233032Z-bigwork-verify-79d3c675cd53` passed 331 backend tests
with zero skips, 119 frontend tests, 14 Chromium checks, 146 discovery and 92
operations tests, plus contract/lint/build/security/role checks; source comparison
is MATCH. Enabled complete-packet prepare/preflight integration, representative
failure/load, host aggregate integration and bootstrap/release tooling remain in
the [execution ledger](workspace/remaining-engineering-goal-2026-10-05.md).
Wider ingestion and Phase 1 acceptance remain deferred. The synthetic compatibility
fingerprint must not substitute for the current reviewed source packet.


## Enabled complete-packet CLI integration — 6 October 2026

The [actual Linux CLI exercise](workspace/native-cli-integration-2026-10-06.md)
passed nineteen commands in 417.67 seconds. Real complete-packet permit preparation
and enabled preflight read an isolated generated Compose project and actual native
FULL PAUSED audit/control through PostgreSQL. Six successful commands covered
prepare, candidate validation/restoration, compatible rollback, candidate return
and final epoch-four pause. Thirteen expected refusals covered ACTIVE controls,
deferred decisions, capture/proof/source/trust drift, unsafe mounts/files, stale
control epochs, invalid native audit links and the obsolete saved image.

The actual baseline and V16 candidate both booted unchanged and served reconciled
protected inventory/source History/selected XLSX. Their three retained state-file
hashes match. Actual authenticated resume/pause advanced epoch two→three→four;
ACTIVE preflight failed and PAUSED epoch-four preflight passed. The source endpoint
was synthetic app loopback with an internal app/DB network. Technical approval/
retirement fixtures did not change any actual owner decision or live source scope.

Independent verification rechecked nineteen logs, all command source/state bytes,
actual saved archive/daemon identities and the earlier four-phase FULL proof.
All generated resources, private configuration/records and temporary image links
were absent. Production remains healthy on V16 with 168 readings, no FULL/control/
active UUTE rows and native registration disabled; backup-hash monitor is OK.
Linux integration report SHA-256:
`1261a8134a9224e4124acc1de1be0c509289f612284e035c700fd63620654de0`.
Full gate `20261005T234746Z-bigwork-verify-a9c05a3aa84a` passed 331 backend tests
with zero skips, 119 frontend, 14 Chromium, 146 discovery and 95 operations checks;
source comparison is MATCH. Isolated native runtime/guard integration is now
verified. Representative failure/load, host telemetry/alert integration and
bootstrap/release automation remain actionable in the full execution ledger.
Wider activation and Phase 1 acceptance still require independent real evidence.


The repeatable native image drill now accepts validated installation UUID and
projection fingerprint metadata rather than requiring edits to fixture constants.
A different synthetic binding passed all four actual image phases in 175.49
seconds; its complete real CLI pipeline passed nineteen checks in 398.15 seconds.
The [binding record](workspace/native-cli-integration-2026-10-06.md#explicit-installationfingerprint-binding)
retains independent archive/log/source/state/cleanup and healthy unchanged
production checks. Final gate `20261006T000440Z-bigwork-verify-86cface301bb` passes
331 backend tests (zero skips), 119 frontend, 14 Chromium, 146 discovery and 98
operations checks, source MATCH. Supplied metadata never approves source mapping
or retirement. Broader host monitoring/failure/load and bootstrap/release work
remain in the full goal.


## Independent host application monitoring — 6 October 2026

Source `168a531` integrates native V16 HTTP/JVM/job/outbox aggregates and bounded
delivery counts into private host history and durable fixed monitor transitions.
Unknown historical/recovery-schema fields remain null; stale/failed/backup-deferred
observations preserve incidents until fresh recovery. The complete gate
`20261006T004434Z-bigwork-verify-6464d6b7ef87` passed 331 backend (zero skips),
119 frontend, 14 Chromium, 146 discovery and 114 operations checks, source MATCH.

The [actual Linux exercise](workspace/host-operational-monitoring-2026-10-06.md)
passed fourteen checks through twenty-six physical CLI commands in 289.28 seconds
against the saved unmodified V16 image. Database pause detection took 1.04 seconds;
stopped-app telemetry detection took 180.48 seconds. Transition timestamps bound
recovery at 3.71/33.15 seconds. Queue incidents survived outages, restart and backup
deferral, with exactly one raised/cleared pair. All source/log/history/image and
resource/private-root checks passed independent audit.

The tested host tools are deployed on homeserver-ts with prior code/history retained.
Actual minute collection and monitor returned OK; V16 image, native registration,
source configuration and external delivery are unchanged. Production still has
168 current readings and zero FULL owners/native controls/active UUTE bindings.
This closes actionable host monitoring integration and isolated process-failure
verification. Representative source/load/concurrent workbook checks, reproducible
bootstrap/release tooling and external acceptance remain in the full execution
ledger. No later-phase business notification/workflow module was introduced.


## Representative load and contention fixes — 6 October 2026

The [representative Linux load record](workspace/representative-load-2026-10-06.md)
now binds twice the current captured source volume to adverse multiple/hidden/
excluded topology, 816 synthetic UUTE rows, 25 trusted-TLS accounts and fifty
concurrently admitted export jobs. The original deployed image reproduced JDBC
connection starvation. Read-only repository transactions remove that nested-borrow
failure; real single-connection PostgreSQL regressions verify the behavior.

The first complete 2,500-request measurement on the saved fixed image still missed
UUTE detail p95 and hit the inventory worker's 60-second deadline. Independent
audits verify failures, retained source/image hashes and complete resource cleanup.
Source `01c63e9` reduces progress-write contention and redundant scheme lookups;
full gate `20261006T014442Z-bigwork-verify-addc7d77a4ff` passes 340 backend (zero
skips), 119 frontend, 14 Chromium, 146 discovery and 120 operations checks, MATCH.
A fresh saved-image measurement remains required. The production image remains
`f3dba0b`. Seven-day reading pagination/values and longer-period refusals are
verified; this does not satisfy the 31-day successful-reading target. Source
failure scenarios, representative load completion, bootstrap/release automation
and external acceptance remain in the full execution ledger.


## XLSX startup and reusable release source — 6 October 2026

Saved image `ea932fd` now passes all ten representative route p95 targets over
2,500 reconciled requests with 25 accounts and the unchanged adverse corpus. Its
inventory worker still reaches the original sixty-second deadline. A separate
Linux diagnostic pass retains POI XML schema initialization in the first worker
while progress stays at zero for over thirty seconds. Startup initialization in
source `7eb0467` passes the full gate; its Linux build and all-fifty workbook
verification remain pending because SSH became unavailable during upload. No new
application deployment has occurred. See the [load record](workspace/representative-load-2026-10-06.md).

The [reusable source preparation](workspace/release-source-2026-10-06.md) command
now binds a release to the exact committed/tested members and frontend hashes.
The ordinary gate records source bytes and refuses mutation before declaring
success. Source `d6d2cc0` passes full gate
`20261006T141559Z-bigwork-verify-5d7780d2142a`: 340 backend (zero skips),
119 frontend, 14 Chromium, 146 discovery, 127 operations and six verification
checks, MATCH. Its real CLI prepared all 487 source members and three static
hashes. Linux build/deployment/rollback automation, measured bootstrap, source
failure scenarios, 31-day reading success and export-load completion remain in
the full execution ledger; the goal and broader acceptance remain open.


## Offline release engineering — 6 October 2026

The owner has said the server will be unavailable for some time. Further work
uses local code and synthetic fixtures; production connections and actual Linux
image/load/recovery measurements wait for restored access.

The reusable [Linux release builder](workspace/release-build-2026-10-06.md) now
independently reconciles prepared source against its pinned Git bundle and gate,
checks the complete packaged frontend and tested configuration, verifies runtime
UID/entrypoint/revision and saved image contents, and cleans its never-started
inspection container on failure. Source `4d29602` passed full gate
`20261006T203615Z-bigwork-verify-7a0ed55f8117`: 340 backend tests (zero skips),
119 frontend, 14 Chromium, 146 discovery, 139 operations and six verification
checks, source MATCH. The actual CLI prepared and independently validated all
490 committed source members and three frontend hashes locally. Actual Linux
build/save/inspection is pending; no image was built or deployed on the Mac.
Deployment/rollback enforcement and bootstrap/recovery remain open in the ledger.


## Offline recovery content checks — 6 October 2026

The [recovery preflight](workspace/recovery-preflight-2026-10-06.md) now reconciles
all backup members and hashes, checks bounded private extraction and original
capture timestamps, and validates separate database credentials and retained
HTTPS CA/key/chain material before Docker can start. Expired intermediates are
classified for renewal under the retained valid root; future certificates,
expired roots and mismatched keys are refused. Encrypted recovery retains this
preflight report and removes plaintext on failed preflight.

Source `0e1effa` passed full gate
`20261006T205503Z-bigwork-verify-ec701761167e`: 340 backend tests (zero skips),
119 frontend, 14 Chromium, 146 discovery, 162 operations and six verification
checks, source MATCH. Twenty-three synthetic recovery cases and the actual
493-member source preparation/independent validation pass locally. Actual Linux
integration/renewal and measured bootstrap remain open; previous recovery timings
do not validate this new increment. No production access or deployment occurred.


## Standalone recovery bundle tooling — 7 October 2026

The [Linux recovery bundle](workspace/recovery-bundle-2026-10-07.md) now combines
full-gate-bound tools/source, a verified encrypted backup, exact application and
pinned PostgreSQL/Caddy images, and an architecture-bound age executable. A
standalone launcher verifies private payload bytes and dispatches the archived
runner. Recovery identity custody remains separate. Saved dependencies contain
no repository tags; isolated restore uses verified loaded IDs and refuses image
pulls. Failed packaging/exercises remove temporary plaintext and retain a private
failure report without changing a packaged status into recovery success.

Source `fd0a430` passed full gate
`20261006T211346Z-bigwork-verify-80b95ae9f994`: 340 backend tests (zero skips),
119 frontend, 14 Chromium, 146 discovery, 187 operations and six verification
checks, source MATCH. Twenty-five synthetic bundle cases pass, and the actual
CLI prepares/independently validates all 498 tested source members locally.
Actual Linux save/load/bundle recovery and CA renewal are pending server access.
Clean-host service/configuration/schedule installation and measured bootstrap
remain open; no full-host replacement or production change is claimed.

## Replacement-host recovery tooling — 7 October 2026

The [recovery installer](workspace/recovery-install-2026-10-07.md) now prepares a
private, source-disabled plan and applies it only to an unused Linux project.
It restores tested configuration/roles, the original HTTPS authority and durable
volumes; verifies UID 10001, role boundaries, service health and trusted HTTPS;
then runs a verified encrypted backup and monitoring probes before installing
managed schedules. Changed plans/configuration, occupied projects, different CA
roots and changed scheduler state are refused. Failed startup stops the new
project and preserves recovered volumes; interrupted schedule writes restore the
original crontab only when no intervening operator change occurred.

Source `d07299c` passes full gate
`20261006T214508Z-bigwork-verify-dc447ef2da1f`: 340 backend tests (zero skips),
119 frontend, 14 Chromium, 146 discovery, 210 operations, three security-tool and
six verification-tool checks, source MATCH. Twenty-three new synthetic recovery
cases pass; the actual source CLI packages and independently validates all 502
tested members and three frontend hashes. This closes local installation-tool
implementation, with actual Linux integration, CA renewal, measured recovery and
the replacement-host exercise still open. Production remains unavailable; no
server connection or deployment was attempted. Source activation and excluded
later-phase business modules remain disabled/outside this increment.

## Retained release inputs and recovery integration guards — 7 October 2026

The [release preflight](workspace/release-preflight-2026-10-07.md) now independently
reconciles candidate/fallback source, full gates, Git bundles, saved image bodies
and packaged JAR assets/configuration with the healthy current deployment.
Actual app environment/UID/entrypoint matching prevents a restart from silently
changing source flags. Target rendering preserves existing settings; both native
images pass the established owner/permit/source guards. The private plan has
status `INPUTS_VERIFIED_NOT_DEPLOYED`; it does not establish post-upgrade fallback
compatibility or perform a deployment.

Offline CLI checks also exposed and corrected two recovery integration errors:
maintenance services require an explicit profile for configuration rendering,
and isolation guards need the actual pinned/bundle-loaded PostgreSQL identity
rather than the obsolete floating tag. Synthetic real Compose rendering passes
native-off/native-on preservation and recovery graph checks. Cached public-image
Docker metadata passes both dependency-reference forms with never-started
containers and verified resource removal; no production material was used.

Source `056da22` passes full gate
`20261006T220642Z-bigwork-verify-050ab43bdac4`: 340 backend tests (zero skips),
119 frontend, 14 Chromium, 146 discovery, 231 operations and all remaining checks,
source MATCH. The actual source CLI packages and independently validates all 505
tested members and three frontend hashes. Deployment/rollback execution, fresh
backup/upgrade/fallback evidence, actual Linux recovery/build integration and
hosted CI remain open. No production connection or change was attempted; the
overall execution objective remains active with its full scope preserved.

The [isolated release rollback drill](workspace/release-rollback-2026-10-07.md)
now implements candidate restart, saved fallback and candidate return against the
upgraded recovery database. Each phase compares all durable table/artifact
fingerprints while quiescent, then runs the current inventory export/monitoring
workflow and checks retained inputs/files. Repeated probes have independent alert
generations, source mutations and recovery directories. The encrypted wrapper
retains fresh failure evidence, binds the encrypted point and publishes restore
success only after disposable resource cleanup. Synthetic transport/resource
tests and real SQL/shell helper checks use no production material. Actual Linux
application image execution and deployment/rollback integration remain open;
the server remains unavailable and no connection was attempted.

Committed rollback-drill source `b1d6b04` passes full gate
`20261006T223640Z-bigwork-verify-ebbae69375a0`: 340 backend tests (zero skips),
119 frontend, 14 Chromium, 146 discovery, 254 operations and all remaining checks,
source MATCH. The actual code-only source CLI and independent validator reconcile
all 509 tested members, three frontend hashes and eighteen recovery tool members.
Actual public-PostgreSQL SQL/shell checks independently verify the new fingerprint
and refusal paths with all synthetic resources removed. This completes the local
implementation increment; actual saved-image fallback/return, fresh real restore
evidence and the general deployment runner/integration are still required.

[Verified release preparation](workspace/release-preparation-2026-10-07.md) now
connects the input preflight to owned new encrypted backups, selected-point
candidate/fallback verification, a subsequent fresh exact restore and unchanged
production migration/configuration/runtime/native checks. An expiring prepared
gate independently revalidates all input and proof bindings before future use.
The existing 24-hour RPO/four-hour RTO targets remain intact. Backup interruption
cleanup now receives time for the existing application health recovery wait.
Synthetic preparation/guard/process checks and real public-PostgreSQL metadata
checks exercise the local implementation; actual Linux execution and production
deployment/rollback remain open. The overall engineering objective remains active.

Committed preparation source `c06afc4` passes full gate
`20261006T230337Z-bigwork-verify-5211cd752d4c`: 340 backend tests (zero skips),
119 frontend, 14 Chromium, 146 discovery, 277 operations and all remaining checks,
source MATCH. Independent complete source comparison and the actual code-only
package validator reconcile 514 tested members, three frontend asset hashes and
nineteen recovery tool members. Actual public-PostgreSQL migration metadata and
owned cleanup checks pass; synthetic orchestration refuses malformed or changed
proofs and inputs. This is local preparation engineering evidence. Actual Linux
application-image integration, production migration/image switching with HTTPS
and all static assets checked, and verified fallback remain open.

[Release application](workspace/release-application-2026-10-07.md) now implements
the local execution path: unexpired independently revalidated preparation,
trusted recovery/current HTTPS root binding, owned candidate migrations and exact
tested schema comparison, persistent immutable Compose override shared by
operational tools, complete HTTPS/static/runtime/storage checks and verified
application fallback. Unknown migration or failed cleanup/unchanged-input guards
retain stopped recovery-required state. Replacement-host tooling prevents a prior
release override from superseding its source-disabled configuration. Actual Linux
saved-image integration and production execution remain open while the server is
unavailable; the full engineering objective remains active.

Committed release application source `ef5ab58` passes final full gate
`20261007T085626Z-bigwork-verify-a013db95d047`: 340 backend tests (zero skips),
119 frontend, 14 Chromium, 146 discovery, 302 operations and all remaining checks,
source MATCH. Independent source-package validation reconciles all 519 tested
members, three frontend hashes and twenty recovery tools. Actual synthetic public
proxy TLS/static checks and exact Compose target rendering pass with independent
byte/resource cleanup verification. Failed/interrupted migrations now require
stopped recovery even when Flyway history matches; automatic application fallback
requires the fully verified migration contract or no migration attempt. These are
local implementation/helper proofs. Actual Linux saved-image execution and every
other open readiness deliverable remain required; production was not contacted.


## Offline thirty-one-day reading capacity — 7 October 2026

The [bounded reading-capacity implementation](workspace/thirty-one-day-readings-2026-10-07.md)
adds a preserving V17 migration, scope-sized source queries and independent
publication guards. Twenty-five focused synthetic checks on actual PostgreSQL
pass, including all 744 hourly positions, six complete CSV/XLSX downloads,
permission/cursor/refusal behavior, 25 concurrent readers and preservation of the
seven-day snapshot/pointer over V16-to-V17 migration. This proves local correctness;
it does not establish real source coverage, trusted-TLS load latency or deployment.

The representative Linux harness now defaults to thirty-one days and retains an
explicit seven-day historical option. Full month pagination, export totals and
workbook reconciliation share the selected bounds; original corpus, 25 accounts,
fifty exports, performance targets and worker deadlines remain required. Actual
Linux candidate build/upgrade/rollback/load, all-fifty workbook completion and the
other open execution rows remain pending. The deployed pilot configuration and
live source scope are unchanged, and no production connection was attempted.


Source `017eb6e` passes full gate
`20261007T092702Z-bigwork-verify-d51cae60c597`: 351 backend tests (zero skips),
306 operations, 119 frontend, 14 Chromium, 146 discovery and all remaining checks,
source MATCH. The completed source CLI and independent validator bind 523 tested
members, three frontend hashes and twenty recovery tools. This closes local
reading-capacity implementation correctness only; Linux image/load/upgrade/rollback
and live source-period acceptance remain required. The detailed
[reading-capacity evidence](workspace/thirty-one-day-readings-2026-10-07.md) and
[full execution ledger](workspace/remaining-engineering-goal-2026-10-05.md) preserve
those dependencies and all other open deliverables.


## Offline bounded pilot capture — 7 October 2026

The [pilot failure rehearsal](workspace/bounded-pilot-capture-2026-10-07.md)
closes a total source-capture wait gap left by the individual JDBC statement
limits. A single capture worker returns to its caller after sixty seconds and
retains its slot until physical source return; discarded late results cannot
publish. Status/metrics and transactional publication remain on the caller,
with old readings available through failure and a new successful capture required
for recovery. Thirty-three focused checks cover the real default deadline,
PostgreSQL/host health-parser outcomes, rollback, interruption/cleanup and actual
Microsoft JDBC loopback refused/silent prelogin faults. A short-fraction timestamp
normalization fixes false malformed-state classification on valid PostgreSQL JSON.

The observed synthetic timeout/recovery is 60,017/144 ms. These are local values,
not saved-image/real-source/host cron performance evidence. Linux source-specific
failure/cadence recovery, month-sized load/workbook completion, image/release/recovery
integration and other open ledger rows remain required. Configuration and source
activation gates are unchanged; no production connection was attempted.


Bounded capture source `38f7a98` passes final full gate
`20261007T103216Z-bigwork-verify-f6ca3c642b24`: 364 backend tests (zero skips),
307 operations, 119 frontend, 14 Chromium, 146 discovery and all remaining checks,
source MATCH. Default-deadline/host-parser recovery in that gate is 60,011/151 ms;
changed-registry/History/outbox/reading rollback passes. The completed source CLI
and independent validator bind all 528 tested members, three frontend hashes and
twenty recovery tools. See [scoped failure evidence](workspace/bounded-pilot-capture-2026-10-07.md).
Linux source-specific saved-image/driver/cadence recovery and all other open
execution/acceptance requirements remain pending; no production connection occurred.


## Complete source-bound runtime package inspection — 7 October 2026

The [runtime package contract](workspace/runtime-package-contract-2026-10-07.md)
replaces the release builder/preflight's fixed V16/control presence list with
exact source-derived runtime resources and top-level class membership. Each
candidate/fallback must match its own validated source, including all migrations,
profiles, activation predicates and password policy files; missing/changed/extra
resources and untracked top-level classes refuse. The ordinary full gate now
checks its newly compiled backend-only JAR before browser startup. The existing
frontend is separately built/served in that gate; Linux image inspection still
requires the complete packaged frontend map. No application image or production
connection is part of the local verification, and all pending Linux execution
and external acceptance requirements remain open.


Runtime package implementation `057d4ee` passes final full gate
`20261007T105154Z-bigwork-verify-b24f6c709261`: 364 backend tests (zero skips),
314 operations, 119 frontend, 14 Chromium, 146 discovery, three security and eight
verification checks, source MATCH. Its actual backend-only JAR reconciles all
26 runtime resource hashes and 128 top-level source classes. The terminal actual
source CLI and independent validator bind all 531 tested members, three frontend
hashes and twenty recovery tools; owned gate resources are independently absent.
The [package evidence](workspace/runtime-package-contract-2026-10-07.md) retains exact scopes
and archive/JAR hashes. This closes local package-contract engineering; actual
Linux image/release/recovery/load execution and every other outstanding ledger
row remain required. The full objective stays active without production contact.


## Offline month-sized export rehearsal — 7 October 2026

The [local workload record](workspace/offline-export-workload-2026-10-07.md)
now proves all fifty synthetic exports against a freshly source-compiled JAR:
25 accounts, 2,500 reconciled interactive requests, 112,350 inventory and 18,600
reading workbook rows. All ten unchanged local latency targets pass, both export
types overlap requests, individual inventory generation remains below sixty
seconds, and independent full-cell/hash/source/process/resource cleanup audit
passes. This is Mac/source-JAR/native-TLS evidence on unchanged full-gate-tested
application code. It does not close the actual Linux saved-image/Caddy performance,
month-sized workbook/load run, source/cadence compatibility or other open
execution/acceptance rows. Production was not contacted.


## Offline synthetic HTTPS CA renewal — 7 October 2026

The [local renewal proof](workspace/offline-ca-renewal-2026-10-07.md) now exercises
the pinned public Caddy process after actual synthetic recovery preflight: an
expired intermediate renews while retaining the original valid root/key, and
original-root HTTPS trust survives a proxy restart. Wrong hostname and valid
foreign root refuse; independent public-chain/log/source/resource audit passes.
All owned resources/generated private keys are removed. This closes a local
renewal prerequisite, with no application source change or production contact.
Actual retained-material Linux restore/installation/release, full-host timing,
client trust and all other open readiness requirements remain pending.


## Offline execution audit and resume order — 7 October 2026

The [full audit](workspace/offline-readiness-audit-2026-10-07.md) maps all seven
engineering-ledger deliverables to current local code/evidence and missing Linux/
external proofs. Current non-document code matches the actual independently
validated source package at `057d4ee`; complete gate XML/logs and retained export/
CA evidence still reconcile. No additional local implementation gap was identified.
The result remains `AUDITED_NOT_COMPLETE`. It records the pinned package and
Linux build/load/source-failure/preparation/release/recovery sequence for resuming
when the server is available, without claiming current production health, live
approval or completed phases. Production was not contacted.
