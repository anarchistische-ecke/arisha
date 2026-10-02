import com.microsoft.sqlserver.jdbc.SQLServerDataSource;
import java.lang.reflect.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.sql.*;
import java.time.*;
import java.util.*;

/** Standalone read-only evidence probe over the exact adapter in a saved running image. No publisher. */
public final class InventoryMappingEvidence {
    static String quote(String text) {
        var out=new StringBuilder("\"");
        for(char c:text.toCharArray()) {
            if(c=='"' || c=='\\') out.append('\\').append(c);
            else if(c<32) out.append(String.format("\\u%04x",(int)c));
            else out.append(c);
        }
        return out.append('"').toString();
    }
    static String json(Object value) throws ReflectiveOperationException {
        if(value==null) return "null";
        if(value instanceof Number || value instanceof Boolean) return value.toString();
        if(value instanceof Map<?,?> map) {
            var fields=new ArrayList<String>();
            for(var e:map.entrySet()) fields.add(quote(e.getKey().toString())+":"+json(e.getValue()));
            return "{"+String.join(",",fields)+"}";
        }
        if(value instanceof Collection<?> list) {
            var items=new ArrayList<String>();for(var item:list) items.add(json(item));
            return "["+String.join(",",items)+"]";
        }
        if(value.getClass().isRecord()) {
            var fields=new LinkedHashMap<String,Object>();
            for(var field:value.getClass().getRecordComponents()) fields.put(field.getName(),field.getAccessor().invoke(value));
            return json(fields);
        }
        return quote(value.toString());
    }
    static Object call(Object value,String method) throws ReflectiveOperationException {
        var m=value.getClass().getDeclaredMethod(method);m.setAccessible(true);return m.invoke(value);
    }
    static Map<String,Object> failure(Throwable e) {
        while(e instanceof InvocationTargetException && e.getCause()!=null) e=e.getCause();
        var result=new LinkedHashMap<String,Object>();result.put("status","UNAVAILABLE");
        if(e instanceof SQLException sql) { result.put("sqlState",sql.getSQLState());result.put("errorCode",sql.getErrorCode()); }
        else {
            String code="NATIVE_INVENTORY_PROBE_FAILED";
            try { var candidate=(String)e.getClass().getMethod("code").invoke(e);if(candidate.matches("(?:INVENTORY|VZLJOT)_[A-Z_]{1,60}")) code=candidate; }
            catch(ReflectiveOperationException ignored) { }
            result.put("reasonCode",code);
        }
        return result;
    }
    static Map<String,Object> dateConversions(Connection connection) throws SQLException {
        var checks=new LinkedHashMap<String,Object>();
        String[][] groups={{"Equip","TimeLastChecking","TimeNextChecking"},{"MeasureScheme","TimeStart","TimeEnd"}};
        try(var settings=connection.createStatement()) {
            settings.setQueryTimeout(5);settings.execute("SET TRANSACTION ISOLATION LEVEL SNAPSHOT");
        }
        connection.setAutoCommit(false);
        try {
            for(var group:groups) {
                var query="SELECT TOP (?) "+group[1]+","+group[2]+",CONVERT(varchar(33),"+group[1]+",126),CONVERT(varchar(33),"+group[2]+",126) FROM dbo."+group[0]+" ORDER BY Id";
                var fields=new LinkedHashMap<String,Object>();
                int[] nulls={0,0},matched={0,0},mismatched={0,0},times={0,0};int count=0;
                try(var statement=connection.prepareStatement(query)) {
                    statement.setInt(1,10_001);statement.setMaxRows(10_001);statement.setFetchSize(256);statement.setQueryTimeout(5);
                    try(var rows=statement.executeQuery()) {
                        while(rows.next()) {
                            if(++count>10_000) throw new SQLException("Bounded date evidence overflow","54000");
                            for(int n=0;n<2;n++) {
                                var typed=rows.getObject(n+1,LocalDateTime.class);var raw=rows.getString(n+3);
                                if(typed==null && raw==null) nulls[n]++;
                                else if(typed!=null && raw!=null && typed.equals(LocalDateTime.parse(raw))) {
                                    matched[n]++;if(!typed.toLocalTime().equals(LocalTime.MIDNIGHT)) times[n]++;
                                } else mismatched[n]++;
                            }
                        }
                    }
                }
                for(int n=0;n<2;n++) fields.put(group[n+1],Map.of("nullCount",nulls[n],"matchedLocalDateTimeCount",matched[n],"mismatchCount",mismatched[n],"nonMidnightCount",times[n]));
                checks.put(group[0],Map.of("rows",count,"fields",fields));
            }
            connection.commit();return checks;
        } catch(SQLException | RuntimeException e) { connection.rollback();throw e; }
    }
    public static void main(String[] args) throws Exception {
        if(args.length!=2 || !Set.of("metadata","capture").contains(args[1])) throw new IllegalArgumentException("Expected private output directory and metadata/capture mode");
        Path output=Path.of(args[0]);var report=new LinkedHashMap<String,Object>();
        report.put("capturedAtUtc",Instant.now().toString());report.put("capabilityApproved",false);
        report.put("mappingReviewed",false);report.put("published",false);
        var ds=new SQLServerDataSource();ds.setServerName(System.getenv("VZLJOT_SQL_HOST"));
        ds.setPortNumber(Integer.parseInt(System.getenv("VZLJOT_SQL_PORT")));ds.setDatabaseName(System.getenv("VZLJOT_SQL_DATABASE"));
        ds.setUser(System.getenv("VZLJOT_SQL_USER"));ds.setPassword(System.getenv("VZLJOT_SQL_PASSWORD"));
        ds.setEncrypt("true");ds.setTrustServerCertificate(false);ds.setApplicationIntent("ReadOnly");
        ds.setApplicationName("Vzljot native inventory evidence; no publication");ds.setLoginTimeout(5);ds.setSocketTimeout(10000);
        var trust=System.getenv("VZLJOT_SQL_TRUST_STORE");
        if(trust!=null && !trust.isBlank()) { ds.setTrustStore(trust);ds.setTrustStorePassword(System.getenv("VZLJOT_SQL_TRUST_STORE_PASSWORD")); }
        Class<?> gateway=Class.forName("ru.vzljot.platform.inventory.MssqlInventoryGateway");
        String fingerprint=null;int isolation=-1;
        try(var connection=ds.getConnection();var settings=connection.createStatement()) {
            settings.setQueryTimeout(5);settings.execute("SET LOCK_TIMEOUT 3000");
            var db=connection.getMetaData();report.put("databaseProduct",db.getDatabaseProductName());report.put("databaseVersion",db.getDatabaseProductVersion());
            report.put("driverName",db.getDriverName());report.put("driverVersion",db.getDriverVersion());
            try(var rows=settings.executeQuery("SELECT snapshot_isolation_state,is_read_committed_snapshot_on,compatibility_level FROM sys.databases WHERE database_id=DB_ID()")) {
                if(!rows.next()) throw new IllegalStateException("Missing database state");
                isolation=rows.getInt(1);report.put("snapshotIsolationState",isolation);report.put("readCommittedSnapshot",rows.getBoolean(2));report.put("compatibilityLevel",rows.getInt(3));
            }
            var f=gateway.getDeclaredField("PROJECTIONS");f.setAccessible(true);
            var projections=new ArrayList<Object>();int index=0;
            for(var projection:(List<?>)f.get(null)) {
                var entry=new LinkedHashMap<String,Object>();entry.put("index",index++);
                var queryMethod=projection.getClass().getDeclaredMethod("query",String.class);queryMethod.setAccessible(true);
                var query=(String)queryMethod.invoke(projection,"0");entry.put("query",query);
                var columns=new ArrayList<Object>();var expected=(int[])call(projection,"types");
                try(var statement=connection.prepareStatement(query)) {
                    statement.setQueryTimeout(5);
                    try(var rows=statement.executeQuery()) {
                        var m=rows.getMetaData();boolean matched=m.getColumnCount()==expected.length;
                        for(int n=1;n<=m.getColumnCount();n++) {
                            var column=new LinkedHashMap<String,Object>();column.put("ordinal",n);column.put("label",m.getColumnLabel(n));
                            column.put("jdbcType",m.getColumnType(n));column.put("typeName",m.getColumnTypeName(n));column.put("precision",m.getPrecision(n));
                            column.put("scale",m.getScale(n));column.put("nullable",m.isNullable(n));
                            boolean same=n<=expected.length && m.getColumnType(n)==expected[n-1];column.put("expectedTypeMatched",same);matched &= same;columns.add(column);
                        }
                        entry.put("status","COLLECTED");entry.put("expectedTypesMatched",matched);entry.put("columns",columns);
                    }
                } catch(SQLException e) { entry.putAll(failure(e)); }
                projections.add(entry);
            }
            report.put("projections",projections);
            try {
                var method=gateway.getDeclaredMethod("fingerprint",Connection.class);method.setAccessible(true);
                fingerprint=(String)method.invoke(null,connection);report.put("projectionFingerprint",fingerprint);
                report.put("projectionStatus","MATCHED");
            } catch(ReflectiveOperationException e) { report.put("projectionStatus","UNAVAILABLE");report.put("projectionFailure",failure(e)); }
            if("capture".equals(args[1]) && isolation==1 && fingerprint!=null) {
                try { report.put("dateConversions",dateConversions(connection)); }
                catch(SQLException | RuntimeException e) { report.put("dateConversionFailure",failure(e)); }
            }
        } catch(SQLException e) { report.put("connectionFailure",failure(e)); }
        if(!"capture".equals(args[1])) report.put("capture",Map.of("status","NOT_REQUESTED"));
        else if(isolation!=1 || fingerprint==null) report.put("capture",Map.of("status","NOT_ATTEMPTED","reasonCode",isolation!=1?"INVENTORY_SOURCE_CONSISTENCY_REQUIRED":"INVENTORY_SCHEMA_CHANGED"));
        else {
            // Observed fingerprint is diagnostic evidence only; never installed as runtime approval.
            try {
                var properties=Class.forName("ru.vzljot.platform.integration.VzljotSqlProperties");
                var config=properties.getConstructors()[0].newInstance(true,System.getenv("VZLJOT_SQL_HOST"),Integer.parseInt(System.getenv("VZLJOT_SQL_PORT")),
                    System.getenv("VZLJOT_SQL_DATABASE"),System.getenv("VZLJOT_SQL_USER"),System.getenv("VZLJOT_SQL_PASSWORD"),trust,System.getenv("VZLJOT_SQL_TRUST_STORE_PASSWORD"));
                var wrapper=Class.forName("ru.vzljot.platform.integration.VzljotSqlConnection");
                var source=wrapper.getConstructor(properties).newInstance(config);
                var adapter=gateway.getConstructor(wrapper,Clock.class).newInstance(source,Clock.systemUTC());
                Object snapshot=gateway.getMethod("capture",String.class).invoke(adapter,fingerprint);
                byte[] bytes=(json(snapshot)+"\n").getBytes(StandardCharsets.UTF_8);Files.write(output.resolve("snapshot.json"),bytes,StandardOpenOption.CREATE_NEW);
                var counts=new LinkedHashMap<String,Object>();for(var group:List.of("addresses","nodes","devices","attachments","schemes")) counts.put(group,((List<?>)call(snapshot,group)).size());
                report.put("capture",Map.of("status","VALIDATED_READ_ONLY","consistentSnapshot",true,"counts",counts,
                    "snapshotSha256",HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)),
                    "startedAtUtc",call(snapshot,"captureStartedAt").toString(),"completedAtUtc",call(snapshot,"captureCompletedAt").toString()));
            } catch(ReflectiveOperationException e) { report.put("capture",failure(e)); }
        }
        report.put("finishedAtUtc",Instant.now().toString());
        Files.writeString(output.resolve("evidence.json"),json(report)+"\n",StandardOpenOption.CREATE_NEW);
    }
}
