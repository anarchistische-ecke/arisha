# Vzljot MSSQL schema reference

## 1. Status and provenance

This document records facts extracted from the supplied SQL Server DDL export
`script.sql`. It is the structural baseline for the Vzljot integration and
supersedes earlier guesses about vendor table relationships.

| Property | Value |
| --- | --- |
| Database named by the export | `VzljotSp` |
| Schema | `dbo` |
| Script timestamp | 17 August 2026, 03:35:56–03:36:08 |
| Source encoding | UTF-16 with BOM |
| Source size | 2,881,874 bytes; 36,242 decoded lines |
| SHA-256 | `0e4b0449dc8b5269efb3167308094293c52bce6b88f139f56dda286da0d7a5e9` |

This is a schema export, not a data export or a live-server inspection. It
confirms object definitions but does not prove the installed Vzljot product
version, SQL Server edition, collation, row counts, actual device-type values,
data retention, permissions, API availability, or whether the live database
has changed since the export.

## 2. Structural inventory

| Object | Count | Notes |
| --- | ---: | --- |
| Tables | 225 | All scripted under `dbo` |
| Primary-key constraints | 220 | Five helper/backup tables have no primary key |
| Foreign keys | 157 | 136 cascade on delete, 7 set null, 14 use no action |
| Explicit nonclustered indexes | 252 | 164 are unique |
| Triggers | 621 | Includes change markers, relationship checks, cleanup, and archive-cache invalidation |
| Stored procedures | 1 | `GenerateTextFileForTGK01` |
| Views | 0 | None are present in this export |
| Functions | 0 | None are present in this export |

The five tables without a primary key are `11EquipTGK01`, `1EquipTGK01`,
`EquipTGK01half`, `sptEquipTGK01`, and
`Equip_timeNextChecking_Backup`. Their names and shapes suggest local helper or
maintenance objects, but provenance cannot be established from DDL alone.

The export sets compatibility level 110, `READ_COMMITTED_SNAPSHOT ON`,
`ALLOW_SNAPSHOT_ISOLATION ON`, `RECOVERY SIMPLE`, `PAGE_VERIFY CHECKSUM`, and
`AUTO_CLOSE ON`. Compatibility level 110 is not proof of the SQL Server engine
version. Live discovery must record both the engine and database settings.

## 3. Core inventory relationships

The previous documentation treated a Vzljot node and a metering scheme as the
same object. The DDL proves that they are separate.

```mermaid
erDiagram
    ADDRESS o|--o{ ADDRESS : parent_of
    ADDRESS o|--o{ NODE : contains
    CONSUMER o|--o{ NODE : owns
    NODE ||--o{ NODE_EQUIP : attaches
    EQUIP ||--o{ NODE_EQUIP : attached
    NODE ||--o{ MEASURE_SCHEME : contains
    NODE_EQUIP o|--o{ MEASURE_SCHEME : primary_attachment
    SCHEME ||--o{ MEASURE_SCHEME : defines
    EQUIP_TYPE ||--o{ EQUIP : classifies
    EQUIP_TYPE o|--o{ EQUIP_TYPE_MODIFICATION : offers
    EQUIP_TYPE_MODIFICATION o|--o{ EQUIP : refines
    EQUIP ||--o{ DEVICE_ARCHIVE_ROW : owns
    MEASURE_SCHEME ||--o{ SCHEME_ARCHIVE_ROW : owns
```

`MEASURE_SCHEME` → `NODE_EQUIP` and `EQUIP` →
`EQUIP_TYPE_MODIFICATION` are enforced by insert/update triggers, not declared
foreign keys. Archive ownership is represented by key columns but has no
declared foreign keys in this export.

### 3.1 `Address`

`Address.Id` is the integer identity primary key. Nullable `Address.AddressId`
self-references `Address.Id` and forms the hierarchy. `Name` is
`nvarchar(200)`; `Type` and `Hidden` are required. The parent column is indexed,
but the export does not declare a sibling-name uniqueness constraint.

Deleting an address is not configured to cascade to its child addresses.
`Node.AddressId`, however, is configured with `ON DELETE CASCADE`. Address
mutation remains out of scope because a delete can have wide effects.

### 3.2 `Node`

`Node.Id` is the identity primary key. A node optionally belongs to an
`Address` and a `Consumer`; it also has `Name`, `Type`, `Note`, coordinates,
`Hidden`, and an integer `RowVersion`. `(AddressId, Name)` is unique.

A node is a container. It is not interchangeable with a `MeasureScheme`.

### 3.3 `NodeEquip`

`NodeEquip` is the attachment table between `Node` and `Equip`:

| Column | Definition |
| --- | --- |
| `Id` | Integer identity primary key |
| `NodeId` | Required FK to `Node.Id`, delete cascades |
| `EquipId` | Required FK to `Equip.Id`, delete cascades |

`(NodeId, EquipId)` is unique. `EquipId` alone is not unique, so the database
permits one equipment record to be attached to more than one node. There is no
timestamp or row-version column on `NodeEquip`.

Deleting a `NodeEquip` row also runs a trigger that deletes `MeasureScheme`
rows whose `NodeEquipId` points to it and clears matching
`MeasureSchemeParam.NodeEquipId` values. Direct delete-based reassignment is
therefore unsafe until exact vendor behavior is tested on a restored fixture.

### 3.4 `MeasureScheme`

`MeasureScheme` is a distinct metering-scheme/accounting configuration. Its
required relations are `NodeId` → `Node` and `SchemeId` → `Scheme`. Nullable
`NodeEquipId` points to a particular attachment and is validated by triggers
rather than a foreign key. `(NodeId, Name)` is unique.

The trigger checks only that `NodeEquipId` exists; the DDL does not ensure that
the referenced `NodeEquip.NodeId` equals `MeasureScheme.NodeId`. Adapters must
validate that cross-table consistency explicitly and discovery must test
whether inconsistent rows already exist.

Relevant fields include `Name`, `TimeStart`, nullable `TimeEnd`, seasonal and
exclusion flags, `EquipSystemNumber`, note/events, create/edit metadata,
coordinates, temperature-source relations, and integer `RowVersion`.

The business term “UUTE” must be mapped explicitly to `Node`,
`MeasureScheme`, or a reviewed combination of the two. DDL alone cannot decide
which one corresponds to a row in the operational workbook.

### 3.5 `Equip`, type, and modification

`Equip` contains the device identity and connection configuration. Integration
fields include:

| Concern | Columns |
| --- | --- |
| Identity | `Id`, `Name`, `SerialNumber` |
| Classification | `EquipTypeId`, nullable `EquipTypeModificationId` |
| Verification | `TimeLastChecking`, `TimeNextChecking` |
| Concurrency/edit metadata | `RowVersion`, `TimeCreateUtc`, `TimeLastEditUtc`, `UserIdLastEdit` |
| Topology | nullable self-reference `EquipId`, nullable `GroupConnectionId` |
| Sensitive configuration | `Password`, `NetworkId`, protocol/bus/serial settings |

`Equip.EquipTypeId` is a cascading FK. `EquipTypeModificationId` is only
checked for existence by `EquipAdd`/`EquipEdit`; the DDL does not ensure that
the selected modification belongs to the selected type. The integration must
perform that consistency check.

`RowVersion` is an ordinary `int`, not SQL Server `rowversion`, and the export
contains no default or automatic increment for it. Candidate writes must first
observe how the supported API/desktop client maintains this value and the edit
metadata.

`EquipType.Guid`, `EquipTypeModification.Guid`, and `Scheme.Guid` each have a
unique index. Those GUID strings are useful stable catalog identifiers, but
entity rows continue to use integer primary keys.

## 4. Reading storage

### 4.1 Device archive families

The export contains 70 device archive tables. Each available family/resolution
has both `Natural` and `Present` variants.

| Family | Hour | Day | Month |
| --- | :---: | :---: | :---: |
| `SPT940` | Yes | Yes | Yes |
| `SPT941_11` | Yes | Yes | Yes |
| `SPT941_20` | Yes | Yes | Yes |
| `SPT943_Full` | Yes | Yes | Yes |
| `SPT944` | Yes | Yes | Yes |
| `TSRV_024M` | Yes | Yes | Yes |
| `TSRV_026M` | Yes | Yes | Yes |
| `TSRV_033_034` | No | Yes | Yes |
| `TSRV_043` | Yes | Yes | Yes |
| `TV7` | Yes | Yes | Yes |
| `TV7M` | Yes | Yes | Yes |
| `VKT_7` | Yes | Yes | Yes |

Names follow `Table_<family>_<Natural|Present>_<Hour|Day|Month>`. Their
clustered primary key is `(EquipId, TimeStamp)`. Common metadata includes
`Property`, `RowVersion`, and `Time`, followed by family-specific measurement
and status columns. Present archives also expose `SourceRowVersion` and
`SourceTime`; do not assume those columns exist in Natural archives. The restored
TV7 Natural table explicitly lacks SourceTime. No declared foreign key
connects `EquipId` to `Equip`.

### 4.2 Dynamic metering-scheme archives

There are 18 `Table_Scheme_G<guid>_<resolution>` tables for seven opaque scheme
GUIDs:

| Scheme token | Available resolutions |
| --- | --- |
| `G45b0cdaa830047bfada35dbc90d80eca` | Day |
| `G59d557469ed04eddbbc79bafc4adfac8` | Hour, Day, Month |
| `G7fbba4ac820a46279c140debb400cf7b` | Hour, Day, Month |
| `Gbd3bcc48e4c64b408aedb0c3333ffae3` | Hour, Day, Month |
| `Gc4db4534ed414eb28c8104adbd7a88a3` | Hour, Day, Month |
| `Gcd0d1469e7c04cfb9093f930c4210438` | Day, Month |
| `Gf2ebb35185524a71af3d44fb7127c91b` | Hour, Day, Month |

These tables use `(MeasureSchemeId, TimeStamp)` as the clustered primary key
and include source/event metadata plus scheme-specific channels. The GUID in a
table name must be resolved against live `Scheme.Guid` data before use; DDL has
no row data with which to make that mapping.

### 4.3 Current values

`Table_CurVal_Params` stores current/polled device values. Its primary key is
`(EquipId, PollTimeUtc, EquipTypeParamId, ChannelNumber)`. It also stores
`TimeUtc`, `Error`, text `Value`, optional unit, and poll data type.

The combined telemetry inventory is 89 tables: 70 device archives, 18 dynamic
scheme archives, and `Table_CurVal_Params`.

## 5. Change markers and triggers

`SystemDataEvent` has primary key `(TableId, ObjectId)` and columns
`Operation`, `SessionId`, `Time`, and optional `Properties`. Core entity
insert/update/delete triggers upsert one row per object with operation values
0/1/2 respectively and `@@SPID`.

This table is a latest-change marker, not an append-only audit log: a later
change to the same table/object overwrites the earlier marker. The triggers use
`SYSDATETIME()`, so the timestamp is server-local unless the server itself is
configured for UTC. `SessionId` does not establish a durable human identity.

Archive triggers serve another purpose. For example, insertion into a device
archive updates a month-scoped value in `EquipProperty`; dynamic scheme
archives similarly invalidate scheme-scoped state. Trigger counts therefore
must not be interpreted as audit coverage.

The application may use `SystemDataEvent` as a polling accelerator, but its own
canonical snapshots and append-only PostgreSQL events remain necessary.

## 6. Installed TGK01 procedure

`GenerateTextFileForTGK01` iterates every `EquipTGK01` row that inner-joins to
`Equip` and `EquipType`, and has active branches for:

| Accepted `EquipType.Name` | Source |
| --- | --- |
| `СПТ941.11` | `Table_SPT941_11_Present_Hour` |
| `СПТ943`, `СПТ943 ТВ1+ТВ2`, `СПТ943.1` | `Table_SPT943_Full_Present_Hour` |
| `СПТ944` | `Table_SPT944_Present_Hour` |
| `ВКТ-7` | `Table_VKT_7_Present_Hour` |
| `ТВ7` | `Table_TV7_Present_Hour` |

The procedure has no active `ТСРВ` branch. Comments mention future
`ТСРВ-026М` and `ТСРВ-043` handling, but comments are not supported behavior.

Observed implementation details that require golden-output tests:

- `EquipTGK01.ID` is the helper-table primary key, but `EquipID` is nullable,
  has no FK, and is not unique; repeated matched rows can target the same output
  filename and overwrite it;
- report schemes branch on `СИ-1`, `СИ-4`, and `СИ-5`;
- source rows use inclusive `BETWEEN @DateBegin AND @DateEnd` followed by a
  device-specific terminal-hour exclusion;
- archive queries contain no `ORDER BY`, so output row order is not guaranteed
  by SQL;
- `Scripting.FileSystemObject.CreateTextFile(..., True)` requests Unicode text
  (UTF-16), not UTF-8;
- the equipment name is trimmed, then converted to a filename by replacing
  spaces and dots with underscores only;
- the procedure creates/overwrites files on the SQL Server host through OLE
  Automation and has no per-device error isolation;
- the header’s calculator-type field is hard-coded to `СПТ-941`;
- absent output channels are emitted as literal `-` values.

The web generator must not copy the OLE filesystem access or unsafe filename
handling. It must establish the required observable encoding, ordering,
boundaries, headers, and values through retained golden files before declaring
parity.

## 7. Integration consequences

1. Keep separate application references for addresses, nodes, metering schemes,
   equipment, and node-equipment attachments.
2. Do not store a single “current UUTE ID” on the device snapshot. Derive
   current attachments from `NodeEquip`, then resolve any UUTE presentation
   through the approved node/scheme mapping.
3. The vendor database permits several current nodes, but owner clarification
   on 22 September 2026 defines these as unwanted stale attachments. Preserve
   all observed links and flag anomalies; approved reassignment must leave one
   selected node without deleting dependent schemes.
4. Treat `NodeEquip` changes and `MeasureScheme.NodeEquipId` dependencies as one
   reviewed operation. Deletes can trigger further deletes.
5. Use column-level read grants or approved projection views. `Equip`, `User`,
   `SipAccount`, `LoRaServer`, `GroupConnection`, and `SystemProperty` can expose
   passwords, tokens, endpoints, or other sensitive configuration.
6. Never use `SELECT *` against vendor tables. Every adapter mapping must name
   and normalize the exact columns it needs.
7. Continue live discovery and schema fingerprinting. This export completes a
   structural baseline, not the production capability sign-off.
