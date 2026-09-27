# Isolated backup restore — 22 September 2026

Outcome: backup verification, isolated restore and full `DBCC CHECKDB` completed
successfully. This establishes historical snapshot evidence, not current
production health or permission to enable any integration/write capability.

## Provenance and isolation

- Supplied file: `VzljotSp_25_02_19_16_13_02.bak` (8,629,126,656 bytes).
- SHA-256: `0b97438dc1b79c257003f62b2fae0c0f8bca47cab9b57b2ed688acb05b309b38`.
- Header: full database backup, set 1, database `VzljotSp`, source engine
  11.0.7001 (SQL Server 2012), compatibility level 110.
- Backup started 2026-08-18 18:22:28 and finished 18:23:48 according to the
  header. These source timestamps have no established UTC offset; the filename
  is not the backup date.
- Source mounted read-only. Dedicated SQL Server 2022 Developer container
  `vzljot-discovery-20260922`, network `none`, no published ports, separate
  named volume with the same name. Original backup was not overwritten.
- Cached image ID: `sha256:147ee765ff1db3b86ce6ec05908e51fd0dab2feda5dd85b2721f28c77ca305eb`.
- Restore target: `VzljotDiscovery`; logical data/log files mapped to new paths.
  Restore upgraded the isolated database format from 706 to 957. This copy is
  not suitable for restoring back into the original older engine.
- Database subsequently set READ_ONLY; ONLINE confirmed. Collation
  `Cyrillic_General_CI_AS`, compatibility 110, RCSI enabled and snapshot isolation
  ON. These are observed restored settings, not a live-production check.
- Host is ARM running the x86-64 image under emulation. Microsoft does not
  support this runtime configuration; timings are not production performance
  evidence. A supported deployment still needs its own restore rehearsal.

`RESTORE VERIFYONLY` returned a valid backup set. Full `DBCC CHECKDB` with
`NO_INFOMSGS, ALL_ERRORMSGS` completed with exit 0 and no reported errors.
No vendor procedure was executed and no source business rows were edited.

## Snapshot observations

| Entity | Exact row count |
| --- | ---: |
| Address | 40 |
| Node | 386 |
| MeasureScheme | 385 |
| Equip | 2,246 |
| NodeEquip | 2,269 |
| EquipType | 352 |
| EquipTypeModification | 231 |
| Scheme | 95 |

There are 11 devices without attachments and 34 devices with multiple
attachments. The owner subsequently clarified that multiple attachments are
unwanted stale links left by Vzljot reassignment, not a valid business state.
These 34 devices are therefore remediation candidates, with the correct
single destination still requiring explicit review. Counts alone do not identify
which links to remove. Checked duplicate NodeId/EquipId pairs, cross-node scheme
attachments, dangling scheme attachments, and modification/type mismatches all
returned zero. These targeted checks do not establish every business invariant.
UUTE-to-workbook bindings still need operational review.

Metadata contains 226 tables, 221 primary keys, 157 foreign keys, 621 triggers,
8 stored procedures and zero views. Relative to the documented DDL totals, the
extra table is `sysdiagrams` and the seven extra procedures are diagram-support
procedures. Matching remaining totals does not prove matching definitions: the
original DDL is still required for a complete comparison. Captured metadata has
10,304 column rows, 1,104 index-column rows, 157 FK-column rows and 630 module
rows (including module kinds beyond triggers/procedures). No captured module
had a missing definition. This metadata export is not a recreation DDL script
or the approved canonical schema fingerprint.

## Initial hourly archive evidence

These are exact counts from six fixed `Present_Hour` tables, not an exhaustive
mapping or approval of every archive. SourceTime values retain their native
representation; timezone and interval meaning have not been established.

| Family | Rows | Distinct devices | First SourceTime | Last SourceTime |
| --- | ---: | ---: | --- | --- |
| SPT941_11 | 210,768 | 18 | 2024-03-10 14:00:00 | 2026-08-18 18:00:00 |
| SPT943_Full | 385,135 | 43 | 2024-03-11 05:00:00 | 2026-08-18 16:00:00 |
| SPT944 | 148,205 | 8 | 2024-03-10 09:00:00 | 2026-08-18 16:00:00 |
| VKT_7 | 1,486,488 | 186 | 2023-11-19 15:59:59 | 2026-08-18 17:59:59 |
| TV7 | 166,167 | 8 | 2024-03-10 11:00:00 | 2026-08-18 16:00:00 |
| TSRV_024M | 5,745 | 2 | 2025-12-18 00:59:59 | 2026-04-20 12:59:59 |

None of these rows has a null SourceTime. This says nothing about null measured
values, gaps, quality flags or duplicate SourceTime within a device. In
particular, the `:59:59` timestamps demonstrate why the live adapter cannot
assume that all source timestamps lie on exact hour boundaries. Do not round
or shift them until interval semantics are reviewed.

## Retained evidence and next work

Private raw outputs, metadata, backup/evidence manifests and local runtime
credentials are under ignored `artifacts/discovery/backup-20260922/` (directory
mode 0700, credential file 0600). They may contain installation identifiers or
module definitions and are not committed. Credentials are excluded from the
artifact manifest. The stopped container and its volume are retained for further
read-only discovery; `docker start vzljot-discovery-20260922` resumes it without
publishing a port. Removing its volume would discard this restored copy.

Reusable read-only catalog/relationship queries are in
`tools/discovery/restored_schema.sql` and `restored_inventory.sql`; they require
the named read-only discovery database. Local query execution uses sqlcmd inside
the container, with credentials taken from its environment rather than printed.

Next: compare original DDL definitions, map actual device/scheme channels and
units/status/time semantics, construct sanitized fixtures, reconcile the workbook
snapshot, establish installed application/API version and current live drift,
collect golden report outputs, and obtain named owner review. The restored copy
provides evidence for these tasks but does not replace them.

References: [Microsoft container restore workflow](https://learn.microsoft.com/en-us/sql/linux/migrate/tutorial-restore-backup-sql-server-container)
and [Linux runtime support](https://learn.microsoft.com/sql/linux/install-upgrade/setup).
