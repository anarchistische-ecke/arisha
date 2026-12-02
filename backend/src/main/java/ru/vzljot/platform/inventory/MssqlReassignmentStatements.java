package ru.vzljot.platform.inventory;

import java.nio.ByteBuffer;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.IntSupplier;
import ru.vzljot.platform.inventory.ReassignmentPreviewService.ExpectedLink;

final class MssqlReassignmentStatements {

    private static final String DEVICE_EXISTS_SQL =
            "SELECT Id FROM dbo.Equip WITH (UPDLOCK, HOLDLOCK) WHERE Id = ?";
    private static final String DESTINATION_EXISTS_SQL =
            "SELECT Id FROM dbo.Node WITH (UPDLOCK, HOLDLOCK) WHERE Id = ?";
    private static final String LINKS_LOCKED_SQL =
            "SELECT TOP(501) Id, NodeId FROM dbo.NodeEquip WITH (UPDLOCK, HOLDLOCK) WHERE EquipId = ? ORDER BY Id";
    private static final String LINKS_UNLOCKED_SQL =
            "SELECT TOP(501) Id, NodeId FROM dbo.NodeEquip WHERE EquipId = ? ORDER BY Id";
    private static final String HAS_DEPENDENCIES_SQL =
            "SELECT CASE WHEN EXISTS ("
                    + "SELECT 1 FROM dbo.MeasureScheme WITH (UPDLOCK, HOLDLOCK) WHERE NodeEquipId = ?"
                    + ") OR EXISTS ("
                    + "SELECT 1 FROM dbo.MeasureSchemeParam WITH (UPDLOCK, HOLDLOCK) WHERE NodeEquipId = ?"
                    + ") THEN 1 ELSE 0 END";
    private static final String INSERT_SQL =
            "SET NOCOUNT ON; "
                    + "DECLARE @added TABLE (Id INT NOT NULL); "
                    + "INSERT dbo.NodeEquip (NodeId, EquipId) OUTPUT inserted.Id INTO @added VALUES (?, ?); "
                    + "SELECT Id FROM @added";
    private static final String DELETE_SQL =
            "SET NOCOUNT ON; "
                    + "DELETE dbo.NodeEquip WHERE EquipId = ? AND Id = ? AND NodeId = ?; "
                    + "SELECT @@ROWCOUNT";
    private static final String TAG_ATTEMPT_SQL =
            "DECLARE @attempt binary(16) = ?; SET CONTEXT_INFO @attempt;";
    private static final String ATTEMPT_TRANSACTION_SQL =
            "SELECT CURRENT_TRANSACTION_ID() WHERE @@TRANCOUNT = 1 AND SUBSTRING(CONTEXT_INFO(), 1, 16) = ?";

    private final Connection connection;
    private final IntSupplier timeout;

    MssqlReassignmentStatements(Connection connection, IntSupplier timeout) {
        this.connection = connection;
        this.timeout = timeout;
    }

    boolean deviceExists(int sourceDeviceId) throws SQLException {
        if (sourceDeviceId <= 0) {
            throw new SQLException("Invalid identifier.");
        }
        try (PreparedStatement statement = prepare(DEVICE_EXISTS_SQL)) {
            statement.setInt(1, sourceDeviceId);
            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next();
            }
        }
    }

    boolean destinationExists(int sourceNodeId) throws SQLException {
        if (sourceNodeId <= 0) {
            throw new SQLException("Invalid identifier.");
        }
        try (PreparedStatement statement = prepare(DESTINATION_EXISTS_SQL)) {
            statement.setInt(1, sourceNodeId);
            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next();
            }
        }
    }

    List<ExpectedLink> links(int sourceDeviceId, boolean locked) throws SQLException {
        if (sourceDeviceId <= 0) {
            throw new SQLException("Invalid identifier.");
        }
        List<ExpectedLink> result = new ArrayList<>();
        try (PreparedStatement statement = prepare(locked ? LINKS_LOCKED_SQL : LINKS_UNLOCKED_SQL)) {
            statement.setInt(1, sourceDeviceId);
            try (ResultSet resultSet = statement.executeQuery()) {
                while (resultSet.next()) {
                    int id = resultSet.getInt(1);
                    int node = resultSet.getInt(2);
                    if (id <= 0 || node <= 0) throw new SQLException("Invalid source attachment.");
                    result.add(new ExpectedLink(id, node));
                }
            }
        }
        if (result.size() > 500) {
            throw new SQLException("Too many links.");
        }
        return List.copyOf(result);
    }

    boolean hasDependencies(int linkId) throws SQLException {
        if (linkId <= 0) {
            throw new SQLException("Invalid identifier.");
        }
        try (PreparedStatement statement = prepare(HAS_DEPENDENCIES_SQL)) {
            statement.setInt(1, linkId);
            statement.setInt(2, linkId);
            try (ResultSet resultSet = statement.executeQuery()) {
                if (!resultSet.next()) {
                    throw new SQLException("Unexpected query result.");
                }
                var dependent = resultSet.getInt(1);
                if (resultSet.wasNull() || resultSet.next() || (dependent != 0 && dependent != 1)) {
                    throw new SQLException("Unexpected query result.");
                }
                return dependent == 1;
            }
        }
    }

    int insert(int sourceDeviceId, int destinationNodeId) throws SQLException {
        if (sourceDeviceId <= 0 || destinationNodeId <= 0) {
            throw new SQLException("Invalid identifier.");
        }
        try (PreparedStatement statement = prepare(INSERT_SQL)) {
            statement.setInt(1, destinationNodeId);
            statement.setInt(2, sourceDeviceId);
            try (ResultSet resultSet = statement.executeQuery()) {
                if (!resultSet.next()) {
                    throw new SQLException("Insert did not return a generated identifier.");
                }
                int generatedId = resultSet.getInt(1);
                if (resultSet.next() || generatedId <= 0) {
                    throw new SQLException("Insert did not return exactly one valid identifier.");
                }
                return generatedId;
            }
        }
    }

    int delete(int sourceDeviceId, ExpectedLink link) throws SQLException {
        if (sourceDeviceId <= 0 || link == null || link.sourceLinkId() <= 0 || link.sourceNodeId() <= 0) {
            throw new SQLException("Invalid identifier.");
        }
        try (PreparedStatement statement = prepare(DELETE_SQL)) {
            statement.setInt(1, sourceDeviceId);
            statement.setInt(2, link.sourceLinkId());
            statement.setInt(3, link.sourceNodeId());
            try (ResultSet resultSet = statement.executeQuery()) {
                if (!resultSet.next()) {
                    throw new SQLException("Delete did not return an affected count.");
                }
                int count = resultSet.getInt(1);
                if (resultSet.wasNull() || resultSet.next()) {
                    throw new SQLException("Delete returned an unexpected result.");
                }
                return count;
            }
        }
    }

    void tagAttempt(UUID attemptId) throws SQLException {
        try (PreparedStatement statement = prepare(TAG_ATTEMPT_SQL)) {
            statement.setBytes(1, attemptBytes(attemptId));
            statement.execute();
        }
    }

    long attemptTransactionId(UUID attemptId) throws SQLException {
        try (PreparedStatement statement = prepare(ATTEMPT_TRANSACTION_SQL)) {
            statement.setBytes(1, attemptBytes(attemptId));
            try (ResultSet result = statement.executeQuery()) {
                if (result.next()) {
                    long id = result.getLong(1);
                    if (id > 0 && !result.next()) return id;
                }
                throw new SQLException("An active source transaction could not be bound to this attempt.");
            }
        }
    }

    private static byte[] attemptBytes(UUID attemptId) {
        return ByteBuffer.allocate(16)
            .putLong(attemptId.getMostSignificantBits())
            .putLong(attemptId.getLeastSignificantBits())
            .array();
    }

    private PreparedStatement prepare(String sql) throws SQLException {
        var seconds = timeout.getAsInt();
        connection.setNetworkTimeout(Runnable::run, seconds * 1000);
        var statement = connection.prepareStatement(sql);
        try {
            statement.setQueryTimeout(seconds);
            return statement;
        } catch (SQLException | RuntimeException e) {
            try {
                statement.close();
            } catch (SQLException closeFailure) {
                e.addSuppressed(closeFailure);
            }
            throw e;
        }
    }
}
