# Project readiness and completion plan

Current assessment: 29 September 2026. Historical assessments and implementation
records remain in Git and the [deployment record](../deploy/homeserver.md).
The [delivery plan](07-delivery-and-verification.md) defines acceptance; this
summary does not substitute for owner or technical approval.

## Current position

The application supports a supervised, manually refreshed, read-only SPT940 pilot.
It is not yet ready to replace department-wide Vzljot, workbook or reporting
workflows. Phase 0 is open and Phase 1 is partial.

The live pilot covers Equip 413, 10–17 June 2026 Moscow (end exclusive): 168 hourly
rows and 336 t1/t2 values matched direct SQL, the paginated API and CSV. This is
historical data. Vendor quality remains UNKNOWN, business UUTE bindings are not
inferred, and wider channel/time/report semantics still need review.

## Screenshot priorities and remaining work

| Priority | Current evidence | Remaining completion criteria |
| --- | --- | --- |
| 1 — Deployment and recovery | Separate PostgreSQL runtime/migration roles; committed source; pinned image bases and saved Linux releases; daily encrypted Linux backups with seven-copy/seven-day/2 GiB retention; isolated DB/artifact/application recovery; export-storage readiness check | Authenticated workflow/trusted-HTTPS disaster exercise, durable operational alerting, measured recovery targets and hosted CI/branch protection. The user explicitly replaced off-server backups with Linux-only storage; off-server protection is not claimed. |
| 2 — Current discovery and business mapping | SQL Server 2012 rowset collectors, private separate-account credential support, complete-file metadata bundle generation, offline validation/drift comparison; existing pilot-account capture remains partial | User reports discovery account setup completed. Save its password privately on Linux, verify the login, capture/validate full current metadata and identities, then refresh UUTE reviews and obtain channel/time/quality decisions. |
| 3 — Read-only foundation | Registries, saved views, selection/sorting, detail inspectors, pilot charts/table and durable CSV exports | Full scoped inventory polling and external-change history; supported device families; XLSX/inventory exports; complete workspaces and integration metrics. |
| 4 — Accept Phase 1 | Narrow pilot numerical/browser/restart/failure checks passed | Full scoped source reconciliation and performance at twice the measured dataset and 25 users; all Phase 1 exit criteria and owner acceptance. |
| 5 — Operational workflows | Database scaffolding and selected audit producers | Shared history/outbox boundaries, profiles/dictionaries, issue lifecycle, comments, assignments and full timeline. |
| 6 — Google Sheets coexistence | Historical reconciliation/field-map/review tooling | Reviewed current import, identity protection, event processing/projection, conflict resolution and no-loop recovery tests. |
| 7 — Guarded device changes | Source writes remain disabled | Preview, concurrency/idempotency, reauthentication, verification/recovery and safe reassignment tested against a restored source database. |
| 8 — Reporting and handover | Export job infrastructure and offline report-comparison tools | TGK01 profiles/schedules/bulk utilities, two reporting cycles of parity, monitoring/manuals/support ownership and departmental UAT. |

## Current-source collection handoff

The old pilot login cannot collect all identities/channel catalogues and lacks
full metadata visibility. The 28 September capture contains 96 visible column
rows and explicit permission failures, not a complete schema fingerprint.
[Evidence and limitations](discovery/current-source-2026-09-28.md) remain valid
until a new capture succeeds.

The user has reported completing `discovery-setup.sql` in SSMS. To use that
separate login without changing the application account, run:

```sh
ssh -t homeserver-ts 'cd ~/vzljot-operations && python3 tools/discovery/configure_discovery.py'
```

The password is entered at hidden prompts and saved mode 0600 on Linux. It must
not be sent in chat. See the [collector runbook](../tools/discovery/dba/README.md)
for capture and intake commands. Current evidence stays on Linux. Failed queries
remain explicit; a metadata-only bundle never claims archive sample coverage,
transactional snapshot consistency, application-account review or business approval.

## Unchanged acceptance constraints

The historical workbook packet has 408 content rows (182 provisional matches,
226 unresolved) and 652 exclusions. These describe older inputs. Current source
identities must be reconciled and review packets regenerated before accepting
business bindings. Multiple attachments remain explicit.

Initial supported report families extend beyond SPT940. Do not extrapolate the
pilot's temperature coverage or raw timestamp interpretation to other families.
Numerical golden outputs, exact input periods/configuration and deployed generator
provenance remain required. Two reporting cycles impose a calendar dependency.

Engineering can continue against reviewed/synthetic fixtures while external
credentials and decisions are supplied. Configuration flags, successful deployment,
a complete set of capture files or passing synthetic tests do not approve a live
capability or close a delivery phase.

## Verification and operations

The 29 September full gate passed 102 backend tests with zero skipped database
suites, frontend lint/tests/build, contract comparison, discovery/operations tests
and Chromium checks. Added storage checks cover concurrent probes, low-space and
invalid/symlinked directories, readiness 503 on a real filesystem failure,
independent liveness and recovery without revealing filesystem details publicly.

The 03:30 Moscow Linux backup ran successfully on 29 September. It retained three
archives totaling about 167 KiB before the deployment backup. Mac backup storage,
keys, hourly tasks and recovery images remain removed. Current backup policy and
restore procedures are in the [hardening runbook](../deploy/HARDENING.md).
