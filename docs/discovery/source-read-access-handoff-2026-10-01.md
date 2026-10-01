# Operational source read-access handoff — 1 October 2026

Status: **applied and live-verified on 2 October**. The owner requested
instructions for supplying all read permissions needed for the planned project
work. The owner supplied the successful SSMS result, followed by
[actual-login verification](source-read-verification-2026-10-02.md). The first attempt
at 00:02 Moscow time on 2 October failed with error 50007 and rolled back.

## Correction after the first execution

The owner's SSMS error was traced through metadata-only queries under both
actual source logins on `homeserver-ts`. Both users belong only to `public` and
their own user token; neither has db_owner/db_datawriter or database CONTROL.
Six effective `dbo` procedure EXECUTE permissions are inherited from `public`:
`sp_alterdiagram`, `sp_creatediagram`, `sp_dropdiagram`,
`sp_helpdiagramdefinition`, `sp_helpdiagrams` and `sp_renamediagram`.
`public` also grants EXECUTE on `fn_diagramobjects`. These are SSMS diagram
helpers, not vendor ingestion procedures. Their `is_ms_shipped` flag is false,
so filtering on that flag would not solve this case. No helper was executed.

The original guard correctly rejected inherited execution but mislabeled its
cause as vendor permissions. The revised file denies EXECUTE on those existing
helpers, plus the optional `sp_upgraddiagrams`, only to the two service users,
inside the same transaction as the read grants. Missing optional helpers are
skipped; an unexpected object type under a helper name fails before committing.
It does not revoke `public` grants or alter other users' diagram permissions.
The guard remains active for other procedures and writes, now reports the user,
object and permission, and also checks scalar-function EXECUTE.

Reopen the linked SQL file and paste the entire corrected revision into a fresh
SSMS query; its header says `Revision: 2026-10-02 diagram-helper permission correction`.
No additional setup script or password change is needed.

Private Linux diagnostic evidence is retained at
`artifacts/discovery/read-grants-failure-20261002-v2/`. Its account result hashes
are `26752d1c9149e153995bdcc046ded2b6a3176965302fb559645512fcf3c71174`
(app) and `373e1d525b3e9c3742299e6eb35e6202201bd4178da6d0d6ac0ba50f642c2017`
(discovery). These results contain permission metadata, not source rows.

## Execute in Windows SSMS

1. Connect to the SQL Server instance containing `VzljotSp` using the DBA account
   used to provision the existing source logins.
2. Open [source-read-grants-20261001.sql](../../deploy/sql/source-read-grants-20261001.sql),
   or paste its entire contents into a **New Query**. The file is UTF-8 with a BOM
   so the vendor's Cyrillic channel names remain intact.
3. Execute the whole file. Success returns `READ_GRANTS_VERIFIED`,
   `ScopedTables = 103`, and the two source-account names.
4. Tell the project operator that result, or provide the error text if it failed.
   Passwords and connection configuration are unnecessary for this handoff.

Both existing SQL users are targeted: `vzljot_operations_read` and
`vzljot_operations_discovery`. No login/user is created, remapped or password
changed. Their credentials are already stored privately on `homeserver-ts`.
The app's staff-administration screen manages different, local PostgreSQL
accounts; it cannot change these Windows SQL permissions.

## Scope

The script grants CONNECT, database VIEW DEFINITION and explicit column SELECT
for 103 `dbo` tables, totaling 9,445 selected columns per account:

- Fourteen inventory/catalog/change-marker tables: Address, Node, NodeEquip,
  Equip, MeasureScheme, Scheme, EquipType, EquipTypeModification, EquipTGK01,
  TableField, MeasureUnit, MeasureUnitGroup, EquipTypeParam and SystemDataEvent.
- Seventy device archives across the documented twelve families and available
  Natural/Present Hour/Day/Month variants.
- Eighteen known dynamic scheme archives.
- The current/polled-value table `Table_CurVal_Params`.

Operational fields are explicitly selected. Equip.Password, device connection
settings, free configuration Properties, SystemDataEvent.Properties and vendor
user/credential tables are outside the SELECT scope. VIEW DEFINITION allows
schema/module inspection and is not approval to expose metadata publicly.
Raw source captures remain private on Linux.

No database-wide reader/admin role, vendor procedure EXECUTE or source data
write is granted. Existing effective reads outside the specified scope, DML,
column UPDATE, vendor procedure execution and administrative database rights
cause failure for DBA review rather than silently retaining an unsafe account.
The only automatic restriction is the named SSMS diagram-helper EXECUTE denial
for the two service users. Other unexpected inherited rights still fail for
review; other vendor principals are unchanged.
The intended accounts must already be dedicated non-administrator logins.

The complete column-name layout of every scoped table is checked against the
retained 29 September schema before granting. All grants and effective-right
checks run in one transaction. Errors roll back before reverting an impersonated
user context. Source business records are never changed, and no archive rows
are scanned by this script. Lock waiting is bounded to ten seconds.
This column-name check does not replace full schema/type/trigger drift review.

## Evidence and remaining work

The handoff was generated on Linux by
`tools/discovery/build_source_read_grants.py` from the retained private
`artifacts/discovery/current-20260929-discovery-account-v3/schema.json`.
The public package contains only generated grant statements and column
identifiers. It includes no production records, module definitions, credentials
or capture files. The original capture files remain on Linux.

Column-name contract SHA-256:
`8c22d0870af0cd3844d3bb3ef9c6866aad76c6f1c48b4ad565717a143f785d56`.
Original script SHA-256:
`f715ce6e775a85bf9e0d5f2cf8812899b6be1bdbe4fbccde678d96001d13e39c`.
Corrected script SHA-256:
`95266629c694cbbebb25383dd9eacf87b9f6c13bd18e7abdc337737933359342`.

The discovery tests pass with 107 cases. The separate
`tools/verification/check_source_read_grants.py` check passed against a disposable
SQL Server 2022 image
`sha256:147ee765ff1db3b86ce6ec05908e51fd0dab2feda5dd85b2721f28c77ca305eb`.
Its tables contain synthetic types and no production records. It checks both
users, Cyrillic identifiers, repeated execution, rollback on schema mismatch,
credential/unrelated-table SELECT denial, INSERT/UPDATE/DELETE/ALTER denial and
rejection of pre-existing out-of-scope reads. The corrected exercise also
creates public diagram grants, verifies their denial for both service users,
preserves an unrelated user's inherited access, and tests detailed errors and
full rollback for vendor procedure rights on each service user and table UPDATE.
The container is removed after
success or failure. The handoff uses SQL Server 2012-compatible syntax.
Synthetic testing alone does not establish production execution. The subsequent
owner result and actual-login checks establish the applied state separately.

Both actual logins' permissions were recaptured on Linux and match the handoff.
Identity/channel checks and bounded SPT940 pilot samples pass. The
[subsequent increment](current-samples-and-binding-continuity-2026-10-02.md)
also collected all eleven hourly families and revalidated original UUTE approvals.
Keep old pilot permission comparisons as
historical evidence; additional rights intentionally invalidate an exact match
to the old 25-column grant script. Do not interpret that expected difference as
an unexplained permission drift.

Access approval is separate from archive time/channel/quality semantics, the
225 pending UUTE content decisions, import acceptance and report parity. Wider
runtime ingestion remains subject to its reviewed mappings and implementation.
No source-write capability is enabled by this read-only handoff.

Microsoft references:
[column-level GRANT syntax](https://learn.microsoft.com/en-us/sql/t-sql/statements/grant-object-permissions-transact-sql)
and [database permission grants](https://learn.microsoft.com/en-us/sql/t-sql/statements/grant-database-permissions-transact-sql).
