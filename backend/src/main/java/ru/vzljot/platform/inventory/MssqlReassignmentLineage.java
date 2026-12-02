package ru.vzljot.platform.inventory;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.UUID;

record MssqlReassignmentLineage(UUID sourceFork, UUID ledgerFork) {
    static final String CHECK = "EXEC master.dbo.AssertArishaReassignmentLineage ?, ?, ?, ?;\n";

    boolean configured() {
        return sourceFork != null && ledgerFork != null && !sourceFork.equals(ledgerFork);
    }

    void bind(PreparedStatement statement, int first, String sourceDatabase, String ledgerDatabase) throws SQLException {
        if (!configured()) throw new SQLException("Reassignment recovery lineage is unavailable.");
        statement.setString(first, sourceDatabase);
        statement.setString(first + 1, ledgerDatabase);
        statement.setString(first + 2, sourceFork.toString());
        statement.setString(first + 3, ledgerFork.toString());
    }
}
