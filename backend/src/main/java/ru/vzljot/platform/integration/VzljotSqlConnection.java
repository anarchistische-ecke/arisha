package ru.vzljot.platform.integration;

import com.microsoft.sqlserver.jdbc.SQLServerDataSource;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.sql.SQLException;
import java.sql.SQLTimeoutException;
import java.time.Instant;
import java.util.concurrent.Semaphore;
import javax.net.ssl.SSLException;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/** Separate from Spring's PostgreSQL datasource: Flyway must never target Vzljot. */
@Service
public class VzljotSqlConnection {
    private static final Logger log = LoggerFactory.getLogger(VzljotSqlConnection.class);

    private enum ReadPhase { CONNECT, SESSION_SETUP, QUERY, CLOSE }

    private final VzljotSqlProperties properties;
    private final DataSource source;
    private final Semaphore admission = new Semaphore(1);

    @org.springframework.beans.factory.annotation.Autowired
    public VzljotSqlConnection(VzljotSqlProperties properties) {
        this.properties = properties;
        this.source = properties.enabled() ? createSource(properties) : null;
    }

    VzljotSqlConnection(VzljotSqlProperties properties, DataSource source) {
        this.properties = properties;
        this.source = source;
    }

    private static DataSource createSource(VzljotSqlProperties p) {
        if (blank(p.host()) || blank(p.database()) || blank(p.username()) || blank(p.password())
                || p.port() < 1 || p.port() > 65535) {
            throw new IllegalArgumentException("Enabled Vzljot SQL connection requires host, port, database, user and password");
        }
        var ds = new SQLServerDataSource();
        ds.setServerName(p.host());
        ds.setPortNumber(p.port());
        ds.setDatabaseName(p.database());
        ds.setUser(p.username());
        ds.setPassword(p.password());
        ds.setEncrypt("true");
        ds.setTrustServerCertificate(false);
        ds.setApplicationName("Vzljot Operations read connection");
        ds.setApplicationIntent("ReadOnly");
        ds.setLoginTimeout(5);
        ds.setSocketTimeout(10000);
        if (!blank(p.trustStore())) {
            ds.setTrustStore(p.trustStore());
            ds.setTrustStorePassword(p.trustStorePassword());
        }
        return ds;
    }

    private static boolean blank(String value) { return value == null || value.isBlank(); }

    @FunctionalInterface
    public interface ReadOperation<T> { T run(java.sql.Connection connection) throws SQLException; }

    /** Internal read adapters only. SQL authorization remains the security boundary. */
    public <T> T read(ReadOperation<T> operation) {
        if (!properties.enabled()) throw new ru.vzljot.platform.common.ApiException(
                org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE, "VZLJOT_DISABLED", "Подключение Vzljot отключено.");
        if (Thread.currentThread().isInterrupted()) throw new ru.vzljot.platform.common.ApiException(
                org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE, "VZLJOT_READ_INTERRUPTED", "Чтение Vzljot прервано.");
        if (!admission.tryAcquire()) throw new ru.vzljot.platform.common.ApiException(
                org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE, "VZLJOT_READ_BUSY", "Чтение Vzljot уже выполняется. Повторите запрос позже.");
        var phase = ReadPhase.CONNECT;
        try (var connection = source.getConnection()) {
            phase = ReadPhase.SESSION_SETUP;
            try (var settings = connection.createStatement()) {
                settings.setQueryTimeout(5);
                settings.execute("SET LOCK_TIMEOUT 3000");
                phase = ReadPhase.QUERY;
                T result = operation.run(connection);
                phase = ReadPhase.CLOSE;
                return result;
            }
        } catch (SQLException failure) {
            String state = failure.getSQLState();
            String safeState = state != null && state.matches("[A-Z0-9]{5}") ? state : "UNKNOWN";
            log.warn("Vzljot SQL read failed phase={} category={} sqlState={}",
                    phase, failureCategory(failure, safeState), safeState);
            throw new ru.vzljot.platform.common.ApiException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE,
                    "VZLJOT_READ_FAILED", "Не удалось прочитать Vzljot. Проверьте соединение, схему и права SELECT.");
        } finally { admission.release(); }
    }

    private static String failureCategory(SQLException failure, String state) {
        boolean transportException = false;
        Throwable cause = failure;
        for (int depth = 0; cause != null && depth < 12; depth++, cause = cause.getCause()) {
            if (cause instanceof SocketTimeoutException || cause instanceof SQLTimeoutException) return "TIMEOUT";
            if (cause instanceof SSLException) return "TLS";
            if (cause instanceof SocketException || cause instanceof UnknownHostException) transportException = true;
        }
        if ("HYT00".equals(state) || "HYT01".equals(state) || "S1T00".equals(state)) return "TIMEOUT";
        if (state.startsWith("28")) return "AUTHENTICATION";
        if (transportException || state.startsWith("08")) return "TRANSPORT";
        return "UNKNOWN".equals(state) ? "UNCLASSIFIED" : "SQL_REQUEST";
    }

    public Result probe() {
        if (!properties.enabled()) return new Result("DISABLED", "DISABLED_BY_CONFIGURATION", Instant.now());
        if (Thread.currentThread().isInterrupted()) return new Result("UNAVAILABLE", "CONNECTION_INTERRUPTED", Instant.now());
        if (!admission.tryAcquire()) return new Result("UNAVAILABLE", "CONNECTION_BUSY", Instant.now());
        try (var connection = source.getConnection(); var statement = connection.createStatement()) {
            statement.setQueryTimeout(5);
            try (var rows = statement.executeQuery("SELECT DB_NAME()")) {
                if (!rows.next() || !properties.database().equals(rows.getString(1))) {
                    return new Result("UNAVAILABLE", "DATABASE_MISMATCH", Instant.now());
                }
            }
            return new Result("AVAILABLE", "CONNECTION_VERIFIED_ONLY", Instant.now());
        } catch (SQLException exception) {
            // Driver messages can contain server identifiers and connection details.
            return new Result("UNAVAILABLE", "CONNECTION_FAILED", Instant.now());
        } finally { admission.release(); }
    }

    public record Result(String state, String reasonCode, Instant checkedAt) {}
}
