package ru.vzljot.platform.integration;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;

class VzljotSqlConnectionTest {
    private VzljotSqlProperties properties(boolean enabled) {
        return new VzljotSqlProperties(enabled, "sql.internal", 1433, "VzljotSp", "reader", "secret", "", "");
    }

    @Test void disabledNeverConnects() {
        var ds = mock(DataSource.class);
        assertEquals("DISABLED", new VzljotSqlConnection(properties(false), ds).probe().state());
        verifyNoInteractions(ds);
    }

    @Test void enabledRequiresCompleteConfiguration() {
        assertThrows(IllegalArgumentException.class, () -> new VzljotSqlConnection(
                new VzljotSqlProperties(true, "", 1433, "VzljotSp", "reader", "secret", "", "")));
        assertFalse(properties(true).toString().contains("secret"));
    }

    @Test void probeChecksDatabaseAndClosesResources() throws Exception {
        var ds = mock(DataSource.class);
        var connection = mock(Connection.class);
        var statement = mock(Statement.class);
        var rows = mock(ResultSet.class);
        when(ds.getConnection()).thenReturn(connection);
        when(connection.createStatement()).thenReturn(statement);
        when(statement.executeQuery("SELECT DB_NAME()")).thenReturn(rows);
        when(rows.next()).thenReturn(true);
        when(rows.getString(1)).thenReturn("VzljotSp");
        assertEquals("CONNECTION_VERIFIED_ONLY", new VzljotSqlConnection(properties(true), ds).probe().reasonCode());
        verify(statement).setQueryTimeout(5);
        verify(rows).close();
        verify(statement).close();
        verify(connection).close();
    }

    @Test void wrongDatabaseIsNotHealthy() throws Exception {
        var ds = mock(DataSource.class);
        var connection = mock(Connection.class);
        var statement = mock(Statement.class);
        var rows = mock(ResultSet.class);
        when(ds.getConnection()).thenReturn(connection);
        when(connection.createStatement()).thenReturn(statement);
        when(statement.executeQuery("SELECT DB_NAME()")).thenReturn(rows);
        when(rows.next()).thenReturn(true);
        when(rows.getString(1)).thenReturn("master");
        assertEquals("DATABASE_MISMATCH", new VzljotSqlConnection(properties(true), ds).probe().reasonCode());
    }

    @Test void failedConnectionDoesNotExposeDriverDiagnostics() throws Exception {
        var ds = mock(DataSource.class);
        when(ds.getConnection()).thenThrow(new SQLException("secret connection details"));
        var result = new VzljotSqlConnection(properties(true), ds).probe();
        assertEquals("CONNECTION_FAILED", result.reasonCode());
        assertFalse(result.toString().contains("secret"));
    }
}
