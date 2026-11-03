# Remaining engineering execution — 5 October 2026

User objective: finish all currently actionable engineering identified in the
readiness-plan assessment, excluding later-phase issue workflows, notifications,
Sheet conflict processing and report orchestration against fixtures.

This ledger preserves the full objective across implementation increments.
Completion requires authoritative evidence for every row; green tests for one
increment do not complete the objective. Live business approval, real alert
recipient credentials, a hosted Git remote/administration access, a clean replacement
host and external compatibility references are separate dependencies. Engineering
and isolated validation continue while those dependencies remain unavailable.

| Deliverable | Required implementation and verification | Current evidence |
| --- | --- | --- |
| Production inventory refresh/handoff | Default-off native registration; pinned permit, source/installation and image binding; authenticated permission-checked reauthentication; atomic handoff/pause/resume; bounded source calls, scheduling/backoff and commit-time fences; API contract and operator runbook; native-path PostgreSQL and profile/security tests | Native API/control/capture registration and 12 PostgreSQL/HTTP checks passed full gate `20261005T144328Z-bigwork-verify-2f7c03d6ef42` (298 backend, zero skips). Host-side permit/image/configuration guards have 15 passing unit checks and a Linux operator runbook; new captures bind the actual configured source identity. Linux disposable native authenticated handoff/pause, source/image/file guard refusals and actual permit tamper refusal passed in the [6 October FULL drill](native-full-rollback-2026-10-06.md). Enabled complete-packet preparation/preflight now passed nineteen actual Linux CLI commands in 417.67 seconds, including native FULL PAUSED candidate/rollback/return, thirteen refusal cases and authenticated resume/pause to epoch four. Command sources/log/state bytes, original saved archives and resource/private-root cleanup were independently verified; see [CLI record](native-cli-integration-2026-10-06.md). Final full gate `20261005T234746Z-bigwork-verify-a9c05a3aa84a` passes 331 backend (zero skips), 119 frontend, 14 Chromium, 146 discovery and 95 operations checks, source MATCH. The repeatable tools now accept validated installation/fingerprint metadata; a different synthetic binding passed the actual four-phase image pair in 175.49 seconds and all nineteen CLI commands in 398.15 seconds with independently verified cleanup/healthy production. Latest full gate `20261006T000440Z-bigwork-verify-86cface301bb` passes 331 backend (zero skips), 119 frontend, 14 Chromium, 146 discovery and 98 operations, source MATCH. This closes the isolated engineering integration item; live source-bound owner/retirement decisions remain external and deployed native registration remains disabled |
| FULL rollback | Saved candidate/rollback image identity checks; isolated native FULL ownership/topology/control/audit/counter/pilot-pointer retention over restart/rollback; obsolete image refusal; clear recovery compatibility report | Baseline native image `bccda47` built/saved/inspected on Linux from committed `f577c68`; distinct V16 candidate `f3dba0b` is now built/saved/inspected from `c42aa9e`. Actual candidate/restart/rollback/return native FULL pair passed in 176.70 seconds on Linux, with authenticated handoff/pause, four identical state-file hashes, complete retained topology/attachment/source-native History/outbox/counters/reading pointer and HTTPS/selected XLSX checks. All twelve required checks and six refusal probes passed; actual image/archive identities and cleanup were independently revalidated. Evidence: [native FULL record](native-full-rollback-2026-10-06.md). Synthetic technical compatibility does not approve source activation |
| Failure/load | Controlled source/database failures, five-minute detection and recovery; complex multiple/hidden/excluded topology; UUTE queries and concurrent exports at 25 users/twice measured source; supported reading-period limits explicitly verified | Open; device/address/node simple-distribution benchmark exists. Independent host app/database process failure detection/recovery now has actual Linux evidence (1.04/180.48-second detection and 3.71/33.15-second recovery bounds); source-specific failures and representative load completion remain open. The offline [bounded pilot capture and failure rehearsal](bounded-pilot-capture-2026-10-07.md) now closes a total source-capture wait gap: the actual sixty-second limit, ignored-cancellation/late-result fence, real PostgreSQL/host-parser failure and new-capture recovery, registry/history publication rollback and actual JDBC loopback transport refusals are locally verified. Real Linux source/driver/image/cadence evidence remains pending. The [representative drill](representative-load-2026-10-06.md) now uses twice the current measured source volume, adverse multiple/hidden/excluded topology and 25 actual TLS accounts. It reproduced connection starvation on the deployed image; committed regression fixes remove it. The next saved image completed 2,500 reconciled requests but failed UUTE p95 (2,090.01 ms) and inventory export deadline. Progress-write/join fixes pass a 340-backend full gate. Saved Linux image `ea932fd` now passes all ten p95 targets over 2,500 reconciled requests, including UUTE detail at 1,890.17 ms, with zero connection timeouts and independently verified cleanup/healthy unchanged production. Inventory generation still fails its original 60-second deadline; all-fifty workbook completion remains open. An independently audited diagnostic trace identifies first-job POI schema initialization while progress remains zero for over thirty seconds. Startup initialization is committed in `7eb0467` and passes the complete 340-backend gate, but its Linux build/load is pending: SSH became unavailable during source/evidence upload. Partial uploads must be hash-verified before resuming. Seven-day success and explicit longer-period refusals are verified. The offline [V17 reading capacity](thirty-one-day-readings-2026-10-07.md) now implements thirty-one-day capture/storage with actual synthetic PostgreSQL/HTTP/export/migration checks and a month-sized representative harness. Actual Linux thirty-one-day success, saved-image upgrade/rollback compatibility, all-fifty workbook completion and reviewed source period remain open |
| Broader monitoring | Bounded HTTP/JVM/job aggregate telemetry and history, operational dashboard; durable alert retry/deduplication and simulated destination delivery; privacy/security/failure tests; real destination remains external | Local implementation passed full gate `20261005T204014Z-bigwork-verify-4942dbf9ffc4` (331 backend, zero skips; 119 frontend; 14 Chromium), including independent scheduler execution during blocked work, retained-history integrity and process-restart HTTP errors. Linux V16 isolated migration/restarts/database-artifact recovery and stale-queue transition/receipt retention passed in 414.13 seconds (`v16-upgrade.json` on Linux). V16 is now DEPLOYED_VERIFIED on homeserver-ts; production telemetry/HTTPS/static checks and exact recovery of the new encrypted backup passed in 393.74 seconds with restart/history/receipt retention. Host aggregate/history/alert integration is now TOOLS_DEPLOYED_VERIFIED: fourteen Linux checks/twenty-six real CLI commands passed in 289.28 seconds, including actual database pause, application stop/restart, stale-sample detection, preserved incidents, backup deferral and deduplicated recovery. All source/log/history/resource/image checks passed independent audit. Production minute collection and monitor are OK on unchanged V16; final gate `20261006T004434Z-bigwork-verify-6464d6b7ef87` passes 331 backend (zero skips), 119 frontend, 14 Chromium, 146 discovery and 114 operations, MATCH. This closes currently actionable monitoring integration/process-failure work; representative source/load evidence belongs to the failure/load row and real recipients remain external. See [host evidence](host-operational-monitoring-2026-10-06.md) |
| Recovery tooling/docs | Reproducible Linux bootstrap/recovery bundle and checks, certificate/configuration/role/service recovery, measured isolated bootstrap/recovery, operator procedures; clean replacement-host exercise remains external | Exact backup recovery and explicitly pinned candidate upgrade have separate source/image validation/report scopes; owned-process termination waits for cleanup. Final gate `20261005T211236Z-bigwork-verify-46dd2023ca4e` passed 331 backend (zero skips) and 73 operations checks. Linux same-host PILOT baseline upgrade `017ae67` → `bccda47` passed in 228.54 seconds with three artifacts and verified cleanup. V16 candidate `f3dba0b` migrated V14→V16 and passed queued restart, immutable retry, two reconciled workbooks and actual database/artifact recovery in 414.13 seconds, with cleanup verified and production unchanged. Recovery tools `57d89c9` passed full gate `20261005T220013Z-bigwork-verify-d8404de705a4` (331 backend, zero skips; 86 operations). Production V16/new-backup exact recovery passed in 393.74 seconds after a fresh predeployment backup/exact restore (212.38 seconds), with resource/plaintext cleanup and final monitor OK. Offline [recovery content preflight](recovery-preflight-2026-10-06.md) is now committed in `0e1effa`: complete manifest/file reconciliation, bounded private extraction, preserved original dump age, separate database credentials and retained HTTPS CA/key/chain checks run before Docker. Expired intermediate material is classified for renewal against a still-valid retained root; expired roots/future certificates/key mismatches are refused. Twenty-three synthetic tests pass, including plaintext cleanup and refusal before Docker; the full gate passes 340 backend (zero skips), 162 operations and all other suites, source MATCH. The actual source CLI packages and independently validates 493 tested members. Standalone [Linux recovery bundle](recovery-bundle-2026-10-07.md) packaging/verification/archived-source exercise is now implemented in `fd0a430`: encrypted backup and tested tools, tag-free exact application/pinned dependency image archives, architecture-bound age executable, external identity, private manifests/permissions, crypto/host/Docker preflight and failed-exercise plaintext cleanup. Default restore dependencies are pinned and automatic image pulls are refused. Twenty-five synthetic bundle cases pass; full gate `20261006T211346Z-bigwork-verify-80b95ae9f994` passes 340 backend (zero skips), 187 operations and all other suites, source MATCH. The actual source CLI prepares and independently validates all 498 tested members. Local [replacement-host installation tooling](recovery-install-2026-10-07.md) is now committed in `d07299c`: private prepare/apply plans, source-disabled configuration, tested roles, explicit image UID 10001, original HTTPS CA binding, service health/backup checks and preserved managed schedules with failure cleanup. Twenty-three new synthetic installation/job/host guards pass; final full gate `20261006T214508Z-bigwork-verify-dc447ef2da1f` passes 340 backend (zero skips), 210 operations and all other suites, source MATCH. The actual source CLI packages and independently validates all 502 tested members. Actual Linux bundle packaging/exercise/CA renewal, installation integration, measured bootstrap and the external replacement-host exercise remain open while the server is unavailable; see [image/recovery contract](restore-image-validation-2026-10-05.md) |
| Durable inventory exports | Queued bounded snapshot XLSX; requester permissions and immutable selection/filter/snapshot binding; cancellation/retry/retention/download and UI; backend/browser/load/recovery checks; reference workbook parity remains external | Implemented locally: frozen bounded queue, worker/token fencing, same-snapshot retry/expiry, verified downloads and UI passed full gate `20261005T194225Z-bigwork-verify-54cb27ef930a` (315 backend, zero skips; 115 frontend; 13 Chromium). Fifteen export PostgreSQL cases include 25 simultaneous admission clients, global/per-user/worker limits and failure/permission boundaries. Linux isolated queued/cancelled/retried/completed export restart and database/artifact recovery passed with two reconciled workbooks; frozen retry excluded a registry change and the restored pending request generated successfully. V16 is deployed and its new production backup passed exact recovery, including queued/retried/cancelled/completed export restart and actual database/artifact recovery. Representative concurrent workbook/load evidence remains open: the actual 25-inventory/25-reading admission and worker restart passed, but the first completed interactive run exposed an inventory generation deadline failure. Linux all-fifty workbook reconciliation is not yet proven. The [load record](representative-load-2026-10-06.md) retains independent failure/cleanup evidence and the committed follow-up fixes. See [export contract](durable-inventory-exports-2026-10-05.md) |
| CI/release automation | Required full-gate workflow and retained success/failure evidence; reproducible release/source/image manifests, deployment preflight and rollback enforcement; lint/test release tools; hosted runs/branch protection require Git remote/admin access | Partial; workflow now retains success/failure evidence for 14 days; native release guards added. Reusable [source preparation](release-source-2026-10-06.md) is now implemented and full-gate verified: source `d6d2cc0` passes 340 backend (zero skips), 119 frontend, 14 Chromium, 146 discovery, 127 operations and six verification checks, MATCH. The actual CLI packages all 487 committed members and three frontend hashes, refusing incomplete/changed gates, differing/uncommitted source, links and overwrites. Reusable [Linux build/save/inspection](release-build-2026-10-06.md) implementation is now committed in `4d29602` and passes full gate `20261006T203615Z-bigwork-verify-7a0ed55f8117` (340 backend, zero skips; 139 operations; all other suites and source MATCH). Twelve synthetic Git/JAR/command tests cover independent source binding, complete packaged assets/configuration, runtime identity, locking and failed-inspection cleanup. The actual CLI packages and independently validates all 490 tested source members. Reusable [retained release preflight](release-preflight-2026-10-07.md) is now implemented in `056da22`: independent candidate/fallback Git/gate/archive/JAR binding, healthy current runtime/environment matching, preserved target configuration, both native owner/permit guards and private changed-input refusal records. Nineteen new preflight cases pass; full gate `20261006T220642Z-bigwork-verify-050ab43bdac4` passes 340 backend (zero skips), 231 operations and all other suites, source MATCH. The actual CLI packages and independently validates all 505 tested members. Real synthetic Compose rendering also exposed and fixed maintenance-profile omission; cached public-image metadata confirms corrected pinned/loaded-ID isolation guards with never-started containers and complete cleanup. The preflight status is input verification only. Actual Linux build/integration, general deployment/rollback execution with fresh backup/upgrade/fallback evidence and hosted CI remain open. The owner has said production will be unavailable for some time; work continues locally without SSH attempts. Repository has no remote |

Existing owner-review gates remain in the readiness plan. Live wider ingestion
stays disabled until the required independent decisions and technical evidence
exist. No excluded later-phase module is part of this execution goal.

Offline continuation on 7 October implements the next CI/release prerequisite:
the [general isolated rollback drill](release-rollback-2026-10-07.md) verifies
quiescent database/artifact retention and active durable export/monitoring work
over candidate restart, fallback and candidate return. The encrypted wrapper
binds fresh retained evidence to the recovery point and requires successful
resource cleanup before reporting restore success. Repeatable synthetic probes
and actual public-PostgreSQL SQL/shell helper checks are local engineering
evidence only. Application image execution, production deployment/rollback,
the warmup build/load re-run and all other open deliverables above remain open.

This increment is committed as `b1d6b04` and passes full gate
`20261006T223640Z-bigwork-verify-ebbae69375a0`: 340 backend tests (zero skips),
119 frontend, 14 Chromium, 146 discovery, 254 operations and all other checks,
source MATCH. The actual source CLI and independent validator bind all 509 tested
members, three frontend hashes and eighteen current recovery tools. Real
synthetic SQL/shell checks also refuse frozen-input/checksum changes, duplicate
loss, oversized input and links, with independent byte/resource cleanup checks.
The full execution objective remains active; this closes local rollback-drill
engineering, not its Linux application execution or any other open row.

The next offline increment connects those prerequisites through
[verified release preparation](release-preparation-2026-10-07.md): owned new
encrypted points, an explicit selected-point candidate/fallback round trip,
another fresh exact restore, versioned migration contract comparison, final
unchanged-runtime/native/configuration checks and an expiring reusable prepared
gate. Preparation performs no production migration/image switch. Backup
termination now allows the existing application recovery cleanup to finish.
Actual Linux preparation and the deployment runner/integration remain open,
alongside every other open deliverable in the table.

Preparation implementation `c06afc4` passes final full gate
`20261006T230337Z-bigwork-verify-5211cd752d4c`: 340 backend tests (zero skips),
119 frontend, 14 Chromium, 146 discovery, 277 operations, three security and six
verification checks, source MATCH. Independent complete-workspace and actual
source-package validation reconcile 514 tested members, three frontend hashes
and nineteen current recovery tools. Real public-PostgreSQL migration metadata
checks cover execution-field exclusion, changed checksums, failed migrations and
history bounds; independent report-shape refusals and resource cleanup pass.
This closes the local preparation implementation increment. Actual Linux
application preparation, production deployment/rollback execution and every
other outstanding row remain required; the full goal stays active.

The next offline increment implements [release application](release-application-2026-10-07.md):
revalidated expiring preparation, current trust binding to both recovery points,
owned migrator cleanup and exact tested schema comparison, persistent immutable
Compose configuration shared by operational tools, complete served frontend/HTTPS
checks, unchanged source/native/storage guards and verified saved-image fallback.
Failures with unknown schema or incomplete cleanup/guards retain stopped recovery
state. Local engineering does not prove Linux saved-image integration or a
production deployment; those and every other outstanding row remain open.

Release application source `ef5ab58` passes final full gate
`20261007T085626Z-bigwork-verify-a013db95d047`: 340 backend tests (zero skips),
119 frontend, 14 Chromium, 146 discovery, 302 operations and all remaining checks,
source MATCH. The actual source CLI and independent Git/gate/archive validator
reconcile 519 tested members, three frontend hashes and twenty recovery tools.
Actual synthetic public-Caddy HTTPS and Compose rendering verify served bytes,
trust/name/asset refusals, exact target graphs and preserved source flags, with
independent helper-byte/resource cleanup checks. Twenty-one application/guard
tests include strict stopped recovery after failed/interrupted migrations and
verified fallback after a successful tested migration. The migration failure
audit was corrected before this final gate. This closes local runner engineering;
actual Linux saved-image integration, production execution, the other open rows
and external owner/host/remote dependencies remain required. The full execution
objective stays active and no production connection was attempted.


The next offline increment implements [thirty-one-day reading capacity](thirty-one-day-readings-2026-10-07.md):
configuration-sized capture bounds, independent malformed-row publication guards,
a preserving V17 period migration and complete synthetic PostgreSQL/HTTP/cursor/
CSV/XLSX checks. Twenty-five focused tests pass without skips, including 744 hourly
positions for each of three devices, six reconciled artifacts, concurrent reads,
failed-refresh retention and V16-to-V17 preservation. The Linux representative
harness defaults to thirty-one days, retains explicit historical seven-day mode
and preserves all original volume/accounts/workbooks/deadlines/latency targets.
Actual Linux image/upgrade/rollback/load execution and every other open row remain
required. This is local engineering correctness evidence, with no production
contact or live source-period expansion; the full objective remains active.


Thirty-one-day implementation `017eb6e` passes final full gate
`20261007T092702Z-bigwork-verify-d51cae60c597`: 351 backend tests (zero skips),
306 operations, 119 frontend, 14 Chromium, 146 discovery, three security and six
verification checks, source MATCH. The V17 inventory health/collector regression
also passes on actual synthetic PostgreSQL. Independent complete-source comparison
and the terminal actual source CLI/Git/gate/archive validator reconcile 523 tested
members, three frontend hashes and twenty recovery tools. Evidence and archive
hashes are retained in the [reading-capacity record](thirty-one-day-readings-2026-10-07.md).
This closes the local bounded-capacity engineering increment; actual Linux image,
upgrade/rollback, month-sized performance/workbook completion, source-period review
and every other outstanding deliverable remain open. The full objective stays
active, and production was not contacted.


The next offline increment adds [bounded pilot capture](bounded-pilot-capture-2026-10-07.md)
where repeated bounded statements previously lacked an overall source wait limit.
One source worker retains admission until physical return, discarded late results
cannot publish, and source exceptions are sanitized. Thirty-three focused checks
pass, including the real sixty-second default (60,017 ms observed), prior snapshot
retention and fresh-capture recovery (144 ms), actual PostgreSQL/host SQL/parser
and Microsoft JDBC loopback faults. The monitor now accepts PostgreSQL's short
fractional timestamps without changing time or stale thresholds. The final full
gate includes stronger changed-registry/history/outbox publication rollback.
Actual Linux saved-image/source/cadence failure evidence and all other outstanding
rows remain required; the full objective stays active with production unavailable.


Bounded pilot capture source `38f7a98` passes final full gate
`20261007T103216Z-bigwork-verify-f6ca3c642b24`: 364 backend tests (zero skips),
307 operations, 119 frontend, 14 Chromium, 146 discovery, three security and six
verification checks, source MATCH. The actual default-deadline/monitor rehearsal
in the final gate measures 60,011 ms timeout and 151 ms fresh-capture recovery;
changed registry/History/outbox/reading publication rollback also passes. Complete
workspace comparison and the terminal actual source CLI/independent Git/gate/archive
validator match 528 tested members, three frontend hashes and twenty recovery
tools. Synthetic resources are independently confirmed absent. This closes local
bounded-capture engineering, with the exact scopes/hashes in the
[failure record](bounded-pilot-capture-2026-10-07.md). Actual Linux saved-image,
source/driver/cadence recovery and every other open deliverable remain required;
the full objective stays active while the server is unavailable.


The next offline increment strengthens [source-bound runtime package inspection](runtime-package-contract-2026-10-07.md).
The former fixed V16/two-class check could miss V17 or other packaged runtime
resources/classes. Build and preflight now reconcile every runtime resource hash
and top-level source class against that individual candidate/fallback's validated
Git/gate/archive map. The ordinary gate also inspects its actual compiled backend
JAR before browser startup, with explicit backend-only frontend scope. Synthetic
Git/JAR cases cover drift/omission/addition and independent legacy membership.
Actual Linux build/image/release/recovery/load execution and every other open row
remain required; the full objective is active and production is not contacted.


Runtime package implementation `057d4ee` passes final full gate
`20261007T105154Z-bigwork-verify-b24f6c709261`: 364 backend tests (zero skips),
314 operations, 119 frontend, 14 Chromium, 146 discovery, three security and eight
verification checks, source MATCH. Its actual backend-only JAR reconciles all
26 runtime resource hashes and 128 top-level source classes. The terminal actual
source CLI and independent validator bind all 531 tested members, three frontend
hashes and twenty recovery tools; owned gate resources are independently absent.
The [package evidence](runtime-package-contract-2026-10-07.md) retains exact scopes
and archive/JAR hashes. This closes local package-contract engineering; actual
Linux image/release/recovery/load execution and every other outstanding ledger
row remain required. The full objective stays active without production contact.


The [offline month-sized export rehearsal](offline-export-workload-2026-10-07.md)
now passes against the freshly source-compiled JAR and synthetic PostgreSQL/TLS:
25 distinct accounts, 2,500 reconciled requests, all ten unchanged p95 targets,
25 inventory and 25 reading workbooks, 112,350 inventory and 18,600 reading rows.
Independent archive/cell/hash/timing/source/process/resource audit passes. Both
export types overlap interactive requests; the maximum inventory processing time
is 2.292106 seconds under the original sixty-second limit. Application code is
unchanged from the 364-backend full gate; all 531 current source hashes stay fixed.
This closes the local fifty-workbook rehearsal only. The Mac/source-JAR/native-TLS
scope does not prove Linux saved-image/Caddy/container performance, real-source
compatibility or any other remaining requirement. All Linux and external rows
remain open while the server is unavailable; the full objective stays active.


The [offline synthetic CA renewal](offline-ca-renewal-2026-10-07.md) now passes
actual private preflight extraction followed by the pinned public Caddy process:
an expired intermediate renews under the unchanged valid root, original-root
trusted HTTPS works before/after restart, and wrong-hostname/valid foreign-root
probes refuse. An independent public-certificate-chain/log/source/resource audit
passes; all owned resources and private generated keys are removed. This closes
the local public-proxy renewal prerequisite only. Actual retained-material Linux
bundle/restore/install/release integration, application/full-host timing, browser
trust and every other remaining requirement stay open. Application code is
unchanged from the latest full gate; production was not contacted and the complete
objective remains active.


The [complete offline audit and Linux resume order](offline-readiness-audit-2026-10-07.md)
now reconcile all seven ledger deliverables, all current non-document code against
verified commit `057d4ee`, the actual 531-file/three-static/twenty-tool source package,
all 364 zero-skip backend XML results and complete stage logs, retained fifty-workbook
and public-chain evidence, and owned-resource absence. No further local implementation
gap was identified under current constraints. The result is `AUDITED_NOT_COMPLETE`:
actual Linux current-image/load/source/release/recovery integration and explicit
owner/reference/recipient/host/remote requirements remain missing. The pinned
package and concrete resume order are recorded without contacting production;
the full objective remains active, and excluded later-phase modules stay excluded.


## Linux execution completed within approved engineering scope — 3 November 2026

The server is available again. The [current execution record](linux-readiness-resume-2026-11-03.md)
supersedes the earlier server-unavailable assumptions. Tested source `f394ced`
(364 backend tests, zero skips; 318 operations checks; all remaining full-gate
stages and source MATCH) is deployed as image `02bad1b`, schema V17.
Current Linux load passes 25 accounts, 2,500 requests and all fifty complete
month-sized workbooks under the original targets/deadlines. Current-image FULL
rollback, actual SQL/cron detection/recovery, broader host failure monitoring,
selected-point migration/fallback/return, fresh exact recovery and archived-source
bundle bootstrap all pass with independent source/hash/resource audits.
The actual V17 recovery-bundle exercise took 423.79 seconds. Live collector and
backup-hash monitoring are OK without failures/deferrals. Source/native/storage
and the existing seven-day/168-row pilot guards remain preserved; FULL owners=0.

Two actual tooling defects were fixed and full-gate verified: isolated CLI
project binding and short-vs-full Docker IDs. A task-local checksum-verified
Compose 2.39.4 supplies the migration command capability missing from system
Compose 2.26. Failed attempts, verified V16 recovery and original artifacts are
retained; no gate was weakened. All real images/backups/keys/certificates/captures
and workbook evidence remain on Linux. The Mac preview remains healthy.

Remaining evidence is external or approval-bound: current scope/date/business
mapping and ownership/legacy-retirement decisions; reviewed wider source/channel
and distribution reconciliation; actual alert recipient delivery/escalation;
reference-workbook/report parity; hosted CI/required branch protection; and clean
replacement-host/reboot/browser-trust/support acceptance. A fresh deployed-image
review packet is ready on Linux with a deferred template. Later-phase issue,
additional-module notification, Sheets-conflict and fixture report-orchestration
work remains excluded. Departmental readiness and full-plan acceptance are not
claimed.
