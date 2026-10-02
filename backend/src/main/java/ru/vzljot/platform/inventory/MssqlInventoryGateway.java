package ru.vzljot.platform.inventory;

import java.sql.*;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.*;
import ru.vzljot.platform.common.Sha256;
import ru.vzljot.platform.integration.VzljotSqlConnection;

/** Explicitly constructed adapter: not a Spring bean and never called by production scheduling. */
public final class MssqlInventoryGateway implements InventorySourceGateway {
    private final VzljotSqlConnection sql;
    private final Clock clock;
    public MssqlInventoryGateway(VzljotSqlConnection sql,Clock clock) { this.sql=sql; this.clock=clock; }
    private record Projection(String fields,String from,String order,int[] types) {
        String query(String top) { return "SELECT TOP ("+top+") "+fields+" FROM "+from+" ORDER BY "+order; }
    }
    private static final int I=Types.INTEGER,S=Types.NVARCHAR,T=Types.TIMESTAMP,B=Types.BIT;
    private static final List<Projection> PROJECTIONS=List.of(
        new Projection("a.Id,a.Name,a.AddressId","dbo.Address a","a.Id",new int[]{I,S,I}),
        new Projection("n.Id,n.Name,n.AddressId,n.Hidden","dbo.Node n","n.Id",new int[]{I,S,I,B}),
        new Projection("e.Id,e.Name,e.SerialNumber,e.EquipTypeId,t.Name AS TypeName,e.EquipTypeModificationId,"+
            "m.Name AS ModificationName,m.EquipTypeId AS ModificationTypeId,e.TimeLastChecking,e.TimeNextChecking",
            "dbo.Equip e LEFT JOIN dbo.EquipType t ON t.Id=e.EquipTypeId LEFT JOIN dbo.EquipTypeModification m ON m.Id=e.EquipTypeModificationId",
            "e.Id",new int[]{I,S,S,I,S,I,S,I,T,T}),
        new Projection("a.Id,a.NodeId,a.EquipId","dbo.NodeEquip a","a.Id",new int[]{I,I,I}),
        new Projection("m.Id,m.Name,m.NodeId,m.SchemeId,s.Id AS DefinitionExists,m.NodeEquipId,m.TimeStart,m.TimeEnd,m.IsExclude",
            "dbo.MeasureScheme m LEFT JOIN dbo.Scheme s ON s.Id=m.SchemeId","m.Id",new int[]{I,S,I,I,I,I,T,T,B}));

    @Override public InventorySnapshot capture(String reviewedProjectionFingerprint) {
        if(reviewedProjectionFingerprint==null || !reviewedProjectionFingerprint.matches("[a-f0-9]{64}"))
            throw InventorySnapshot.failure("INVENTORY_SCHEMA_APPROVAL_REQUIRED");
        return sql.read(connection->{
            // READ_COMMITTED_SNAPSHOT is statement-scoped and cannot prove a consistent five-query capture.
            try(var check=connection.prepareStatement("SELECT snapshot_isolation_state FROM sys.databases WHERE database_id=DB_ID()")) {
                check.setQueryTimeout(5);
                try(var rows=check.executeQuery()) {
                    if(!rows.next() || rows.getInt(1)!=1) throw InventorySnapshot.failure("INVENTORY_SOURCE_CONSISTENCY_REQUIRED");
                }
            }
            try(var settings=connection.createStatement()) {
                settings.setQueryTimeout(5); settings.execute("SET TRANSACTION ISOLATION LEVEL SNAPSHOT");
            }
            connection.setAutoCommit(false);
            try {
                var started=clock.instant();
                var fingerprint=fingerprint(connection);
                if(!reviewedProjectionFingerprint.equals(fingerprint)) throw InventorySnapshot.failure("INVENTORY_SCHEMA_CHANGED");
                var addresses=read(connection,0,r->new InventorySnapshot.Address(r.getInt(1),r.getString(2),integer(r,3)));
                var nodes=read(connection,1,r->new InventorySnapshot.Node(r.getInt(1),r.getString(2),integer(r,3),requiredBoolean(r,4)));
                var devices=read(connection,2,r->{
                    var modification=integer(r,6);
                    if(modification!=null && !Objects.equals(integer(r,8),r.getInt(4))) throw InventorySnapshot.invalid();
                    return new InventorySnapshot.Device(r.getInt(1),r.getString(2),r.getString(3),r.getInt(4),r.getString(5),
                        modification,r.getString(7),r.getObject(9,LocalDateTime.class),r.getObject(10,LocalDateTime.class));
                });
                var attachments=read(connection,3,r->new InventorySnapshot.Attachment(r.getInt(1),r.getInt(2),r.getInt(3)));
                var schemes=read(connection,4,r->{
                    if(integer(r,5)==null) throw InventorySnapshot.invalid();
                    return new InventorySnapshot.Scheme(r.getInt(1),r.getString(2),r.getInt(3),r.getInt(4),integer(r,6),
                        r.getObject(7,LocalDateTime.class),r.getObject(8,LocalDateTime.class),requiredBoolean(r,9));
                });
                var snapshot=new InventorySnapshot(started,clock.instant(),fingerprint,addresses,nodes,devices,attachments,schemes);
                connection.commit(); return snapshot;
            } catch(SQLException | RuntimeException failure) {
                try { connection.rollback(); } catch(SQLException rollbackFailure) { /* Connection closes in read wrapper. */ }
                throw failure;
            }
        });
    }
    static String fingerprint(Connection connection) throws SQLException {
        var columns=new ArrayList<List<Object>>();
        for(int p=0;p<PROJECTIONS.size();p++) {
            var projection=PROJECTIONS.get(p);
            try(var statement=connection.prepareStatement(projection.query("0"))) {
                statement.setQueryTimeout(5);
                try(var rows=statement.executeQuery()) {
                    var metadata=rows.getMetaData();
                    if(metadata.getColumnCount()!=projection.types().length) throw InventorySnapshot.failure("INVENTORY_SCHEMA_CHANGED");
                    for(int i=1;i<=metadata.getColumnCount();i++) {
                        if(metadata.getColumnType(i)!=projection.types()[i-1]) throw InventorySnapshot.failure("INVENTORY_SCHEMA_CHANGED");
                        columns.add(List.of(p,i,metadata.getColumnLabel(i),metadata.getColumnType(i),metadata.getColumnTypeName(i),
                                metadata.getPrecision(i),metadata.getScale(i),metadata.isNullable(i)));
                    }
                }
            }
        }
        // Length-prefixed values avoid delimiter ambiguity in metadata names.
        var canonical=new StringBuilder(InventorySnapshot.MAPPING);
        PROJECTIONS.forEach(p->{var query=p.query("0");canonical.append('|').append(query.length()).append(':').append(query);});
        columns.forEach(row->row.forEach(value->{var text=String.valueOf(value);canonical.append('|').append(text.length()).append(':').append(text);}));
        return Sha256.hex(canonical.toString());
    }
    @FunctionalInterface private interface Row<T> { T map(ResultSet rows) throws SQLException; }
    private static <T> List<T> read(Connection connection,int projection,Row<T> mapper) throws SQLException {
        var result=new ArrayList<T>();
        try(var statement=connection.prepareStatement(PROJECTIONS.get(projection).query("?"))) {
            statement.setInt(1,InventorySnapshot.MAX_ROWS+1); statement.setMaxRows(InventorySnapshot.MAX_ROWS+1);
            statement.setFetchSize(256); statement.setQueryTimeout(5);
            try(var rows=statement.executeQuery()) {
                while(rows.next()) {
                    if(result.size()==InventorySnapshot.MAX_ROWS) throw InventorySnapshot.failure("INVENTORY_SOURCE_LIMIT_EXCEEDED");
                    result.add(mapper.map(rows));
                }
            }
        }
        return result;
    }
    private static Integer integer(ResultSet rows,int column) throws SQLException { return rows.getObject(column,Integer.class); }
    private static boolean requiredBoolean(ResultSet rows,int column) throws SQLException {
        var value=rows.getObject(column,Boolean.class);if(value==null) throw InventorySnapshot.invalid();return value;
    }
}
