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

    private final UUID ledgerEpoch;
    private final String fenceSql;
    private final String storeSql;

    MssqlReassignmentAtomicReceipt(String ledgerDatabase, UUID ledgerEpoch) {
        this.ledgerEpoch = ledgerEpoch;
        boolean valid = validLedger(ledgerDatabase) && ledgerEpoch != null;
        this.fenceSql = valid ? FENCE_SQL.formatted(ledgerDatabase) : null;
        this.storeSql = valid ? STORE_SQL.formatted(ledgerDatabase) : null;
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
            statement.setString(1, ledgerEpoch.toString());
            statement.setString(2, attempt.attemptId().toString());
            statement.setLong(3, transactionId);
            statement.execute();
        }
    }

    @Override
    public void store(Connection connection, Attempt attempt,
                      long transactionId, ExpectedLink link,
                      int timeoutSeconds) throws SQLException {
        try (PreparedStatement statement = prepare(connection, storeSql, timeoutSeconds)) {
            statement.setQueryTimeout(timeoutSeconds);
            statement.setString(1, ledgerEpoch.toString());
            statement.setString(2, attempt.attemptId().toString());
            statement.setString(3, attempt.commandId().toString());
            statement.setString(4, attempt.contractSha256());
            statement.setLong(5, transactionId);
            statement.setInt(6, attempt.plan().sourceDeviceId());
            statement.setInt(7, link.sourceNodeId());
            statement.setInt(8, link.sourceLinkId());
            statement.execute();
        }
    }
}
