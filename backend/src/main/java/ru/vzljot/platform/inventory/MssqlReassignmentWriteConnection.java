package ru.vzljot.platform.inventory;

import java.sql.Connection;
import java.sql.SQLException;
import com.microsoft.sqlserver.jdbc.SQLServerDataSource;

/**
 * Opens TLS-only write connections to the Microsoft SQL Server reassignment writer.
 */
final class MssqlReassignmentWriteConnection {

    private static final String APPLICATION_NAME = "Arisha reassignment writer";
    private static final int MIN_TIMEOUT_SECONDS = 1;
    private static final int MAX_TIMEOUT_SECONDS = 20;

    private final ReassignmentWriteProperties properties;

    MssqlReassignmentWriteConnection(ReassignmentWriteProperties properties) {
        this.properties = properties;
    }

    Connection open(int timeoutSeconds) throws SQLException {
        return dataSource(timeoutSeconds).getConnection();
    }

    SQLServerDataSource dataSource(int timeoutSeconds) throws SQLException {
        if (timeoutSeconds < MIN_TIMEOUT_SECONDS || timeoutSeconds > MAX_TIMEOUT_SECONDS) {
            throw new SQLException("Reassignment writer connection deadline is out of bounds.");
        }
        SQLServerDataSource dataSource = new SQLServerDataSource();
        dataSource.setServerName(properties.writerHost());
        dataSource.setPortNumber(properties.writerPort());
        dataSource.setDatabaseName(properties.writerDatabase());
        dataSource.setUser(properties.writerUsername());
        dataSource.setPassword(properties.writerPassword());

        dataSource.setEncrypt("true");
        dataSource.setTrustServerCertificate(false);
        dataSource.setApplicationIntent("ReadWrite");
        dataSource.setApplicationName(APPLICATION_NAME);
        dataSource.setConnectRetryCount(0);

        dataSource.setLoginTimeout(timeoutSeconds);
        dataSource.setSocketTimeout(timeoutSeconds * 1000);

        dataSource.setTrustStore(properties.writerTrustStore());
        dataSource.setTrustStorePassword(properties.writerTrustStorePassword());

        return dataSource;
    }
}
