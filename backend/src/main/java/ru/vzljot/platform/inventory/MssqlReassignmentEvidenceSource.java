package ru.vzljot.platform.inventory;

import java.nio.ByteBuffer;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import ru.vzljot.platform.inventory.MssqlReassignmentAttemptEvidence.Source;
import ru.vzljot.platform.inventory.MssqlReassignmentAttemptEvidence.Terminal;
import ru.vzljot.platform.inventory.MssqlReassignmentAttemptEvidence.TerminalOutcome;
import ru.vzljot.platform.inventory.ReassignmentPreviewService.ExpectedLink;

final class MssqlReassignmentEvidenceSource implements Source {
    private static final String SOURCE_CHECK = """
        IF DB_NAME() <> ? OR ORIGINAL_LOGIN() <> ?
            OR ISNULL(CONVERT(nvarchar(16), DATABASEPROPERTYEX(DB_NAME(), 'Updateability')), '') <> 'READ_WRITE'
            THROW 51024, 'Unexpected reassignment recovery source.', 1;
        """;
    private final ReassignmentWriteProperties connectionProperties;

    MssqlReassignmentEvidenceSource(ReassignmentWriteProperties writer, ReassignmentRecoveryProperties reader) {
        connectionProperties = new ReassignmentWriteProperties(false, null, null,
            writer.writerHost(), writer.writerPort(), writer.writerDatabase(), reader.username(), reader.password(),
            writer.writerTrustStore(), writer.writerTrustStorePassword());
    }

    @Override public Optional<Terminal> terminal(long transactionId, UUID attemptId, int timeoutSeconds)
            throws SQLException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds);
        try (var connection = open(timeoutSeconds);
                var query = connection.prepareStatement(SOURCE_CHECK + "EXEC master.dbo.ArishaReassignmentOutcome ?, ?;")) {
            int remaining = remainingSeconds(deadline);
            connection.setNetworkTimeout(Runnable::run, remaining * 1000);
            query.setQueryTimeout(remaining);
            query.setString(1, connectionProperties.writerDatabase());
            query.setString(2, connectionProperties.writerUsername());
            query.setLong(3, transactionId);
            query.setBytes(4, ByteBuffer.allocate(16).putLong(attemptId.getMostSignificantBits())
                .putLong(attemptId.getLeastSignificantBits()).array());
            try (var rows = query.executeQuery()) {
                if (!rows.next()) return Optional.empty();
                var terminal = new Terminal(TerminalOutcome.valueOf(rows.getString("outcome")),
                    rows.getString("record_sha256"));
                return rows.next() ? Optional.empty() : Optional.of(terminal);
            }
        }
    }

    @Override public List<ExpectedLink> links(int sourceDeviceId, int timeoutSeconds) throws SQLException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds);
        try (var connection = open(timeoutSeconds);
                var check = connection.prepareStatement(SOURCE_CHECK)) {
            int remaining = remainingSeconds(deadline);
            connection.setNetworkTimeout(Runnable::run, remaining * 1000);
            check.setQueryTimeout(remaining);
            check.setString(1, connectionProperties.writerDatabase());
            check.setString(2, connectionProperties.writerUsername());
            check.execute();
            connection.setTransactionIsolation(Connection.TRANSACTION_SERIALIZABLE);
            return new MssqlReassignmentStatements(connection, () -> remainingSeconds(deadline)).links(sourceDeviceId, false);
        }
    }

    private static int remainingSeconds(long deadline) {
        long nanos = deadline - System.nanoTime();
        if (nanos <= 0 || Thread.currentThread().isInterrupted()) {
            throw new IllegalStateException("Reassignment source evidence deadline reached.");
        }
        return (int) (1 + TimeUnit.NANOSECONDS.toSeconds(nanos - 1));
    }

    private Connection open(int timeoutSeconds) throws SQLException {
        var dataSource = new MssqlReassignmentWriteConnection(connectionProperties).dataSource(timeoutSeconds);
        dataSource.setApplicationName("Arisha reassignment recovery");
        return dataSource.getConnection();
    }
}
