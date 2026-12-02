package ru.vzljot.platform.inventory;

import com.microsoft.sqlserver.jdbc.SQLServerDataSource;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import ru.vzljot.platform.inventory.ReassignmentPreviewService.CommandPlan;
import ru.vzljot.platform.inventory.ReassignmentPreviewService.ExpectedLink;
import ru.vzljot.platform.inventory.ReassignmentWriteGateway.Attempt;
import ru.vzljot.platform.inventory.ReassignmentWriteGateway.Outcome;

public final class MssqlReassignmentRehearsal {
    private static final String DATABASE = "VzljotVerificationRehearsal";
    private static final String USER = "arisha_reassignment_jdbc";
    private static final String MARKER = """
        EXISTS (SELECT 1 FROM sys.extended_properties WHERE class=0 AND name=N'ArishaDisposableVerification'
            AND CONVERT(nvarchar(max),value)=N'isolated-copy-v1')
        """;
    private static final String TRIGGERS = """
        SELECT LOWER(CONVERT(varchar(64),HASHBYTES('SHA2_256',(
            SELECT t.name,t.is_disabled,OBJECT_DEFINITION(t.object_id) AS definition
            FROM sys.triggers t WHERE t.parent_id=OBJECT_ID('dbo.NodeEquip') ORDER BY t.name FOR JSON PATH
        )),2))
        """;
    private static final String RECEIPT_DATABASE = "ArishaJdbcReceipt";
    private static final UUID RECEIPT_EPOCH = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final Clock CLOCK = Clock.systemUTC();
    private static final UUID INSTALLATION = UUID.randomUUID();

    private enum Scenario {
        ADD_COMMIT, REUSE_COMMIT, SCHEME_BLOCKED, PARAMETER_BLOCKED, STALE_PLAN,
        CONTRACT_CHANGED, POST_INSERT_ROLLBACK, LOST_READBACK, DEADLINE_EXPIRED,
        LOST_COMMIT_ACK, MARKER_FAULT, BOUND_JOURNAL_FAULT, PRECOMMIT_JOURNAL_FAULT, RECEIPT_STORE_FAULT,
        SOURCE_FORK_DRIFT, LEDGER_FORK_DRIFT
    }

    public static void main(String[] args) throws Exception {
        var input = new BufferedReader(new InputStreamReader(System.in));
        var administrator = input.readLine();
        var password = input.readLine();
        try (var seed = open("sa", administrator, 20)) {
            ensure(value(seed, "SELECT CASE WHEN DB_NAME()=? AND " + MARKER + " THEN 1 ELSE 0 END", DATABASE).equals("1"),
                "Expected a marked disposable restore");
            var originalTrigger = value(seed, TRIGGERS);
            ensure(originalTrigger.equals(input.readLine()), "Fixture trigger fingerprint changed");
            var lineage = new MssqlReassignmentLineage(UUID.fromString(input.readLine()), UUID.fromString(input.readLine()));
            var metadata = MssqlReassignmentSourceQualification.inspect(seed, 15);
            ensure(metadata.complete(), "Fixture metadata is incomplete");
            String approvedHash = metadata.metadataSha256();
            try (var restricted = open(USER, password, 20)) {
                verifyQualification(seed, restricted, approvedHash);
            }
            System.out.println("QUALIFIED_METADATA " + approvedHash);
            for (var scenario : Scenario.values()) {
                try {
                    rehearse(seed, password, approvedHash, scenario, lineage);
                } catch (SQLException failure) {
                    // Permit diagnosis without exposing credentials, row values or database identities.
                    throw new SQLException("Fixture query failed in " + scenario + " with SQL state " + failure.getSQLState());
                }
            }
        }
    }

    private static void rehearse(Connection seed, String password, String metadata, Scenario scenario,
            MssqlReassignmentLineage installedLineage) throws SQLException {
        int device = device(seed, scenario);
        var sql = new MssqlReassignmentStatements(seed, () -> 10);
        if (scenario != Scenario.SCHEME_BLOCKED && scenario != Scenario.PARAMETER_BLOCKED) {
            int missing = 2 - sql.links(device, false).size();
            for (int index = 0; index < missing; index++) sql.insert(device, destination(seed, device));
        }
        int destination = destination(seed, device);
        if (scenario == Scenario.REUSE_COMMIT) sql.insert(device, destination);
        var before = sql.links(device, false);
        var unrelated = protectedState(seed, device);
        var contractSha256 = scenario == Scenario.CONTRACT_CHANGED ? "0".repeat(64) : metadata;
        var plan = new CommandPlan(1, INSTALLATION, UUID.randomUUID(), device, CLOCK.instant(), UUID.randomUUID(), 1,
            UUID.randomUUID(), destination, CLOCK.instant(), "Disposable source rehearsal",
            scenario == Scenario.STALE_PLAN ? List.of(new ExpectedLink(Integer.MAX_VALUE, destination)) : before);
        var attempt = new Attempt(UUID.randomUUID(), UUID.randomUUID(), contractSha256,
            scenario == Scenario.DEADLINE_EXPIRED ? Instant.EPOCH : CLOCK.instant().plusSeconds(90), plan);

        var opens = new AtomicInteger();
        var sourceFork = scenario == Scenario.SOURCE_FORK_DRIFT ? UUID.randomUUID() : installedLineage.sourceFork();
        var ledgerFork = scenario == Scenario.LEDGER_FORK_DRIFT ? UUID.randomUUID() : installedLineage.ledgerFork();
        var probe = new MutationProbe(scenario, device, attempt.attemptId(), new MssqlReassignmentLineage(sourceFork, ledgerFork));
        var transaction = new MssqlReassignmentTransaction(timeout -> {
            int open = opens.incrementAndGet();
            if (scenario == Scenario.LOST_READBACK && open == 2) throw new SQLException("Injected readback failure");
            var connection = open(USER, password, timeout);
            return open == 1 ? probe.wrap(connection) : connection;
        }, (connection, request, timeout) -> MssqlReassignmentSourceQualification.inspect(connection, timeout)
            .matches(DATABASE, USER, request.contractSha256()), probe, probe, CLOCK);
        var result = transaction.execute(attempt);
        var after = sql.links(device, false);
        ensure(unrelated.equals(protectedState(seed, device)), "A protected fixture relation changed in " + scenario);

        var expected = switch (scenario) {
            case ADD_COMMIT, REUSE_COMMIT -> Outcome.APPLIED;
            case POST_INSERT_ROLLBACK, LOST_READBACK, DEADLINE_EXPIRED, LOST_COMMIT_ACK, MARKER_FAULT,
                BOUND_JOURNAL_FAULT, PRECOMMIT_JOURNAL_FAULT, RECEIPT_STORE_FAULT, SOURCE_FORK_DRIFT,
                LEDGER_FORK_DRIFT -> Outcome.UNCERTAIN;
            default -> Outcome.STALE;
        };
        ensure(result.outcome() == expected, scenario + ": expected " + expected + ", received " + result.outcome());
        if (scenario == Scenario.POST_INSERT_ROLLBACK || scenario == Scenario.LOST_COMMIT_ACK
                || scenario == Scenario.MARKER_FAULT || scenario == Scenario.BOUND_JOURNAL_FAULT
                || scenario == Scenario.PRECOMMIT_JOURNAL_FAULT || scenario == Scenario.RECEIPT_STORE_FAULT) {
            ensure(probe.failureInjected, "Fixture did not reach the injected failure in " + scenario);
        }
        if (scenario == Scenario.DEADLINE_EXPIRED) ensure(opens.get() == 0, "Expired attempt opened a connection");
        if (scenario == Scenario.SOURCE_FORK_DRIFT || scenario == Scenario.LEDGER_FORK_DRIFT) {
            ensure(probe.lineageRefused && probe.boundTx == 0, "Changed lineage did not stop the source binding");
        }
        if (scenario == Scenario.LOST_READBACK) ensure(opens.get() == 2, "Fixture did not reach the injected readback failure");

        boolean committed = expected == Outcome.APPLIED || scenario == Scenario.LOST_READBACK
            || scenario == Scenario.LOST_COMMIT_ACK;
        long receiptCount = Long.parseLong(value(seed,
            "SELECT count(*) FROM [ArishaJdbcReceipt].dbo.AttemptReceipt WHERE AttemptId=?", attempt.attemptId().toString()));
        ensure(receiptCount == (committed ? 1 : 0), "Unexpected receipt count in " + scenario);
        if (committed) {
            var match = value(seed, """
                SELECT count(*) FROM [ArishaJdbcReceipt].dbo.AttemptReceipt
                WHERE AttemptId=? AND EpochId=? AND CommandId=? AND ContractSha256=? AND SourceTransactionId=?
                  AND SourceDeviceId=? AND SourceLinkId=? AND SourceNodeId=?
                """, attempt.attemptId().toString(), RECEIPT_EPOCH.toString(), attempt.commandId().toString(),
                attempt.contractSha256(), probe.transactionId, device, after.getFirst().sourceLinkId(), destination);
            ensure(match.equals("1"), "Committed receipt identity differs in " + scenario);
            ensure(after.size() == 1 && after.getFirst().sourceNodeId() == destination
                && after.equals(probe.beforeCommit), "Committed attachment identity differs");
            if (scenario == Scenario.REUSE_COMMIT) ensure(before.contains(after.getFirst()), "Retained link identity changed");
            if (expected == Outcome.APPLIED) {
                ensure(result.readback().equals(after) && result.evidenceSha256().matches("[0-9a-f]{64}"), "Readback evidence differs");
            }
        } else {
            ensure(after.equals(before), "An unapplied attempt changed source attachments");
        }
        if (expected != Outcome.APPLIED) ensure(result.readback().isEmpty() && result.evidenceSha256() == null,
            "Unverified attempt produced success evidence");
        boolean mutated = switch (scenario) {
            case ADD_COMMIT, REUSE_COMMIT, POST_INSERT_ROLLBACK, LOST_READBACK, LOST_COMMIT_ACK,
                PRECOMMIT_JOURNAL_FAULT, RECEIPT_STORE_FAULT -> true;
            default -> false;
        };
        boolean dmlObserved = probe.transactionId > 0;
        ensure(dmlObserved == mutated,
            "Unexpected DML observation in " + scenario);
        if (mutated) System.out.printf("TX_%s %d:%s%n", scenario, probe.transactionId, probe.expectedMarker);
        System.out.printf("%s %s%n", scenario, result.outcome());
    }

    private static int device(Connection seed, Scenario scenario) throws SQLException {
        var query = """
            SELECT TOP (1) e.Id FROM dbo.Equip e
            CROSS APPLY (SELECT
                CASE WHEN EXISTS (SELECT 1 FROM dbo.NodeEquip l JOIN dbo.MeasureScheme s ON s.NodeEquipId=l.Id
                    WHERE l.EquipId=e.Id) THEN 1 ELSE 0 END HasScheme,
                CASE WHEN EXISTS (SELECT 1 FROM dbo.NodeEquip l JOIN dbo.MeasureSchemeParam p ON p.NodeEquipId=l.Id
                    WHERE l.EquipId=e.Id) THEN 1 ELSE 0 END HasParameter
            ) dependencies
            WHERE HasScheme=? AND HasParameter=?
              AND (?=1 OR (SELECT COUNT(*) FROM dbo.NodeEquip l WHERE l.EquipId=e.Id)<=2)
            ORDER BY e.Id
            """;
        int scheme = scenario == Scenario.SCHEME_BLOCKED ? 1 : 0;
        int parameter = scenario == Scenario.PARAMETER_BLOCKED ? 1 : 0;
        return Integer.parseInt(value(seed, query, scheme, parameter, scheme + parameter));
    }

    private static int destination(Connection seed, int device) throws SQLException {
        return Integer.parseInt(value(seed, """
            SELECT TOP (1) n.Id FROM dbo.Node n
            WHERE NOT EXISTS (SELECT 1 FROM dbo.NodeEquip l WHERE l.NodeId=n.Id AND l.EquipId=?)
            ORDER BY n.Id
            """, device));
    }

    private static String protectedState(Connection connection, int device) throws SQLException {
        return value(connection, """
            SELECT CONVERT(varchar(64),HASHBYTES('SHA2_256',(
                SELECT * FROM dbo.NodeEquip WHERE EquipId<>? ORDER BY Id FOR JSON PATH, INCLUDE_NULL_VALUES)),2)
            + CONVERT(varchar(64),HASHBYTES('SHA2_256',(
                SELECT * FROM dbo.MeasureScheme ORDER BY Id FOR JSON PATH, INCLUDE_NULL_VALUES)),2)
            + CONVERT(varchar(64),HASHBYTES('SHA2_256',(
                SELECT * FROM dbo.MeasureSchemeParam ORDER BY Id FOR JSON PATH, INCLUDE_NULL_VALUES)),2)
            + CONVERT(varchar(64),HASHBYTES('SHA2_256',(
                SELECT * FROM dbo.Node ORDER BY Id FOR JSON PATH, INCLUDE_NULL_VALUES)),2)
            """, device);
    }

    private static final class MutationProbe implements MssqlReassignmentTransaction.Journal, MssqlReassignmentTransaction.Receipt {
        private final Scenario scenario;
        private final int device;
        private final String expectedMarker;
        private long transactionId;
        private final MssqlReassignmentAtomicReceipt receipt;
        private boolean lineageRefused;
        private long fencedTx;
        private long boundTx;
        private boolean stored;
        private boolean failureInjected;
        private ExpectedLink preparedLink;
        private List<ExpectedLink> beforeCommit = List.of();

        private MutationProbe(Scenario scenario, int device, UUID attemptId, MssqlReassignmentLineage lineage) {
            this.scenario = scenario;
            this.device = device;
            this.expectedMarker = attemptId.toString().replace("-", "");
            this.receipt = new MssqlReassignmentAtomicReceipt(DATABASE, RECEIPT_DATABASE, RECEIPT_EPOCH, lineage);
        }

        @Override
        public void fence(Connection connection, Attempt attempt, long tx, int timeoutSeconds) throws SQLException {
            ensure(fencedTx == 0 && boundTx == 0 && transactionId == 0, "Fence must precede journal and DML");
            try {
                receipt.fence(connection, attempt, tx, timeoutSeconds);
            } catch (SQLException failure) {
                lineageRefused = failure.getErrorCode() == 51049;
                throw failure;
            }
            fencedTx = tx;
        }

        @Override
        public void store(Connection connection, Attempt attempt, long tx, ExpectedLink link, int timeoutSeconds)
                throws SQLException {
            ensure(!stored && tx == fencedTx && tx == boundTx && link.equals(preparedLink),
                "Receipt must follow exact journal verification");
            receipt.store(connection, attempt, tx, link, timeoutSeconds);
            stored = true;
            if (scenario == Scenario.RECEIPT_STORE_FAULT) {
                failureInjected = true;
                throw new SQLException("Injected after receipt insert");
            }
        }

        @Override
        public void bound(Attempt attempt, long tx, int timeoutSeconds) {
            ensure(boundTx == 0 && tx > 0 && tx == fencedTx, "Invalid or duplicate journal binding");
            ensure(attempt.attemptId().toString().replace("-", "").equalsIgnoreCase(expectedMarker), "Journal attempt mismatch");
            ensure(transactionId == 0, "Journal bound after observed DML");
            if (scenario == Scenario.BOUND_JOURNAL_FAULT) {
                failureInjected = true;
                throw new IllegalStateException("Injected journal bound fault");
            }
            boundTx = tx;
        }

        @Override
        public void precommit(Attempt attempt, long tx, ExpectedLink link, int timeoutSeconds) {
            ensure(boundTx == tx && preparedLink == null, "Journal precommit on unbound or prepared transaction");
            ensure(transactionId == tx, "Journal precommit on unexpected DML transaction");
            ensure(attempt.attemptId().toString().replace("-", "").equalsIgnoreCase(expectedMarker), "Journal attempt mismatch");
            if (scenario == Scenario.PRECOMMIT_JOURNAL_FAULT) {
                failureInjected = true;
                throw new IllegalStateException("Injected journal precommit fault");
            }
            preparedLink = link;
        }

        private Connection wrap(Connection real) {
            return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(), new Class<?>[]{Connection.class},
                (proxy, method, args) -> {
                    if ("prepareStatement".equals(method.getName()) && args[0] instanceof String query) {
                        if (scenario == Scenario.MARKER_FAULT && query.contains("SET CONTEXT_INFO")) {
                            failureInjected = true;
                            throw new SQLException("Injected marker fault");
                        }
                        boolean deleting = query.contains("DELETE dbo.NodeEquip");
                        if (deleting || query.contains("INSERT dbo.NodeEquip")) verifyCoordinate(real);
                        if (scenario == Scenario.POST_INSERT_ROLLBACK && deleting) {
                            failureInjected = true;
                            throw new SQLException("Injected after destination insert");
                        }
                    }
                    boolean committing = "commit".equals(method.getName());
                    if (committing) {
                        ensure(stored, "Receipt was not stored before source commit");
                        beforeCommit = new MssqlReassignmentStatements(real, () -> 10).links(device, true);
                        ensure(preparedLink != null && beforeCommit.equals(List.of(preparedLink)),
                            "Prepared link differs from independent locked readback");
                    }
                    try {
                        var result = method.invoke(real, args);
                        if (committing && scenario == Scenario.LOST_COMMIT_ACK) {
                            failureInjected = true;
                            throw new SQLException("Injected lost commit acknowledgement");
                        }
                        return result;
                    } catch (InvocationTargetException failure) {
                        throw failure.getCause();
                    }
                });
        }

        private void verifyCoordinate(Connection connection) throws SQLException {
            var coordinate = value(connection, """
                SELECT CONCAT(CURRENT_TRANSACTION_ID(), ':',
                    CONVERT(varchar(32), SUBSTRING(CONTEXT_INFO(),1,16),2))
                """).split(":", -1);
            long observedId = Long.parseLong(coordinate[0]);
            ensure(observedId > 0 && expectedMarker.equalsIgnoreCase(coordinate[1]), "Invalid attempt coordinate");
            ensure(transactionId == 0 || transactionId == observedId, "Transaction changed before attachment mutation");
            ensure(boundTx == observedId, "DML transaction does not match journal binding");
            transactionId = observedId;
        }
    }

    private static void verifyQualification(Connection seed, Connection restricted, String metadata) throws SQLException {
        var current = MssqlReassignmentSourceQualification.inspect(restricted, 15);
        ensure(current.matches(DATABASE, USER, metadata), "Fixture qualification failed: complete=" + current.complete()
            + " grantsMatch=" + current.grantsMatch() + " metadataMatch=" + current.metadataSha256().equals(metadata));
        ensure(!current.matches("wrong-database", USER, metadata) && !current.matches(DATABASE, "wrong-user", metadata),
            "Qualification accepted a different identity");
        System.out.println("QUALIFICATION APPROVED");

        execute(seed, "GRANT UPDATE ON OBJECT::dbo.NodeEquip (NodeId) TO [arisha_reassignment_jdbc]");
        try {
            ensure(!MssqlReassignmentSourceQualification.inspect(restricted, 15).grantsMatch(), "Broader grant was accepted");
        } finally {
            execute(seed, "REVOKE UPDATE ON OBJECT::dbo.NodeEquip (NodeId) FROM [arisha_reassignment_jdbc]");
        }
        System.out.println("EXTRA_GRANT REFUSED");

        execute(seed, "REVOKE DELETE ON OBJECT::dbo.NodeEquip FROM [arisha_reassignment_jdbc]");
        try {
            ensure(!MssqlReassignmentSourceQualification.inspect(restricted, 15).grantsMatch(), "Missing grant was accepted");
        } finally {
            execute(seed, "GRANT DELETE ON OBJECT::dbo.NodeEquip TO [arisha_reassignment_jdbc]");
        }
        System.out.println("MISSING_GRANT REFUSED");

        execute(seed, "CREATE TRIGGER dbo.ArishaQualificationDrift ON dbo.NodeEquip AFTER UPDATE AS SET NOCOUNT ON;");
        try {
            var changed = MssqlReassignmentSourceQualification.inspect(restricted, 15);
            ensure(changed.complete() && changed.grantsMatch() && !changed.matches(DATABASE, USER, metadata),
                "Changed metadata was accepted");
        } finally {
            execute(seed, "DROP TRIGGER dbo.ArishaQualificationDrift");
        }
        ensure(MssqlReassignmentSourceQualification.inspect(restricted, 15).matches(DATABASE, USER, metadata),
            "Qualification was not restored after fixture cleanup");
        System.out.println("TRIGGER_DRIFT REFUSED");
    }

    private static void execute(Connection connection, String sql) throws SQLException {
        try (var statement = connection.createStatement()) {
            statement.setQueryTimeout(15);
            statement.execute(sql);
        }
    }

    private static Connection open(String user, String password, int timeout) throws SQLException {
        var source = new SQLServerDataSource();
        source.setServerName("127.0.0.1");
        source.setPortNumber(1433);
        source.setDatabaseName(DATABASE);
        source.setUser(user);
        source.setPassword(password);
        source.setEncrypt("true");
        source.setTrustServerCertificate(true);
        source.setSSLProtocol("TLSv1.2");
        source.setConnectRetryCount(0);
        source.setLoginTimeout(timeout);
        source.setSocketTimeout(timeout * 1000);
        return source.getConnection();
    }

    private static String value(Connection connection, String query, Object... values) throws SQLException {
        try (var statement = connection.prepareStatement(query)) {
            statement.setQueryTimeout(15);
            for (int i = 0; i < values.length; i++) statement.setObject(i + 1, values[i]);
            try (var rows = statement.executeQuery()) {
                ensure(rows.next(), "Fixture query did not produce a result");
                var result = rows.getString(1);
                ensure(result != null && !rows.next(), "Unexpected fixture query shape");
                return result;
            }
        }
    }

    private static void ensure(boolean condition, String reason) {
        if (!condition) throw new IllegalStateException(reason);
    }
}
