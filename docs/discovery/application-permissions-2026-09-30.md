# Current application read-account scope — 30 September 2026

The existing production application login was captured on `homeserver-ts` at
01:19:43–01:19:50 UTC using the fixed query-version-3 JDBC discovery bridge.
No grants, vendor records, application credentials or integration flags changed.
The private capture is
`/home/appserver/vzljot-operations/artifacts/discovery/app-account-20260930/`.

The permission comparison is retained only on Linux at
`artifacts/discovery/permission-scope-20260930.json` (SHA-256
`87ccc138aff57b7be86145f0a3c5d2234de8c63bd0175a8d801181640ed44e5c`).
It compares the application account with the 29 September separate discovery
account and parses the reviewed pilot grant script. The comparison tool is
`tools/discovery/assess_permission_scope.py`; its 98-test discovery suite passed.

| Captured scope | Application login | Discovery login |
| --- | ---: | ---: |
| Visible permission rows | 96 | 1,008 |
| Visible tables | 8 | 22 |
| Effective selected columns | 25 | 40 |
| Visible rows with object UPDATE or DELETE | 0 | 0 |

The application's 25 selected columns exactly match
`deploy/sql/pilot-read-grants.sql`. This selection is unchanged from its
28 September capture. Five application-only selections are the pilot
`Table_SPT940_Present_Hour` owner/time/t1/t2 columns. The discovery login has
20 selected identity/metadata columns absent from the application login,
including MeasureScheme, Scheme and TGK01 fields. The two accounts serve
different scopes; neither set is a superset of the other.

The application's environment, restricted schema and permissions queries
succeeded. Its full identity and channel queries returned SQL error 229, so it
cannot be used as the current full-inventory collector. The fixed permissions
query covers only visible columns in selected `dbo` tables. Zero reported
UPDATE/DELETE rows do not prove absence of every possible right or validate
the intended future grant policy. A DBA still needs to review effective rights,
metadata visibility and any expanded read path. No wider inventory read was
enabled by this comparison.

Evidence hashes:

| Private/server artifact | SHA-256 |
| --- | --- |
| Application `capture-status.json` | `84efeed8f0389627604f7982e4641150ec0668960f84e53d204a30b9a3c3651d` |
| Application `permissions.json` | `93cdafd6a4b1ab36bce31cb639dfe99ccbbd1aaa9faee963eee4346843eb3693` |
| Discovery `permissions.json` | `7e1e6b7415331a00dcfb871501e3d32cc2ed565d2e5349487e039537b9a8d5c0` |
| Pilot grant script | `580b8647d27b8f55bb90f1458c1e0e6c5520c28b9f6d5b3d51e5e01f4c1b01cc` |

## Recheck — 1 October 2026

At 18:55:06 UTC the production application login was captured again with the
same fixed query bundle. Identity and channel collection still returned SQL
Server error 229. Environment, restricted schema and permissions collection
succeeded. The permission result is byte-identical to 30 September: 96 visible
rows, eight visible tables and exactly the 25 selected pilot columns, with no
reported object UPDATE/DELETE rights in this fixed scope. Comparison against the
retained separate discovery login again passed the pilot-grant match.

Private evidence remains only on `homeserver-ts`:

| Private/server artifact | SHA-256 |
| --- | --- |
| `artifacts/discovery/app-account-20261001-read-scope/capture-status.json` | `1f0e95f8a755c0af92de3aef08fded9db730df836538725860e82a83e42d08ce` |
| `artifacts/discovery/app-account-20261001-read-scope/permissions.json` | `93cdafd6a4b1ab36bce31cb639dfe99ccbbd1aaa9faee963eee4346843eb3693` |
| `artifacts/discovery/permission-scope-20261001.json` | `7fa40d6bb5417d06775713e5007fbeddd1ac1d6c9b8569273dc1f6c7c1771e82` |

The first collector attempt failed before querying SQL because its container
user could not read the operator's private query directory. The diagnostic
container now runs as the invoking operator's UID/GID, preserving private file
modes. The subsequent successful capture confirms the separate SQL permission
restriction. This changes no production application identity, source grant or
source record.

The owner has authorized continued project implementation and read-only source
investigation. The remaining access decision is a DBA-reviewed expansion of the
application's least-privilege SQL read scope, together with any missing grants.
It is not a requirement to ask the owner again before each already-authorized
read. Credentials currently available do not establish unrestricted access to
the whole database. Archive time/channel/quality meanings and business UUTE
mapping are separate acceptance decisions; permission to SELECT does not decide
those meanings.


An [expanded read-grant handoff](source-read-access-handoff-2026-10-01.md) was
subsequently prepared at the owner's request. It is tested against a disposable
SQL Server and covers operational/catalog data and known telemetry tables for
both existing source users. Production execution and fresh live verification
remain pending; this preparation does not change the rechecked 25-column result.
The owner's first SSMS execution on 2 October failed with error 50007 and rolled
back. Metadata-only diagnosis found SSMS diagram helpers granted to `public`,
inherited by both users. The handoff now restricts those helpers for the two
users and preserves its vendor/write checks; the corrected execution is pending.

## Applied expansion — 2 October 2026

The owner subsequently supplied `READ_GRANTS_VERIFIED`, `ScopedTables = 103`.
[Actual-login verification](source-read-verification-2026-10-02.md) passed for
both accounts: exactly 9,445 readable columns on 103 tables, no extra table
reads, no effective source DML or vendor execution, and eight diagram EXECUTE
denials. Full identity and channel captures now succeed. The preceding
25-column assessment is historical. Bounded SPT940 samples return identical
72-row results through both accounts. Wider mappings and acceptance remain open.
