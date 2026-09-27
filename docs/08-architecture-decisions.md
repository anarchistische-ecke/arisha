# Architecture decisions

This document records the approved decisions that implementations must follow.
Changes require a new dated decision entry that supersedes, rather than silently
rewrites, the relevant decision.

## ADR-001 — Modular monolith

**Decision:** Use one React SPA and one Spring Boot modular monolith.

**Reason:** The domain requires shared authorization, history, jobs, and
cross-module transactions but does not currently justify independently operated
services.

**Consequence:** Module boundaries are enforced in code and data access even
though deployment is shared.

## ADR-002 — Source-of-truth split

**Decision:** Vzljot remains authoritative for address hierarchy, nodes,
metering schemes, devices, `NodeEquip` attachments, configuration, and
readings. PostgreSQL is authoritative for reviewed UUTE bindings, users,
operational workflow, issues, history, sync state, and report metadata.

**Consequence:** PostgreSQL contains reference snapshots for search/diffing but
does not pretend to own current Vzljot state.

## ADR-003 — API-first hybrid Vzljot integration

**Decision:** Prefer a supported Vzljot API per capability. Use direct MSSQL
writes only for confirmed gaps after discovery, least-privilege setup, backup
restore, and pilot verification.

**Consequence:** Every write capability is individually gated by installed
version/schema fingerprint and may remain disabled.

## ADR-004 — Live readings

**Decision:** Query readings live from MSSQL with bounded queries and short
caching; do not replicate the complete archive into PostgreSQL in v1.

**Consequence:** Reading availability depends on MSSQL, while application
workflow remains usable during a Vzljot outage.

## ADR-005 — Recoverable commands instead of distributed transactions

**Decision:** Persist a PostgreSQL command, verify preconditions, perform one
external mutation, reread, and reconcile interrupted outcomes.

**Consequence:** Ambiguous states require review and are never blindly retried.

## ADR-006 — Append-only audit with precision

**Decision:** Store immutable before/after change events. Distinguish exact,
trigger-observed, and polling-detected time precision.

**Consequence:** Vzljot desktop history can show observation intervals and
unknown actor without misleading users.

## ADR-007 — Device attachment intervals

**Decision:** Model each observed `NodeEquip` device/node relationship as a
valid-time attachment interval linked to audit events. Updated by owner
clarification on 22 September 2026: source multiplicity is unwanted behavior.
Keep all observed links for truthful snapshots/history and flag anomalies, while
commanded reassignment must produce exactly one selected destination. Do not
silently choose a winner or clean up source links during ingestion.

**Consequence:** Address and device timelines can answer where and when a device
was installed; externally detected intervals retain uncertainty.

## ADR-008 — Existing Vzljot targets only

**Decision:** V1 changes attachments only among existing nodes reached through
reviewed UUTE bindings and does not mutate Vzljot addresses, nodes, or metering
schemes.

**Consequence:** Address/node CRUD requires a future separately approved
capability.

## ADR-009 — Explicit operational state

**Decision:** Operators set controlled operational/readiness states. Telemetry
and issues create warnings but do not silently change the state.

**Consequence:** Automated status derivation may later be added as an advisory
rule without changing source-of-truth behavior.

## ADR-010 — Structured issues

**Decision:** Replace the wide free-text fault workflow with multiple structured
issues per UUTE/device.

**Consequence:** Legacy Sheet issue columns become imported history and
read-only rollups; the workbook gains one row per issue.

## ADR-011 — Permanent Sheet coexistence with field ownership

**Decision:** Keep Google Sheets editable for designated operational fields.
PostgreSQL remains authoritative; protected reference fields are application
projections.

**Consequence:** Stable IDs/versions, event capture, reconciliation, and manual
conflict resolution are mandatory. Last-write-wins is prohibited.

## ADR-012 — Apps Script event log rather than inbound webhook

**Decision:** An installable trigger appends to a protected hidden event sheet;
the internal backend polls it.

**Reason:** The internal Linux VM need not be exposed to the internet.

**Consequence:** Normal synchronization is near-real-time rather than immediate,
and actor identity remains best-effort.

## ADR-013 — Local accounts and global read visibility

**Decision:** Use local accounts with additive action roles; all authenticated
users may read all operational data.

**Consequence:** Department/per-address ACLs and corporate SSO are outside v1
but may be introduced later without changing entity ownership.

## ADR-014 — Report compatibility first

**Decision:** Port all three current generator modes and require golden/parallel
parity before retiring the standalone program.

**Consequence:** Output quirks remain until compatibility is accepted; future
formats use new versioned profiles.

## ADR-015 — Asynchronous heavy work

**Decision:** Reports, large reading exports, inventory exports, and bulk
verification execute as persisted jobs.

**Consequence:** The API exposes job states and server-sent progress, and
interactive pools remain isolated.

## ADR-016 — Linux VM and Docker Compose

**Decision:** Deploy reverse proxy, Spring Boot/SPA, PostgreSQL, and backup jobs
on a separate internal Linux VM using Docker Compose.

**Consequence:** Kubernetes and co-hosting on the Vzljot Windows server are not
part of v1.

## ADR-017 — Documentation-only current repository state

**Current status (23 September 2026): historical phase restriction superseded by
the implemented increments.** See the implementation record and Phase 0 decision
workspace. The decision below records the original documentation-only phase;
it no longer describes repository contents or prohibits authorized implementation.

**Decision:** This repository phase contains design documents only.

**Consequence:** Application code, migrations, Apps Script, container
configuration, and live-system changes begin only under a separately authorized
implementation phase.

## ADR-018 — Supplied MSSQL DDL is a structural baseline

**Decision:** Use the 17 August 2026 `VzljotSp` export, SHA-256
`0e4b0449dc8b5269efb3167308094293c52bce6b88f139f56dda286da0d7a5e9`, as the
reviewed structural mapping baseline. Keep `Node`, `MeasureScheme`, `NodeEquip`,
and `Equip` distinct in every adapter and application reference model.

**Consequence:** Earlier node/UUTE and single-assignment assumptions are
superseded. The static export narrows discovery but does not authorize writes;
the live schema fingerprint, data semantics, permissions, triggers, API, and
backup/restore evidence still require sign-off.

## ADR-019 — Single-tab Sheet baseline mapping

**Decision:** Map existing source data only from the `Текущее состояние УУТЭ`
tab (`gid=0`). Treat `A:AR` as the primary record matrix, exclude its spacer and
the unheaded `AS:AZ` helper/summary area from entity creation, and append
application-managed sync columns after the existing area.

**Consequence:** Other existing workbook tabs cannot create, update, or enrich
Address/UUTE records. Application-created `Issues`, `_sync_events`, and
`_sync_config` tabs support ongoing operation but are not baseline sources.
