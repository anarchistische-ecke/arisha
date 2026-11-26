package ru.vzljot.platform.integration;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.net.SocketTimeoutException;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import ru.vzljot.platform.common.ApiException;

@ExtendWith(OutputCaptureExtension.class)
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

    @Test void interruptedReadRetainsAdmissionUntilPhysicalReturn() throws Exception {
        var ds = mock(DataSource.class);
        var connection = mock(Connection.class);
        when(ds.getConnection()).thenReturn(connection);
        when(connection.createStatement()).thenReturn(mock(Statement.class));
        var source = new VzljotSqlConnection(properties(true), ds);
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var task = new FutureTask<>(() -> source.read(c -> {
            entered.countDown();
            awaitIgnoringInterrupts(release);
            return "done";
        }));
        var worker = new Thread(task);
        worker.setDaemon(true);
        worker.start();
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            worker.interrupt();
            assertEquals("CONNECTION_BUSY", source.probe().reasonCode());
            assertEquals("VZLJOT_READ_BUSY", assertThrows(ApiException.class,
                    () -> source.read(c -> "unexpected")).code());
            verify(ds, times(1)).getConnection();
        } finally { release.countDown(); }
        assertEquals("done", task.get(5, TimeUnit.SECONDS));
        assertEquals("recovered", source.read(c -> "recovered"));
    }

    @Test void probeOwnsAdmissionThroughResourceClose() throws Exception {
        var ds = mock(DataSource.class);
        var connection = mock(Connection.class);
        var statement = mock(Statement.class);
        var rows = mock(ResultSet.class);
        when(ds.getConnection()).thenReturn(connection);
        when(connection.createStatement()).thenReturn(statement);
        when(statement.executeQuery("SELECT DB_NAME()")).thenReturn(rows);
        when(rows.next()).thenReturn(true);
        when(rows.getString(1)).thenReturn("VzljotSp");
        var closing = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        doAnswer(call -> { closing.countDown(); awaitIgnoringInterrupts(release); return null; })
                .when(connection).close();
        var source = new VzljotSqlConnection(properties(true), ds);
        var task = new FutureTask<>(source::probe);
        var worker = new Thread(task);
        worker.setDaemon(true);
        worker.start();
        try {
            assertTrue(closing.await(5, TimeUnit.SECONDS));
            assertEquals("CONNECTION_BUSY", source.probe().reasonCode());
            assertEquals("VZLJOT_READ_BUSY", assertThrows(ApiException.class,
                    () -> source.read(c -> "unexpected")).code());
            verify(ds, times(1)).getConnection();
        } finally { release.countDown(); }
        assertEquals("CONNECTION_VERIFIED_ONLY", task.get(5, TimeUnit.SECONDS).reasonCode());
        assertEquals("CONNECTION_VERIFIED_ONLY", source.probe().reasonCode());
    }

    @Test void failedConnectionSetupOperationAndCloseReleaseAdmission() throws Exception {
        var ds = mock(DataSource.class);
        var connection = mock(Connection.class);
        var statement = mock(Statement.class);
        when(ds.getConnection()).thenThrow(new SQLException("private")).thenReturn(connection);
        when(connection.createStatement()).thenThrow(new SQLException("private")).thenReturn(statement);
        var source = new VzljotSqlConnection(properties(true), ds);
        assertEquals("VZLJOT_READ_FAILED", assertThrows(ApiException.class, () -> source.read(c -> "unused")).code());
        assertEquals("VZLJOT_READ_FAILED", assertThrows(ApiException.class, () -> source.read(c -> "unused")).code());
        var failure = new IllegalStateException("operation");
        assertSame(failure, assertThrows(IllegalStateException.class, () -> source.read(c -> { throw failure; })));
        doThrow(new SQLException("private")).doNothing().when(connection).close();
        assertEquals("VZLJOT_READ_FAILED", assertThrows(ApiException.class, () -> source.read(c -> "close")).code());
        assertEquals("recovered", source.read(c -> "recovered"));
    }

    @Test void readFailureLogsIdentifyPhaseWithoutLeakingDriverDetails(CapturedOutput output) throws Exception {
        var ds = mock(DataSource.class);
        var connection = mock(Connection.class);
        var statement = mock(Statement.class);
        when(ds.getConnection()).thenThrow(new SQLException("private-driver-message", "08S01",
                new SocketTimeoutException("private-transport-message"))).thenReturn(connection);
        when(connection.createStatement()).thenReturn(statement);
        when(statement.execute("SET LOCK_TIMEOUT 3000"))
                .thenThrow(new SQLException("private-setup-message", "private-state\n")).thenReturn(false);
        var source = new VzljotSqlConnection(properties(true), ds);
        var connectionFailure = assertThrows(ApiException.class, () -> source.read(c -> "unused"));
        assertEquals("VZLJOT_READ_FAILED", connectionFailure.code());
        assertNull(connectionFailure.getCause());
        assertThrows(ApiException.class, () -> source.read(c -> "unused"));
        assertThrows(ApiException.class, () -> source.read(c -> {
            throw new SQLException("private-query-message", "28000");
        }));
        doThrow(new SQLException("private-close-message", "08006")).doNothing().when(connection).close();
        assertThrows(ApiException.class, () -> source.read(c -> "closed"));
        assertEquals("recovered", source.read(c -> "recovered"));

        String log = output.getAll();
        assertTrue(log.contains("phase=CONNECT category=TIMEOUT sqlState=08S01"));
        assertTrue(log.contains("phase=SESSION_SETUP category=UNCLASSIFIED sqlState=UNKNOWN"));
        assertTrue(log.contains("phase=QUERY category=AUTHENTICATION sqlState=28000"));
        assertTrue(log.contains("phase=CLOSE category=TRANSPORT sqlState=08006"));
        assertFalse(log.contains("private-"));
    }

    @Test void nestedReadCannotCreateAnotherConnection() throws Exception {
        var ds = mock(DataSource.class);
        var connection = mock(Connection.class);
        when(ds.getConnection()).thenReturn(connection);
        when(connection.createStatement()).thenReturn(mock(Statement.class));
        var source = new VzljotSqlConnection(properties(true), ds);
        assertEquals("VZLJOT_READ_BUSY", source.read(c -> assertThrows(ApiException.class,
                () -> source.read(inner -> "unexpected")).code()));
        verify(ds, times(1)).getConnection();
        assertEquals("recovered", source.read(c -> "recovered"));
    }

    @Test void interruptionRejectsBeforeConnectionAndPreservesFlag() {
        var ds = mock(DataSource.class);
        var source = new VzljotSqlConnection(properties(true), ds);
        Thread.currentThread().interrupt();
        try {
            assertEquals("CONNECTION_INTERRUPTED", source.probe().reasonCode());
            assertEquals("VZLJOT_READ_INTERRUPTED", assertThrows(ApiException.class, () -> source.read(c -> "unused")).code());
            assertEquals("DISABLED_BY_CONFIGURATION", new VzljotSqlConnection(properties(false), ds).probe().reasonCode());
            assertTrue(Thread.currentThread().isInterrupted());
            verifyNoInteractions(ds);
        } finally { Thread.interrupted(); }
    }

    private static void awaitIgnoringInterrupts(CountDownLatch latch) {
        boolean interrupted = false;
        for (;;) {
            try { if (!latch.await(10, TimeUnit.SECONDS)) throw new AssertionError("worker release timed out"); break; }
            catch (InterruptedException ignored) { interrupted = true; }
        }
        if (interrupted) Thread.currentThread().interrupt();
    }
}
