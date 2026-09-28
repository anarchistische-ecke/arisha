import com.microsoft.sqlserver.jdbc.SQLServerDataSource;
import java.nio.file.*;
import java.sql.*;
import java.math.BigDecimal;
import java.util.*;

/** Read-only fixed discovery queries; diagnostics never include connection secrets. */
public class Sql2012Evidence {
    static String quote(String value) {
        var out = new StringBuilder("\"");
        for (char c : value.toCharArray()) {
            if (c == '"' || c == '\\') out.append('\\').append(c);
            else if (c < 32) out.append(String.format("\\u%04x", (int) c));
            else out.append(c);
        }
        return out.append('"').toString();
    }
    static String json(Object value) {
        if (value == null) return "null";
        if (value instanceof BigDecimal decimal) return quote(decimal.toPlainString());
        if (value instanceof Number || value instanceof Boolean) return value.toString();
        if (value instanceof byte[] bytes) return quote("0x" + HexFormat.of().formatHex(bytes));
        if (value instanceof Timestamp stamp) return quote(stamp.toLocalDateTime().toString());
        return quote(value.toString());
    }
    public static void main(String[] args) throws Exception {
        var ds = new SQLServerDataSource();
        ds.setServerName(System.getenv("VZLJOT_SQL_HOST"));
        ds.setPortNumber(Integer.parseInt(System.getenv("VZLJOT_SQL_PORT")));
        ds.setDatabaseName(System.getenv("VZLJOT_SQL_DATABASE"));
        ds.setUser(System.getenv("VZLJOT_SQL_USER"));
        ds.setPassword(System.getenv("VZLJOT_SQL_PASSWORD"));
        ds.setEncrypt("true"); ds.setTrustServerCertificate(false);
        ds.setApplicationIntent("ReadOnly"); ds.setLoginTimeout(15); ds.setSocketTimeout(65000);
        var trust = System.getenv("VZLJOT_SQL_TRUST_STORE");
        if (trust != null && !trust.isBlank()) {
            ds.setTrustStore(trust); ds.setTrustStorePassword(System.getenv("VZLJOT_SQL_TRUST_STORE_PASSWORD"));
        }
        try (var connection = ds.getConnection(); var settings = connection.createStatement()) {
            settings.setQueryTimeout(15);
            settings.execute("SET NOCOUNT ON; SET LOCK_TIMEOUT 10000;");
            try (var row = settings.executeQuery("SELECT DB_NAME()")) {
                if (!row.next() || !ds.getDatabaseName().equals(row.getString(1))) throw new IllegalStateException("Database mismatch");
            }
            var datasets = new ArrayList<String>();
            for (String name : List.of("environment", "schema", "identity", "channels", "permissions")) {
                try (var statement = connection.createStatement()) {
                    statement.setQueryTimeout(60);
                    boolean available = statement.execute(Files.readString(Path.of(args[0], name + ".sql")));
                    var sets = new ArrayList<String>();
                    while (available || statement.getUpdateCount() != -1) {
                        if (available) {
                            try (var rows = statement.getResultSet()) {
                                var meta = rows.getMetaData();
                                var encodedRows = new ArrayList<String>();
                                while (rows.next()) {
                                    var fields = new ArrayList<String>();
                                    for (int i=1; i<=meta.getColumnCount(); i++)
                                        fields.add(quote(meta.getColumnLabel(i)) + ":" + json(rows.getObject(i)));
                                    encodedRows.add("{" + String.join(",", fields) + "}");
                                }
                                sets.add("[" + String.join(",", encodedRows) + "]");
                            }
                        }
                        available = statement.getMoreResults();
                    }
                    datasets.add(quote(name) + ":{\"status\":\"COLLECTED\",\"results\":[" + String.join(",", sets) + "]}");
                } catch (SQLException failure) {
                    datasets.add(quote(name) + ":{\"status\":\"UNAVAILABLE\",\"sqlState\":" + quote(String.valueOf(failure.getSQLState())) + ",\"errorCode\":" + failure.getErrorCode() + "}");
                }
            }
            System.out.println("{" + String.join(",", datasets) + "}");
        } catch (SQLException failure) {
            System.err.println("Connection unavailable; SQL state=" + failure.getSQLState() + ", code=" + failure.getErrorCode());
            System.exit(1);
        }
    }
}
