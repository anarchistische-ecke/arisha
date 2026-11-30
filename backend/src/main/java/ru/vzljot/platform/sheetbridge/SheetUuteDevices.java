package ru.vzljot.platform.sheetbridge;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationFeature;

@Component
class SheetUuteDevices {

    static final String FIELD = "inventoryDevices";

    private static final int MAX_ENCODED_LENGTH = 50_000;

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper json;

    SheetUuteDevices(NamedParameterJdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    Map<UUID, JsonNode> snapshot(Set<UUID> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }

        String sql = """
            SELECT DISTINCT ub.id AS uute_id, d.id AS device_id, d.external_device_id, d.type_name, d.serial
            FROM uute_binding ub
            JOIN vz_node_equip_ref ne ON ne.node_id=ub.node_id AND ne.active
            JOIN vz_device_ref d ON d.id=ne.device_id AND d.active
            WHERE ub.id IN (:ids) AND ub.active AND ub.review_state='REVIEWED'
            ORDER BY uute_id, d.external_device_id, device_id
            """;

        Map<UUID, List<Device>> devicesByUute = new LinkedHashMap<>();
        jdbc.query(sql, Map.of("ids", ids), rs -> {
            UUID uuteId = rs.getObject("uute_id", UUID.class);
            devicesByUute.computeIfAbsent(uuteId, k -> new ArrayList<>()).add(
                new Device(
                    rs.getObject("device_id", UUID.class),
                    rs.getInt("external_device_id"),
                    rs.getString("type_name"),
                    rs.getString("serial")
                )
            );
        });

        Map<UUID, JsonNode> result = new LinkedHashMap<>();
        for (UUID id : ids) {
            List<Device> devices = devicesByUute.get(id);
            if (devices == null) {
                result.put(id, json.getNodeFactory().nullNode());
                continue;
            }
            String encoded = json.writer().without(SerializationFeature.INDENT_OUTPUT).writeValueAsString(devices);
            if (encoded.length() > MAX_ENCODED_LENGTH) {
                continue;
            }
            result.put(id, json.getNodeFactory().stringNode(encoded));
        }
        return result;
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    @JsonPropertyOrder({"id", "vzljotDeviceId", "type", "serial"})
    private record Device(UUID id, int vzljotDeviceId, String type, String serial) {}
}
