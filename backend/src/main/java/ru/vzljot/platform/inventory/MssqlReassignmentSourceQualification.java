package ru.vzljot.platform.inventory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;

/** Reads the exact source schema and effective authorization from the write connection. */
final class MssqlReassignmentSourceQualification {
    private static final String QUERY = sql("permissions") + "\n" + sql("metadata");

    private MssqlReassignmentSourceQualification() {}

    static Observation inspect(Connection connection, int timeoutSeconds) throws SQLException {
        if (timeoutSeconds < 1) throw new SQLException("Source qualification deadline reached.");
        try (var statement = connection.prepareStatement(QUERY)) {
            statement.setQueryTimeout(timeoutSeconds);
            try (var rows = statement.executeQuery()) {
                if (!rows.next()) throw new SQLException("Source qualification result unavailable.");
                var hash = rows.getString(1);
                var complete = rows.getBoolean(2);
                var database = rows.getString(3);
                var principal = rows.getString(4);
                var grants = rows.getBoolean(5);
                if (rows.next() || hash == null || !hash.matches("[0-9a-f]{64}") || database == null || principal == null) {
                    throw new SQLException("Invalid source qualification result.");
                }
                return new Observation(database, principal, hash, complete, grants);
            }
        }
    }

    record Observation(String database, String principal, String metadataSha256, boolean complete, boolean grantsMatch) {
        boolean matches(String expectedDatabase, String expectedPrincipal, String expectedMetadata) {
            return complete && grantsMatch && database.equals(expectedDatabase)
                && principal.equals(expectedPrincipal) && metadataSha256.equals(expectedMetadata);
        }
    }

    private static String sql(String part) {
        try (var stream = MssqlReassignmentSourceQualification.class.getResourceAsStream("/vzljot/reassignment-write-" + part + ".sql")) {
            if (stream == null) throw new IllegalStateException("Missing source qualification SQL.");
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException failure) {
            throw new IllegalStateException("Cannot load source qualification SQL.", failure);
        }
    }
}
