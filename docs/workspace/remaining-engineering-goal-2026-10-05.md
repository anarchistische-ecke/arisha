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
| Production inventory refresh/handoff | Default-off native registration; pinned permit, source/installation and image binding; authenticated permission-checked reauthentication; atomic handoff/pause/resume; bounded source calls, scheduling/backoff and commit-time fences; API contract and operator runbook; native-path PostgreSQL and profile/security tests | Native API/control/capture registration and 12 PostgreSQL/HTTP checks passed full gate `20261005T144328Z-bigwork-verify-2f7c03d6ef42` (298 backend, zero skips). Host-side permit/image/configuration guards have 15 passing unit checks and a Linux operator runbook; new captures bind the actual configured source identity. Linux end-to-end guard execution remains pending; deployed native registration remains disabled |
| FULL rollback | Saved candidate/rollback image identity checks; isolated native FULL ownership/topology/control/audit/counter/pilot-pointer retention over restart/rollback; obsolete image refusal; clear recovery compatibility report | Baseline native image `bccda47` built/saved/inspected on Linux from committed `f577c68`; requires a distinct next candidate and actual four-phase FULL pair drill. Guard requires actual image IDs/archive hashes and retained state-file bytes. Existing PILOT and synthetic diagnostics recovery do not prove FULL |
| Failure/load | Controlled source/database failures, five-minute detection and recovery; complex multiple/hidden/excluded topology; UUTE queries and concurrent exports at 25 users/twice measured source; supported reading-period limits explicitly verified | Open; device/address/node simple-distribution benchmark exists |
| Broader monitoring | Bounded HTTP/JVM/job aggregate telemetry and history, operational dashboard; durable alert retry/deduplication and simulated destination delivery; privacy/security/failure tests; real destination remains external | Local implementation passed full gate `20261005T204014Z-bigwork-verify-4942dbf9ffc4` (331 backend, zero skips; 119 frontend; 14 Chromium), including independent scheduler execution during blocked work, retained-history integrity and process-restart HTTP errors. Linux release/restart/recovery, host aggregate/history/alert integration and representative failure evidence remain open; see [monitoring contract](operational-monitoring-2026-10-05.md) |
| Recovery tooling/docs | Reproducible Linux bootstrap/recovery bundle and checks, certificate/configuration/role/service recovery, measured isolated bootstrap/recovery, operator procedures; clean replacement-host exercise remains external | Open; same-host encrypted app recovery exists |
| Durable inventory exports | Queued bounded snapshot XLSX; requester permissions and immutable selection/filter/snapshot binding; cancellation/retry/retention/download and UI; backend/browser/load/recovery checks; reference workbook parity remains external | Implemented locally: frozen bounded queue, worker/token fencing, same-snapshot retry/expiry, verified downloads and UI passed full gate `20261005T194225Z-bigwork-verify-54cb27ef930a` (315 backend, zero skips; 115 frontend; 13 Chromium). Fifteen export PostgreSQL cases include 25 simultaneous admission clients, global/per-user/worker limits and failure/permission boundaries. Linux deployment/restart/backup recovery and representative concurrent workbook/load evidence remain open; see [export contract](durable-inventory-exports-2026-10-05.md) |
| CI/release automation | Required full-gate workflow and retained success/failure evidence; reproducible release/source/image manifests, deployment preflight and rollback enforcement; lint/test release tools; hosted runs/branch protection require Git remote/admin access | Partial; workflow now retains success/failure evidence for 14 days; native release guards added. Reusable release manifests/build tooling still open; repository has no remote |

Existing owner-review gates remain in the readiness plan. Live wider ingestion
stays disabled until the required independent decisions and technical evidence
exist. No excluded later-phase module is part of this execution goal.
