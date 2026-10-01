# Production source read verification — 2 October 2026

Status: **DBA grant applied and both actual logins verified**. The owner supplied
`READ_GRANTS_VERIFIED`, `ScopedTables = 103`, for the two existing users. Both
real JDBC logins were then checked from `homeserver-ts` with encryption and
certificate validation. Raw captures, source rows and module definitions remain
private on Linux; credentials were not printed or transferred.

The applied [handoff](source-read-access-handoff-2026-10-01.md) has SHA-256
`95266629c694cbbebb25383dd9eacf87b9f6c13bd18e7abdc337737933359342`.
Regeneration from the new live schema reproduces its exact bytes. The
column-name contract is unchanged.

| Actual login check | Application | Discovery |
| --- | ---: | ---: |
| Scoped tables / readable columns | 103 / 9,445 | 103 / 9,445 |
| Visible `dbo` columns checked | 10,304 | 10,304 |
| Successful `SELECT TOP(0)` queries | 103 | 103 |
| Extra table/column reads outside the handoff | 0 | 0 |
| Effective `dbo` DML, column UPDATE, procedure or scalar-function EXECUTE | 0 | 0 |
| SSMS diagram helpers with EXECUTE denied | 8 | 8 |

Both accounts have exactly CONNECT and VIEW DEFINITION at database scope.
Database CONTROL, server CONTROL SERVER, sysadmin, db_owner, db_datawriter,
db_securityadmin, db_accessadmin and db_ddladmin checks return zero. Credential
and configuration fields remain outside the readable set. No data-write or
vendor-procedure execution was attempted; checks inspect permissions and execute
empty SELECTs.

Private evidence: `artifacts/discovery/live-read-verification-20261002-v2/`,
including the exact SQL and `verification-summary.json`. Raw result hashes:
application `6539be07986e67d34143b1a94229bdd9bf850cd80b9d3793b286f014b0494ada`,
discovery `59a3f318e72c4882bb6312cecddc43950e58402a91ebaedfdf73bb8919947c57`.
The initial attempt used an invalid server permission argument and returned
NULL, which was not treated as denial. The successful v2 check uses
`HAS_PERMS_BY_NAME(NULL,NULL,'CONTROL SERVER')` and returns zero for both logins.

## Fresh discovery and pilot samples

All ordinary metadata datasets now succeed under both accounts, including the
application identity/channel queries that previously returned error 229.
Captures ran at 00:33–00:34 Moscow on 2 October (21:33–21:34 UTC on 1 October).
Their schema, identity and channel hashes agree. Integrity and relationships
pass. Compared with 29 September, there are zero schema changes, one added
device and no changed or removed existing inventory rows.

Counts: 10,304 columns, 1,104 index-column rows, 157 foreign-key rows, 630 modules,
40 addresses, 386 nodes, 2,247 devices, 2,269 attachments, 385 schemes,
95 scheme catalogue rows, 352 types, 85 TGK01 selections and 907 channels.
Captures are `artifacts/discovery/app-account-20261002-expanded-read/` and
`artifacts/discovery/discovery-account-20261002-expanded-read/`. The intake is
`artifacts/discovery/discovery-account-20261002-expanded-read-intake.json`.
Shared schema SHA-256:
`0224b4f780902e261e7d2bf1237868e6033d36d38307fcc3b796e11d95ddf479`.
Shared identity SHA-256:
`62196ec6113e633ea3493c4fc01d9620a028c962ad774fa75ed9ad846594c352`.

Each account read 36 earliest plus 36 latest rows for the existing SPT940 pilot,
Equip 413, using the bounded sample SQL builder. Both returned 72 distinct keys
with identical content SHA-256:
`b6f919c43b3eb210ef6d0d1ccd5a4c87c506fe665879a82505b5d1454448d886`.
Raw values and queries remain at `artifacts/discovery/pilot-bounded-samples-20261002/`.
The production monitor returned OK with no failures after these checks.

## Remaining evidence

The operational read-grant step is complete. At this initial verification,
other family samples and binding revalidation were pending; the
[subsequent increment](current-samples-and-binding-continuity-2026-10-02.md)
collected all eleven families and revalidated all 183 approvals unchanged.
Product/build evidence, cross-query consistency,
channel/time/quality decisions, wider import and report
parity remain open. Runtime ingestion remains the existing narrow pilot.

The immutable metadata bundle still records NOT_SELECTED samples and its
conservative account-review flag; this separate report records the completed
access review without rewriting capture or manifest flags. The old 183 approved
UUTE matches remain bound to their original packet; the subsequent continuity
report revalidated them without importing. That packet's 225 unresolved rows remain
pending; the new device does not automatically change or approve its decisions.
