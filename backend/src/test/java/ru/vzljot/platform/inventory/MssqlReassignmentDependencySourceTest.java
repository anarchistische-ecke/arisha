package ru.vzljot.platform.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import ru.vzljot.platform.common.ApiException;

class MssqlReassignmentDependencySourceTest {
    private final Connection connection = mock(Connection.class);
    private final PreparedStatement statement = mock(PreparedStatement.class);
    private final ResultSet rows = mock(ResultSet.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-01T12:00:00Z"), ZoneOffset.UTC);

    @Test
    void bindsDestinationBeforeEquipmentAndReadsTheParameterFlag() throws Exception {
        when(connection.prepareStatement(MssqlReassignmentDependencySource.QUERY)).thenReturn(statement);
        when(statement.executeQuery()).thenReturn(rows);
        when(rows.next()).thenReturn(true, false);
        when(rows.getBoolean(1)).thenReturn(true);
        when(rows.getBoolean(7)).thenReturn(true);
        when(rows.getObject(2, Integer.class)).thenReturn(904);
        when(rows.getObject(3, Integer.class)).thenReturn(502);
        when(rows.getBoolean(5)).thenReturn(true);

        var evidence = MssqlReassignmentDependencySource.read(connection, 1102, 501, clock);
        assertThat(evidence.targetExists()).isTrue();
        assertThat(evidence.checkedAt()).isEqualTo(clock.instant());
        assertThat(evidence.links()).containsExactly(new ReassignmentDependencySource.Link(904, 502, false, true, false));
        verify(connection).setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);
        verify(statement).setInt(1, 501);
        verify(statement).setInt(2, 1102);
    }

    @Test
    void refusesRowsWithoutStatementSnapshotIsolation() throws Exception {
        when(connection.prepareStatement(MssqlReassignmentDependencySource.QUERY)).thenReturn(statement);
        when(statement.executeQuery()).thenReturn(rows);
        when(rows.next()).thenReturn(true);
        assertThatThrownBy(() -> MssqlReassignmentDependencySource.read(connection, 1102, 501, clock))
            .isInstanceOf(ApiException.class);
    }
}
