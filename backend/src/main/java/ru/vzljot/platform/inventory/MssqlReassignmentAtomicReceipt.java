package ru.vzljot.platform.inventory;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import ru.vzljot.platform.inventory.ReassignmentPreviewService.ExpectedLink;
import ru.vzljot.platform.inventory.ReassignmentWriteGateway.Attempt;

final class MssqlReassignmentAtomicReceipt implements MssqlReassignmentTransaction.Receipt {

    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z0-9_]{1,128}");
    private static final Set<String> RESERVED =
            Set.of("master", "model", "msdb", "tempdb");

    private static final String FENCE_SQL = "EXEC [%s].dbo.FenceAttempt ?, ?, ?";
    private static final String STORE_SQL =
            "EXEC [%s].dbo.StoreReceipt ?, ?, ?, ?, ?, ?, ?, ?";

    private final String sourceDatabase;
    private final String ledgerDatabase;
    private final UUID ledgerEpoch;
    private final MssqlReassignmentLineage lineage;
    private final String fenceSql;
    private final String storeSql;

    MssqlReassignmentAtomicReceipt(String sourceDatabase, String ledgerDatabase, UUID ledgerEpoch,
            MssqlReassignmentLineage lineage) {
        this.sourceDatabase = sourceDatabase;
        this.ledgerDatabase = ledgerDatabase;
        this.ledgerEpoch = ledgerEpoch;
        this.lineage = lineage;
        boolean valid = configured(ledgerDatabase, ledgerEpoch, sourceDatabase) && lineage.configured();
        this.fenceSql = valid ? MssqlReassignmentLineage.CHECK + FENCE_SQL.formatted(ledgerDatabase) : null;
        this.storeSql = valid ? MssqlReassignmentLineage.CHECK + STORE_SQL.formatted(ledgerDatabase) : null;
    }

    static boolean configured(String ledgerDatabase, UUID ledgerEpoch, String sourceDatabase) {
        return validLedger(ledgerDatabase) && ledgerEpoch != null && sourceDatabase != null
            && !sourceDatabase.isBlank() && !ledgerDatabase.equalsIgnoreCase(sourceDatabase);
    }

    private static boolean validLedger(String database) {
        return database != null && IDENTIFIER.matcher(database).matches()
            && !RESERVED.contains(database.toLowerCase(Locale.ROOT));
    }

    private static PreparedStatement prepare(Connection connection, String sql, int timeoutSeconds) throws SQLException {
        if (sql == null || timeoutSeconds < 1 || timeoutSeconds > 5) throw new SQLException("Atomic receipt is unavailable.");
        connection.setNetworkTimeout(Runnable::run, timeoutSeconds * 1000);
        return connection.prepareStatement(sql);
    }

    @Override
    public void fence(Connection connection, Attempt attempt,
                      long transactionId, int timeoutSeconds) throws SQLException {
        try (PreparedStatement statement = prepare(connection, fenceSql, timeoutSeconds)) {
            statement.setQueryTimeout(timeoutSeconds);
            lineage.bind(statement, 1, sourceDatabase, ledgerDatabase);
            statement.setString(5, ledgerEpoch.toString());
            statement.setString(6, attempt.attemptId().toString());
            statement.setLong(7, transactionId);
            statement.execute();
        }
    }

    @Override
    public void store(Connection connection, Attempt attempt,
                      long transactionId, ExpectedLink link,
                      int timeoutSeconds) throws SQLException {
        try (PreparedStatement statement = prepare(connection, storeSql, timeoutSeconds)) {
            statement.setQueryTimeout(timeoutSeconds);
            lineage.bind(statement, 1, sourceDatabase, ledgerDatabase);
            statement.setString(5, ledgerEpoch.toString());
            statement.setString(6, attempt.attemptId().toString());
            statement.setString(7, attempt.commandId().toString());
            statement.setString(8, attempt.contractSha256());
            statement.setLong(9, transactionId);
            statement.setInt(10, attempt.plan().sourceDeviceId());
            statement.setInt(11, link.sourceNodeId());
            statement.setInt(12, link.sourceLinkId());
            statement.execute();
        }
    }
}
