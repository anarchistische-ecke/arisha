# DBA evidence collection package — bundle v1 / queries v3

This package collects evidence only. It does not enable application capabilities,
grant permissions, change vendor records, execute vendor procedures or send data
anywhere. A [29 September metadata bundle](../../../docs/discovery/current-source-2026-09-29.md)
was collected with the separate discovery account and passed integrity and
relationship checks. Archive samples and technical/business approval remain open.
The earlier pilot-principal capture is retained as historical evidence.

## DBA handoff

Please return a fresh export of the current Vzljot installation together with:

- Vzljot product/build and installed API documentation/licensed capabilities.
- Capture source identifier, database name, collector, start/end times and any
  concurrent desktop/collection activity that affects consistency.
- An explanation of missing/inaccessible/encrypted metadata. Absence under
  restricted permissions must not be presented as object absence.
- Intended application read-account identity and effective column permissions,
  reviewed by the DBA. If the collection principal differs, provide a separate
  permissions result under the intended read account, with source/time/hash.
- Original DDL export if available; otherwise explicitly record it unavailable.
- Current backup/recovery policy and supported-environment restore evidence.

Do not include passwords, ODBC/JDBC connection strings, private keys or full
configuration files. SQL module definitions and business identities can themselves
be sensitive: transfer through the organization's existing restricted channel.

## Preparation and execution

Prerequisites: Python 3.9+, `pyodbc`, a configured Microsoft SQL Server ODBC driver,
and a DBA-authorized account. The account needs read access only to the explicit
columns queried and adequate metadata visibility. It does not need write access,
`sa`, database ownership or vendor procedure execution. Do not loosen grants to
make missing evidence disappear; record and review limitations instead.

The Python entry point is `tools/discovery/collect_dba_export.py`. Copy the entire
`tools/discovery` directory so its sibling imports and SQL resources remain intact.
The collector reads an ODBC string from `VZLJOT_DISCOVERY_ODBC`; populate that
environment variable locally through the DBA's approved credential mechanism.
Use encryption/certificate validation per the organization's policy. Never pass
credentials as command-line arguments or put them in returned artifacts.

Run from the project/package root, replacing the three descriptive arguments:

```sh
python3 tools/discovery/collect_dba_export.py /restricted/new-export-directory \
  --database ACTUAL_DATABASE_NAME --source-id INSTALLATION_IDENTIFIER \
  --collector COLLECTOR_NAME --samples tools/discovery/dba/samples.example.json
```

The initial sample-selection example is `{}`: it collects schema, identity,
permissions and channel metadata without choosing equipment automatically. Return
that first bundle if device selection needs review. For a subsequent capture,
copy the example to a private file and map fixed archive names to **one to three
actual equipment IDs per table**, chosen from the first export and corroborating
archive evidence. For example, the JSON key is `Table_VKT_7_Present_Hour` and its
value is an array of actual integer IDs, not display names. Do not use guessed IDs.

Each chosen device contributes at most 36 earliest and 36 latest stored rows;
overlap is deduplicated. These samples preserve timestamp/channel values and are
not exhaustive numerical, gap or quality evidence. Later reference-run inputs
need the exact reporting period, not merely these samples.

## Query contract

| File/output | Scope |
| --- | --- |
| `environment.sql` / `environment.json` | SQL version/edition, database configuration, observed server offset, collection principal and metadata visibility |
| `schema.sql` / `schema.json` | Four arrays: columns/defaults/computed definitions, indexes/keys, foreign keys, module definitions |
| `identity.sql` / `identity.json` | Address, node, device, attachment, scheme, type and TGK01 selection projections; original stable IDs and explicit nulls |
| `channels.sql` / `channels.json` | Eleven fixed archive families and vendor unit catalogue links |
| `permissions.sql` / `permissions.json` | Effective column SELECT and object UPDATE/DELETE indicators for the **collecting principal** |
| Generated bounded queries / `readings.json` | Fixed-table, metadata-column queries for explicitly selected equipment; unavailable/unselected archives recorded |
| `manifest.json` | Format/query versions, collector/source, timestamps, file SHA-256, row counts, query/tool hashes and sample selection |

The expected database must exactly match the connected database. Lock timeout is
10 seconds; query timeout is 60 seconds; connection timeout is 15 seconds. There
are no automatic retries, dirty reads, full archive count scans or isolation-level
changes. Inventory/schema collection is unbounded by row count because complete
identity relationships are needed. Choose an appropriate DBA collection window.

Separate queries are **not** a transactionally consistent whole-database snapshot.
The manifest explicitly records this. The DBA must explain consistency limitations
or supply evidence from a consistent authorized copy; do not edit manifest flags
to manufacture acceptance. SQL server offset alone does not establish archive
timestamp semantics or the Vzljot product version.

An error leaves partial files without a complete manifest. Use a **new directory**
for retry. Existing evidence is never overwritten. Driver diagnostics are not
printed because they can disclose connection details. Missing tables or changed
required columns can stop collection; return the limitation rather than patching
vendor schema. Directory/file modes are restricted on POSIX; set equivalent
restricted ACLs explicitly on Windows.

## Offline intake and drift comparison

After receiving the bundle, preserve its bytes and run:

```sh
python3 tools/discovery/discovery_bundle.py /restricted/received-export \
  --baseline-schema artifacts/discovery/backup-20260922/schema.json \
  --baseline-identity artifacts/discovery/mapping-20260923/identity.json \
  --output artifacts/discovery/current-intake-NEW.json
```

Exit 0 means checks passed without recorded unknowns; 1 means failed checks or
outstanding evidence; malformed input also exits nonzero. **No exit status approves
a capability.** A normal first collector run has unresolved product-version,
account-review and cross-query-consistency evidence. Keep the associated DBA
attestation separately rather than rewriting the original bundle.

The result contains file integrity/relationship errors, missing metadata, sample
coverage limitations, inventory ID differences and schema definition changes.
Changes carry conservative inventory/readings/reporting/future-write review tags.
Review added/removed schema objects only after confirming complete visibility.
Two identical counts cannot establish parity. Definition fingerprints ignore row
ordering, JSON key order, absent-versus-null optional metadata and CRLF-versus-LF;
other definition differences remain visible. The fingerprint version is 1 and
is evidence only, not a runtime-approved mapping version.

Keep returned data and detailed drift reports private. The live application and
existing restored-database collector configuration remain unchanged.

## Least-privilege decision required

Approve specific operational columns or reviewed projection views for reading;
never broad access to vendor credential fields. Determine future write rights
only after the API capability/trigger review. No general DELETE grant is proposed.
Any reassignment path that deletes `NodeEquip` remains blocked until an approved
operation proves preservation of dependent schemes and other devices' links.

## SQL Server 2012 compatibility

Queries now return ordinary rowsets; no server JSON functions are required. The
Python client preserves nulls, zeros, original column names and identity arrays.
`decimal`/`numeric` values serialize as exact strings to prevent binary-float
rounding; binary values use `0x` hex and dates/times use ISO 8601 without an
inferred timezone. These encodings are recorded in query-version-2 manifests.
Query version 3 adds `EquipTGK01.ID`, its actual primary key. `EquipID` is a
nullable device reference and can repeat; every TGK01 row must be preserved.
Existing discovery accounts need the DBA to add the single-column ID grant from
the updated proposal. The validator accepts historical versions 1 and 2 but
records missing TGK01 row identities as unknown and excludes them from keyed drift
comparison. It never substitutes device IDs for row IDs.

Inventory comparison canonicalizes the two scheme datetime fields so JDBC's
omitted zero seconds do not become false changes. It preserves timezone presence,
actual timestamp differences and the original evidence bytes.

The optional Java 21 `java/Sql2012Evidence.java` bridge runs the same fixed
queries using the deployed Microsoft JDBC driver. `capture_jdbc_evidence.py`
uses an existing application's read-only SQL credentials without printing them,
retains successful datasets and explicit sanitized failures, and never publishes
a partial capture as a complete DBA bundle. Its current host runner targets the
`vzljot-operations_default` Docker network. Compile the bridge separately, put
its class beside `mssql-jdbc.jar` in private `artifacts/sql-probe/`, and invoke
the runner with an explicit container name and a fresh output directory.

For complete discovery, review `discovery-read-grants.sql.review` for a separate
DBA-provisioned discovery principal. It is a proposal, never executed by tools.

## Creating the discovery account

If the grants-only proposal reports `DBA must provision the separate discovery
user first`, it stopped before applying its grants. Use `discovery-setup.sql`
in SSMS as a DBA: replace the password placeholder at the top with a unique strong
password, then run the entire file. It creates the SQL login if absent, maps its
database user and applies the same explicit read-only grants in a transaction.
Rerunning it does not reset an existing login password. A conflicting user/login
mapping fails for DBA review instead of silently remapping another principal.
Keep the password in the administrative credential store, not in chat or Git.
Neither setup nor grants scripts are executed by the collector.

## Use the separate login from Linux

After running the SSMS setup, save its password privately on the Linux host:

```sh
ssh -t homeserver-ts 'cd ~/vzljot-operations && python3 tools/discovery/configure_discovery.py'
```

The hidden prompt writes `.discovery-credentials.json` with mode 0600. It is
excluded from Git and Docker build contexts; the application login is unchanged.
Do not paste the password into a shell command or a chat. Then run on Linux:

```sh
python3 tools/discovery/capture_jdbc_evidence.py artifacts/discovery/current-NEW \
  --container vzljot-operations-app-1 \
  --credentials-file .discovery-credentials.json \
  --source-id VzljotSp-DESKTOP-MRKCO91
python3 tools/discovery/discovery_bundle.py artifacts/discovery/current-NEW \
  --output artifacts/discovery/current-intake-NEW.json
```

A metadata bundle is published only when environment, schema, identities, channels
and permissions all return successfully. It contains explicit NOT_SELECTED archive
samples: no archive readings are collected by this bridge. Intake keeps product
version, application-account permission review, cross-query consistency and
business/time approvals open. Nonzero intake status can indicate those known
gaps; inspect the report rather than claiming acceptance. Keep this evidence on
Linux. Server capture and diagnostic commands must not copy credentials or raw
source data to the Mac.

## Expanded operational read handoff — 1 October 2026

For the owner's requested wider project read access, use the tested
[SSMS handoff](../../../docs/discovery/source-read-access-handoff-2026-10-01.md)
and [grant file](../../../deploy/sql/source-read-grants-20261001.sql).
It targets both existing source users with explicit operational/catalog and
telemetry columns, checks captured layouts and effective permissions, and commits
only if the checks pass. It creates no accounts and changes no passwords.
Production application flags, source records and other users' grants are unchanged.
This DBA action has now succeeded and been verified against production.
The first attempt on 2 October rolled back with error 50007 caused by inherited
`public` EXECUTE on SSMS diagram helpers. Use the corrected revision of the same
file: it denies those helpers only to the two service users before verifying
the read grants. The owner subsequently supplied `READ_GRANTS_VERIFIED`; both
real JDBC logins passed [live verification](../../../docs/discovery/source-read-verification-2026-10-02.md).
Wider sampling, semantics and product/business acceptance remain separate.

## JDBC archive sampling — 2 October 2026

The JDBC collector now accepts a private mode-0600 selection file mapping fixed
hourly archive names to one to three actual integer IDs each. Corroborate these
IDs against current inventory and archive evidence, then run on Linux:

```sh
python3 tools/discovery/capture_jdbc_evidence.py artifacts/discovery/current-NEW-with-samples \
  --container vzljot-operations-app-1 \
  --credentials-file .discovery-credentials.json \
  --source-id VzljotSp-DESKTOP-MRKCO91 \
  --samples-file /private/explicit-selection.json
```

Metadata is recaptured first. Unknown owners, unsafe columns or missing enabled
owner/key indexes prevent unsupported sampling. Each owner contributes at most
72 rows. Raw timestamps/nulls/zeros and query/selection hashes are retained.
The collector does not choose equipment or approve semantic mappings.
See [current samples and continuity](../../../docs/discovery/current-samples-and-binding-continuity-2026-10-02.md)
for the production run across all eleven families.
