# Product and scope

## 1. Product objective

Create one internal web application for the recurring work currently split
between:

- the Vzljot SP4 desktop client;
- the broken or insufficient Vzljot web interface;
- the `Текущее состояние УУТЭ` Google Sheet;
- the standalone TGK01 report generator;
- manual reconstruction of device and address history.

The application must make the common tasks understandable to employees who do
not know the Vzljot database structure while retaining enough control and audit
detail for technical operators.

## 2. Product principles

1. **One operational workspace.** Address, UUTE, device, reading, issue, report,
   and history information is navigable without switching applications.
2. **No silent loss of information.** Imports preserve source values even when
   they cannot be normalized.
3. **History is append-only.** Corrections create new events and never rewrite
   the audit trail.
4. **External uncertainty is explicit.** A change detected by polling is not
   presented as if its actor and exact time were known.
5. **Vzljot mutations fail closed.** An unavailable, changed, or unrecognized
   Vzljot installation disables writes rather than queuing dangerous changes.
6. **Compatibility before redesign.** The first integrated report generator
   must reproduce existing outputs before new report formats are added.
7. **The SPA is optimized for daily desktop work.** Mobile-native applications
   and public anonymous access are not part of v1.

## 3. Users and permissions

Permissions are additive. A user may have more than one role.

| Role | Read data | Operational workflow | Vzljot edits | Reports | Administration |
| --- | --- | --- | --- | --- | --- |
| Viewer | All | No | No | Download permitted artifacts | No |
| Operator | All | Statuses, issues, comments | No | Download permitted artifacts | No |
| Device Manager | All | View | Safe device fields and attachment changes | Device-related exports | No |
| Report Manager | All | View | Bulk verification through approved job | Run, schedule, download | No |
| Administrator | All | All | Capability/kill-switch administration | All | Users, roles, dictionaries, sync conflicts |

Local accounts are created and disabled by administrators. There is no public
registration.

## 4. Domain terminology

- **Address/site**: a location in the self-referencing Vzljot `Address`
  hierarchy.
- **Vzljot node**: a `Node` container at an address. It is distinct from a
  metering scheme.
- **Metering scheme**: a `MeasureScheme` row under a node, with a required
  `Scheme` definition and an optional link to a `NodeEquip` attachment.
- **UUTE**: the operational accounting unit shown to users. Before data import,
  each UUTE must be explicitly bound to the reviewed Vzljot node/metering-scheme
  identity; the DDL does not prove that UUTE and `Node` are synonyms.
- **Device**: a Vzljot `Equip` record, such as a heat calculator, flow meter,
  temperature sensor, or modem.
- **Attachment**: a `NodeEquip` relationship between a device and a node. The
  vendor schema permits the same device to be attached to several nodes.
- **Assignment history**: the application’s time-bounded history of observed or
  commanded attachment relationships; Vzljot stores only the current relation.
- **Operational profile**: application-owned current state for a UUTE,
  including readiness, communication, access, and workflow details.
- **Issue**: a structured fault or required work item related to a UUTE and
  optionally a device.
- **Change event**: immutable evidence of a state transition or detected
  external difference.
- **Change command**: recoverable request to alter Vzljot-owned state.
- **Report run**: immutable execution record for a report profile and period.

## 5. V1 functional scope

### 5.1 Inventory

- Browse address hierarchy, nodes, metering schemes/UUTEs, devices, and current
  attachments.
- Search by free text and stable external IDs.
- Filter and sort by ЖЭС, РСО, address, device type, serial, verification
  dates, attachment, operational status, readiness, connectivity, and issue
  state.
- Select multiple devices and export the current result set.
- Save personal filter and column configurations.
- Show stale-source indicators when Vzljot is unavailable.

### 5.2 Address and UUTE workspace

The Address/UUTE list defaults to a saved **Как в Google Таблице** view whose
column sequence, frozen identity area, filters, grouped columns, dense wrapped
rows, and state/communication/work areas are recognizable from the current
workbook. It adds protected identities, explicit edit forms, structured issues,
source freshness, and conflict indicators; familiarity does not bypass domain
validation or ownership rules. The complete interaction contract is in
[Frontend module wireframes](10-frontend-wireframes.md#4-address-and-uute-registry-workspace).

The UUTE detail page is the main operational workspace. It shows:

- site and UUTE identity;
- the underlying Vzljot node and metering-scheme IDs and mapping status;
- current attached devices;
- latest data/communication summary;
- controlled operational and readiness states;
- access, keys, project, portal, RSO application, and inspection information;
- open and recently resolved issues;
- attachment, status, issue, and metadata history;
- link to the corresponding Google Sheet row when available.

### 5.3 Device workspace

The device detail page shows:

- Vzljot ID, name, serial, type, modification, and supported reporting fields;
- current node attachment or attachments and their observed start times;
- last and next verification dates;
- readings, channels, units, and data gaps;
- related issues;
- full attachment and metadata history.

Authorized Device Managers may edit only:

- name;
- serial number;
- model/modification fields confirmed safe by discovery;
- last and next verification dates;
- report type/scheme fields confirmed safe by discovery;
- attachment to an existing eligible node through a reviewed UUTE mapping.

An attachment change (shown to users as reassignment) requires a preview,
destination, effective date, and reason. Business clarification (22 September
2026): a device should have at most one current node attachment. Multiple source
attachments are an unwanted Vzljot behavior, not a supported operational state.
Reassignment replaces the device's complete attachment set with the selected
destination; an already attached destination is retained without duplication.
Existing anomalies remain visible until an explicitly previewed correction.
Never infer the intended destination from row order, address name or largest ID.
Removal of previous links must not delete or alter dependent metering schemes;
if no verified safe operation exists, block execution and require review.
Bulk mutations require password re-authentication.

### 5.4 Readings

- Show raw timestamped readings in a table.
- Plot selected numeric channels.
- Select a date range and channels.
- Highlight missing, null, and quality-flagged observations.
- Export visible or selected data to CSV/XLSX.
- Run large exports as background jobs.
- Display source freshness, query period, and device/table mapping.

The initial report-compatible reading mappings are the active branches in the
installed `GenerateTextFileForTGK01` procedure:

- СПТ941.11;
- СПТ943, СПТ943 ТВ1+ТВ2, and СПТ943.1;
- СПТ944;
- ВКТ-7;
- ТВ7;
- schemes СИ-1, СИ-4, and СИ-5 where defined.

The DDL contains additional device and dynamic metering-scheme archives. They
become product-supported only after channel/unit mapping and fixture tests; the
presence of a table alone is not a compatibility claim.

### 5.5 Operational state

Initial controlled UUTE states:

| Code | Russian label | Meaning |
| --- | --- | --- |
| `OPERATIONAL` | Исправен | UUTE is operating normally |
| `IN_VERIFICATION` | В поверке | Equipment is undergoing verification |
| `RECONSTRUCTION` | В реконструкции | UUTE is being reconstructed |
| `FAULTY` | Неисправен | UUTE has a fault preventing normal operation |
| `WORK_IN_PROGRESS` | В работе | Restoration or other active work is underway |
| `OUT_OF_MANAGEMENT` | Вышел из управления | UUTE is outside the managed portfolio |
| `TECH_ACCOUNTING` | Технологический учет | Used for technological rather than commercial accounting |

Readiness codes are `COMMISSIONED`, `READY`, and `NOT_READY`.

Statuses are explicitly selected by an Operator. Missing readings, poor
connectivity, or unresolved high-priority issues create warnings but do not
silently replace the selected status.

### 5.6 Structured issues

Each issue contains:

- UUTE and optional device;
- category and priority;
- state;
- assignee;
- description and required action;
- detection, due, and resolution timestamps;
- work-log entries and comments;
- material/equipment requirement;
- procurement state;
- resolution and verification result.

Issue states:

```mermaid
stateDiagram-v2
    [*] --> OPEN
    OPEN --> PLANNED
    OPEN --> IN_PROGRESS
    PLANNED --> IN_PROGRESS
    OPEN --> BLOCKED
    PLANNED --> BLOCKED
    IN_PROGRESS --> BLOCKED
    BLOCKED --> PLANNED
    BLOCKED --> IN_PROGRESS
    OPEN --> CANCELLED
    PLANNED --> CANCELLED
    IN_PROGRESS --> CANCELLED
    BLOCKED --> CANCELLED
    IN_PROGRESS --> RESOLVED
    RESOLVED --> IN_PROGRESS: reopen
```

Every transition creates a change event. Resolution requires a resolution
summary; cancellation requires a reason.

### 5.7 History

Address/UUTE history includes:

- devices attached and removed;
- operational/readiness changes;
- issue creation and transitions;
- operational metadata changes;
- Google Sheet imports and conflicts.

Device history includes:

- UUTEs where the device was installed;
- attachment intervals;
- device metadata edits;
- verification-date changes;
- externally detected Vzljot changes.

Each event displays source, actor when available, system time, business-effective
time when supplied, before/after values, reason, and precision.

### 5.8 Reports and utilities

V1 incorporates all existing modes:

- TGK01 TXT generation;
- bulk verification-date update;
- six-column device-list XLSX export.

TGK01 runs are available on demand and through saved monthly schedules. Runs
are asynchronous, immutable, downloadable as ZIP archives, and retain
per-device successes and failures.

### 5.9 Google Sheets

The workbook remains usable as a secondary operational interface:

- baseline source mapping is limited to the existing
  `Текущее состояние УУТЭ` tab; other existing tabs are not imported;
- reference fields are protected and supplied by the application;
- designated operational fields remain editable;
- a new `Issues` sheet represents one structured issue per row;
- a hidden event sheet supports reliable synchronization;
- conflicts require explicit resolution.

## 6. Out of scope for v1

- Replacing Vzljot’s collection services or communicating directly with meters.
- Copying the complete readings archive into PostgreSQL.
- Editing arbitrary Vzljot tables or exposing arbitrary SQL.
- Creating, renaming, moving, merging, or deleting Vzljot addresses/nodes.
- Exact attribution of changes made in the Vzljot desktop client when Vzljot
  supplies no audit event.
- Reconstruction of historical Google Sheet revisions before the baseline
  import.
- Full work-order accounting, warehouse stock, purchasing, or labor cost
  management.
- Native mobile applications, public access, or multi-tenant hosting.
- New report formats before TGK01 compatibility is accepted.

## 7. Product success criteria

- Employees can complete routine inventory, reading, issue, history, and report
  work from the SPA.
- No application change silently overwrites a concurrent SPA, Sheet, or Vzljot
  change.
- Every supported SPA mutation has a verifiable result in Vzljot and an exact
  application audit event.
- Vzljot desktop changes appear as externally detected history within five
  minutes.
- Google Sheet edits normally appear within two minutes and stale changes become
  conflicts.
- TGK01 output matches approved golden files and parallel production runs.
- Permissions prevent unauthorized device mutations, bulk operations, report
  administration, and user administration.
