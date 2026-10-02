package ru.vzljot.platform.inventory;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import java.sql.*;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.integration.VzljotSqlConnection;

/** JDBC contract fixtures, not evidence that the production SQL Server mapping is approved. */
class MssqlInventoryGatewayTest {
    Connection connection;
    VzljotSqlConnection sql;
    MssqlInventoryGateway gateway;
    String fingerprint;
    final List<PreparedStatement> reads=new ArrayList<>();
    final List<List<Map<Integer,Object>>> data=new ArrayList<>();
    final List<ResultSetMetaData> metadata=new ArrayList<>();
    ResultSet consistency;
    @BeforeEach void setup() throws Exception {
        sql=mock(VzljotSqlConnection.class);connection=mock(Connection.class);
        doAnswer(i->((VzljotSqlConnection.ReadOperation<?>)i.getArgument(0)).run(connection)).when(sql).read(any());
        gateway=new MssqlInventoryGateway(sql,Clock.fixed(InventorySnapshotTest.NOW,ZoneOffset.UTC));
        consistency=rows(List.of(row(1)));var settings=mock(Statement.class);when(connection.createStatement()).thenReturn(settings);
        int[][] types={{Types.INTEGER,Types.NVARCHAR,Types.INTEGER},{Types.INTEGER,Types.NVARCHAR,Types.INTEGER,Types.BIT},
            {Types.INTEGER,Types.NVARCHAR,Types.NVARCHAR,Types.INTEGER,Types.NVARCHAR,Types.INTEGER,Types.NVARCHAR,Types.INTEGER,Types.TIMESTAMP,Types.TIMESTAMP},
            {Types.INTEGER,Types.INTEGER,Types.INTEGER},{Types.INTEGER,Types.NVARCHAR,Types.INTEGER,Types.INTEGER,Types.INTEGER,Types.INTEGER,Types.TIMESTAMP,Types.TIMESTAMP,Types.BIT}};
        for(var shape:types) {
            var m=mock(ResultSetMetaData.class);when(m.getColumnCount()).thenReturn(shape.length);
            for(int n=1;n<=shape.length;n++) {
                when(m.getColumnType(n)).thenReturn(shape[n-1]);when(m.getColumnLabel(n)).thenReturn("column"+n);
                when(m.getColumnTypeName(n)).thenReturn(shape[n-1]==Types.NVARCHAR?"nvarchar":shape[n-1]==Types.INTEGER?"int":shape[n-1]==Types.BIT?"bit":"datetime");
                when(m.getPrecision(n)).thenReturn(shape[n-1]==Types.NVARCHAR?200:10);
                when(m.isNullable(n)).thenReturn(ResultSetMetaData.columnNullable);
            }
            metadata.add(m);data.add(new ArrayList<>());
        }
        data.get(0).add(row(1,"Address",null));
        data.get(1).addAll(List.of(row(1,"Node",1,false),row(2,"Other",null,true)));
        data.get(2).addAll(List.of(row(1,"Device","SER",1,"Type",2,"Modification",1,null,null),row(2,"Unattached",null,1,"Type",null,null,null,null,null)));
        data.get(3).addAll(List.of(row(1,1,1),row(2,2,1)));
        data.get(4).add(row(1,"Scheme",1,1,1,1,null,null,false));
        when(connection.prepareStatement(anyString())).thenAnswer(i->{
            String query=i.getArgument(0);var statement=mock(PreparedStatement.class);
            if(query.contains("sys.databases")) when(statement.executeQuery()).thenReturn(consistency);
            else {
                int p=query.contains("dbo.Address a")?0:query.contains("dbo.Node n")?1:query.contains("dbo.Equip e")?2:query.contains("dbo.NodeEquip a")?3:4;
                if(query.startsWith("SELECT TOP (0)")) {
                    var r=mock(ResultSet.class);when(r.getMetaData()).thenReturn(metadata.get(p));when(statement.executeQuery()).thenReturn(r);
                } else {reads.add(statement);var result=rows(data.get(p));when(statement.executeQuery()).thenReturn(result);}
            }
            return statement;
        });
        fingerprint=MssqlInventoryGateway.fingerprint(connection);
    }
    @Test void completeCaptureUsesOneSnapshotTransactionAndBoundedPreparedReads() throws Exception {
        var result=gateway.capture(fingerprint);
        assertThat(result.devices()).hasSize(2);assertThat(result.attachments()).hasSize(2);assertThat(result.nodes().get(1).hidden()).isTrue();
        assertThat(reads).hasSize(5);
        for(var read:reads) { verify(read).setInt(1,10_001);verify(read).setMaxRows(10_001);verify(read).setFetchSize(256);verify(read).setQueryTimeout(5);verify(read).close(); }
        verify(connection).setAutoCommit(false);verify(connection.createStatement()).execute("SET TRANSACTION ISOLATION LEVEL SNAPSHOT");
        verify(connection).commit();verify(connection,never()).rollback();
    }
    @Test void missingApprovalDoesNotConnect() {
        assertCode("INVENTORY_SCHEMA_APPROVAL_REQUIRED",()->gateway.capture(null));verifyNoInteractions(sql);
    }
    @Test void unavailableSnapshotIsolationFailsBeforeMetadataOrDataCapture() throws Exception {
        consistency=rows(List.of(row(0)));
        assertCode("INVENTORY_SOURCE_CONSISTENCY_REQUIRED",()->gateway.capture(fingerprint));
        assertThat(reads).isEmpty();verify(connection,never()).setAutoCommit(false);
    }
    @Test void changedColumnTypeFailsBeforeAnyRowsAndRollsBack() throws Exception {
        when(metadata.get(1).getColumnType(4)).thenReturn(Types.INTEGER);
        assertCode("INVENTORY_SCHEMA_CHANGED",()->gateway.capture(fingerprint));
        assertThat(reads).isEmpty();verify(connection).rollback();verify(connection,never()).commit();
    }
    @Test void changedStringWidthInvalidatesReviewedFingerprint() throws Exception {
        when(metadata.get(0).getPrecision(2)).thenReturn(300);
        assertCode("INVENTORY_SCHEMA_CHANGED",()->gateway.capture(fingerprint));assertThat(reads).isEmpty();verify(connection).rollback();
    }
    @Test void danglingModificationOrWrongCatalogParentFailsWholeCapture() throws Exception {
        data.get(2).set(0,row(1,"Device","SER",1,"Type",2,"Modification",3,null,null));
        assertCode("INVENTORY_SNAPSHOT_INVALID",()->gateway.capture(fingerprint));verify(connection).rollback();verify(connection,never()).commit();
    }
    @Test void missingDefinitionAndCrossNodeSchemeCannotBePublished() throws Exception {
        data.get(4).set(0,row(1,"Scheme",1,1,null,1,null,null,false));
        assertCode("INVENTORY_SNAPSHOT_INVALID",()->gateway.capture(fingerprint));verify(connection).rollback();
    }
    @Test void overflowIsFailureInsteadOfTruncatedSuccess() throws Exception {
        data.get(0).clear();for(int n=1;n<=10_001;n++) data.get(0).add(row(n,"Address",null));
        assertCode("INVENTORY_SOURCE_LIMIT_EXCEEDED",()->gateway.capture(fingerprint));
        assertThat(reads).hasSize(1);verify(connection).rollback();verify(connection,never()).commit();
    }
    @Test void brokenTopologyFailsAfterCaptureWithoutCommitting() throws Exception {
        data.get(3).set(0,row(1,1,999));
        assertCode("INVENTORY_SNAPSHOT_INVALID",()->gateway.capture(fingerprint));verify(connection).rollback();verify(connection,never()).commit();
    }
    @Test void nullRequiredBitCannotSilentlyBecomeFalse() throws Exception {
        data.get(1).set(0,row(1,"Node",1,null));
        assertCode("INVENTORY_SNAPSHOT_INVALID",()->gateway.capture(fingerprint));verify(connection).rollback();verify(connection,never()).commit();
    }
    static void assertCode(String code,Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(ApiException.class,e->assertThat(e.code()).isEqualTo(code));
    }
    static Map<Integer,Object> row(Object... values) { var row=new HashMap<Integer,Object>();for(int n=0;n<values.length;n++) row.put(n+1,values[n]);return row; }
    static ResultSet rows(List<Map<Integer,Object>> data) throws SQLException {
        var rows=mock(ResultSet.class);var index=new AtomicInteger(-1);
        when(rows.next()).thenAnswer(i->index.incrementAndGet()<data.size());
        when(rows.getInt(anyInt())).thenAnswer(i->{var v=data.get(index.get()).get(i.getArgument(0));return v==null?0:((Number)v).intValue();});
        when(rows.getString(anyInt())).thenAnswer(i->data.get(index.get()).get(i.getArgument(0)));
        when(rows.getBoolean(anyInt())).thenAnswer(i->Boolean.TRUE.equals(data.get(index.get()).get(i.getArgument(0))));
        when(rows.getObject(anyInt(),any(Class.class))).thenAnswer(i->data.get(index.get()).get(i.getArgument(0)));
        return rows;
    }
}
