# Design documentation index

## Purpose

The Vzljot Operations Platform is an internal web application for browsing
metering infrastructure, working with device readings, managing operational
issues, safely editing a limited set of Vzljot data, retaining change history,
and producing monthly reports.

This documentation is the decision-complete design baseline for the project.
When documents conflict, the order of precedence is:

1. [Product and scope](01-product-and-scope.md)
2. [System architecture](02-system-architecture.md)
3. [Domain and data model](03-domain-and-data-model.md)
4. The relevant subsystem contract
5. [Architecture decisions](08-architecture-decisions.md)

For facts about existing `VzljotSp` tables, columns, keys, triggers, and the
installed TGK01 procedure, the
[Vzljot MSSQL schema reference](09-vzljot-mssql-schema.md) is authoritative.
Product/domain documents remain authoritative for the new application model.

## Document set

| Document | Purpose |
| --- | --- |
| [Product and scope](01-product-and-scope.md) | Users, use cases, product boundaries, roles, and success criteria |
| [System architecture](02-system-architecture.md) | Runtime topology, module boundaries, data ownership, consistency, and failure behavior |
| [Domain and data model](03-domain-and-data-model.md) | Domain terminology, PostgreSQL conceptual schema, state machines, and history semantics |
| [Vzljot MSSQL schema reference](09-vzljot-mssql-schema.md) | Verified SQL Server objects, relationships, archive families, triggers, and TGK01 procedure behavior from the supplied DDL |
| [Integrations](04-integrations.md) | Vzljot/MSSQL, Google Sheets, report-generator parity, synchronization, and discovery gates |
| [API and user interface](05-api-and-ui.md) | REST conventions, resource contracts, concurrency, jobs, screens, and workflows |
| [Frontend module wireframes](10-frontend-wireframes.md) | Implementation-ready layouts and interaction contracts for every frontend module, including the Sheet-compatible Address/UUTE workspace |
| [`Текущее состояние УУТЭ` field map](11-uute-sheet-field-map.md) | Exact `A:AZ` source catalogue, ownership, normalization, helper-area exclusions, and compatibility-export contract for the only existing workbook tab in mapping scope |
| [Security and operations](06-security-and-operations.md) | Authentication, authorization, secrets, deployment, observability, backup, and recovery |
| [Delivery and verification](07-delivery-and-verification.md) | Work packages, rollout, test strategy, acceptance criteria, and handover |
| [Architecture decisions](08-architecture-decisions.md) | Concise ADR-style record of the approved technical and product choices |
| [Implementation status](12-implementation-status.md) | Delivered increments, local verification evidence, remaining capabilities, and readings operating notes; not a replacement for phase acceptance |
| [Phase 0 discovery dossier](13-phase-0-discovery.md) | Evidence inventory, pinned generator differences, offline DDL verification, collection packages and unresolved live-discovery gates |
| [Implementation assessment and gap-closure plan](14-implementation-gap-assessment.md) | Design-to-code coverage, fresh verification, reproduced authentication gaps and ordered work packages with dependencies and acceptance criteria |
| [Phase 0 decision workspace](15-phase-0-decision-workspace.md) | DBA handoff and intake, hash-bound owner binding review, reading/report decisions and remaining acceptance evidence |
| [Current readiness and completion plan](16-readiness-and-completion-plan.md) | Deployment and discovery evidence, current blockers and completion criteria |
| [Arisha staff and support guide](18-staff-and-support-guide.md) | Current staff workflows, administration, on-call diagnosis and handover evidence |

Current workspace interaction: [registry navigation and context return](workspace/registry-navigation-2026-10-02.md).

Current ingestion foundation: [fixture-gated atomic inventory snapshots](workspace/inventory-snapshots-2026-10-02.md).

Current authentication policy: [offline password screening and corpus provenance](security/password-policy-2026-10-02.md).

Current discovery evidence:

- [Current samples and approval continuity](discovery/current-samples-and-binding-continuity-2026-10-02.md) — 792 bounded rows across eleven families; all 183 original approvals revalidated unchanged

- [Production source read verification](discovery/source-read-verification-2026-10-02.md) — applied grants and real-login checks; fresh inventory and bounded pilot samples
- [Expanded source read-access SSMS handoff](discovery/source-read-access-handoff-2026-10-01.md) — applied and verified on 2 October
- [Isolated backup restore](discovery/backup-restore-2026-09-22.md)
- [Channel/time mapping, sanitized fixture and workbook reconciliation](discovery/mapping-and-reconciliation-2026-09-22.md)

- [TV7 transitions and workbook exception review](discovery/tv7-and-exceptions-2026-09-22.md)

- [Expanded hourly archive coverage](discovery/expanded-hourly-coverage-2026-09-23.md)
- [Per-device hourly continuity and candidate gaps](discovery/hourly-continuity-2026-09-23.md)
- [Channel null/zero/value coverage](discovery/channel-value-coverage-2026-09-23.md)
- [Reference report template audit](discovery/report-template-audit-2026-09-23.md)
- [TGK01 report comparison tooling](discovery/report-comparison-2026-09-23.md)
- [Whole-run report reconciliation](discovery/report-run-comparison-2026-09-23.md)
- [Workbook binding checks and recheck](discovery/workbook-binding-checks-2026-09-23.md)

## Sources used by this design

- The supplied UTF-16 SQL Server DDL export for `VzljotSp`, scripted on
  17 August 2026. Its SHA-256 is
  `0e4b0449dc8b5269efb3167308094293c52bce6b88f139f56dda286da0d7a5e9`.
  See the [Vzljot MSSQL schema reference](09-vzljot-mssql-schema.md). The export
  contains definitions, not live data, and therefore does not replace runtime
  discovery or production sign-off.
- The current
  [Текущее состояние УУТЭ workbook](https://docs.google.com/spreadsheets/d/1u7o77RbP0RnTpg5B09qO1Kj6iortMycmyMwCBlj0MjQ/edit?gid=0#gid=0).
  At design time, the mapped `Текущее состояние УУТЭ` tab contained 435 data
  rows, of which 400 had an address, and 52 columns including helper areas. Raw
  values contain several spelling and capitalization variants that must be
  preserved during import. Only that tab is a baseline mapping source; see the
  [exact field map](11-uute-sheet-field-map.md).
- The existing
  [anarchistische-ecke/report-generator](https://github.com/anarchistische-ecke/report-generator),
  which is the separate implementation reference for TGK01 TXT files, bulk
  verification updates, and device-list XLSX output. Its TGK behavior must be
  reconciled by golden files with the installed SQL procedure rather than
  assumed identical.
- The
  [official Vzljot SP product information](https://vzljot.ru/catalogue/programmnoe_obespechenie/vzlet_sp/).
  The application must not assume that the supplied export, a development
  fixture, and the live installation remain identical.
- Google documentation for
  [installable Apps Script triggers](https://developers.google.com/apps-script/guides/triggers/installable),
  [user identity limitations](https://developers.google.com/apps-script/reference/base/session),
  and [Sheets API limits](https://developers.google.com/workspace/sheets/api/limits).

## Global assumptions

- The primary interface language is Russian.
- The deployment timezone is `Europe/Moscow`; persisted instants use UTC.
- The service is available only on the organization’s internal network or VPN.
- All authenticated employees may read all operational data. Permissions limit
  actions, not visibility.
- PostgreSQL owns application workflow and history. Vzljot owns addresses,
  nodes, metering schemes, current device attachments, device configuration,
  and readings.
- The Vzljot desktop client remains in use. Changes made through it can be
  detected, but their original user and exact execution time may be unknown.
- Google Sheets remains an editable secondary interface for explicitly
  designated operational fields.
- `Node` and `MeasureScheme` are distinct Vzljot entities. The operational
  meaning of “UUTE” must be bound to the correct node/scheme identity during
  data discovery and workbook matching.
- V1 does not create, rename, merge, move, or delete the Vzljot address or node
  hierarchy.

Current registry filters: [reference and next-verification filters](workspace/registry-filters-2026-10-02.md).

Current registry columns: [Sheet-style identity and reference groups](workspace/registry-columns-2026-10-02.md).

Current local inventory health: [ownership, epochs and measured detection/recovery](workspace/inventory-monitoring-2026-10-03.md).

Current fixture refresh coordination: [durable counters, leases and retry admission](workspace/inventory-refresh-runtime-2026-10-03.md).

Current production diagnostics: [aggregate ownership/publication health and durable metrics](workspace/inventory-diagnostics-2026-10-03.md).
