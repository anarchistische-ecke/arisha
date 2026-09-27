# Delivery and verification plan

## 1. Delivery strategy

Delivery is incremental and capability-gated. Read-only capabilities precede
workflow; workflow precedes Vzljot writes; report compatibility precedes
retirement of the existing generator.

Each phase ends with evidence and an explicit acceptance decision. Feature
flags allow a deployed module to remain hidden or read-only.

## 2. Phase 0 — discovery and safety baseline

### Deliverables

- Actual Vzljot/API/MSSQL capability matrix.
- Installed version and schema fingerprint.
- Reproducible extraction/check of the supplied DDL baseline. The current
  baseline is the 17 August 2026 `VzljotSp` export with SHA-256
  `0e4b0449dc8b5269efb3167308094293c52bce6b88f139f56dda286da0d7a5e9`.
- Sanitized database fixture with separate `Address`, `Node`, `MeasureScheme`,
  `NodeEquip`, and `Equip` relationships and readings for every supported
  device/scheme mapping.
- Signed-off `Текущее состояние УУТЭ` `A:AZ` field/ownership map, including
  the `A:AR` primary matrix and explicit `AS:AZ` helper-area exclusion; no
  other existing workbook tab is a baseline source.
- Staff-reviewed frontend module wireframes, including the Sheet-compatible
  Address/UUTE registry view and protected/editable field behavior.
- Baseline import mapping report.
- Vzljot backup and successful isolated restore evidence.
- Approved least-privilege read/write account design.
- Golden current-generator inputs and outputs.

### Exit criteria

- Stable external IDs and all candidate write constraints are understood in
  the live schema, including trigger-only relations and delete-trigger effects.
- The business UUTE is explicitly mapped to `Node`, `MeasureScheme`, or a
  reviewed combination; no code relies on the previous node/UUTE conflation.
- Every v1 field is classified as API writable, safely MSSQL writable, or
  read-only.
- Every populated primary Sheet cell is covered by the
  [UUTE Sheet field map](11-uute-sheet-field-map.md); helper blocks cannot create
  duplicate UUTEs.
- Staff representatives can map the familiar workbook identity, state,
  communication, required-action, and result areas to the proposed registry
  without mistaking a projected field for an editable field.
- No open ambiguity can result in writing the wrong device/UUTE.
- Golden report fixtures include each supported type/scheme combination that
  exists in production.

## 3. Phase 1 — read-only foundation

### Deliverables

- Local accounts, sessions, and roles.
- Inventory snapshot and search.
- Address, UUTE, and device details.
- Live normalized reading table/chart.
- Device/readings exports.
- Integration health and stale-source UI.
- External Vzljot diff detection operating without mutations.

### Exit criteria

- Snapshot counts and sampled relationships reconcile with MSSQL.
- No reference entity is identified by name/row position alone.
- Readings match MSSQL for sampled devices, periods, nulls, zeros, and gaps.
- p95 targets pass at twice the measured dataset and 25 concurrent users.
- External desktop changes are detected within five minutes and labelled with
  observation precision.

## 4. Phase 2 — operational workflow and Sheet

### Deliverables

- Operational profile and controlled dictionaries.
- Structured issue lifecycle/comments.
- Unified history UI.
- Dry-run and approved baseline Sheet import.
- Protected stable IDs/versions and new `Issues`/`_sync_events` tabs.
- Apps Script event capture.
- Backend event consumption, projection, reconciliation, and conflict queue.

### Rollout

1. Import and reconcile in staging workbook.
2. Run production baseline as dry-run and review every unresolved row.
3. Import approved matches with Sheet writes disabled.
4. Enable application-to-Sheet projection in shadow/compare mode.
5. Enable two-way managed fields for a pilot group.
6. Expand after conflict and lag acceptance.

### Exit criteria

- Original workbook snapshot/hash is retained.
- Every source row is matched, ambiguous, unmatched, duplicate, or explicitly
  excluded with a reason.
- Status variants map to controlled codes while raw values remain available.
- Normal Sheet edits appear within two minutes.
- Stale edits create conflicts and never overwrite current state.
- API projections do not produce recursive edit events.
- Google actor uncertainty is displayed honestly.

## 5. Phase 3 — guarded Vzljot edits

### Deliverables

- Capability-selected API/MSSQL adapters.
- Preview and command workflow.
- Safe metadata, verification, and attachment-change/reassignment operations.
- Reauthentication for bulk mutations.
- Command reconciliation and Administrator review.
- Global and capability-specific write kill switches.

### Rollout

1. Enable only against restored/sanitized integration environment.
2. Validate every allowed operation and rollback/failure path.
3. Pilot in production with selected Device Managers and a small device set.
4. Compare SPA, MSSQL, Vzljot desktop, snapshots, and audit after each pilot
   operation.
5. Enable remaining allowlisted capabilities individually.

### Exit criteria

- Every successful command is verified in Vzljot and has one exact audit event.
- Stale fingerprints and application versions are rejected.
- Repeated idempotency keys never duplicate effects.
- Interrupted commands resolve to succeeded, failed, or manual review without
  blind replay.
- Attachment change never creates/deletes nodes or schemes, preserves every
  other device's `NodeEquip` relation, removes superseded links for the moved
  device, leaves exactly one destination link, and does not trigger dependent
  scheme deletion. Existing destination links are reused without duplication.
  Dependency-blocked cleanup cannot report success or partially move a device.
- Unknown Vzljot schema automatically disables writes.

## 6. Phase 4 — reports and bulk utilities

### Deliverables

- Versioned TGK01 profile.
- Asynchronous on-demand and scheduled report runs.
- ZIP/manifest/item/error downloads.
- Device-list XLSX export.
- CSV/XLSX verification preview/execution and result artifacts.
- Retention and job monitoring.

### Parallel validation

For two complete production reporting cycles:

- run the old and new TGK01 generators with identical configuration, device set,
  and dates;
- compare file presence/names and byte content;
- classify every difference;
- approve only intentional differences, then update the versioned golden
  baseline;
- retain comparison evidence.

### Exit criteria

- Golden outputs cover all present supported device type/scheme combinations.
- Encoding, CRLF, header markers, field order, dash handling, scientific
  notation, date/hour boundaries, and filenames match.
- One device failure does not discard successful outputs.
- Bulk ambiguous/missing rows are not updated.
- Bulk execution uses confirmed source/preview hashes and per-row audit.
- Device XLSX fields and representative formatting match the compatibility
  reference.

## 7. Phase 5 — production handover

### Deliverables

- Production deployment and rollback runbook.
- User/administrator/operator manuals.
- Monitoring alerts and dashboards.
- Backup and successful restore-test report.
- Credential rotation and incident runbooks.
- Known limitations and support ownership.

### Exit criteria

- Department representatives complete UAT scenarios.
- Restore, Vzljot outage, Google outage, and artifact-volume failure exercises
  pass.
- Support owners can diagnose integration health and use kill switches.
- The existing report generator is retained until two-cycle parity sign-off,
  then marked retired without deleting historical outputs.

## 8. Test strategy

### 8.1 Unit tests

- State machines and required reasons.
- Role/permission decisions.
- Operational-field validation.
- Serial/name normalization and confusable characters.
- Attachment interval open/close behavior.
- Audit before/after canonicalization.
- Idempotency request hashing.
- Sheet field ownership and conflict detection.
- Report value, filename, and period transformations.

### 8.2 PostgreSQL integration tests

- Constraints and optimistic locking.
- Aggregate update plus event/outbox atomicity.
- No runtime update/delete permission on audit events.
- Job claiming/advisory locking.
- Retention selection.
- Session expiration/revocation.

### 8.3 MSSQL/Vzljot contract tests

Use the sanitized production-derived fixture:

- address hierarchy and full path;
- separate nodes and metering schemes, including several reviewed UUTEs at one
  address;
- device with zero, one, and multiple `NodeEquip` attachments;
- `MeasureScheme.NodeEquipId` and `MeasureSchemeParam.NodeEquipId` behavior when
  an attachment changes;
- duplicate normalized serials;
- safe metadata update;
- verification update;
- attachment-change precondition/rollback;
- concurrent external modification;
- ordinary integer `RowVersion` maintenance and edit metadata;
- `SystemDataEvent` overwrite/latest-marker behavior;
- each reading table/mapping;
- null, zero, scientific notation, missing hour, and end-boundary behavior;
- unexpected schema fingerprint.

### 8.4 Google integration tests

Use a copied non-production workbook:

- baseline matched/ambiguous/unmatched/duplicate rows;
- single-cell edit;
- multi-cell paste;
- missing editor identity;
- duplicate event delivery;
- API projection with no trigger loop;
- stale base version;
- reordered/inserted rows;
- deleted stable ID;
- protected field tampering;
- quota/throttling and authentication failure;
- missed event repaired by reconciliation.

### 8.5 Report golden tests

For every supported type/scheme:

- expected filename;
- header lines;
- data column count/order;
- dates/hours and terminal boundary;
- byte-level encoding/BOM and line endings, with the installed SQL procedure
  expected to produce UTF-16 Unicode text;
- null/blank/dash;
- observed decimal/scientific formatting without assuming normalization that
  the procedure does not implement;
- several records and no-record period;
- unsupported type/scheme failure;
- partial multi-device run.

### 8.6 API tests

- Authentication, CSRF, and every role boundary.
- Validation problem fields/codes.
- Cursor determinism.
- Stale application and Vzljot conflicts.
- Idempotent identical replay and mismatched-key conflict.
- Job state/progress and cancellation boundaries.
- Download authorization and safe filenames.

### 8.7 Frontend end-to-end tests

- Login/password change/logout.
- Inventory filter/sort/saved view/multi-select.
- UUTE and device navigation.
- Readings chart/table/gap display/export.
- Issue creation, transition, comment, resolution, reopen.
- Device edit and reassignment preview/success/conflict.
- Exact versus externally detected history.
- Report run/progress/partial/download.
- Bulk verification preview/confirm/results.
- Administrator user, health, kill-switch, and Sheet-conflict workflows.

### 8.8 Non-functional tests

- Load at twice measured production data and 25 concurrent users.
- MSSQL pool isolation between interactive and reporting work.
- Long report while inventory/readings remain responsive.
- Application restart during pending external command.
- PostgreSQL, MSSQL, Google, and artifact-volume failure injection.
- Daily backup completion and quarterly restore.
- Dependency, container, and secret-scanning checks.

## 9. Acceptance scenario catalogue

### A. Find and inspect a UUTE

An employee filters by ЖЭС/address/status, opens a UUTE, sees current devices,
open issues, latest data warning, and full history without using the Vzljot
desktop client.

### B. Move a device

A Device Manager previews a move to an existing UUTE, supplies effective time
and reason, confirms, and sees the verified node attachment in both SPA and
Vzljot. The complete old/new attachment set, affected intervals, and exact
event are visible.

### C. Concurrent edit

The Vzljot desktop attachment set changes after the SPA preview. Execution
returns a conflict and does not overwrite the newer relation set.

### D. External history

A desktop user changes a verification date. Within five minutes, the SPA shows
the before/after values, observation interval, Vzljot source, and unknown actor.

### E. Sheet edit

An editable operational cell changes with the current version. The application
validates, audits, and projects the incremented version within two minutes.

### F. Sheet conflict

A stale Sheet row is edited after the SPA changed the same field. The value is
not overwritten; an Administrator sees and resolves the conflict.

### G. Issue lifecycle

An Operator creates a high-priority issue, records work, blocks it for
materials, resumes, resolves it with verification, and sees every transition.

### H. Report run

A Report Manager starts TGK01 for a period. Supported devices produce matching
TXT files; an unsupported/error device appears in the manifest without removing
successful output.

### I. Bulk verification

An upload has valid, missing, ambiguous, and invalid rows. Only confirmed valid
rows update after reauthentication, and all results/artifacts are retained.

### J. Vzljot upgrade

The production schema fingerprint changes. Read-only capabilities remain only
where verified; all Vzljot mutations disable and an Administrator sees the
reason.

## 10. Definition of done

A capability is complete only when:

- behavior and permission rules match this documentation;
- OpenAPI and generated client agree;
- automated tests at relevant layers pass;
- audit and failure behavior are verified;
- Russian UI copy and accessibility review pass;
- integration health/metrics/logging are present;
- operational and rollback instructions exist;
- acceptance evidence is approved by the named product/technical owners.
