package ru.vzljot.platform.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.SQLException;
import org.junit.jupiter.api.Test;

class MssqlReassignmentWriteConnectionTest {

    private final MssqlReassignmentWriteConnection connection = new MssqlReassignmentWriteConnection(
        new ReassignmentWriteProperties(true, "permit-placeholder", "0".repeat(64), "writer.example.invalid",
            1433, "reassignment_writer", "writer-fixture", "fixture-password", "truststore-fixture", "fixture-trust-password"));

    @Test
    void configuresDataSourceForDedicatedWriterWithSecureDefaults() throws SQLException {
        var dataSource = connection.dataSource(20);

        assertThat(dataSource.getServerName()).isEqualTo("writer.example.invalid");
        assertThat(dataSource.getPortNumber()).isEqualTo(1433);
        assertThat(dataSource.getDatabaseName()).isEqualTo("reassignment_writer");
        assertThat(dataSource.getUser()).isEqualTo("writer-fixture");
        assertThat(dataSource.getApplicationIntent()).isEqualTo("ReadWrite");
        assertThat(dataSource.getEncrypt()).isEqualTo("true");
        assertThat(dataSource.getTrustServerCertificate()).isFalse();
        assertThat(dataSource.getTrustStore()).isEqualTo("truststore-fixture");
        assertThat(dataSource.getLoginTimeout()).isEqualTo(20);
        assertThat(dataSource.getSocketTimeout()).isEqualTo(20_000);
        assertThat(dataSource.getConnectRetryCount()).isZero();

        var second = connection.dataSource(20);
        assertThat(second).isNotSameAs(dataSource);
    }

    @Test
    void rejectsNonPositiveAndOversizedTimeouts() throws SQLException {
        assertThatThrownBy(() -> connection.dataSource(0))
                .isInstanceOf(SQLException.class);
        assertThatThrownBy(() -> connection.dataSource(21))
                .isInstanceOf(SQLException.class);

        var minimum = connection.dataSource(1);
        assertThat(minimum.getLoginTimeout()).isEqualTo(1);
        assertThat(minimum.getSocketTimeout()).isEqualTo(1_000);
    }
}
