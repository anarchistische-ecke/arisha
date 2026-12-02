# Device attachment replacement rehearsal

The rehearsal copies the stopped [Vzljot discovery restore](backup-restore-2026-09-22.md)
into an isolated Docker volume. It marks the disposable database, checks
the retained `NodeEquip` delete trigger, and exercises the transaction as a
principal with attachment insert and delete permission and no scheme mutation
rights. The original volume stays read-only during the copy.

```sh
python3 tools/discovery/run_attachment_rehearsal.py \\
  artifacts/verification/vzljot-attachment-new
```

The fixture exercises six cases.

| Case | Required result |
| --- | --- |
| Destination absent | Insert the existing destination node's attachment, remove both superseded links, verify the destination, and roll back to the original links. |
| Destination absent, commit | Insert the destination attachment, remove both superseded links, commit, and reread the inserted attachment identity. |
| Destination attachment exists | Reuse its identity, remove both superseded links, commit, and verify that it is the only remaining link. |
| Superseded links referenced only by a scheme | Refuse before changing attachments. |
| Superseded links referenced only by a scheme parameter | Refuse before changing attachments. |
| Attachment fingerprint changed | Refuse before changing attachments. |

The runner verifies other equipment attachments, all scheme and scheme
parameter rows, and all nodes before the transaction can commit. It checks
those same invariants after both commit and rollback. The evidence contains
scenario outcomes, dependency types, row counts and trigger and probe hashes.
The two dependency cases select separate devices from the retained rows.
Their evidence requires the expected reference type and the absence of the
other type across all superseded links.

Production reassignment requires reviewed destination bindings, an approved
adapter, repeats against the installed schema and grants, and integration
with command reconciliation, snapshot refresh and audit. The rehearsal
exercises SQL Server behavior on the disposable copy.

## Source dependency read

The application query reads one statement snapshot from SQL Server and
returns one row for each current attachment. It checks whether the device
and destination still exist and reports scheme and parameter references by
attachment. Arisha compares the exact source attachment and node pairs with
its local snapshot before showing source results.

```sh
python3 tools/discovery/run_reassignment_dependency_read.py \
  artifacts/verification/vzljot-attachment-source-read-new
```

The runner uses the application SQL on the isolated restore with column-level
SELECT grants. It exercises scheme-only and parameter-only references,
multiple attachments, an unattached device and a missing destination. The
evidence contains counts, verification flags and the application query hash.

`VZLJOT_REASSIGN_SOURCE_REVIEW_ENABLED` defaults to false. Production source
review also requires the inventory permit for the same installation and
approval for the source principal to read the query's columns, including
`MeasureSchemeParam.NodeEquipId`. This check supplies preview evidence.
The application records command reconciliation and publication using verified source evidence.
Production reassignment requires installed adapter qualification and acceptance.

## Java transaction candidate

The JDBC rehearsal runs the candidate's Java transaction and prepared
statements against the disposable SQL Server restore. It creates a restricted
fixture identity with attachment insert and delete grants and the SELECT
columns used by the transaction. The Java process shares the clone's
loopback-only network namespace.

Compile the Java 21 test classes and pass the Maven-resolved Microsoft driver
JAR to the runner.

```sh
mvn -B -f backend/pom.xml -DskipTests test-compile
python3 tools/discovery/run_reassignment_jdbc_rehearsal.py \
  artifacts/verification/vzljot-reassignment-jdbc-new \
  --jdbc-driver /path/to/mssql-jdbc.jar
```

The runner emits scenario outcomes and hashes of the driver, transaction,
prepared statements and retained trigger metadata. It verifies that the
transaction preserves unrelated attachments, schemes, parameters and nodes.
It exercises a new destination, an existing destination, each dependency
blocker, a stale plan, a changed contract, rollback after insertion, loss
of the committed readback, and an expired deadline.

Production registration still requires the reviewed installed source,
effective grants, approved trigger and schema metadata, and a trusted
write connection. Attempt-specific inspection requires authoritative
evidence from the installed source for uncertain outcomes.

The Java source qualification uses the active write connection. It compares
the database and original login with the expected values, checks the dedicated
login's effective permissions, and fingerprints the five attachment-related
tables and their keys, foreign keys and trigger definitions. It requires database
metadata visibility to detect hidden definitions and broader grants. The
rehearsal exercises a matching source, missing and extra write grants, and
a changed trigger. The approved metadata hash is fixture evidence.

The retained database exposes vendor procedures through its public role.
The disposable setup denies execution of those procedures to the dedicated
fixture identity. Existing users keep their grants. The qualification accepts
the database's built-in catalog visibility and requires inherited vendor
execution grants to be ineffective for the writer.

## Production registration

The production gateway requires the existing FULL inventory permit plus
`VZLJOT_REASSIGN_WRITE_ENABLED`. Staff confirmation has a separate
`VZLJOT_REASSIGN_CONFIRMATION_ENABLED` switch. Both default to false.

The read-only write permit is installed under `/app/inventory-permit` and
pinned by `VZLJOT_REASSIGN_WRITE_PERMIT_SHA256`. It uses
`version` = `reassignment-write-permit-v1`, `decision` =
`APPROVE_DEVICE_REASSIGNMENT_WRITE`, and `fixtureOnly` = false. The permit binds
the installation ID and inventory policy, dedicated writer and trust-store
identity, qualified source metadata, exact running image, and installed
qualification and recovery evidence. The writer uses validated TLS with the
configured trust store. The gateway exposes a contract when one installed
attempt-evidence provider supports the permit's recovery evidence. The
application package still needs an installed evidence provider and approved
source evidence before confirmation can be enabled.

## Transaction outcome capture rehearsal

Run the probe on an isolated copy of the retained SQL Server instance.
The probe creates a separate synthetic database on the copy.

```sh
python3 tools/discovery/run_reassignment_recovery_rehearsal.py \
  artifacts/verification/vzljot-reassignment-recovery-xe-new
```

The SQL Server 2022 engine (16.0.4195.2) captured
`sqlserver.sql_transaction` events in an Extended Events file while Common
Criteria Compliance was disabled. The probe writer could insert synthetic
rows and lacked `VIEW SERVER PERFORMANCE STATE`. An administrator collected
the file and matched each terminal event on `CURRENT_TRANSACTION_ID()`,
the session's 16-byte `CONTEXT_INFO` marker, database ID and writer principal.
The file contained a distinct outer commit, explicit rollback and rollback
on client disconnect. A savepoint rollback followed by outer commit still
reported a commit. A nested commit followed by disconnect reported only the
outer rollback. A separate connection found exactly the two committed rows,
and the capture reported zero dropped events and buffers.

Evidence is retained in
`artifacts/verification/arisha-reassignment-recovery-xe-20261202T182004Z/evidence.json`.
Missing, duplicate, or conflicting terminal events leave the disposition
unknown.

The JDBC writer now sets the attempt's UUID as a binary session marker on
its unpooled write connection, after both contract checks and before the
first vendor mutation. The Java rehearsal reads the marker and transaction
ID before each mutation. It holds those coordinates constant and checks the
exact attachment link identity on a separate connection after commit.
Extended Events distinguished a rollback after insertion from a real commit
whose acknowledgement or readback failed. An injected marker failure left
the original attachment set intact. The same JDBC runner command above
produces these results and the captured terminal records. Evidence is retained
in `artifacts/verification/arisha-reassignment-jdbc-xe-20261202T182555Z/evidence.json`.

Migration V39 retains the SQL transaction ID and exact precommit link in
separate committed PostgreSQL journal entries. The source writer must have
both entries before commit. Failure to store the binding prevents
mutation, and failure to store the locked link requires rollback.
The expanded rehearsal verifies both paths and records the source
rollback after the precommit failure in
`artifacts/verification/arisha-reassignment-jdbc-journal-20261202T184204Z/evidence.json`.

A disposable SQL Server probe verified a certificate-signed procedure
that grants its caller access to one parameter-bound outcome query.
The restricted caller was denied direct access to the Extended Events
file and received no result for a wrong marker.
The probe and result are under
`artifacts/verification/arisha-reassignment-reader-permission-20261202T184659Z/`.

### Recovery reader

The DBA template at `tools/discovery/dba/reassignment_recovery_outcome.sql`
installs `master.dbo.ArishaReassignmentOutcome` for one reviewed source
database, writer login and dedicated Extended Events file pattern.
Install and sign it in master. The signature's certificate login receives
`VIEW SERVER PERFORMANCE STATE`. The application recovery login receives
`EXECUTE` on the procedure in master and column-level `SELECT` on
`dbo.NodeEquip (Id, NodeId, EquipId)` in the writer database. The SQL Server
probe verified that the caller could obtain commit and rollback outcomes
while direct file access was denied. Its evidence is under
`artifacts/verification/arisha-reassignment-signed-reader-20261202T185938Z/`.
The actual Java provider also verified commit, rollback, a wrong marker
and independent attachment readback over certificate-validated TLS
against a loopback fixture. Results and fixture sources are at
`artifacts/verification/arisha-reassignment-recovery-tls-20261202T190843Z/`.

Set `VZLJOT_REASSIGN_RECOVERY_INSTALLATION_ID`,
`VZLJOT_REASSIGN_RECOVERY_USER`, `VZLJOT_REASSIGN_RECOVERY_PASSWORD`,
`VZLJOT_REASSIGN_RECOVERY_QUALIFICATION_SHA256`,
`VZLJOT_REASSIGN_RECOVERY_LEDGER_DATABASE` and
`VZLJOT_REASSIGN_RECOVERY_LEDGER_EPOCH` from the installed qualification.
Also set `VZLJOT_REASSIGN_RECOVERY_SOURCE_FORK` and
`VZLJOT_REASSIGN_RECOVERY_LEDGER_FORK` to the reviewed recovery fork UUIDs.
The recovery login is separate from the inventory and
writer logins. It uses the writer's pinned SQL host, port, database and
TLS trust store. The write permit's `recoveryEvidenceSha256` is the
lowercase SHA-256 of the UTF-8 fields below, joined by a single `|`
without a trailing newline.

1. The literal `ARISHA-REASSIGNMENT-READER-4`.
2. The canonical installation UUID.
3. The writer identity SHA-256 from the write permit.
4. The exact recovery login.
5. The installed recovery qualification SHA-256.
6. The exact Arisha receipt database name.
7. The canonical receipt epoch UUID.
8. The canonical source recovery fork UUID.
9. The canonical ledger recovery fork UUID.

Before enabling production writes, qualify retention across engine
restarts and failover, reader grants and query latency against the
installed source, exact attachment readback and trigger behavior when
the writer sets the session marker.

### Hard-stop recovery rehearsal

```sh
python3 tools/discovery/run_reassignment_recovery_restart.py \
  artifacts/verification/vzljot-reassignment-restart-new
```

The runner starts a network-isolated SQL Server 2022 container with an
empty database and synthetic attachments. It flushes one commit and one
rollback to the event file, commits another insert with capture still
buffered, and verifies a fourth transaction has logged an insert and
remains active. It hard-stops the container, confirms exit status 137,
restarts it and calls the same certificate-signed procedure again. The
capture uses `STARTUP_STATE=ON`, `NO_EVENT_LOSS`, and infinite dispatch
latency to reproduce the buffer-loss window.

The signed reader returned identical digests for the two flushed
outcomes. The committed but unflushed row survived without a matching
event. The interrupted row disappeared during database recovery and
its terminal event was also absent. Keep these attempts in review
unless authoritative attempt evidence is recovered. This fixture covers
a single instance and the deliberately buffered configuration.
Evidence is at
`artifacts/verification/arisha-reassignment-restart-20261202T191752Z/evidence.json`.

### Atomic receipt rehearsal

```sh
python3 tools/discovery/run_reassignment_atomic_receipt.py \
  artifacts/verification/vzljot-reassignment-atomic-receipt-new
```

The disposable SQL Server fixture uses one synthetic attachment database
and a separate receipt database. A restricted writer locks the attempt
UUID with a transaction-owned application lock in the receipt database.
The same transaction inserts the destination attachment, deletes the
superseded attachment and inserts the exact replacement link ID in the
receipt database. The procedure refuses an insert without the attempt lock.
A separate reader returns in-flight if it cannot acquire that same lock.
Once it acquires the lock, it reads the committed receipt if one exists.

After a hard stop and restart, both the committed replacement and its
receipt survived. The interrupted attempt had logged writes in both
databases, and recovery rolled back both. Explicit rollback also
preserved the original attachment. The writer could not directly read
the receipt table and the reader could not directly write it. Evidence is at
`artifacts/verification/arisha-reassignment-atomic-receipt-20261202T192316Z/evidence.json`.

To use receipt absence as evidence in Arisha, the writer must acquire
the source attempt lock before persisting the PostgreSQL binding, and the
active lease must prevent reuse of a settled attempt. The installed
approval must bind both databases. Recovery must establish their continuity
across restore and failover before using absence to resolve a command.
Verify the installed availability group requirements for cross-database
transactions. [SQL Server availability group transaction documentation](https://learn.microsoft.com/en-us/sql/database-engine/availability-groups/windows/transactions-always-on-availability-and-database-mirroring)

The JDBC writer now enforces the same ordering. It calls
`dbo.FenceAttempt` on its source connection before it records the binding
in PostgreSQL. After PostgreSQL records the exact precommit attachment,
the same SQL Server transaction calls `dbo.StoreReceipt` before commit.
Install these procedures into the dedicated database using
`tools/discovery/dba/reassignment_atomic_receipt.sql`. The writer receives
`EXECUTE` on the two procedures and connects to the ledger as a mapped
user. The approval hash binds the ledger database and its epoch. Verify
the installed database settings for durable commits and test backup,
restore and failover for both databases before issuing write approval.

The restricted JDBC rehearsal verified all receipt fields, including
attempt, command, contract, SQL transaction and exact link. The case
with failure after the receipt write rolled back both the receipt and
the attachment change. Lost acknowledgement and lost readback still
left committed receipts. Evidence is at
`artifacts/verification/arisha-reassignment-jdbc-atomic-20261202T230233Z/evidence.json`.
Grant the recovery login `EXECUTE` on `dbo.ReadAttemptReceipt` in the
receipt database. The procedure checks the approved epoch, takes a shared
lock on the attempt and verifies the command, contract, transaction and
device. Arisha requires the exact receipt link to match both the precommit
journal and the writable source readback. When the receipt is missing,
the procedure checks both approved recovery forks while it holds the
attempt lock. On a qualified standalone instance, Arisha can offer
“not applied” if the exact original attachments are still present.
Other topologies require a signed rollback record when a receipt is
missing. Mismatched and unavailable evidence leaves the command in
review. The disposable SQL rehearsal
exercised the procedure across a hard stop, and the restricted JDBC test
resolved the commit without a commit event over certificate-validated TLS.
Evidence is at
`artifacts/verification/arisha-reassignment-receipt-reader-20261202T231300Z/evidence.json`
and `artifacts/verification/arisha-reassignment-receipt-tls-20261202T231345Z/evidence.json`.

The restore rehearsal showed that restoring a backup taken before the
attempt can remove the receipt while retaining the configured epoch and
database identity. The SQL Server recovery fork changed in the rehearsal.
A separate signed-module probe exposed the two reviewed recovery fork
GUIDs without granting the recovery login direct database visibility.
Evidence and runnable probes are under
`artifacts/verification/arisha-receipt-restore-lineage-20261202T231437Z/`
and `artifacts/verification/arisha-receipt-fork-permission-20261202T231703Z/`.

Install `tools/discovery/dba/reassignment_lineage.sql` in master with the
exact source and ledger database names. Sign it using a certificate whose
login has `VIEW ANY DATABASE`. Map the writer and recovery logins to
users in master and grant those users `EXECUTE` on
`dbo.AssertArishaReassignmentLineage`. The procedure checks both approved
forks and requires both databases to be online and writable with delayed
durability disabled. The writer checks it before binding the attempt and
again before storing the receipt. Recovery checks it before evidence
queries and while the source readback locks are held. If a database is
restored or the fork changes after failover, the previous approval
requires requalification before new writes or automated evidence checks.

The signed guard refused an older ledger restore and forced delayed
durability independently on either database. The restricted JDBC writer
rehearsal confirmed that either fork mismatch stopped the attempt before
the PostgreSQL binding or attachment mutation. Matching forks also passed
the independent TLS reader check. Evidence is at
`artifacts/verification/arisha-lineage-guard-restore-20261202T232537Z/evidence.json`,
`artifacts/verification/arisha-reassignment-jdbc-lineage-20261202T232537Z/evidence.json`
and `artifacts/verification/arisha-reassignment-lineage-tls-20261202T232555Z/evidence.json`.

The settlement rehearsal uses the installed receipt procedure on a
disposable standalone instance. It refused an active attempt, observed
settled absence after explicit rollback and after a hard stop, and
refused the old ledger restore. The restricted TLS rehearsal then
verified that Arisha can recover both a confirmed commit and a settled
“not applied” outcome with zero matching Extended Events records.
Evidence is at
`artifacts/verification/arisha-reassignment-settled-absence-20261202T233606Z/evidence.json`
and `artifacts/verification/arisha-reassignment-settled-tls-20261202T233630Z/evidence.json`.
Installed qualification must establish that storage rollback procedures
preserve the approved recovery lineage or revoke the approval before
restarting the writer or reader.

### Installed login preflight

Run the DBA preflight once as the intended writer, with
`PreflightRole=WRITER`, and once as the intended recovery login, with
`PreflightRole=RECOVERY`. Use the same reviewed SQL Server endpoint,
source and ledger database names, ledger epoch and recovery forks.
Supply the role's actual login as `ExpectedLogin`. Supply SQL-escaped
literal contents for reviewed names and use a ledger name accepted
by Arisha's configuration. Use the approved certificate and the
login's private credential mechanism. [Microsoft sqlcmd documentation](https://learn.microsoft.com/en-us/sql/tools/sqlcmd/sqlcmd-utility)

```sh
sqlcmd -S "$endpoint" -d "$source_db" -U "$login" -N -b -l 5 -t 10 -y 0 -w 65535 \
  -i tools/discovery/dba/reassignment_installed_preflight.sql \
  -v PreflightRole="$role" ExpectedLogin="$login" \
     SourceDatabase="$source_db" LedgerDatabase="$ledger_db" \
     SourceFork="$source_fork" LedgerFork="$ledger_fork" LedgerEpoch="$ledger_epoch" \
  > "$record"

python3 tools/discovery/verify_reassignment_installed_preflight.py \
  --writer writer.json --recovery recovery.json > paired.json
```

The writer probes the attempt fence in a transaction and rolls it back.
The recovery login checks its attachment column grants and exercises
the signed event query with a fresh marker. Both executions verify
lineage and ledger permissions. The pair verifier requires the same
source identity, ledger identity, forks, epoch and absence mode with
distinct logins. Its report includes the SHA-256 of both raw records.

Use the paired report in the installed qualification alongside the
writer schema and effective-grant result, reviewed recovery procedure
and topology-specific restore and failover evidence. Issuing the
write permit is a separate approval decision. A disposable rehearsal
accepted both scoped logins and rejected the wrong login, direct table
and column-level ledger access, and an extra recovery attachment
update grant. It verified that the two preflights left both tables
empty. Evidence and the fixture runner are under
`artifacts/verification/arisha-installed-preflight-20261202T234845Z/`.
