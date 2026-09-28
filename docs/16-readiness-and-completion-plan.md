# Project readiness and completion plan

Assessment: 28 September 2026. This is the current assessment; the
[23 September assessment](14-implementation-gap-assessment.md) remains historical.
The [delivery plan](07-delivery-and-verification.md) defines phase acceptance;
this assessment neither changes scope nor supplies owner approval.

## Verdict and evidence

Ready for a supervised, manually refreshed, read-only SPT940 pilot. Not ready
for department-wide operational use or replacement of the workbook, Vzljot
workflows or report generator. Phase 0 remains open; Phase 1 is partial.
Deployment success is not product completion. A percentage would be misleading
without estimates for the remaining deliverables and acceptance work.

Reviewed source packages, migrations, API/UI, deployment configuration, the
Phase 0 decision register and retained verification evidence. Read-only server
checks confirmed healthy app/PostgreSQL containers, one pilot snapshot with
168 readings and a successful latest capture with no recorded error. No source
records, permissions or runtime configuration were changed for this assessment.
The full automated suite was not rerun for this documentation-only review.

Retained verification: 97 backend tests (zero failures/errors/skips), 67 frontend
tests, discovery/contract/lint/build checks and three automated browser tests.
The later live acceptance independently reconciled 168 timestamps and 336 t1/t2
values between SQL, paginated API and CSV; exercised browser charts/table/export,
repeat capture, restart persistence and connector-disable/recovery. See
[deployment evidence](../deploy/homeserver.md) and the private ignored
`artifacts/deployment/pilot-live/ACCEPTANCE.md`.

Live scope: Equip 413, Ивановская 34, СПТ940 serial 2161; 10 June 00:00 through
17 June 00:00 Moscow, end exclusive. This is historical data. UNKNOWN quality,
raw SourceTime interpretation and manually refreshed snapshots remain deliberate
limitations. SPT940 is not proof of the initial report-compatible families listed
in product §5.4 (СПТ941.11, СПТ943 variants, СПТ944, ВКТ-7 and ТВ7).

## Readiness by delivery phase

| Phase | Current position | Evidence still required to finish |
| --- | --- | --- |
| 0 — discovery/safety | Substantial historical discovery plus narrow current-source pilot; not accepted | Current full schema/capabilities, reviewed UUTE bindings/field ownership/wireframes, approved reading semantics, permission design, current reference/report evidence and named approvals |
| 1 — read-only foundation | Authentication, local inventory/search/views, pilot readings, chart/table, durable CSV and health UI work | Full scoped inventory reconciliation, automatic refresh/external diffs, supported reading families, required exports, completed workspaces and measured performance |
| 2 — workflow/Sheets | Offline field maps/reconciliation and database scaffolding | Operational profiles/dictionaries, issue lifecycle, history UI, reviewed baseline import, Apps Script/event processing/projection/conflict handling |
| 3 — guarded Vzljot edits | Writes remain disabled; implementation absent | Preview/commands, concurrency/idempotency, reauthentication consumption, verification/recovery, safe reassignment, kill switches and restored-fixture acceptance |
| 4 — reports/utilities | CSV job infrastructure and offline comparison tools | TGK01 engine/profiles/schedules/ZIP manifests, XLSX compatibility, bulk verification and two full reporting cycles of old/new parity |
| 5 — handover | Linux deployment, TLS, persistence and limited runbooks/tests | Hardened runtime roles, automated off-VM backup and isolated restore, alerts, failure exercises, manuals, department UAT and support ownership |

## Priority findings

1. **Application PostgreSQL role is a superuser.** Fresh `pg_roles` inspection
   returned `rolsuper`, `rolcreaterole` and `rolcreatedb` true for `vzljot_app`.
   Compose uses it for the runtime datasource; Flyway shares that datasource.
   This fails security §5.2 and means the audit trigger is not a sufficient
   privilege boundary. It is separate from the restricted Windows read login.
   Introduce migration/runtime/backup/monitoring roles and verify denied audit
   update/delete/truncate/DDL under the actual runtime credentials before wider use.
2. **No committed source baseline.** `main` has no commits and the project files
   remain untracked. A CI workflow now exists, but a successful hosted CI run is
   not established. Review secret/data exclusions, commit the reproducible source
   baseline, use immutable releases and retain source-to-image provenance.
3. **Discovery tooling does not match SQL Server 2012.** The pilot is compatible,
   but `tools/discovery/dba/{environment,identity,schema,permissions,channels}.sql`
   still use `FOR JSON`/`JSON_QUERY`. Adapt the collector to ordinary result sets
   and serialize outside SQL; preserve allowlists, bounds, manifests and validators.
   Do not run the existing handoff package unchanged on production or grant broad
   table reads to work around missing discovery visibility.
4. **Current business identities are not approved.** The older workbook packet
   has 408 content rows: 182 provisional matches and 226 unresolved; 652 additional
   rows are exclusions. These counts describe historical inputs. Reconcile current
   source identities first and regenerate review packets when input hashes change.
   Device import must not silently invent a Node-to-UUTE binding.
5. **Shared history/workflow services are absent.** `history`, `operations`,
   `issues`, `sheetbridge` and `devicechanges` remain package placeholders.
   Audit/outbox tables and some event producers exist, but no full timeline,
   external diff processor or outbox dispatcher exists. Build these boundaries
   before adding operational edits or automatic source history.
6. **Recovery evidence is incomplete.** The pre-pilot dump has a validated
   catalogue, not a full application restore drill. The earlier isolated Vzljot
   restore is useful historical evidence, not an application disaster-recovery test.
   Daily encrypted off-VM backups, retention and measured restore targets are not
   evidenced by the current deployment. Readiness checks DB/process, not artifact
   storage writability. Add storage checks, monitoring and failure exercises.
7. **Pilot limits must not become the full architecture.** Capture is limited to
   1–3 devices, seven days and t1/t2; source queries are serialized and snapshots
   retained without lifetime retention. Implement bounded live reading adapters,
   separate interactive/reporting capacity and retention appropriate to the design;
   do not expand by copying the complete vendor readings archive into PostgreSQL.

## Ordered completion plan

Engineering can continue against reviewed fixtures while evidence collection and
business decisions proceed. Scope-specific approval is required before enabling
new external capabilities; this is not a reason to stop unblocked implementation.

| Order | Work and proposed responsibility | Completion evidence / dependency |
| --- | --- | --- |
| 1 | Platform/backend: split PostgreSQL roles, finish production startup/storage checks, establish versioned release/CI, automate backup and isolated restore | Runtime cannot alter audit/schema; existing auth/pilot/export tests pass under real runtime privileges; restored users/data/artifact hashes verified; RPO 24h/RTO 4h measured |
| 2, alongside 1 | Integration/DBA: SQL 2012 collector, current schema/capability/permission evidence and drift report | Validated current bundle with visibility/consistency limitations; column-safe reads; no vendor writes; current evidence linked to Phase 0 register |
| 3, alongside 1–2 | Product/operations/report owner: UUTE review, field ownership/wireframes, channel/unit/time decisions, deployed generator provenance and golden inputs/outputs | Resolve or explicitly disposition every scoped row; preserve unapproved rows; name technical/product approvers; close D01–D09 and record D10 only when justified |
| 4 | Backend: History public service, transactional event/outbox writes, idempotent dispatcher, service authorization and account administration | Atomicity/retry tests; create/reset/disable/roles/session revocation audited; source-address throttling/common-password policy; module boundaries enforced |
| 5 | Integration/backend: full scoped inventory snapshot ingestion and external diff/attachment history | Source counts/relationships reconcile; zero/one/multiple attachments remain explicit; desktop changes visible within five minutes with observation interval and honest actor attribution |
| 6 | Backend/frontend: version-selected readings for supported families; reading/device/inventory XLSX and CSV; complete read-only workspaces/job UI | Raw/normalized timestamp rules approved; null/zero/gap/boundary cases reconcile; unknown mappings fail explicitly; large exports do not block browsing |
| 7 | QA/operations: accept Phase 1 | Twice measured dataset and 25 users: inventory/detail p95 ≤2s, 31-day readings p95 ≤5s; Russian UI/accessibility review; all Phase 1 exit criteria linked to approval |
| 8 | Backend/frontend/operations: profiles, dictionaries, issue state machine/comments/assignments, UUTE tabs and full history | Version conflicts and permissions enforced; required reasons; lifecycle scenario G and operational parts of A pass; domain/event/outbox writes atomic |
| 9 | Integration/workbook owner: reviewed import and Sheet coexistence | Copied workbook → dry-run → approved import with writes off → shadow projection → pilot; normal edits ≤2min; stale edits conflict; no recursion; duplicate/missed events recover |
| 10 | Backend/DBA: guarded device changes, then bulk verification | Restored-fixture tests first; preview/concurrency/idempotency/reauthentication/verification/recovery pass; reassignment preserves dependent schemes; unknown schema disables writes |
| 11 | Reporting owner/backend: TGK01 profiles/runs/schedules/ZIP and compatibility utilities | Every present supported combination covered; per-device failure isolation; exact reference formatting; two complete production reporting cycles accepted before retirement |
| 12 | Platform/support/department owners: final handover | Remaining PostgreSQL/Google/artifact failures exercised; actionable alerts, backup rotation, manuals and support owners; UAT scenarios A–J accepted |

Steps 10 and 11 are not a strictly serial coding dependency: TGK01 development
can proceed after approved reading/report contracts and common job services.
Collect golden outputs now because the mandated two reporting cycles impose a
calendar dependency. Infrastructure hardening and runbooks continue throughout.

## Recommended next increment

Deliver **a reproducible, recoverable read-only foundation** before adding an
issue screen or enabling any vendor write:

1. Separate runtime and migration permissions, with regression checks on the
   actual limited runtime role; retain the working pilot through deployment.
2. Create and verify an application DB/artifact backup in an isolated restore,
   then establish scheduled off-VM backups and release provenance.
3. Make the current-source collector SQL 2012-compatible and produce a bounded
   validated evidence bundle. Feed the result into reviewed identities and the
   next inventory-ingestion/diff slice.

In parallel, the project owner reviews fresh UUTE packets and names the technical
approver; the reporting owner supplies deployed-generator provenance and goldens.
Backup destination/retention ownership and the supported first release portfolio
must be made concrete. Do not re-request data already established by the pilot.

## Documentation reconciliation

The September 23 assessment's synthetic-only readings, missing Linux deployment,
missing browser/CI and G01/G02 authentication findings are historical, superseded
by later evidence. General account hardening, audit privileges and full phase
acceptance remain open. The Phase 0 register's NOT_RECEIVED state should be
qualified with the new *limited pilot* evidence, without claiming full discovery
or accepting any decision automatically. Preserve historical input hashes and
approval records. This document is the current readiness summary.

## Execution update — 28 September 2026

Priority 1 has started. Production now uses separate PostgreSQL runtime and
migration logins; the application no longer holds a superuser credential.
Paired backup tooling, an isolated database/artifact restore drill and permission
boundary checks passed. All 168 pilot readings and three export artifacts were
recovered. Docker build bases, PostgreSQL and Caddy are pinned by digest, and
source baseline `94a42e7` and matching release recovery files are recorded. See the
[deployment record](../deploy/homeserver.md) and
[recovery runbook](../deploy/HARDENING.md) for evidence and limitations.

At the initial cutover, encrypted off-server transfer and application recovery
were still open; the follow-on execution below records their implementation.
Still open for priority 1: independent key escrow, long-term retention,
always-on alert routing and a full trusted-HTTPS/authenticated-workflow drill. Source builds are not claimed
to be byte-for-byte reproducible; exact saved image identity enables executable
recovery. Priorities 2–8 remain in the delivery order above. No business mappings,
reading semantics, Phase 1 acceptance or source-write capability were approved
by this infrastructure work.

### Follow-on execution

Automated encrypted off-server backups now run daily on Linux with hourly Mac
transfers. An actual encrypted Mac copy restored all 27 tables, 168 readings and
three artifacts; the saved release also booted successfully on an internal Docker
network. Source, bundle and saved image recovery files are held on both machines.
The initial destination depends on Mac availability. Independent key escrow,
long-term retention, trusted-HTTPS recovery and authenticated-workflow recovery
remain follow-up operations work; see the updated hardening runbook.

Priority 2's SQL Server 2012-compatible collector is implemented. It passed 86
unit/regression tests, and live metadata/permission queries succeeded. Current
visibility is partial, and identity/channel queries require additional reviewed
DBA access (error 229). See the current-source evidence record and proposed
separate discovery-account grants. Business UUTE review and channel/time approval
remain open; no acceptance gate has been bypassed.

### User-directed backup change — 28 September 2026, evening

The user requested removal of Mac backups and hourly transfers. Those files,
credentials and schedule were removed; backup/recovery storage now resides only
on Linux. Daily 03:30 Moscow backups retain at most seven copies/seven days and
2 GiB, with verified encryption, automatic staging cleanup and space checks.
A new encrypted server-local restore and application startup passed. The original
off-server completion criterion is no longer met under this chosen local-only
policy; do not describe it as off-server protection.

For the discovery-user prerequisite error, a complete `discovery-setup.sql`
SSMS script now creates the missing login/user and applies the reviewed column
list. Initial password entry and execution remain DBA actions. Current evidence
and business approval gaps are unchanged until collection succeeds under that
separate account.
