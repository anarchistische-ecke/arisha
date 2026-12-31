# Project readiness and completion plan

The current assessment is dated 31 December 2026, Moscow time. Historical assessments
and implementation records remain in Git and the [deployment record](../deploy/homeserver.md).
The [delivery plan](07-delivery-and-verification.md) defines acceptance.
Owner and technical approvals remain separate.

## Arisha at a glance

| Question | Answer |
| --- | --- |
| **What can staff use today?** | Arisha V39 `1713a47` is live. Staff can filter and sort УУТЭ by operating state, readiness, communications and open issues. Report managers can review TGK01 jobs in the background jobs tray. Inventory refresh is active. Readings remain limited to the pilot. |
| **What did V39 add?** | Sheet review and intake, reporting workflows, and guarded device-change workflows. External integrations and source-writing workflows have their own activation checks. Keep using the established workbook, reporting and Vzljot desktop workflows outside the accepted scope. |
| **How was the release verified?** | Both backup drills, unchanged schema 39, database role boundaries, trusted HTTPS, 11 assets and 21 read-only API requests passed. Inventory resumed at owner epoch 45. The verified fallback is `0a79f86`. See the [30 December release](workspace/production-release-2026-12-30.md). |
| **How did build `0e513d2` handle staff load?** | The 25-account test passed on repeat, with all 20 latency targets met and all 50 workbooks verified. The initial run had one inventory export timeout. See the [load results](../deploy/homeserver.md#representative-load-on-the-live-image). |
| **What does automatic inventory refresh do?** | Arisha checks Vzljot about once a minute. An unchanged check updates freshness and skips inventory row rewrites. Two live checks on `0e513d2` each skipped 10,694 row updates. Staff can use the last successful snapshot during a pause or outage. |
| **What remains for full departmental handover?** | [Departmental acceptance](workspace/department-acceptance-ru.md), recovery and browser trust on a replacement host, real alert and recovery receipts, the trial workbook edit and conflict exercise, approved Vzljot mappings and write scope, and two reviewed TGK01 cycles. See the [handover criteria](07-delivery-and-verification.md#7-phase-5--production-handover). |

In the [first week after the 20 December rollout](../deploy/homeserver.md#scheduled-refresh-results),
pilot read-slot warnings fell from 18 to zero and FULL warnings fell from
eight to zero. FULL completed 9,939 additional refreshes with no increase
in failures. The 20 December disk warning cleared after the volume
expansion. Both weekly maintenance jobs completed on 27 December.

The [30 December recovery exercise](../deploy/homeserver.md#isolated-restore-of-the-live-image)
restored the previous image `0a79f86` from that morning’s scheduled backup in
10 minutes 51 seconds. The first scheduled archive after rollout had
already expired. The [backup job](../deploy/homeserver.md#backup-and-monitoring-update)
now keeps up to 32 verification receipts across archive rotation. The
seven-copy limit is unchanged. The bundle is on the current Linux host.
The [new image recovery exercise](workspace/production-release-2026-12-30.md#new-image-recovery)
restored `1713a47` from a manual backup in 10 minutes 8 seconds. The [first scheduled
backup](workspace/production-release-2026-12-30.md#first-scheduled-backup-restored)
restored the same image in 10 minutes 18 seconds on 31 December. Both
exercises ran in isolation on the current Linux host.

The 30 December release installed the reviewed Compose defaults. Webhook
delivery, reassignment writes and TGK01 comparison execution remain disabled.

The trial workbook passed the protection and header checks. Its owner can
review the bound script and authorize the installer. It has no production
connection. The [trial procedure](workspace/sheets-edit-capture-2026-11-29.md#december-trial-layout)
covers the new column positions. Row matching still requires review.

The [V39 release evidence](#final-v39-owner-handoff) and
[staff and support guide](18-staff-and-support-guide.md) have the details needed
for release and day-to-day use. The rest of this plan retains the verification
history.

The [deployment record](../deploy/homeserver.md#4-december-2026--v39-live)
covers the first cutover, V20 service recovery, and successful V39 retry.
Earlier drills restored the [5 December image](../deploy/homeserver.md#5-december-2026--standalone-v39-recovery-and-credential-rotation)
in 10 minutes 8 seconds and [`0e513d2`](../deploy/homeserver.md#6-december-2026--inventory-write-reduction-live)
in 9 minutes 34 seconds.
The [first hosted verification](https://github.com/anarchistische-ecke/arisha/actions/runs/47535952540)
passed with 542 backend tests and zero skips. GitHub requires its **verify**
check on **main**, including for administrators.

Live V39 has TGK01 profile version 1. The 5 December read-only check found
comparison execution disabled, zero comparison runs and zero saved schedules.
The first production comparison needs the installed legacy build, its
effective output settings, its original reports and the source snapshot used
for both runs. Follow the [cycle evidence guide](discovery/tgk01-cycle-evidence.md)
to retain those inputs. The live check is in
`artifacts/verification/arisha-v39-owner-gate-bb634ff/tgk01-live-handover-inventory.json`.

On 4 December, Chromium verified Russian page language, sign-in field labels,
keyboard navigation from sign-in to public status and back, the live status
announcement region, and changing the history period using Space. At a 320 px
viewport both pages fit without horizontal scrolling. The live browser exposed a
missing tab icon. The corrected frontend build served the shared icon on both
pages and all 161 frontend tests passed. The 6 December follow-up deployed the
icon correction. The evidence is in
`artifacts/verification/arisha-v39-owner-gate-bb634ff/public-accessibility-smoke.json`.

## Engineering evidence

The dated entries that follow describe their original test environments and release states. See the [current deployment](#arisha-at-a-glance) for the live scope.

The 29 November engineering candidate `83552fa` passes the complete gate
`20261129T193500Z-bigwork-verify-5dcf83637065`, with 471 backend tests and zero
skips, runtime-role checks, 375 operator tests, 10 Sheet capture and five Sheet
reader tests, OpenAPI contract and frontend checks, and 18 Chromium workflows.
The same implementation passed again under Java 21 with source `b298030` and
gate `20261129T195043Z-bigwork-verify-7557ee1ee76b`.
The verified branch includes the November workbook importer, sanitized Vzljot
read diagnostics, the opt-in HTTPS application alert receiver, and the
[Google Sheets staging capture and intake](workspace/sheets-edit-capture-2026-11-29.md).
The alert transport passed a trusted loopback HTTPS exercise covering a retry
with the same idempotency key and refusal of redirects. The staging intake
also passed a packaged-application smoke test using an event generated by the
Apps Script code, a real administrator session, CSRF and an exact replay. The
underlying business profile remained unchanged. The candidate is separate from
the live V20 workbook rollout. A real recipient, an independent host-alert
exercise and a copied Google workbook exercise still require verification.
The host sender in `d112446` runs independently of the app and PostgreSQL.
Its checkpoint retains failed deliveries for retry with the same idempotency
key. The HTTPS transport passed a trusted loopback test and the sender tests
passed on Linux. The Java 21 gate
`20261130T003004Z-bigwork-verify-f789d6510bc6` passed 471 backend tests with
zero skips, 379 operator tests and 18 Chromium workflows. The host sender
requires an approved production receiver and a live escalation exercise.

The host monitor now recovers incident state from committed journal transitions
after an interrupted status update. It preserves backup-hash warnings until the
next hash check, repairs a partial final journal line, and blocks a new webhook
subscription until pending transitions have been replayed. The regression checks
cover an interrupted raise, an interrupted clear and a partial append.
Source `95f608f` passed gate `20261203T000439Z-bigwork-verify-310d4d77ea05`
with 539 backend tests and zero skips, 387 operations tests, and 28 Chromium
workflows. The HTTPS loopback exercise refused an untrusted certificate and
retried an unacknowledged incident with the same ID before sending recovery.
Evidence is at
`artifacts/verification/arisha-host-alert-replay-20261203T000439Z/evidence.json`.

A 3 December read-only check on the Linux host matched the running application
to saved source `4d6faba` and image `2ddef97d…`. The monitor reported OK and
the host alert sender had no checkpoint or cron entry. Native inventory is
enabled. The approval comparison found two changes among 23 protected source
files. The read connection adds sanitized failure diagnostics and the FULL
inventory publisher now reconciles verified reassignment evidence in the
publication transaction. The existing unchanged-source carry-forward path
cannot authorize this candidate. Evidence is at
`artifacts/verification/arisha-live-release-baseline-20261203T000553Z/approval-comparison.json`.

The Linux owner review packet binds both changed path hashes to the staged
candidate, the running fallback's saved release, and the independently verified
encrypted rollback report. It records `OWNER_REVIEW_REQUIRED`. The two protected
changes are SQL read-failure categorization, which records phase and sanitized
SQL state, and reassignment reconciliation within the FULL inventory publication
transaction. The latter checks verified reassignment evidence against the
published snapshot and records the result in PostgreSQL. The packet is at
`artifacts/verification/arisha-native-owner-review-20261203/packet.json`.

The Linux verifier independently rebuilt that packet from the retained releases
and rehearsal and matched hash `59a5fc647b94ab24e7982f6f12068eea927344eda2f0f14a063c85afc8b639c1`.
A separate fresh read-only capture completed at 08:31 UTC on the running V20
image. It verified 40 addresses, 386 nodes, 2,247 devices, 2,269 attachments
and 385 schemes. Compared with 4 November, one device and one scheme changed
with no observed additions or disappearances. The V20 scope/date review packet
binds the current capture to the exact saved image and its guarded deployment
receipt. It supplies current source evidence for owner review. Both records
remain pending. The V39 candidate still requires an authorized decision for
its protected changes. Sanitized verification is in
`artifacts/verification/arisha-native-review-revalidation-20261203/`.

The guarded release path can consume a separate protected-source owner decision
bound to the exact changed-file packet and native FULL proof. A reviewed
upgrade still carries the original source scope, installation and legacy
retirement approval. The existing technical carry-forward record continues to
reject protected changes. This path requires a candidate built from the
verified operator source that includes the checker. A production decision has
yet to be recorded.

Source `bb634ff` passed gate `20261203T084620Z-bigwork-verify-227377447606`
with 539 backend tests and zero skips, 248 discovery tests, 427 operations
tests and 28 Chromium workflows. The Linux builder verified ten packaged static
assets and saved replacement V39 candidate `07fb9e5c…`. Its application JAR
and static manifest match the earlier V39 candidate. The replacement passed all
twelve isolated native FULL checks in 204.02 seconds with the saved V20
fallback. The live container identities were unchanged. The retained V20
permit is read-only and matches the running image. The Linux check rehashed
eleven pinned files across its three upgrade records and matched all five
referenced saved image identities to the loaded Docker images. Sanitized build
and native evidence are in `artifacts/verification/arisha-v39-owner-gate-bb634ff/`.

The rebuilt candidate's populated encrypted restore, migration, V20 fallback
and V39 return passed in 1,825.06 seconds using the scheduled 3 December
recovery point. Linux independently verified the restored data and image
proof, resource cleanup, and the retained packet. The earlier protected-source
review packet is `artifacts/releases/inventory-protected-source-review-bb634ff/packet.json`
in private Linux staging. Its SHA-256 is
`99efdf59e652492ddfa6af47021fe50b38ab471a655d5001b3597beebb99a681`. The FULL
compatibility proof SHA-256 is
`358e60175a471830774f82fcae8db0d1e6ab67822cecf5a1453a0a28d1a97bef`.
The inventory owner's decision must bind both hashes for this build.
The [owner review procedure](workspace/native-image-upgrade-2026-11-06.md#review-of-protected-source-changes)
describes the decision record and guarded release handoff. The prior candidate
packet remains historical evidence. The latest verified backup is still the
compatibility point, so formal release preparation still needs its separate
fresh recovery point. The earlier review summary is retained in
`artifacts/verification/arisha-v39-owner-gate-bb634ff/revalidated-owner-review.jsonl`.

The V39 representative-load harness runs the same 25-account issue workload,
31-day reading period, concurrent exports, and latency thresholds used for
V20. The staged image's first run missed the device register target at
2,167.69 ms p95 against 2,000 ms. The other nineteen measured routes passed.
An inventory workbook hit the 60-second generation deadline, and the run
reconciled one of twenty-five workbook pairs. The drill cleaned up its generated
resources, and the live containers stayed in place. The failed run is retained
in `artifacts/verification/arisha-v39-owner-gate-bb634ff/representative-v39-failure.json`.
Representative V39 load remains a release-readiness gate.

The V20 control used the same Linux host, retained source-volume capture,
25 accounts and thresholds. It reproduced both failures. The device register
reached 2,190.85 ms p95, and an inventory export reached the generation
deadline after two workbook pairs were reconciled. The control reproduced the
failure on the currently deployed image in isolation. During the interactive
phase the two-core host had a load average of 28.84 and 93.09% CPU pressure over
the preceding minute. The generated resources were removed. The live V20
readiness endpoint remained UP. The next performance comparison needs to
separate load generation from the service host while preserving the workload,
deadlines and targets. Control evidence is at
`artifacts/verification/arisha-v39-owner-gate-bb634ff/representative-v20-control.json`.

The V39 run with the HTTPS clients on a separate Mac reconciled all 50
workbooks, 1,000 issue commands and 250 replayed creates. Export generation
overlapped the interactive workload, and the ten-connection pool bound held.
The device register reached 2,407.17 ms p95 and УУТЭ detail reached 2,231.45 ms
p95 against a 2,000 ms target. The other eighteen routes passed. The Linux
service host showed 83.90% CPU pressure over a minute during the run, and its
live container identities were unchanged. The result remains a performance
failure. See
`artifacts/verification/arisha-v39-owner-gate-bb634ff/off-host-v39-retry-summary.json`
and the [split-host workload procedure](workspace/thirty-one-day-readings-2026-10-07.md#representative-linux-workload).

The split-host V20 control also reconciled all 50 workbooks and all issue
commands. The device register passed at 1,945.29 ms p95. УУТЭ detail and its
devices endpoint missed the target at 2,292.47 and 2,595.72 ms. Evidence is at
`artifacts/verification/arisha-v39-owner-gate-bb634ff/off-host-v20-control-summary.json`.

The device register now shares one filtered relation between the page and its
exact total. УУТЭ detail now reads the binding and active device rows in one
statement. Regression tests cover exhausted cursors, filters with no matches
and bindings with no active devices. Source `de7f528` passed gate
`20261203T135543Z-bigwork-verify-35fa9ee31b20` with 542 backend tests and zero
skips, 446 operations tests and 28 Chromium workflows. The verified Linux
builder saved this source as V39 image `5567b734…` for the split-host
performance comparison.

Image `5567b734…` passed the device-register target at 1,287.95 ms p95,
down from 2,407.17 ms in the prior split-host run. All 50 workbooks and
1,000 issue commands reconciled again. УУТЭ detail and its devices route
still exceeded the 2,000 ms target at 2,591.85 and 3,049.52 ms respectively.
The benchmark therefore remains open. The live V20 containers stayed in
place. Evidence is at
`artifacts/verification/arisha-v39-owner-gate-bb634ff/off-host-v39-query-summary.json`.

The isolated V39 query probe found that the densest fixture binding returns
544 devices. The combined detail query took 3.12 ms median and 24.07 ms at
most after statistics collection. In a separate split-host trace, the dense
responses were about 186 KB. The other УУТЭ responses stayed below 790 ms
p95, while the dense responses took several seconds, including time after the
first byte. The measured client now verifies interactive responses on the Mac
and sends route timings back to Linux. SQL and workbook checks remain on Linux.
Evidence is at
`artifacts/verification/arisha-v39-owner-gate-bb634ff/uute-query-diagnostic.json`
and `artifacts/verification/arisha-v39-owner-gate-bb634ff/off-host-v39-query-trace-timing.json`.

The repeat with the response oracle on the client reconciled all 50
workbooks, 1,000 issue commands and 250 creates replayed through their original
idempotency keys. The ten-connection pool bound and export overlap held.
The device register passed at 1,177.95 ms p95 and the УУТЭ devices endpoint
passed at 1,953.04 ms p95. УУТЭ detail was the only route above target at
2,144.95 ms p95. The test cleaned up its generated resources. V20 remained
live and its readiness endpoint was UP. Evidence is at
`artifacts/verification/arisha-v39-owner-gate-bb634ff/off-host-v39-client-oracle-summary.json`.

The candidate Caddy rule negotiates gzip for successful JSON responses on the
two УУТЭ detail reads. With application image `5567b734…` and the candidate
proxy configuration, the isolated split-host benchmark passed all twenty
routes. УУТЭ detail reached 1,912.48 ms p95. The test reconciled all 50
workbooks, 1,000 issue commands and 250 replayed creates. The encoding probe
verified decoded JSON parity and anonymous refusal. The dense detail
response went from 186,719 to 22,904 bytes. Evidence is at
`artifacts/verification/arisha-v39-owner-gate-bb634ff/off-host-v39-uute-encoding-summary.json`.

The candidate LAN and public Caddy configurations and their rollback
versions validated using the live proxy image in a network-isolated
container. The separately managed public hostname imports the same encoding
rule in the staged copy. The live configuration hashes were unchanged.
The [source gate](../artifacts/verification/20261203T144100Z-bigwork-verify-d91339a74751/SUCCESS.txt)
for `97e61eb` passed 542 backend tests with zero skips, 449 operations tests
and 28 Chromium workflows. The original owner and exact-recovery cutover
gates still apply to the release image.

Linux built the full-gate source as V39 image `893a600e…` and repeated the
split-host benchmark against that exact image and proxy configuration. All
twenty routes passed. The device register reached 1,494.40 ms p95, УУТЭ
detail 1,281.45 ms, and the УУТЭ devices endpoint 1,088.36 ms. The run
reconciled all 50 workbooks, 1,000 issue commands and 250 replayed creates.
The ten-connection pool bound and export overlap held. Generated resources
were removed, and the live containers were unchanged. Evidence is at
`artifacts/verification/arisha-v39-owner-gate-bb634ff/off-host-v39-qualified-release-summary.json`.

The exact image also passed all twelve native FULL compatibility checks in
226.12 seconds, including the saved V20 fallback and return to the candidate.
Its isolated proof SHA-256 is
`ab135c8dc5ec76822e59ef9a7088c7f58bff1b2b9ea2456c57dd26cb8fb52535`.

### Final V39 owner handoff

The final image `893a600e…` passed the encrypted migration and fallback
rehearsal in 1,741.42 seconds. Candidate restart, V20 fallback and return to
V39 each preserved data in both retention checks and reconciled two
workbooks. The exercise removed its generated resources and preserved the
live container identities. Its report SHA-256 is
`0efbdfdaa529bb9c10f96d0364ba2c963008c9d282e11bb12bcca47cee7cdc6e`.

The final owner packet is retained under the Linux release artifacts as
`artifacts/releases/inventory-protected-source-review-97e61eb/packet.json`.
Its verified SHA-256 is
`d0c2ce13020c1e1b69e5f7050b25889520da55ce0a8178c6c83f1f2ee81f5153`.
The packet covers sanitized Vzljot read-failure diagnostics and reconciliation
of verified reassignment evidence inside the FULL publication transaction.
The inventory owner's decision must bind this packet and the native FULL
proof above. The earlier 4 December Moscow check found no matching decision.
The owner approval was later recorded privately on Linux at 13:04 UTC and
bound to these two exact hashes. The [owner review procedure](workspace/native-image-upgrade-2026-11-06.md#review-of-protected-source-changes)
defines the record fields and the guarded preparation.

The compatibility rehearsal used the verified scheduled backup
`20261203T003006.300700Z.tar.gz.age`. The 4 December read-only check found
`20261204T003011.352125Z.tar.gz.age` at `VERIFIED_LOCAL`. Formal release
preparation requires separate fresh compatibility and exact recovery points,
with exact recovery taken after compatibility. The proposed LAN and public
proxy configurations are staged alongside their validated rollback copies.
The live V20 readiness endpoint was UP. Sanitized evidence is at
`artifacts/verification/arisha-v39-owner-gate-bb634ff/final-operator-handoff.json`
and `artifacts/verification/arisha-v39-owner-gate-bb634ff/uute-proxy-pair-validation.json`.

The 4 December precheck rebuilt the installed V20 permit from its three
upgrade records and checked 65 pinned inputs. The final V39 native proof
matched the live installation, projection and V20 fallback. The live FULL
control was ACTIVE with valid audit and source records. All 22 candidate,
fallback and proof files have since been verified at their inactive release
paths. The owner packet passed independent verification after transfer.
The four validated LAN and public proxy candidate and rollback files are in
`artifacts/releases/arisha-v39-proxy-97e61eb/`. The live containers and active
configuration stayed in place.
See `artifacts/verification/arisha-v39-owner-gate-bb634ff/final-live-approval-chain.json`
and `artifacts/verification/arisha-v39-owner-gate-bb634ff/final-release-transfer.json`.

The 4 December artifact-volume failure exercise used the exact final V39
image, trusted HTTPS, disposable PostgreSQL and an isolated Docker volume.
With write permission withdrawn from each of the readings, inventory and
TGK01 directories in turn, readiness and storage returned HTTP 503 while
liveness stayed HTTP 200. Each directory recovered after its original
permissions were restored. A previously generated inventory XLSX stayed
downloadable with the same digest, and a new XLSX was published after recovery
by the same running application instance. Anonymous inventory remained
restricted. Generated resources were removed and live V20 readiness was UP.
See `artifacts/verification/arisha-v39-owner-gate-bb634ff/artifact-volume-failure-v39.json`
and `artifacts/verification/arisha-v39-owner-gate-bb634ff/artifact-volume-failure-v39-review.json`.

The 4 December Google Sheets outage exercise ran the staged intake poller
against a synthetic Sheets provider over trusted loopback HTTPS and the exact
V39 image over Caddy HTTPS with disposable PostgreSQL. The provider returned
HTTP 503 on all three page attempts. No page reached intake during the outage,
and the checkpoint and observation ledger held at row 2. Once the provider
recovered, the poller replayed row 2 and ingested row 3 once. A further poll
replayed row 3 without adding observations. SQL confirmed that both ledger
rows were attributed to the staging runner and that the UUTE binding and
operational profile were unchanged. Anonymous intake returned HTTP 401, the
generated resources were removed, and the same live V20 containers remained
running with readiness UP. All 55 Sheet-tool tests passed.
See `artifacts/verification/arisha-v39-owner-gate-bb634ff/sheets-outage-v39.json`.
The matching Linux exercise is retained at
`artifacts/releases/sheets-outage-v39-20261204/exercise.py`. The copied-workbook
exercise with an approved Google account and ordinary editor remains open.

The scheduled reconciliation CLI also passed an isolated mid-scan outage test.
After the first page succeeded, the second page returned three HTTP 503
responses. The job exited with an error before comparing either page and
preserved the previous report byte for byte. After recovery it compared both
pages and published a new owner-only report. All 56 Sheet-tool tests passed on
macOS and against the saved V39 source on Linux. All ten capture tests passed
on macOS.

The 4 December host-alert exercise stopped the disposable V39 app and ran the
actual Linux monitor and sender against a private HTTPS receiver. The sender
refused an untrusted certificate. When the trusted receiver returned HTTP 503,
the sender kept its checkpoint and retried with the same idempotency key. The
receiver accepted the incident 4.43 seconds after the stop request and received
one recovery after the same application restarted. The host disk warning was
outside the test subscription. The approved recipient and real escalation
exercise remain open. See
`artifacts/verification/arisha-v39-owner-gate-bb634ff/host-alert-chain-v39.json`.

The 4 December Vzljot outage drill ran the exact staged V39 application on
the development Docker host with disposable PostgreSQL and a synthetic SQL
Server. The imported image configuration and all nine filesystem layer
digests matched the staged image. The active FULL scheduler published through
the real JDBC adapter using trusted TLS and a SELECT-only account. After the
SQL Server was disconnected from its private network, application health
reported `FULL_REFRESH_FAILED` in 65.82 seconds. HTTPS readiness stayed UP,
the last good inventory and ownership epoch were retained, and source writes
remained disabled. After reconnection the same process published generation 2
in 14.70 seconds, picked up the source change and preserved the device ID.
Cleanup passed and the live V20 service remained healthy. All 449 operations
tests passed. Evidence is at
`artifacts/verification/arisha-v39-owner-gate-bb634ff/vzljot-outage-v39.json`.
The deployed vendor connection and its operational escalation timing still
require an authorized exercise.

The native FULL fixture now covers V39 and retains its authenticated issue
workflow. On the target Linux host, the synthetic fixture passed candidate
startup, restart, saved V20 fallback, and candidate return in 216.72 seconds.
The independent verifier checked all twelve native compatibility checks, the
active installation binding, identical retained issue state, resource cleanup,
and unchanged live service identities. All 397 operations tests passed.
Evidence is at
`artifacts/verification/arisha-native-owner-review-20261203/validated-native-full.json`.
The native owner decision remains pending.

The supported Linux builder saved and verified candidate image `6a3c8cf3…`
from source `95f608f` in a separate staging directory on the target host.
All ten packaged static asset hashes matched the full gate. The production
application continued running its saved image.

The target-host rehearsal from the scheduled 3 December encrypted recovery
point passed in 1,767.46 seconds. The candidate migrated the isolated
PostgreSQL database from V20 to V39. Candidate restart, saved-image fallback,
and candidate return each passed trusted HTTPS and the retention checks, with
two verified workbooks per phase. The release preparation verifier independently
rechecked the restored point, role boundary, image and archive identities,
and phase evidence. Generated resources were removed, and the live service
container identities matched across the exercise. The sanitized record is
`artifacts/verification/arisha-linux-staged-release-20261203T0010Z/validated-restore.json`.
The raw recovery report remains on Linux in the private staging directory.
A separate exact recovery of the saved production V20 image passed in
379.12 seconds, using the same scheduled point. The backup was 6 hours
39 minutes old at the start. The verifier confirmed unchanged Flyway history,
the same HTTPS trust root as the upgrade rehearsal, PostgreSQL runtime-role
boundaries, and two verified workbooks. Generated resources were removed, and
the service container identities matched across the exercise. Evidence is at
`artifacts/verification/arisha-linux-staged-release-20261203T0010Z/validated-exact-restore.json`.
Formal live release preparation still requires a distinct exact-recovery point
taken after the compatibility backup and an authorized inventory decision.

The 3 December Linux recovery bundle packages that V20 recovery point, the
saved application and pinned PostgreSQL/Caddy images, age, and the full-gate
tools from `95f608f`. Its archived launcher passed isolated bootstrap in
594.39 seconds. Independent verification rehashed all 13 payload files and
confirmed the loaded image identities, original HTTPS trust root, unchanged V20
migration history, three retained artifacts, two verified workbooks, and
disposable resource cleanup. The live service container identities matched
across the exercise. Evidence is at
`artifacts/verification/arisha-linux-staged-release-20261203T0010Z/validated-bundle-bootstrap.json`.
The bundle and raw report remain on Linux. Installation, reboot, and staff
browser trust on a clean replacement host remain open.

The staged systemd unit checks the proxy's exact IPv4 address before Docker
starts. An unprivileged probe in a disposable Linux network namespace waited
until the address appeared and timed out when it stayed absent. The target host
validated the unit with systemd and verified its Docker startup dependency in a
scratch root. All 417 operations tests passed. Evidence is at
`artifacts/verification/arisha-boot-bind-20261203/`. Live enablement and the
cold-boot exercise remain pending. Follow the
[homeserver startup procedure](../deploy/homeserver.md#proxy-lan-address-at-startup).

The 4 December Debian recovery rehearsal exposed a backup restart problem.
When the application briefly crashed in the emulated guest, Compose refused
to start the proxy before the application's automatic restart recovered it.
Source `8881b59` now waits for the original application container to report
healthy before starting the proxy. The regression check failed on the old
ordering and passed on the fix, including propagation of the original dump
error and suppression of the incomplete archive. Java 21 gate
`20261204T121521Z-bigwork-verify-06a2ea3a29f5` passed 542 backend tests with
zero skips, 450 operations tests and 28 Chromium workflows. The verified
tools source archive is at `artifacts/releases/arisha-backup-recovery-8881b59-source/`.

The rebuilt recovery tools in `a9ffe5d` use the same bounded application-health
check during installation. A clean amd64 Debian QEMU guest prepared the archived
V39 bundle with zero containers and restored PostgreSQL and its roles. The
first installation stopped after a JVM crash during emulated application startup.
It preserved all four recovered volumes and skipped schedule installation. The
updated installer starts the prepared application, waits through transient
unhealthy states, then starts the prepared proxy. The deadline regression verifies
that the project stops and schedules remain unmodified when readiness cannot be
reached. Gate `20261204T123046Z-bigwork-verify-37920b49f179` passed 542 backend
tests with zero skips, 452 operations tests and 28 Chromium workflows. The
verified tools archive is at `artifacts/releases/arisha-recovery-startup-a9ffe5d-source/`.

In the separate synthetic donor guest, the exact V39 Compose stack recovered
on a cold boot with the same container identities and HTTPS CA. systemd waited
14.87 seconds for the configured IPv4 address before starting Docker. The
revised backup tool also created a verified encrypted point and brought both
services back to readiness. The sanitized cold-boot, failed-closed installation
and backup records are at `artifacts/verification/arisha-v39-replacement-debian13/`.
The approved physical replacement host and staff-browser acceptance remain open.

The updated archived installer verified the bundle on a second clean
guest and waited through two emulated JVM restarts. It reached its 180-second
application-readiness deadline and stopped the project with all four volumes
retained and schedules inactive. A subsequent explicit start of the retained
project restored the V39 application over trusted HTTPS. The donor's synthetic
database marker and HTTPS CA matched, the runtime role was denied an audit
update, and the backup-hash monitor reported OK. The synthetic fixture had the
metrics collector disabled. On a subsequent cold boot, systemd waited 14.79
seconds for the address and the same restored containers returned over trusted
HTTPS with the retained CA. These results are recorded in
`updated-install-fail-closed.json` and `manual-retained-volume-check.json`
and `recovered-volume-cold-boot-v39.json` in the recovery evidence directory.
Unattended installation on supported hardware still requires verification.

The 30 November staging conflict review API lists flagged observations by
workbook and event tab. It includes the exact captured Sheet values and the
current application field value and version. Java 21 gate
`20261130T004208Z-bigwork-verify-3814a5599ee3` passed 472 backend tests
with zero skips, 379 operator tests and 18 Chromium workflows. PostgreSQL
coverage verified authorization, pagination, workbook and tab isolation,
and the latest field values after an application edit. The OpenAPI validation
response and generated client types were checked again after the runtime gate.
The staged administrator journal exposes that evidence without changing a
profile or issue. Java 21 gate
`20261130T005130Z-bigwork-verify-3f610204ba56` passed 472 backend tests
with zero skips, 379 operator tests, 161 frontend tests and 19 Chromium
workflows. The added browser workflow used authenticated intake and review
against disposable PostgreSQL and checked keyboard disclosure, pagination,
literal cell text and an unchanged operational profile.

The V22 staging candidate adds the append-only conflict decision ledger,
version-checked application decisions, retry receipts and a History record.
The decision API uses the normal domain validators and has a separate,
default-off switch. The Java 21 gate
`20261130T010316Z-bigwork-verify-6dea1b86a6c9` passed 474 backend tests
with zero skips, 379 operator tests, 161 frontend tests and 19 Chromium
workflows. PostgreSQL tests verified exact text adoption, corrected values,
keep-application decisions, stale-version refusal, retry receipts and audit
visibility. The runtime role check verified append-only grants.

The staging administrator journal supports the decision workflow. It offers
the server's eligible choices, requires a reason and explicit confirmation,
and preserves the draft when a newer application version requires review.
Java 21 gate `20261130T011929Z-bigwork-verify-0130b17622c0` passed 474 backend
tests with zero skips, 379 operator tests, 161 frontend tests and 19 Chromium
workflows. Chromium exercised a concurrent edit, refusal of the stale
decision, a refresh without losing the typed correction, reconfirmation
and the final receipt.

The staging projection comparison reads a bounded sample of configured
UUTE and Issue fields and compares it with one consistent PostgreSQL
snapshot. It reports version differences, missing and duplicate bindings,
and differences between formulas and literal cells. Java 21 gate
`20261130T084803Z-bigwork-verify-146f612be53b` passed 476 backend tests
with zero skips, 379 operator tests, nine Sheet-reader tests, 161 frontend
tests and 19 Chromium workflows.

The staging reconciliation command now scans an approved row interval across
pages before comparing it. It detects duplicate literal bindings across the
interval, validates every comparison response and saves a private report
with row numbers and discrepancy codes. Java 21 gate
`20261130T085753Z-bigwork-verify-42b68a66096f` passed 476 backend tests
with zero skips, 379 operator tests, 14 Sheet-reader and reconciliation
tests, 161 frontend tests and 19 Chromium workflows. A separate packaged
smoke test passed using synthetic Sheet grid data, an actual administrator
session and CSRF, and verified the application profile stayed unchanged.

The read-only projection comparison covers all 13 legacy protected UUTE
reference columns. It reads the canonical address from the active Vzljot
reference held by the application and compares source aliases separately.
Java 21 gate `20261130T090708Z-bigwork-verify-5f81f72a5ba9` passed 477
backend tests with zero skips, 379 operator tests, 16 Sheet-tool tests, 161
frontend tests and 19 Chromium workflows. PostgreSQL verification showed
that address drift is reported and the same protected field is refused by
edit intake. Both workbook layouts passed the column allowlist check.

The read-only protection audit checks hard coverage, editable-row access,
approval of protection editors and whole-tab protection for the hidden
event log. Java 21 gate `20261130T091716Z-bigwork-verify-873134458f2d`
passed 477 backend tests with zero skips, 379 operator tests, 24 Sheet-tool
tests, 161 frontend tests and 19 Chromium workflows. The audit CLI also
produced owner-only reports for passing and failing synthetic metadata.
A copied workbook and ordinary-editor exercise are still needed for live
evidence.

Staging reconciliation now compares all seven protected legacy issue
rollup columns against the same structured-issue summaries used by the
application. Java 21 gate `20261130T092609Z-bigwork-verify-c0204ed09db6`
passed 478 backend tests with zero skips, 379 operator tests, 25 Sheet-tool
tests, 161 frontend tests and 19 Chromium workflows. PostgreSQL coverage
verified the derived summaries, retained formula evidence, missing
bindings and refusal of rollup fields by edit intake. Both workbook
layouts passed the column mapping check.

Staging reconciliation now compares current active device identities,
types and serials from the node of each reviewed UUTE. It also compares
the application's derived result for input and output application dates.
Java 21 gate `20261130T093517Z-bigwork-verify-0f674ef1b80c` passed 479
backend tests with zero skips, 379 operator tests, 27 Sheet-tool tests,
161 frontend tests and 19 Chromium workflows. PostgreSQL coverage
verified two distinct attached devices, an exact calculator serial,
the derived date result and refusal of both fields by edit intake.

The protected reading-freshness comparison now checks numeric timestamps
under the current published pilot window. It distinguishes historical
windows, missing readings and devices outside the pilot. Java 21 gate
`20261130T094603Z-bigwork-verify-3a0036b1d25a` passed 483 backend tests
with zero skips, 379 operator tests, 27 Sheet-tool tests, 161 frontend
tests and 19 Chromium workflows. PostgreSQL verification proved that a
newer unpublished snapshot cannot supply a missing channel and that zero
is a numeric reading. The classifier rejected a future timestamp and
identified a freshly captured historical window. Wider reading coverage,
scheduled reconciliation, the copied-workbook exercise and workbook
writes remain open.

The staging reconciliation command accepts a dedicated comparison
credential. The application stores its digest and authenticates it on
one stateless read-only route. The workbook and tab checks apply to the
runner as well as the administrator workflow. Java 21 gate
`20261130T095621Z-bigwork-verify-831088cbee0d` passed 484 backend tests
with zero skips, 379 operator tests, 27 Sheet-tool tests, 161 frontend
tests and 19 Chromium workflows. The packaged application compared
synthetic Sheet data without an administrator cookie and rejected an
incorrect credential. The runner still requires a read-only Google token
and an approved staging schedule.

The staging reconciliation runner can mint and renew a read-only Google
token from an owner-only service-account file. Java 21 gate
`20261130T164029Z-bigwork-verify-f37343bdf470` passed 484 backend tests
with zero skips, 379 operator tests, 31 Sheet-tool tests, 161 frontend tests
and 19 Chromium workflows. The same Sheet-tool tests passed on Linux.
They verified the actual RSA signature, exact scope and audience, renewal,
redirect refusal and CLI behavior with synthetic credentials. A live run
still requires the approved staging workbook share, a Google service
account and a staging schedule.

The staging runner now supports a five-minute cron job with both
dedicated credentials. It prevents overlapping scans and atomically
publishes the latest private successful report. A disposable Linux cron
exercise published a synthetic result, then returned failure on the
next invocation and preserved that report byte for byte. Java 21 gate
`20261130T164935Z-bigwork-verify-c6900635adf1` passed 484 backend tests
with zero skips, 379 operator tests, 34 Sheet-tool tests, 161 frontend
tests and 19 Chromium workflows. The scheduler still needs activation
and freshness verification against the approved staging workbook copy.

The staging event poller supports a one-minute job, with a dedicated
application credential and PostgreSQL as the checkpoint. V23 preserves
historical administrator attribution and records machine submissions
separately. The packaged application accepted synthetic events over
HTTP, replayed the checkpoint anchor, rejected a changed anchor and
retained the original observations. Java 21 gate
`20261130T170952Z-bigwork-verify-a326a757469f` passed 485 backend tests
with zero skips, 379 operator tests, 38 Sheet-tool tests, 161 frontend
tests and 19 Chromium workflows. Real copied-workbook scheduling,
edit-to-ledger delay and backlog behavior remain to be verified.

Staging Sheets reads and Google token exchanges now retry temporary
connection failures, throttling and transient HTTP errors with bounded
exponential backoff. A trusted loopback TLS exercise observed both token
exchange and Sheets read recoveries with the expected retry delays.
Java 21 gate `20261130T172237Z-bigwork-verify-2fb348e94e2e` passed 485
backend tests with zero skips, 379 operator tests, 43 Sheet-tool tests,
161 frontend tests and 19 Chromium workflows. All 43 Sheet-tool tests
also passed on Linux. Live quota and latency evidence still requires the
approved copied workbook.

Staging reconciliation now distinguishes recorded observations from
unexplained literal text or blank changes on version-matched editable
fields using the latest distinct observation at the Sheet's base version.
The private report includes evidence codes and counts. Protected
fields, formulas and version mismatches retain their existing handling.
Java 21 gate `20261130T173504Z-bigwork-verify-4367965b3f41` passed 486
backend tests with zero skips, 379 operator tests, 44 Sheet-tool tests,
161 frontend tests and 19 Chromium workflows. The PostgreSQL lookup used
the V24 index in a synthetic 100,000-observation ledger and returned all
50 expected matches from 100 probes. The copied-workbook missed-trigger
exercise and an audited path to resolve unexplained differences are still
open.

An administrator can now resolve a reviewed unexplained staging difference
through the normal business validators. The command rechecks the current
version and latest ledger observation, records a V25 append-only receipt
and links the decision to History. The receipt keeps the literal reviewed
by the operator, and exact retries return the existing receipt. A packaged
smoke test exercised all three choices through real login and CSRF, verified
the unchanged physical checkpoint and confirmed the database rejected a
receipt update. Java 21
gate `20261130T175350Z-bigwork-verify-abd4d0a6e5cb` passed 488 backend
tests with zero skips, 379 operator tests, 44 Sheet-tool tests, 161
frontend tests and 19 Chromium workflows. Live workbook review, a staff
UI for these findings and application-to-Sheet repair still need evidence.

The staging administrator journal now accepts a projection JSON sample
and displays unexplained differences, the two values and the server's
available choices. Chromium verified malformed-file handling, literal
rendering, refusal after a concurrent edit and exact retry after a lost
response. Java 21 gate `20261130T181231Z-bigwork-verify-bcd1cbe64b6b`
passed 488 backend tests with zero skips, 379 operator tests, 44
Sheet-tool tests, 161 frontend tests and 20 Chromium workflows.
The approved copied-workbook exercise and application-to-Sheet repair
remain open.

The staging repair command now builds an approved, digest-bound plan for
protected UUTE issue rollups, calculated status and device output. On
apply it checks workbook protections and recomputes the plan from fresh
Sheet values and application versions. It verifies cell readback and the
event-ID sequence after one Google batch attempt. A packaged
application and trusted TLS fixture verified both modes and recovered
from a lost write acknowledgement. Java 21 gate
`20261130T182338Z-bigwork-verify-9a46e0a6dc48` passed 488 backend tests
with zero skips, 379 operator tests, 48 Sheet-tool tests, 161 frontend
tests and 20 Chromium workflows. All 48 Sheet-tool tests also passed
on Linux. An approved live workbook copy, a trigger-cycle exercise
and two-way projection of operational fields still require evidence.

An audited staging decision can now be projected back to its stable
Sheet row. The command checks the receipt, configured editable cells,
application version and event-log checkpoint before writing the
reviewed field and changed row version together. The packaged application
and TLS fixture verified readback after a lost write acknowledgement.
Java 21 gate `20261130T183437Z-bigwork-verify-a1022e8d3938` passed 488
backend tests with zero skips, 379 operator tests, 53 Sheet-tool tests,
161 frontend tests and 20 Chromium workflows. The same Sheet-tool tests
passed on Linux. An approved copied-workbook exercise and an unattended
two-way pilot remain open.

The staging repair and decision projection tools now check the workbook
protections and event log again after rebuilding the approved plan, before
sending the batch. Regressions verified zero writes when an event arrived
during repair comparison or protections were removed during decision planning.
All 55 Python Sheet-tool tests passed on macOS and the target Linux host
under an owner-only umask, along with ten Apps Script capture tests locally.
Evidence is at `artifacts/verification/arisha-sheets-prewrite-20261203/`.
The live copied-workbook test still requires an approved copy and ordinary
editor access.

The bulk verification preview API now accepts CSV and XLSX and compares
each row with one read-only local inventory snapshot. It preserves serial
leading zeroes, uses the pinned normalization and exact name tie-break,
flags repeated device rows, and binds the preview to upload and matched
inventory hashes. A packaged smoke test accepted both formats through
an authenticated session and CSRF, and verified unchanged inventory dates.
Java 21 gate `20261130T234603Z-bigwork-verify-699ad0032298` passed 491
backend tests with zero skips, 379 operator tests, 53 Sheet-tool tests,
161 frontend tests and 20 Chromium workflows. The staff UI, durable jobs,
confirmed execution and trusted TGK01 parity remain open.

Report Managers and Administrators now open the bulk preview from
**Отчёты**. The workspace shows counts, paged row diagnostics and
checksums, and downloads the problem rows as JSON. Chromium verified
the actual CSV workflow, pagination, filtering, download contents,
permissions and the unchanged inventory date. Java 21 gate
`20261130T235631Z-bigwork-verify-6fd1dc8057db` passed 491 backend tests
with zero skips, 379 operator tests, 53 Sheet-tool tests, 161 frontend
tests and 21 Chromium workflows. Durable jobs, confirmed execution and
trusted reporting parity remain open.

Bulk verification now saves the original CSV/XLSX bytes and preview
together in PostgreSQL. Owners can reopen a saved preview and download
the original file. The migration enforces immutability, retains job
metadata and hashes, and permits deletion of the file and row details
after expiry. Verification covered idempotent retry, owner isolation,
expiry under production runtime grants, and Chromium reopening and source download.
Java 21 gate `20261201T001357Z-bigwork-verify-a408b633f074` passed 492
backend tests with zero skips, 379 operator tests, 53 Sheet-tool tests,
161 frontend tests and 21 Chromium workflows. Confirmed execution
requires an approved Vzljot write path and restored-source evidence.
Trusted TGK01 parity remains open.

The [verification write rehearsal](discovery/verification-write-rehearsal.md)
copied the retained discovery volume into an isolated disposable SQL
Server. A principal with column-level grants rejected both stale guards
and updated exactly one row. Rollback restored the original dates and
marker. Commit persisted the dates and marker on reread. The update
left `RowVersion`, `TimeLastEditUtc` and `UserIdLastEdit` unchanged.
The installed desktop client's edit metadata behavior and write-path
approval remain open. Evidence is retained at
`artifacts/verification/vzljot-verification-restore-20261201-r3/evidence.json`.
The Java 21 gate `20261201T073458Z-bigwork-verify-fd78d2dfd673` passed
506 backend tests with zero skips, 172 discovery tests and 23 Chromium
workflows.

Staff can now prepare an immutable ten-minute execution plan from a saved
bulk verification preview. The application rechecks the original file
against a consistent current inventory snapshot and asks for a new preview
when matching has changed. The plan records the current and proposed dates,
source identity and hashes for each ready row. PostgreSQL coverage verifies
owner isolation, retry, expiry, stale inventory refusal and unchanged
inventory. Chromium verifies the dates displayed for a ready row.
Source `152920f` passed Java 21 gate
`20261201T113636Z-bigwork-verify-550bbdf932ad` with 507 backend tests and zero
skips, PostgreSQL runtime-role checks, 172 discovery tests, 379 operator
tests, 53 Sheet reader and reconciliation tests, 161 frontend tests and
23 Chromium workflows.
A default-off confirmation API now checks the prepared plan against the
current inventory again and requires an approved write contract for its
installations. It consumes a one-use reauthentication proof for the plan
in the same PostgreSQL transaction that records the immutable receipt.
Owner retries return the existing receipt. A synthetic permitted deployment
verified wrong-hash and stale-plan refusal, proof consumption, replay and
ownership. The packaged application's default configuration rejected
confirmation in Chromium. Source `ae6ba6e` passed Java 21 gate
`20261201T114805Z-bigwork-verify-5bb36051303d` with 508 backend tests and zero skips,
PostgreSQL runtime-role checks, 172 discovery tests, 379 operator tests,
53 Sheet reader and reconciliation tests, 161 frontend tests and
23 Chromium workflows.
Confirmation now queues one command per ready device in the transaction
that consumes the proof and records the receipt. The worker checks the
operator and approved source contract before dispatch. A successful
readback records one History event and one outbox event. A stale source
is refused. Interrupted and uncertain attempts enter manual review and
hold the device against further writes. The owner can inspect the
per-device outcomes through the API.

A synthetic source adapter verified success, stale refusal, connection
loss and an expired claim, including no replay and rollback of a second
confirmation for an active device. A populated V32 fixture retained its receipt
exactly and created no commands during the V33 migration. Evidence is at
`artifacts/verification/arisha-v33-upgrade.L7PjW7/verified.txt`.
The packaged application still refused
confirmation in its default configuration. Source `c3a0ba4` passed
Java 21 gate `20261201T134847Z-bigwork-verify-0fd3786362e0` with 508 backend tests and zero skips,
PostgreSQL runtime-role checks, 172 discovery tests, 379 operator tests,
53 Sheet reader and reconciliation tests, 161 frontend tests and
23 Chromium workflows.

Administrators can list unresolved attempts and record a decision when
an approved adapter can verify the exact attempt with a read-only inspection.
Each decision requires a command-scoped reauthentication proof. Inconclusive
evidence leaves the command open. Verified closure records an immutable
receipt and releases the device slot while preserving the original attempt.
The applied disposition creates one History event. The unapplied disposition
records failure. Both dispositions use read-only source inspection.

The synthetic adapter tests verified access, proof scoping, refusal of
inconclusive evidence, both dispositions, unchanged source-attempt counts,
exact replay and admission of a new confirmation after review. A populated
V33 fixture preserved the unresolved command across migration and the
database rejected unpaired review receipts and closures. Evidence is at
`artifacts/verification/arisha-v34-upgrade.5Tqyqf/verified.txt`. Source
`410375a` passed Java 21 gate `20261201T140047Z-bigwork-verify-fe1b1b5f3b09` with 508 backend tests and zero skips,
PostgreSQL runtime-role checks, 172 discovery tests, 379 operator tests,
53 Sheet reader and reconciliation tests, 161 frontend tests and
23 Chromium workflows.

The Integrations workspace now gives administrators a paged review queue
and a form for the disposition, reason and current password. A source
evidence error preserves the decision draft and clears the password. A
successful review refreshes the queue and shows the receipt and any linked
History event. Chromium exercised keyboard selection, real session
reauthentication, a simulated evidence outage and successful retry.
Source `71ff10d` passed Java 21 gate `20261201T141108Z-bigwork-verify-b5b9cb0c547a` with 508 backend tests and zero skips,
PostgreSQL runtime-role checks, 172 discovery tests, 379 operator tests,
53 Sheet reader and reconciliation tests, 161 frontend tests and
24 Chromium workflows.

The bulk verification workspace now checks approval for the exact plan
before offering confirmation. Staff submit the reason and the current
password, and exact retries preserve the request key. A saved preview
shows its recent receipts and paged command outcomes. Final results
can be downloaded with the receipt as JSON. Chromium exercised real
preview and plan creation and real session reauthentication, with
simulated confirmation, response loss and command completion.
Source `b8a7c52` passed Java 21 gate `20261201T142314Z-bigwork-verify-416550512d67` with 508 backend tests and zero skips,
PostgreSQL runtime-role checks, 172 discovery tests, 379 operator tests,
53 Sheet reader and reconciliation tests, 161 frontend tests and
25 Chromium workflows.

The installed-client evidence procedure now captures JSON and checks
the exact before and after file hashes, SQL source identity, device,
observation order and approved next date. It reports the observed changes
to the row version, edit metadata and vendor marker alongside the last-date
rule. The isolated SQL Server rehearsal executed the paired capture and
comparison. Evidence is retained at
`artifacts/verification/vzljot-verification-client-pair-20261201/evidence.json`.
Source `a716eff` passed Java 21 gate `20261201T144349Z-bigwork-verify-7bf9a50426fe` with 508 backend tests and zero skips,
PostgreSQL runtime-role checks, 177 discovery tests, 379 operator tests,
53 Sheet reader and reconciliation tests, 161 frontend tests and
25 Chromium workflows.

Installed-client observations, approval of the adapter, and source
inspection and execution against that adapter remain open. The active
runtime keeps source writes disabled.

The [attachment rehearsal](discovery/attachment-rehearsal.md) exercised
five scenarios on the isolated retained Vzljot restore under a restricted
fixture principal. It verified rollback, commit to a previously absent
destination, reuse of an existing destination attachment, and refusal of
a stale attachment set or an attachment with a dependent scheme. Both
commit scenarios left exactly one destination link and preserved the
unrelated attachments, scheme rows, parameter rows and nodes. Evidence is
at `artifacts/verification/vzljot-attachment-20261201-final/evidence.json`.
Source `eeaf0f1` passed Java 21 gate `20261201T145713Z-bigwork-verify-e62e8a814381` with 508 backend tests and zero skips,
PostgreSQL runtime-role checks, 179 discovery tests, 379 operator tests,
53 Sheet reader and reconciliation tests, 161 frontend tests and
25 Chromium workflows.
A follow-up rehearsal selected separate retained devices whose superseded
attachments were referenced only by schemes or only by scheme parameters.
Each case identified its own dependency and refused before changing any
attachment. All six scenarios passed, with the paired refusal evidence at
`artifacts/verification/vzljot-attachment-parameter-20261201/evidence.json`.
Source `0d6f48e` passed Java 21 gate `20261201T150642Z-bigwork-verify-ed5104aca1d0` with 508 backend tests and zero skips,
PostgreSQL runtime-role checks, 180 discovery tests, 379 operator tests,
53 Sheet reader and reconciliation tests, 161 frontend tests and
25 Chromium workflows.
The device inspector now offers a reassignment preview to authorized staff.
It resolves a reviewed destination, shows the attachment to retain or add,
lists superseded attachments, and reports blocking or inconsistent schemes
visible in the retained inventory snapshot. The preview identifies that
the snapshot lacks parameter dependencies and requires source review before
mutation. PostgreSQL tests verify permission, CSRF, planned changes,
known blockers and unchanged attachments. Chromium exercises the device
inspector against the packaged application. Source `550a8cd` passed
Java 21 gate `20261201T152635Z-bigwork-verify-8c121dfd6a41` with 509 backend tests and zero skips,
PostgreSQL runtime-role checks, 180 discovery tests, 379 operator tests,
53 Sheet reader and reconciliation tests, 161 frontend tests and
26 Chromium workflows.
An opt-in source dependency reader now supplements the reassignment
preview. It uses the permitted inventory connection and a single SQL
Server statement snapshot. It compares every source attachment and node
pair to the local snapshot before reporting scheme or parameter references.
Changed attachments and unavailable source evidence keep confirmation disabled.
The shared SQL passed five cases under column-level SELECT grants on the
isolated restore, including separate scheme and parameter references and
a missing destination. Evidence is retained at
`artifacts/verification/vzljot-reassignment-dependency-read-20261201-final/evidence.json`.
PostgreSQL coverage verifies the API's evidence decisions and Chromium
exercises the parameter blocker with simulated source results.
Source `f4e9980` passed Java 21 gate `20261201T154040Z-bigwork-verify-8a7095b2e4e4` with 512 backend tests and zero skips,
PostgreSQL runtime-role checks, 180 discovery tests, 379 operator tests,
53 Sheet reader and reconciliation tests, 161 frontend tests and
26 Chromium workflows.
A reassignment preview with verified dependencies and an approved write
contract can now produce a deterministic plan hash. The confirmation API
rechecks the source, local attachment set, reviewed destination and contract.
It consumes a plan-scoped password proof in the same transaction that records
an immutable pending receipt and reserves the device. Exact retries return
the owner's original receipt. PostgreSQL verified stale source refusal,
proof scope, owner isolation and rollback of a competing confirmation.
An isolated PostgreSQL exercise verified the reservation under competing
repeatable-read snapshots and preserved the losing transaction's fixture
proof. Evidence is at
`artifacts/verification/arisha-reassignment-reservation.xrDI8U/verified.json`.
Chromium verified default-disabled confirmation in the packaged application.
Source `01afa11` passed Java 21 gate `20261201T155348Z-bigwork-verify-f535a217c744` with 513 backend tests and zero skips,
PostgreSQL runtime-role checks, 180 discovery tests, 379 operator tests,
53 Sheet reader and reconciliation tests, 161 frontend tests and
26 Chromium workflows.
The reassignment worker now checks the queued plan hash, current reviewed
destination and attachments, the confirmer's current permission, and the
approved source contract before dispatch. It records success only after the
adapter verifies that the device has exactly one link at the reviewed
destination. It records one change event and one outbox message with the
receipt. An expired attempt or uncertain readback retains the device
reservation for administrator review. The worker makes no second source attempt.
PostgreSQL integration tests exercise verified readback, an incorrectly
reported success, and expiry with a simulated adapter. A populated V35 upgrade preserved
the pending receipt and rejected plan rewrites and terminal changes with no
outcome. Evidence is at
`artifacts/verification/arisha-v35-v36-upgrade.zMFVKp/upgrade.log`.

Source `0e20a16` passed Java 21 gate `20261202T110648Z-bigwork-verify-691563409703` with
514 backend tests and zero skips, PostgreSQL runtime-role checks,
180 discovery tests, 379 operator tests,
53 Sheet reader and reconciliation tests, 161
frontend tests and 26 Chromium workflows.

The device card now offers a password confirmation form for a preview with
an approved plan hash. A retry from the same preview sends the same request
key with a fresh proof. Staff can reopen or refresh their most recent
command receipts from the device card. PostgreSQL tests verify owner
isolation, authentication and current receipt status. Chromium exercised
real reauthentication and simulated source approval and command outcomes,
including a lost response, exact request-key reuse and reopening a receipt.
The inventory still reflects the published snapshot.

Source `4ec2d3e` passed Java 21 gate `20261202T111659Z-bigwork-verify-95f9ce8abcfa` with 514 backend tests
and zero skips, PostgreSQL runtime-role checks, 180 discovery tests,
379 operator tests, 53 Sheet reader and reconciliation tests,
161 frontend tests and 27 Chromium workflows.

Integration Status now includes administrator review for uncertain
reassignments. The read-only adapter inspection must verify the original
attempt against its approved contract. Inconclusive evidence keeps the
device reserved and the password proof available. A successful review
atomically records the decision, releases the reservation and updates the
owner's receipt. A confirmed application also writes one correlated
History and outbox event. History shows when the result was confirmed
without assigning an exact time to the source change.

PostgreSQL tests verify the two review outcomes, scope checks, proof
consumption and replay, owner-only History, and reservation release.
Chromium used real password reauthentication and simulated source evidence
to verify that disagreement preserves the administrator's draft.

Source `8114ce4` passed Java 21 gate `20261202T113048Z-bigwork-verify-bd17574e2363` with 514 backend tests
and zero skips, PostgreSQL runtime-role checks, 180 discovery tests,
379 operator tests, 53 Sheet reader and reconciliation tests,
161 frontend tests and 28 Chromium workflows.

A source-verified reassignment now queues an inventory publication record.
The approved FULL publisher checks only captures started after source
verification. A matching capture must contain exactly the confirmed
device, link and node. A fresh mismatch remains visible on the receipt.
The publication record, snapshot pointer and attachment intervals commit
together. Existing automatic or manual FULL refresh remains the source of
published inventory. PostgreSQL tested an older matching capture, a fresh
capture with an extra link, rollback after the publication check and eventual
publication with the correct interval. Chromium verified the owner labels
with simulated source and snapshot responses.

The V38 upgrade queued both historical audit formats for a fresh capture.
Evidence is at
`artifacts/verification/arisha-reassignment-v38-upgrade.BNUJzP/upgrade.log`.

Source `a2c46ff` passed Java 21 gate `20261202T114230Z-bigwork-verify-aad0a1b7594a` with 515 backend tests
and zero skips, PostgreSQL runtime-role checks, 180 discovery tests,
379 operator tests, 53 Sheet reader and reconciliation tests,
161 frontend tests and 28 Chromium workflows.

The isolated SQL Server restore confirmed the candidate's integer keys, one
enabled attachment delete trigger, and indexes on both dependency keys.
Evidence is at
`artifacts/verification/arisha-reassignment-candidate-metadata-20261202T114420Z/evidence.json`.

The Java reassignment transaction candidate passed nine cases against the
isolated retained SQL Server restore with a restricted write identity.
It verified insertion and reuse of the destination, refusal of each
dependency type, the stale plan and changed contract refusals, rollback
after insertion, loss of the readback after commit, and a deadline refusal.
Each case verified that unrelated attachments, schemes, parameters and
nodes remained unchanged. The runner recorded the approved fixture trigger
digest and the tested JDBC driver and class hashes. Evidence is at
`artifacts/verification/arisha-reassignment-jdbc-20261202T115816Z/evidence.json`.

Source `5f57d3c` passed Java 21 gate `20261202T120005Z-bigwork-verify-0264321ca10a` with 515 backend tests
and zero skips, PostgreSQL runtime-role checks, 180 discovery tests,
379 operator tests, 53 Sheet reader and reconciliation tests,
161 frontend tests and 28 Chromium workflows.

The JDBC candidate now checks the SQL Server database and original login,
the dedicated account's required and extra grants, and a digest of the
attachment-related schema and trigger definitions. It checks the contract
on the write connection before access to device rows and again after
locking the plan. The retained SQL Server restore accepted the restricted
identity and refused a missing grant, an extra column write grant and a
changed trigger. The same qualifier guarded all nine transaction cases.
The restore contained seven vendor procedure grants through the public role.
The disposable setup denied their use by the writer without modifying other
principals. Evidence is at `artifacts/verification/arisha-reassignment-qualification-20261202T121722Z/evidence.json`.

Source `83c736d` passed Java 21 gate `20261202T121820Z-bigwork-verify-98916a6db1fc` with 515 backend tests
and zero skips, PostgreSQL runtime-role checks, 180 discovery tests,
379 operator tests, 53 Sheet reader and reconciliation tests,
161 frontend tests and 28 Chromium workflows.

The JDBC gateway now has default-off production registration. The pinned
write permit binds the installed inventory policy, installation, release
image, dedicated writer and TLS trust store, source metadata and recovery
procedure. The adapter rechecks SQL Server on the write connection before
using the installed contract. Registration alone leaves confirmation
unavailable until an approved attempt-evidence provider is present.
Focused Java tests cover registration, permit drift, provider eligibility,
and TLS and timeout settings. The isolated rollback guard refuses both
reassignment flags when they are enabled.

Source `0330ef0` passed Java 21 gate `20261202T180522Z-bigwork-verify-6f703a58ad08` with 521 backend tests
and zero skips, PostgreSQL runtime-role checks, 180 discovery tests,
379 operator tests, 53 Sheet reader and reconciliation tests,
161 frontend tests and 28 Chromium workflows.

Production reassignment remains disabled. Installed source identity, schema
and grants, installed attempt-specific recovery evidence and operational
acceptance still require qualification.

The disposable SQL Server 2022 recovery probe correlated Extended Events
with the transaction ID, session marker, database and restricted writer.
Five scenarios distinguished an outer commit from an explicit rollback,
disconnect rollback, savepoint rollback followed by commit, and nested
commit followed by disconnect. A separate connection verified exactly the
two committed synthetic rows. All 195 discovery tests passed, including
15 tests for terminal-event correlation. Evidence is at
`artifacts/verification/arisha-reassignment-recovery-xe-20261202T182004Z/evidence.json`.

The JDBC writer now binds the session marker to the exact reassignment
attempt before vendor mutation. The restricted JDBC rehearsal passed 15
scenarios against the disposable restore. Extended Events found the
expected terminal record for each of the five attempts that reached
mutation. Cases with a lost acknowledgement or failed readback had
committed, and the case with an injected failure after insertion rolled
back. A marker failure preserved the original links. The independent
readback matched the exact precommit link identity in the committed
cases. Evidence is at
`artifacts/verification/arisha-reassignment-jdbc-xe-20261202T182555Z/evidence.json`.

Source `84783d1` passed Java 21 gate
`20261202T182654Z-bigwork-verify-02ab424add5e` with 521 backend tests and no
skipped database suites, PostgreSQL runtime-role checks, 205 discovery
tests, 379 operator tests, 53 Sheet-tool tests, 161 frontend tests and 28
Chromium workflows.

Migration V39 adds an append-only PostgreSQL journal for reassignment.
The writer retains the SQL Server transaction ID before attachment
mutation and the exact locked link before source commit. PostgreSQL
checks the active command lease, attempt, contract and destination. The
runtime role can append and read entries. Tests verify independent
commit of the journal, refusal of mismatched or expired attempts, and
immutability. The restricted SQL Server rehearsal passed 17 scenarios.
A binding failure stopped before mutation and a precommit journal
failure rolled back the changed attachments. Evidence is at
`artifacts/verification/arisha-reassignment-jdbc-journal-20261202T184204Z/evidence.json`.

A disposable SQL Server probe returned a matching terminal outcome
through a certificate-signed procedure. The calling login had no
`VIEW SERVER PERFORMANCE STATE` grant, direct file access was denied, and
a wrong marker returned zero results. Evidence is at
`artifacts/verification/arisha-reassignment-reader-permission-20261202T184659Z/evidence.json`.

Source `3e049b7` passed Java 21 gate
`20261202T184739Z-bigwork-verify-3ef25818f4d5` with 523 backend tests and no
skipped database suites, PostgreSQL runtime-role checks, 205 discovery
tests, 379 operator tests, 53 Sheet-tool tests, 161 frontend tests and
28 Chromium workflows.

The production-profile recovery provider now reads the durable journal
and calls a certificate-signed SQL Server procedure using a dedicated
login. An exact terminal rollback can settle the attempt as not applied.
A commit requires both the exact journaled link and matching attachment
readback from the writable source database. Partial, missing or
conflicting evidence leaves the command in review. The disposable
procedure test returned independent commit and rollback record digests
and denied direct access to the Extended Events file. Evidence is at
`artifacts/verification/arisha-reassignment-signed-reader-20261202T185938Z/evidence.json`.
The actual JDBC provider also produced both dispositions over
certificate-validated TLS on a loopback SQL Server fixture. The JDBC
probe used synthetic journal records. PostgreSQL integration tests
covered reading back the V39 journal entries by attempt and contract.
The TLS evidence is at
`artifacts/verification/arisha-reassignment-recovery-tls-20261202T190843Z/evidence.json`.

Source `e3d5cdf` passed Java 21 gate
`20261202T190056Z-bigwork-verify-e9a83682f7ee` with 529 backend tests and no
skipped database suites, PostgreSQL runtime-role checks, 205 discovery
tests, 379 operator tests, 53 Sheet-tool tests, 161 frontend tests and
28 Chromium workflows. Production activation still requires a
reviewed installed reader and capture settings, retention across
restart and failover, installed source acceptance and exact readback.

A disposable SQL Server 2022 hard-stop rehearsal verified the signed
reader after restart. Capture restarted automatically and both flushed
terminal records retained their exact digests. A committed row whose
capture had been left in memory survived without a matching event.
The interrupted insert was rolled back and had no terminal event.
This run deliberately used infinite dispatch latency to exercise the
buffer-loss window under `NO_EVENT_LOSS`. Evidence is at
`artifacts/verification/arisha-reassignment-restart-20261202T191752Z/evidence.json`.
All 221 discovery tests passed. A missing event leaves the command
reserved for review. Installed qualification must demonstrate how an
operator can recover attempt-specific evidence after capture loss,
including crash and failover, before enabling production reassignment.

A disposable SQL Server 2022 test verified an atomic receipt in a separate
Arisha-owned database on the same instance. The attachment replacement and
receipt committed together. An explicit rollback preserved the previous
attachment and left no receipt. During another attempt the reader reported
the transaction as in flight. The engine hard-stop rolled back the
replacement and receipt together, and the original attachment survived.
The reader account was denied receipt writes, the writer account was
denied direct receipt reads and an unfenced receipt write was refused.
All 233 discovery tests passed. Evidence is at
`artifacts/verification/arisha-reassignment-atomic-receipt-20261202T192316Z/evidence.json`.

The JDBC writer now acquires the receipt lock before the PostgreSQL
lease binding and stores the exact attachment receipt in the same SQL
Server transaction before commit. The local write approval binds the
receipt database and its configured epoch. The expanded JDBC rehearsal
passed 18 scenarios and verified every committed receipt field. An
injected fault after the receipt insert rolled back both databases.
Evidence is at
`artifacts/verification/arisha-reassignment-jdbc-atomic-20261202T230233Z/evidence.json`.

Source `69bf09a` passed Java 21 gate
`20261202T230307Z-bigwork-verify-37619deb1b63` with 530 backend tests and
no skipped database suites, PostgreSQL runtime-role checks, 233
discovery tests, 379 operator tests, 53 Sheet-tool tests, 161 frontend
tests and 28 Chromium workflows.

Arisha can now resolve a committed attempt through the atomic receipt
when the Extended Events commit record is missing. The reader verifies
the ledger epoch, attempt, command, contract, SQL transaction and device.
The exact receipt link must match the PostgreSQL precommit entry and
current writable-source readback. A missing receipt permits checking a
signed rollback but otherwise leaves the command in review. The SQL
rehearsal refused mismatches and a still-active attempt across the
hard-stop exercise. A separate restricted JDBC run over validated TLS
resolved a commit with no commit event and a rollback with a signed
event. Evidence is at
`artifacts/verification/arisha-reassignment-receipt-reader-20261202T231300Z/evidence.json`
and `artifacts/verification/arisha-reassignment-receipt-tls-20261202T231345Z/evidence.json`.

A disposable restore from a backup taken before an attempt removed the
receipt while preserving the database ID, database GUID and ledger epoch.
The recovery fork GUID changed. A signed procedure returned the source
and ledger recovery fork GUIDs to a restricted caller even though direct
access to those GUIDs was unavailable. Evidence is at
`artifacts/verification/arisha-receipt-restore-lineage-20261202T231437Z/evidence.json`
and `artifacts/verification/arisha-receipt-fork-permission-20261202T231703Z/evidence.json`.
Installed qualification still needs durable commit settings, backup and
restore, failover continuity and topology-specific permissions.

Source `c28d359` passed Java 21 gate
`20261202T231408Z-bigwork-verify-caad70e76211` with 534 backend tests and
no skipped database suites, PostgreSQL runtime-role checks, 233 discovery
tests, 379 operator tests, 53 Sheet-tool tests, 161 frontend tests and
28 Chromium workflows.

Source `76f0c4c` binds both recovery fork UUIDs to the reassignment
approval. The signed guard requires the exact source and ledger database
names, matching recovery forks, writable online databases and disabled
delayed durability. The disposable restore was refused by the guard.
The JDBC writer passed 20 scenarios including refusal of each changed
fork before binding or write. The matching TLS reader still resolved
the expected commit and rollback. Evidence is at
`artifacts/verification/arisha-lineage-guard-restore-20261202T232537Z/evidence.json`,
`artifacts/verification/arisha-reassignment-jdbc-lineage-20261202T232537Z/evidence.json`
and `artifacts/verification/arisha-reassignment-lineage-tls-20261202T232555Z/evidence.json`.
Gate `20261202T232641Z-bigwork-verify-6239fc15d81a` passed 536 backend
tests with no skipped database suites, PostgreSQL runtime-role checks,
233 discovery tests, 379 operator tests, 53 Sheet-tool tests,
161 frontend tests and 28 Chromium workflows. The installed topology,
failover continuity, recovery procedure and approval remain open.

On a qualified standalone SQL Server, Arisha can also recover “not
applied” when the receipt and Extended Events record are absent. The
receipt procedure obtains the attempt lock and verifies both recovery
forks and durable commit settings. Arisha requires an existing
PostgreSQL binding and an exact readback of the original attachments.
Other topologies retain the signed rollback requirement. The hard-stop
fixture returned settled absence after interruption and refused an old
ledger restore. The restricted TLS fixture recovered the rollback with
no matching Extended Events record. Evidence is at
`artifacts/verification/arisha-reassignment-settled-absence-20261202T233606Z/evidence.json`
and `artifacts/verification/arisha-reassignment-settled-tls-20261202T233630Z/evidence.json`.

Source `ab9d27b` passed the 20-scenario writer rehearsal
`artifacts/verification/arisha-reassignment-jdbc-settlement-20261202T233708Z/evidence.json`.
Gate `20261202T233718Z-bigwork-verify-214c324aac44` passed 539 backend tests
with no skipped database suites, PostgreSQL runtime-role checks, 233
discovery tests, 379 operator tests, 53 Sheet-tool tests, 161 frontend
tests and 28 Chromium workflows.

The installed-login preflight now exercises the approved lineage and
role-specific receipt permissions without changing attachments or
storing receipts. The writer takes and releases a fresh attempt fence.
The recovery login probes the signed event query and checks its attachment
grants. A separate verifier pairs records only when the source, ledger,
forks, epoch and absence mode match, then records both input hashes.
The disposable SQL Server test refused the wrong login, direct
receipt table and column access, and an extra recovery update grant.
All 240 discovery tests passed. Evidence is at
`artifacts/verification/arisha-installed-preflight-20261202T234845Z/evidence.json`.
The installed-source runs and owner approval remain open.

The standard release preflight now requires reassignment writes and staff
confirmation to be disabled in both rendered Compose and the running container.
The apply runner rechecks this before using a retained preparation. Read-only
source review remains available.

Source `ad9cb8f` passed gate `20261202T235346Z-bigwork-verify-65f997942139`
with 539 backend tests and zero skips, PostgreSQL runtime-role checks, 240
discovery tests, 381 operations tests, 161 frontend tests and 28 Chromium
workflows. The release builder validated the source bundle at
`artifacts/releases/arisha-ad9cb8f-source/source-manifest.json`.

A local Linux/amd64 image built from that source matched the packaged runtime
contract and all ten static hashes from the full gate. In the synthetic
PostgreSQL rehearsal, the migrator advanced V20 to V39. Candidate startup,
restart, V20 image fallback and candidate return all reached readiness and
preserved the seeded installation record. The restricted runtime could read the
reassignment journal and lacked update and delete grants on it. The isolated
containers and network were removed. Evidence is at
`artifacts/verification/arisha-linux-image-20261202T235407Z/evidence.json`.
Fresh encrypted recovery and compatibility checks on the target Linux host
remain open for this source.

The Reports workspace now previews the next three TGK01 schedule dates
and previous complete reporting months. The API restricts access to
staff with scheduling permission and applies the selected time zone.
Tests cover month-end clamping, leap dates and daylight-saving
transitions. Chromium checks the preview and staff access. Java 21 gate
`20261201T002300Z-bigwork-verify-cfdaa62487af` passed 496 backend tests
with zero skips, 379 operator tests, 53 Sheet-tool tests, 161 frontend
tests and 22 Chromium workflows. Versioned profiles, saved schedules,
the report worker and output parity remain open.

TGK01 version 1 is now available in the Reports catalog. Its definition
matches all 18 combinations and 25 output configuration keys against the
pinned Java reference and the reviewed matrix. A new version points to its
immediate predecessor. Current listings advance to the successor while
existing version IDs remain readable. PostgreSQL enforces immutability and
the runtime role can read the catalog. Java 21 gate
`20261201T003210Z-bigwork-verify-8e76d2d0c4b2` passed 497 backend tests with
zero skips, 379 operator tests, 53 Sheet-tool tests, 161 frontend tests and
22 Chromium workflows. The pinned renderer also produced 16 files from synthetic
JDBC result rows and exercised both unsupported plans. The fixture checks
UTF-8, CRLF, all three output widths, and numeric, blank and null values.
The local bytes and hashes are retained under
`artifacts/verification/tgk01-pinned-reference-synthetic/`. Effective
configuration, source-query behavior, a producing worker and two cycles of
production output parity remain open.

Arisha now renders TGK01 items using the 16 pinned read-only archive
queries and a streaming UTF-8 writer. The renderer selects the exact
type and scheme for the profile's reference commit. It preserves CRLF,
header markers, row widths and reference number formatting, including
scientific notation and the distinction between zero and missing values.
A disposable SQL Server run compared 17 files byte for byte against
the pinned generator. It covered all 16 supported combinations, an empty
report and terminal-day handling. The two unsupported combinations were
checked independently. Evidence is retained at
`artifacts/verification/tgk01-disposable-sql-parity/evidence.json`.
Java 21 gate `20261201T063009Z-bigwork-verify-b6eeddb13dd6` passed 501
backend tests with zero skips, 379 operator tests, 53 Sheet-tool tests,
161 frontend tests and 22 Chromium workflows. Queued execution and
production-cycle parity remain open.

Manual TGK01 comparison runs now use the V28 queue. Submission freezes
the profile version, settings and selected helper rows. The worker
reads the archive rows through the read-only gateway, isolates item
failures, and publishes a ZIP with a manifest, original names and
checksums. Claims expire after an interrupted run and cannot publish
after cancellation. The comparison worker defaults to disabled.
The packaged application queued and downloaded a comparison against
disposable PostgreSQL and TLS SQL Server. All 17 generated files
matched the pinned reference bytes, and two unsupported items remained
isolated in the manifest. Evidence is retained at
`artifacts/verification/tgk01-queue-two-database/evidence.json`.
Java 21 gate `20261201T064326Z-bigwork-verify-7e317a175b5f` passed 503
backend tests with zero skips, 379 operator tests, 53 Sheet-tool tests,
161 frontend tests and 22 Chromium workflows. The staff run and item
views, schedule persistence and dispatch, verified production settings
and two reporting-cycle comparisons remain open.

The Reports workspace now supports submitting, monitoring and cancelling
manual TGK01 comparisons. Staff can review partial results and download
the original manifest, per-item TXT files or ZIP. V29 stores the manifest
beside each new artifact, while existing V28 ZIPs still supply their
original manifests. Access is owner-scoped and expired artifacts remain
unavailable. The packaged browser workflow against disposable PostgreSQL
and TLS SQL Server verified submission, partial results and an exact TXT
download. The packaged API also verified the original manifest and all
17 successful files. Evidence is retained at
`artifacts/verification/tgk01-staff-two-database/evidence.json`.
Java 21 gate `20261201T065551Z-bigwork-verify-5b35f93147f2`
passed 504 backend tests with zero skips, 379 operator tests, 53 Sheet-tool
tests, 161 frontend tests and 23 Chromium workflows. Schedule persistence
and dispatch, verified production settings and two reporting-cycle
comparisons remain open.

TGK01 schedules can now be saved, edited, enabled and disabled in
Reports. The V30 dispatcher uses the preview's monthly rule and freezes
the preceding reporting month when queuing a due comparison. Advancing the
schedule and writing the run use one transaction. PostgreSQL rejects
duplicate occurrences. Transient source failures retain the due period for
retry, and permission revocation disables the affected schedule.
Chromium created and enabled a schedule in the packaged application
against disposable PostgreSQL and TLS SQL Server. A due occurrence
queued once and produced 17 files matching the pinned generator.
Evidence is retained at
`artifacts/verification/tgk01-schedule-two-database/evidence.json`.
Java 21 gate `20261201T071006Z-bigwork-verify-a72c38d35957` passed 506
backend tests with zero skips, 379 operator tests, 53 Sheet-tool tests,
161 frontend tests and 23 Chromium workflows. Verified production format
settings and two production-cycle comparisons remain open.

The [TGK01 cycle evidence procedure](discovery/tgk01-cycle-evidence.md)
now compares the native Arisha ZIP against an independently declared
selection list and retained reference outputs. It binds the ZIP, exact
settings, period, profile, archived item hashes and expected failures.
The packaged application and pinned generator ran against the same
disposable TLS SQL Server fixture. The native comparison matched 17
files and two expected unsupported outcomes. Evidence is retained at
`artifacts/verification/tgk01-native-cycle-two-database/evidence.json`.
Java 21 gate `20261201T072134Z-bigwork-verify-e6aa7fb415c8` passed 506
backend tests with zero skips, 169 discovery tests and 23 Chromium
workflows. Verified installed settings and the two production cycles
remain open.

The cycle comparator can now verify the retained source snapshot, generator
build and redacted run log against their declared hashes. A replay of the
packaged-app and pinned-generator exercise verified those originals and matched
17 files plus two expected errors. The evidence is at
`artifacts/verification/tgk01-retained-evidence-20261203/comparison.json`. This was
the disposable SQL Server cycle. A modified snapshot was rejected before a
result was written. Review of installed settings and two production-cycle
results remains pending.

A read-only check on live V39 found one TGK01 profile version, zero comparison
runs and zero schedules. The comparison worker uses its disabled default.
Production comparisons require the installed generator's effective output
settings and retained common source inputs for both runs. The baseline counts
are in `artifacts/verification/arisha-v39-owner-gate-bb634ff/tgk01-live-preflight.json`.

Source `1b762b5` passed gate `20261203T081308Z-bigwork-verify-2b78e1fcd9b6`
with 539 backend tests and zero skips, 245 discovery tests, 417 operations
tests, 161 frontend tests and 28 Chromium workflows. The verified source
bundle is at `artifacts/releases/arisha-1b762b5-source/source-manifest.json`.
The staged candidate and its owner review retain the original image binding.

The [staff and support guide](18-staff-and-support-guide.md) covers the current
workflows, account and integration checks, escalation and handover evidence.
The selected Java report reference builds from its pinned source with Java 21.
All 23 class files match the existing local JAR and all nine reference unit
tests pass. The effective installed configuration, trusted numerical outputs
and two production cycles remain open. [Reference evidence](15-phase-0-decision-workspace.md#reading-and-reporting-decisions)

The live V20 workbook-import image `2ddef97d…` from `4d6faba` completed its
guarded switch on `homeserver-ts` at 22:59 Moscow time on 29 November. Fresh
encrypted rehearsals passed the populated candidate restart, fallback and return
in 1,551.66 seconds and exact V20 recovery in 391.32 seconds. The guarded change
passed in 559.20 seconds. The public readiness response and all six public
assets matched. FULL and pilot automatic refresh subsequently recovered at
owner epoch 21. The host monitor and all public status components returned to
normal.

The first approved import reached the exact V20 preview and completed the
encrypted preservation check. The final Google CSV export timed out before
apply. After fresh Google verification, the authenticated import-only retry
completed at 23:13 Moscow time on 29 November. It verified 16 inputs inside
the encrypted pre-import backup, applied the same 27 approved rows and
reconciled 27 History events and all 1,215 November cell coordinates. Live
PostgreSQL independently confirmed 209 reviewed bindings, two committed
imports and 9,223 retained source cells. Both automatic refresh lanes
recovered at epoch 21. The 30 November scheduled encrypted backup restored
the exact deployed image in 383.75 seconds. The recovery point was 60.42
seconds old when the drill began. The exercise verified preservation of
both committed imports, runtime roles, trusted HTTPS and two durable
workbooks. It removed its temporary resources and preserved the production
container identities. The Linux evidence is retained at
`artifacts/releases/uute-workbook-postimport-restore-20261130/restore-verification.json`.

The current V20 image retains the staff refresh-health release. It includes
structured issues, comments and work logs,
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
Linux image `7547a143…` passed isolated candidate restart, fallback to the then-live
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

V39 refreshes the approved FULL inventory and the bounded SPT940 reading
pilot. Department-wide replacement of Vzljot, workbook and reporting workflows
still depends on source review and acceptance.

The live pilot covers Equip 413, 10–17 June 2026 Moscow (end exclusive): 168 hourly
rows and 336 t1/t2 values matched direct SQL, the paginated API and CSV. This is
historical data. Vendor quality remains UNKNOWN, business UUTE bindings are not
inferred, and wider channel/time/report semantics still need review.

## Departmental acceptance and remaining work

See the [blank Russian acceptance form](workspace/department-acceptance-ru.md) for scenarios A–J and the recovery, outage and escalation checks.

| Priority | Current evidence | Remaining completion criteria |
| --- | --- | --- |
| 1 — Deployment and recovery | Separate PostgreSQL runtime/migration roles; runtime audit insert/select grant applied and checked on Linux; committed source; pinned image bases and saved Linux releases; daily encrypted Linux backups with seven-copy/seven-day/15 GB retention; isolated DB/artifact/application recovery including CA-validated HTTPS login, protected inventory and logout; export-storage readiness check; local service/backup/disk/pilot monitor with persisted transition events and journal notices | Full-host recovery and human/browser trust exercise, remote alert delivery and escalation, and reviewed wider-scope RTO/RPO acceptance. The user explicitly replaced off-server backups with Linux-only storage; off-server protection is not claimed. |
| 2 — Current discovery and business mapping | Both source logins verified for exactly 9,445 read columns on 103 tables; retained metadata and 792 bounded rows across eleven hourly families pass intake; fresh 4 November identities retain 182 unchanged original approvals and identify one changed approval requiring review | Review the changed prior approval, resolve 225 pending UUTE content rows and review exclusions, supply product/build and consistency evidence, approve channel/unit/time/quality semantics using current samples and desktop examples, and obtain trusted generator/golden evidence. |
| 3 — Read-only foundation | Registries with a frozen №/ЖЭС/РСО/address/UUTE identity block and saved collapsible reference groups, cell keyboard navigation and preserved focus/scroll/filter/selection when returning from details or readings, saved views, selection/sorting, exact ЖЭС/РСО/type and inclusive next-verification filters with known/unknown dates and matching XLSX, grouped global search with address/device/UUTE detail navigation, pilot charts/table, durable CSV/XLSX reading exports with shared filtered/paginated jobs tray and session-guarded SSE refetch hints, bounded current-snapshot device XLSX download including exact selected-device bulk export, and observed device/attachment history on each pilot refresh; automatic FULL and pilot refresh, plus operational filters, issue counts and saved sorting | Five-minute failure detection under a reviewed source outage; supported device families; reference-workbook compatibility and reviewed wider inventory exports; complete workspaces, notifications for additional modules and wider integration metrics. |
| 4 — Accept Phase 1 | Narrow pilot numerical/browser/restart/failure checks passed; isolated two-times-source-size device, address and node inventory/detail load passed the two-second p95 target with 25 authenticated accounts | Reviewed scoped source reconciliation and representative business distributions; all Phase 1 exit criteria and owner acceptance. Current Linux synthetic UUTE/31-day/concurrent-export performance passes; source semantics and acceptance remain separate. |
| 5 — Operational workflows | Live V39 includes versioned manual operational profiles, controlled dictionaries, structured issues, comments/work logs, assignment, exact transitions, draft/conflict recovery, unified History, global search and read-only register/card summaries. The full gate, representative warm load, populated upgrade/fallback, live deployment and archived prior V39 recovery passed. Transactional outbox remains disabled until a real consumer exists. | Reviewed historical OPS/issue normalization, staff acceptance, real outbox consumers and alert delivery. |
| 6 — Google Sheets coexistence | Original field map, reviewed baseline import and source retention. The staged journal supports audited decisions. Read-only reconciliation includes protected fields and evidence from the published reading pilot. The trial passed the metadata and header checks. Its staging script is ready for owner authorization. A Linux cron rehearsal verified scheduled reporting and failure recovery with synthetic data. | Confirm row identities and exercise ordinary-editor access, capture, intake, review, decisions and scheduled reconciliation in the trial workbook. Verify wider reading coverage, no-loop recovery and a scoped two-way pilot. |
| 7 — Guarded device changes | Saved bulk preview, immutable execution plans, default-off confirmation receipts, durable per-device commands, administrator review, staff confirmation with saved receipts and downloadable per-device results, disposable verification-date rehearsal with paired observation comparison, isolated attachment replacement rehearsal, and reassignment preview with opt-in source dependency checks, staff confirmations and receipts, leased execution, administrator reconciliation, owner History, verified FULL snapshot publication, and isolated Java transaction rehearsal | Installed-client edit metadata evidence, approved installed source adapters, real-source execution and inspection, and operational acceptance. |
| 8 — Reporting and handover | Export jobs, offline report comparison, durable CSV/XLSX previews with original-file download, TGK01 schedule preview, immutable report profiles, the staff workspace for opt-in manual and scheduled comparisons with verified downloads, job history, partial results, cancellation and native ZIP cycle comparison | Effective TGK01 configuration, production schedule acceptance, confirmed bulk verification execution, two reporting cycles of parity, monitoring/manuals/support ownership and departmental UAT. |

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
