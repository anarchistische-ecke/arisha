package ru.vzljot.platform.pilot;

import java.sql.*;
import java.time.*;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.common.Sha256;
import ru.vzljot.platform.integration.VzljotSqlConnection;
import static ru.vzljot.platform.pilot.PilotSnapshot.*;

/** SQL Server 2012-compatible projections. No vendor procedures or vendor DML. */
@Component
public class PilotGateway {
    public static final String TABLE = "dbo.Table_SPT940_Present_Hour";
    private static final ZoneId MOSCOW = ZoneId.of("Europe/Moscow");
    private final VzljotSqlConnection sql;
    public PilotGateway(VzljotSqlConnection sql) { this.sql = sql; }

    public record Candidate(int id, String name, String serial, String typeName) {}

    public List<Candidate> candidates() {
        return sql.read(c -> {
            var result = new ArrayList<Candidate>();
            try (var s = prepare(c, "SELECT TOP (25) e.Id,e.Name,e.SerialNumber,t.Name FROM dbo.Equip e JOIN dbo.EquipType t ON t.Id=e.EquipTypeId WHERE REPLACE(t.Name,N'-',N'')=N'СПТ940' ORDER BY e.Id"); var r = s.executeQuery()) {
                while (r.next()) result.add(new Candidate(r.getInt(1), r.getString(2), r.getString(3), r.getString(4)));
            }
            return List.copyOf(result);
        });
    }

    public PilotSnapshot capture(PilotProperties p) {
        if (!p.enabled()) throw invalid("PILOT_DISABLED", "Пилот отключён.");
        return sql.read(c -> {
            String fingerprint = validateArchive(c);
            var devices = new ArrayList<Device>();
            var nodes = new TreeMap<Integer, Node>();
            var addresses = new TreeMap<Integer, Address>();
            var attachments = new ArrayList<Attachment>();
            var readings = new ArrayList<Reading>();
            for (int id : p.deviceIds().stream().sorted().toList()) {
                try (var s = prepare(c, "SELECT e.Id,e.Name,e.SerialNumber,e.EquipTypeId,t.Name FROM dbo.Equip e JOIN dbo.EquipType t ON t.Id=e.EquipTypeId WHERE e.Id=?")) {
                    s.setInt(1, id);
                    try (var r = s.executeQuery()) {
                        if (!r.next() || !"СПТ940".equals(r.getString(5).replace("-", ""))) throw invalid("PILOT_DEVICE_UNSUPPORTED", "Пилот поддерживает только выбранные приборы СПТ940.");
                        devices.add(new Device(id, r.getString(2), r.getString(3), r.getInt(4), r.getString(5)));
                    }
                }
                try (var s = prepare(c, "SELECT TOP (51) ne.Id,ne.NodeId,n.Name,n.AddressId FROM dbo.NodeEquip ne JOIN dbo.Node n ON n.Id=ne.NodeId WHERE ne.EquipId=? ORDER BY ne.Id")) {
                    s.setInt(1, id);
                    try (var r = s.executeQuery()) {
                        int count = 0;
                        while (r.next()) {
                            if (++count > 50) throw invalid("PILOT_SCOPE_TOO_LARGE", "Слишком много привязок прибора.");
                            int nodeId = r.getInt(2);
                            attachments.add(new Attachment(r.getInt(1), nodeId, id));
                            nodes.put(nodeId, new Node(nodeId, r.getString(3), (Integer) r.getObject(4)));
                        }
                    }
                }
                // Read the entire explicitly configured (<=744-hour) period before pagination.
                // A duplicate or off-hour source timestamp fails closed, never gets rounded.
                int hours = p.hours();
                try (var s = prepare(c, "SELECT TOP (" + (hours + 1) + ") TimeStamp,SourceTime,t1,t2 FROM " + TABLE + " WHERE EquipId=? AND SourceTime>=? AND SourceTime<? ORDER BY SourceTime,TimeStamp")) {
                    s.setInt(1, id);
                    s.setObject(2, LocalDateTime.ofInstant(p.start(), MOSCOW));
                    s.setObject(3, LocalDateTime.ofInstant(p.end(), MOSCOW));
                    try (var r = s.executeQuery()) {
                        var times = new HashSet<Instant>();
                        var keys = new HashSet<Integer>();
                        while (r.next()) {
                            var time = r.getObject(2, LocalDateTime.class).atZone(MOSCOW).toInstant();
                            int key = r.getInt(1);
                            if (!time.equals(time.truncatedTo(java.time.temporal.ChronoUnit.HOURS))
                                    || time.isBefore(p.start()) || !time.isBefore(p.end())
                                    || !times.add(time) || !keys.add(key) || times.size() > hours)
                                throw invalid("PILOT_TIMESTAMP_UNSUPPORTED", "Дубли или нечасовые SourceTime: требуется проверка архива, данные не импортированы.");
                            readings.add(new Reading(id, key, time, r.getBigDecimal(3), r.getBigDecimal(4)));
                        }
                        if (times.isEmpty()) throw invalid("PILOT_ARCHIVE_EMPTY", "В выбранном периоде нет строк для одного из приборов.");
                    }
                }
            }
            for (var node : nodes.values()) {
                Integer id = node.addressId();
                var visited = new HashSet<Integer>();
                while (id != null) {
                    if (!visited.add(id) || visited.size() > 32 || addresses.size() > 300) throw invalid("PILOT_ADDRESS_INVALID", "Цикл или слишком большая иерархия адресов.");
                    if (!addresses.containsKey(id)) {
                        try (var s = prepare(c, "SELECT Id,Name,AddressId FROM dbo.Address WHERE Id=?")) {
                            s.setInt(1, id);
                            try (var r = s.executeQuery()) {
                                if (!r.next()) throw invalid("PILOT_ADDRESS_INVALID", "Адрес привязки отсутствует.");
                                addresses.put(id, new Address(id, r.getString(2), (Integer) r.getObject(3)));
                            }
                        }
                    }
                    id = addresses.get(id).parentId();
                }
            }
            return new PilotSnapshot(List.copyOf(devices), List.copyOf(nodes.values()), List.copyOf(addresses.values()),
                    List.copyOf(attachments), List.copyOf(readings), fingerprint);
        });
    }

    private String validateArchive(Connection c) throws SQLException {
        String contract;
        try (var s = prepare(c, "SELECT TOP (0) EquipId,TimeStamp,SourceTime,t1,t2 FROM " + TABLE); var r = s.executeQuery()) {
            var m = r.getMetaData();
            if (m.getColumnType(1) != Types.INTEGER || m.getColumnType(2) != Types.INTEGER
                    || m.getColumnType(3) != Types.TIMESTAMP || !numeric(m.getColumnType(4)) || !numeric(m.getColumnType(5)))
                throw invalid("PILOT_SCHEMA_CHANGED", "Типы столбцов архива не соответствуют пилотному контракту.");
            var b = new StringBuilder(TABLE);
            for (int i=1;i<=5;i++) b.append('|').append(m.getColumnName(i)).append(':').append(m.getColumnTypeName(i));
            contract = b.toString();
        }
        try (var s = prepare(c, "SELECT tf.Name,mu.Name FROM dbo.TableField tf JOIN dbo.MeasureUnit mu ON mu.Id=tf.MeasureUnit WHERE tf.TableId=N'Table_SPT940_Present_Hour' AND tf.Name IN (N't1',N't2') ORDER BY tf.Name"); var r = s.executeQuery()) {
            var units = new HashMap<String,String>();
            while (r.next()) {
                if (units.put(r.getString(1), r.getString(2)) != null) throw invalid("PILOT_UNITS_CHANGED", "Неоднозначные единицы каналов.");
            }
            if (!units.equals(Map.of("t1", "°C", "t2", "°C"))) throw invalid("PILOT_UNITS_CHANGED", "Единицы t1/t2 не подтверждены текущим каталогом.");
        }
        return Sha256.hex(contract + "|t1=°C|t2=°C");
    }
    private static boolean numeric(int type) { return type==Types.FLOAT || type==Types.DOUBLE || type==Types.REAL || type==Types.DECIMAL || type==Types.NUMERIC; }
    static PreparedStatement prepare(Connection c, String sql) throws SQLException {
        var s = c.prepareStatement(sql);
        s.setQueryTimeout(5);
        return s;
    }
    static ApiException invalid(String code, String message) { return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, code, message); }
}
