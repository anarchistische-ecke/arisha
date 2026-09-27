package ru.vzljot.platform.pilot;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import java.sql.*;
import java.time.*;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.integration.VzljotSqlConnection;

class PilotGatewayTest {
    Connection connection;
    PreparedStatement archive, units, device, attachments, values;
    ResultSet archiveRows, unitRows, deviceRows, attachmentRows, valuesRows;
    PilotGateway gateway;
    PilotProperties properties=new PilotProperties(true,List.of(9401),Instant.parse("2026-09-20T00:00:00Z"),Instant.parse("2026-09-20T03:00:00Z"));
    @BeforeEach void setup() throws Exception {
        var sql=mock(VzljotSqlConnection.class); connection=mock(Connection.class);
        doAnswer(invocation -> ((VzljotSqlConnection.ReadOperation<?>)invocation.getArgument(0)).run(connection)).when(sql).read(any());
        gateway=new PilotGateway(sql);
        archive=mock(PreparedStatement.class); units=mock(PreparedStatement.class); device=mock(PreparedStatement.class);
        attachments=mock(PreparedStatement.class); values=mock(PreparedStatement.class);
        archiveRows=mock(ResultSet.class); unitRows=mock(ResultSet.class); deviceRows=mock(ResultSet.class);
        attachmentRows=mock(ResultSet.class); valuesRows=mock(ResultSet.class);
        when(connection.prepareStatement(startsWith("SELECT TOP (0)"))).thenReturn(archive);
        when(connection.prepareStatement(startsWith("SELECT tf.Name"))).thenReturn(units);
        when(connection.prepareStatement(startsWith("SELECT e.Id"))).thenReturn(device);
        when(connection.prepareStatement(startsWith("SELECT TOP (51)"))).thenReturn(attachments);
        when(connection.prepareStatement(startsWith("SELECT TOP (169)"))).thenReturn(values);
        when(archive.executeQuery()).thenReturn(archiveRows); when(units.executeQuery()).thenReturn(unitRows);
        when(device.executeQuery()).thenReturn(deviceRows); when(attachments.executeQuery()).thenReturn(attachmentRows);
        when(values.executeQuery()).thenReturn(valuesRows);
        var metadata=mock(ResultSetMetaData.class); when(archiveRows.getMetaData()).thenReturn(metadata);
        when(metadata.getColumnType(1)).thenReturn(Types.INTEGER); when(metadata.getColumnType(2)).thenReturn(Types.INTEGER);
        when(metadata.getColumnType(3)).thenReturn(Types.TIMESTAMP); when(metadata.getColumnType(4)).thenReturn(Types.DOUBLE); when(metadata.getColumnType(5)).thenReturn(Types.DOUBLE);
        when(unitRows.next()).thenReturn(true,true,false);
        when(unitRows.getString(1)).thenReturn("t1","t2"); when(unitRows.getString(2)).thenReturn("°C");
        when(deviceRows.next()).thenReturn(true); when(deviceRows.getString(5)).thenReturn("СПТ940");
        when(deviceRows.getString(2)).thenReturn("Pilot");
        when(attachmentRows.next()).thenReturn(false);
    }
    @Test void duplicateSourceHoursFailClosed() throws Exception {
        when(valuesRows.next()).thenReturn(true,true,false);
        when(valuesRows.getObject(2,LocalDateTime.class)).thenReturn(LocalDateTime.parse("2026-09-20T03:00:00"));
        assertEquals("PILOT_TIMESTAMP_UNSUPPORTED",assertThrows(ApiException.class,()->gateway.capture(properties)).code());
        verify(values).setQueryTimeout(5); verify(values).setInt(1,9401);
        verify(values).setObject(2,LocalDateTime.parse("2026-09-20T03:00:00"));
        verify(values).close();
    }
    @Test void offHourTimestampIsNotSilentlyRounded() throws Exception {
        when(valuesRows.next()).thenReturn(true,false);
        when(valuesRows.getObject(2,LocalDateTime.class)).thenReturn(LocalDateTime.parse("2026-09-20T03:59:59"));
        assertEquals("PILOT_TIMESTAMP_UNSUPPORTED",assertThrows(ApiException.class,()->gateway.capture(properties)).code());
    }
    @Test void changedUnitsPreventArchiveRead() throws Exception {
        when(unitRows.getString(2)).thenReturn("wrong unit");
        assertEquals("PILOT_UNITS_CHANGED",assertThrows(ApiException.class,()->gateway.capture(properties)).code());
        verifyNoInteractions(values);
    }
    @Test void emptyArchiveCannotBePublishedAsSuccess() throws Exception {
        when(valuesRows.next()).thenReturn(false);
        assertEquals("PILOT_ARCHIVE_EMPTY",assertThrows(ApiException.class,()->gateway.capture(properties)).code());
    }
}
