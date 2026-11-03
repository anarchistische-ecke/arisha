# Linux readiness execution — 3 November 2026

Current outcome: V17 is **DEPLOYED_VERIFIED** on `homeserver-ts` at
`https://192.168.1.4`. Deployment completed at 19:26:51 UTC (22:26:51 Moscow).
The final independent audit passed at 19:36:58 UTC. Active image:
`sha256:02bad1ba9900e69e7f15f0df812da1fe27cbcbb1174175353b734ad9db65edd9`,
tested source `f394ced060153af9c81894a3f3ec89ea56e38756`, schema V17.
The seven-day Equip 413 pilot retains 168 rows; native registration and FULL
ownership remain off. This closes the available Linux engineering execution,
with the external acceptance requirements below still open.

The owner restored access to `homeserver-ts` and authorized completing the Linux
work. This record supersedes the server-unavailable assumptions in the
[7 October audit](offline-readiness-audit-2026-10-07.md). It records technical
execution; source/business acceptance and departmental readiness remain separate.

Real runtime archives, encrypted recovery points, keys, certificates, source
captures and workbook evidence remain on Linux under
`/home/appserver/vzljot-operations`. Only source code and sanitized summaries are
held on the Mac. The separate local preview and unrelated `tg-bot` services are
outside this deployment.

## Baseline and recovery

The retained production baseline is V16, image
`sha256:f3dba0be4aa9de68272eaa6966bec052d6d4592e476a689535f31926437fd3c2`.
The pilot remains Equip 413, 10–17 June 2026 Moscow, 168 hourly rows. Native
registration, bootstrap administration and outbox dispatch remain disabled.

At boot, Caddy failed to bind before the LAN address was available. Its expired
cached leaf then required a second controlled restart after intermediate renewal.
Trusted HTTPS recovered at `https://192.168.1.4`, preserving the original root:
`394c86e054607083c9f5c52db70215e701e33a9519aba944f454d4843328d3d2`.
The normal encrypted backup job produced and verified
`20261103T130516.628552Z.tar.gz.age` under the existing retention policy.

## Source-bound candidate

The exact tested source is `057d4eed993cae66f9a4307816535de1fc6fa4d3`,
full gate `20261007T105154Z-bigwork-verify-b24f6c709261`.
The Linux build/save/package inspection passed for
`artifacts/releases/readiness-v17-candidate-20261103`:

- Image: `sha256:075087bcc84002f23fddb0822f022b27fd6c4cf7f5006fcf8ad84e1978119c43`.
- Saved archive: `1453fd83cb46223b541c29506ba582e89d227bfd48af54b5af9696b2749ca0a5`.
- Application JAR: `d5f390251f881cd694b4e6297dd13767121c4774ffbe57087eadbfd32dff7dd7`.
- Three frontend files, 26 runtime resources and 128 top-level classes reconcile
  with the independently validated Git/gate/archive map; runtime UID is 10001.

The tested operations tools and runtime SQL resources were installed under their
normal locks, retaining prior copies in
`artifacts/releases/linux-resume-20261103/prior-tools`. Configuration hashes and
the running application image were unchanged by this tools-only step. The actual
collector and backup-hash monitor both returned OK without failures or deferrals.

The original fallback source archive exactly matches original Git commit
`c42aa9e70aed1358b58ac771ef1fc4a4026b856e`, but its old gate archive has a
noncanonical root and four documentation hashes differ. Strict preparation
refused it before deployment. A fresh complete verification of that exact V16
commit passed, including 331 backend tests with zero skips and all other stages:
`20261103T133458Z-bigwork-verify-b1ba63a6ae97`. A new retained fallback package,
`artifacts/releases/operational-v16-reverified-20261103`, binds this fresh gate
to the byte-identical original source archive and original saved image/JAR.
Independent preflight passed; all seven original fallback files are unchanged.
No validation requirement was relaxed and no fallback application was rebuilt.

## Current Linux load and compatibility evidence

A fresh read-only native capture passed all five projections against actual
SQL Server 2012 using retained TLS trust. It measured 2,247 devices, 386 nodes,
40 addresses, 2,269 attachments and 385 schemes. Its projection fingerprint is
`711dcedd8a3335a58af86e7075c7a77f5463f83cf5c61b2c8f75773419dd3906`.
This capture creates no source mapping or ownership approval.

The unchanged representative drill passed against the saved V17 image and Linux
Caddy: 25 accounts, 2,500 requests across ten routes, a 31-day/744-hour reading
period, twice measured topology, and all 50 complete workbooks. Independent
cell/hash/provenance checks reconcile 112,350 inventory rows and 18,600 reading
rows. All original p95 targets passed; maximum inventory generation was
48.475477 seconds under the unchanged 60-second deadline. Elapsed time was
318.91 seconds. Source/image/archive/configuration hashes and production
container IDs remained unchanged; generated resources were removed.

The current V17/V16 saved-image native FULL compatibility drill also passed:
before, candidate restart, fallback and candidate return retain identical state
hashes. All topology, History/outbox, pilot pointer, counter, audit, authenticated
API, workbook and guard checks passed in 296.87 seconds. The independent audit
binds compatibility report SHA-256
`a757c5ac594cecab1f92f4bb2af5a94c19dfa68f2461a836a270b3ad6b090406`.
Its FULL topology/permit are synthetic; it grants no production ownership or
source approval. The first attempt's temporary public trust-file permissions
were corrected for a fresh attempt; failed diagnostics are retained.

## Actual SQL source outage and cron recovery

The isolated saved V17 image passed a real network-route failure against the
configured read-only SQL Server 2012 principal and original TLS trust. Normal
application refresh (120 seconds), telemetry sampling (60 seconds) and real Linux
cron (60 seconds) were retained. Detection took 57.139 seconds; a new successful
capture cleared the incident in 118.057 seconds. During failure, all complete
business-table digests and the reading pointer remained unchanged, and the same
reading page remained accessible over trusted HTTPS.

The successful report is
`artifacts/releases/source-failure-20261103-attempt5/source-failure.json`, SHA-256
`f6319564b23283ba93e400a0f6956c91b8a04f5d492e754073029fdb85cfa124`.
Independent inspection binds the unchanged copied tools, actual generated
Compose project/container labels, baseline/failure/recovery results and resource,
private-credential and temporary-cron removal. Production configuration and the
original crontab were unchanged. Synthetic backup metadata was only a monitoring
fixture; this test does not claim a backup or recovery exercise.

Earlier attempts are retained as failures: private fixture directory permissions,
production-project selection in the newer shared Compose helper, wrapper argument
handling, and an insufficient startup baseline wait. The successful fixture binds
its generated project before importing the unchanged collector/monitor CLIs and
checks container labels before every observation. It allows normal startup
telemetry to settle without changing the five-minute fault/recovery limits. No
failed attempt counts as outage evidence.

## Reusable rehearsal project binding

The Linux execution exposed a fixture regression after production gained an
explicit Compose project name: copied fixture CLIs inherited `vzljot-operations`
instead of their generated project. Commit
`c17425b264a8bb6b65bef13b7c8c8b4cd4cddf69` fixes both host-monitoring and native
release-guard rehearsal invocations. The child interpreter binds the validated
`vzljot-restore-<id>` project before importing operational modules, preserves CLI
arguments, and rejects production names, escaping roots and linked inputs.
Production's default project selection remains fixed.

The real child-process regression verifies the selected project, argument
forwarding, unchanged copied bytes and unchanged production default. Full gate
`20261103T144248Z-bigwork-verify-367fcfb34704` passed: 364 backend tests with no
failures/errors/skips, 316 operations checks and every frontend/browser/discovery/
security/verification stage, with source MATCH. Actual source preparation and an
independent validator bind 534 source files and three static files. Application
and recovery runtime sources are unchanged from the candidate's tested
source; only the two rehearsal modules, their tests and documentation differ.

Corrected source is staged separately on Linux at
`artifacts/releases/linux-resume-20261103/drill-isolation-tested-source`, with the
saved candidate archive hardlinked on Linux. Production operations files stay
bound to source `057d4ee` throughout release preparation and application.

## Release preparation and host monitoring

Strict release preparation passed in
`artifacts/releases/readiness-v17-preparation-20261103-attempt2`. Its selected
compatibility point is `20261103T142831.009630Z.tar.gz.age`. The isolated V16→V17
migration used `vzljot_migrator`; candidate restart, fallback and candidate return
all passed both quiescent and active database/artifact retention, durable exports
and recovery. The encrypted exercise took 2,004.00 seconds; the three-phase
round trip took 1,490.42 seconds. All generated resources were removed.

A second fresh point, `20261103T150243.288073Z.tar.gz.age`, passed exact V16
recovery without migrations in 428.82 seconds, including role separation and
trusted HTTPS. Both points retain the original CA root. Preparation SHA-256 is
`30f0b3c4e7c94b3a8e9bc60e52fb0488b6c43da971b632a85cf71af7438a4704`;
its deployment gate expires at 15:02:50 UTC on 4 November.

The corrected reusable host-monitoring CLI passed on Linux against the saved V17
image, without an operator wrapper. All fourteen checks passed: healthy native
aggregates, missing/recovered telemetry schema, stale queue/deduplication, actual
PostgreSQL pause/recovery, application stop/stale telemetry/recovery, backup
lock deferral and incident clearance/history retention. Database detection took
0.79 seconds; stale application sampling was detected in 180.65 seconds. Total
elapsed time was 286.19 seconds. Source, logs, history and cleanup were
independently checked. Report SHA-256:
`4827607214daf25d26a642f985018e39e9ab682f91fa53c6927249d59dfc2b28`.
This is synthetic isolated monitoring evidence; no real recipient delivery is
claimed. Production tools and configuration were unchanged by this rehearsal.

## Canonical container IDs and corrected release

The first production application attempt stopped at its pre-switch guard with
`FAILED_NOT_DEPLOYED`, before stopping services or attempting migration. Compose
2.26 reports short container IDs; the switch guard compared them with full Docker
IDs. Commit `f394ced060153af9c81894a3f3ec89ea56e38756` now retains the full inspected
64-character ID in preflight and verifies its prefix against Compose. Missing,
short or mismatched inspected identities are refused. Focused regressions and an
actual read-only Linux probe passed. Full gate
`20261103T181644Z-bigwork-verify-7dde166008b2` passed 364 backend tests with zero
skips, 318 operations checks and all remaining stages, source MATCH.

The corrected retained release is
`artifacts/releases/readiness-v17-candidate-20261103-r2`, image
`sha256:02bad1ba9900e69e7f15f0df812da1fe27cbcbb1174175353b734ad9db65edd9`,
saved archive SHA-256
`366c089d73b31c41344834afe96672ba4ffd5976bb8635ad99a789b2f44a8009`.
All runtime filesystem layers, runtime configuration apart from the revision label,
and the complete application JAR are independently identical to the earlier
candidate. New-source build/save/package inspection passed. The tested operations
files were installed under the normal backup/monitor/collector locks, with prior
copies retained in `artifacts/releases/linux-resume-20261103/prior-r2-tools`.

The corrected sequential runner uses fresh current-image load, FULL rollback,
source-failure, host-monitoring, preparation, application and recovery-bundle
outputs. It stops on a failed command, preserves failed evidence and never
substitutes old short-ID preparation evidence for the corrected gate.

## Compose migration capability and safe V16 recovery

The next application attempt stopped after service shutdown because system
Compose `2.26.1-4` rejects `compose run --pull`. No migration container was created.
The operator independently verified the exact unchanged V16 schema and absent
migration container, then restarted the retained V16 app/proxy and verified
original-root trusted HTTPS UP. The failed execution record is retained.

An isolated Docker CLI configuration now supplies official Compose `v2.39.4`
for release commands only:
`artifacts/releases/linux-resume-20261103/compose-cli-v2.39.4`. The binary's
SHA-256 is `7af95166a730b87e172d4fc9aefea8725d3c6c7327d59149267b452114ddb7d4`,
matching the [official release](https://github.com/docker/compose/releases/tag/v2.39.4)
checksum. Actual help confirms the required
[`run --pull` option](https://docs.docker.com/reference/cli/docker/compose/run/).
The existing system client remains installed for unrelated projects.

With `DOCKER_CONFIG` set to that directory and
`DOCKER_HOST=unix:///var/run/docker.sock`, strict `validate_prepared` passed
unchanged: source/tool/crypto/proof bytes, rendered graphs, canonical runtime
identities, schema and trust all still match. The same verified gate is reused
with a fresh application output, rather than editing proof records or removing
the no-pull constraint. Its SHA-256 is
`fb63b8085d4d2560c6c81ecf237474ebd69d2c54648414834fe6812ca8c2caee`.
Future release or replacement-host commands require a Compose client with this
capability; the existing operational backup/monitor schedules use their ordinary
system client.

## Final corrected execution and recovery

Current-image month-sized load and the independent all-cell/hash audit passed:
25 accounts, 2,500 requests, all ten original p95 targets, 25 inventory and 25
reading workbooks, 112,350 inventory rows and 18,600 reading rows. Maximum
inventory generation was 55.352353 seconds under the unchanged sixty-second
limit; the maximum runtime connection count was ten. The saved-image native FULL
restart/fallback/return proof also passed for the current image pair, using a
synthetic topology and permit without approving live ownership.

Actual SQL source route failure was detected in 59.431 seconds and recovered in
117.455 seconds, retaining all business-table digests, the reading pointer and
trusted-HTTPS access. Normal 120-second refresh and 60-second cron/sampling
cadences were preserved. The corrected host-monitoring CLI passed all fourteen
checks in 289.82 seconds; database detection took 0.85 seconds and the stopped
application's stale telemetry was detected in 180.66 seconds.

Corrected preparation `readiness-v17-preparation-20261103-attempt3` passed the
complete encrypted upgrade/fallback/return in 1,202.51 seconds, including the
928.36-second three-phase round trip. Its compatibility point is
`20261103T184504.925030Z.tar.gz.age`. A fresh point,
`20261103T190546.283030Z.tar.gz.age`, passed exact recovery in 246.27 seconds.
The gate expires at 19:05:49 UTC on 4 November.

Application output `readiness-v17-application-20261103-attempt3` is
`DEPLOYED_VERIFIED`; total execution took 333.31 seconds. Production migration
used `vzljot_migrator`, matched the exact V17 contract and removed its owned
container. All three served frontend files, original-root HTTPS, role boundaries,
source/owner guards and storage identities passed. Original PostgreSQL/proxy
container identities and all four original managed schedules remain preserved.
Production operations files still match the application's full-gate source.

The post-deployment point is `20261103T192652.405960Z.tar.gz.age`. Its actual
Linux-only bundle is `backups/recovery-bundles/readiness-v17-20261103-r2`.
Packaging, verification and the bundle's own archived-source bootstrap passed.
The isolated exact V17 database/artifact/application restore completed in 423.79
seconds, exercising HTTPS, inventory/selected/reading exports, durable jobs,
metrics, history, users, login-source limits, password policy, search and events.
Both the measured recovery time and point age are within the plan's four-hour
RTO and 24-hour RPO for this retained pilot scope. This is same-host isolated
recovery, with Docker/OpenSSL/Git prerequisites available; it is not a clean-host
installation or human/browser trust acceptance.

The final live collector and backup-hash monitor returned OK, no failures and no
deferrals. The independent audit rechecks schema, source/tool/proof hashes,
current image/UID, configuration/mount/dependency identities, pilot rows/period,
FULL-owner absence, schedules, actual trusted HTTPS and complete drill cleanup.
Sanitized audit: `artifacts/releases/linux-resume-20261103/final-audit.json`.
Application proof SHA-256:
`5f1de4b4fe11277d5d845355b5af33d1be6578cd714e51197968e5ab87dd67fb`.
Bundle exercise SHA-256:
`7aaa63f6fd5e4941243f54dffe8603fb7a98d80a68cc02ca0f1156f59fa60d03`.

A fresh read-only capture against the deployed image and a source/image-bound
owner-review packet are prepared on Linux:
`artifacts/discovery/native-handoff-review-20261103-v17r2/packet.json`, SHA-256
`6c992bebfcb5545534fc81d5d21a2a3ad76f344ee4155dfb57c94484fcecdd9c`.
The original build remains unchanged; a separate deployed-release alias binds
its saved bytes to the verified execution. The decision template stays deferred,
and runtime activation remains forbidden. The current synthetic FULL image-pair
proof is separate evidence, not an owner/source decision.

## Remaining boundaries

Live native FULL activation and wider ingestion still require the reviewed
mapping/scope/date, legacy-retirement and ownership decisions. Real alert
recipient delivery, reference-workbook/report parity, hosted CI/branch protection,
clean replacement-host recovery and human/browser trust acceptance remain
external requirements. The observed boot-time LAN bind race also needs a host
startup-ordering/reboot exercise; manual proxy recovery does not certify cold boot. The existing production Compose project cannot serve as
an unused replacement host; no separate host or passwordless sudo is available.
Excluded issue workflows, additional-module notifications, Sheets conflict
processing and fixture report orchestration remain excluded.
