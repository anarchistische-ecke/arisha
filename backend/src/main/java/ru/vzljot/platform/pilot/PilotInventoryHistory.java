package ru.vzljot.platform.pilot;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Records observed device state, including every attachment, in the publication transaction. */
@Component
public class PilotInventoryHistory {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    public PilotInventoryHistory(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc; this.json = json;
    }

    record Observation(JsonNode values, Instant observedAt) {}

    Map<UUID, Observation> capture() {
        var result = new LinkedHashMap<UUID, Observation>();
        jdbc.query("""
            SELECT d.id, d.observed_at, jsonb_build_object(
                'externalDeviceId',d.external_device_id,'name',d.name,'serial',d.serial,
                'externalTypeId',d.external_type_id,'typeName',d.type_name,'active',d.active,
                'attachments',coalesce((SELECT jsonb_agg(jsonb_build_object(
                    'externalAttachmentId',a.external_node_equip_id,'externalNodeId',n.external_node_id,
                    'nodeName',n.name,'addressPath',p.canonical_full_path)
                    ORDER BY a.external_node_equip_id)
                    FROM vz_node_equip_ref a JOIN vz_node_ref n ON n.id=a.node_id
                    LEFT JOIN vz_address_ref p ON p.id=n.address_id
                    WHERE a.device_id=d.id AND a.active), '[]'::jsonb)) AS payload
            FROM vz_device_ref d WHERE d.installation_id=?
            """, rs -> {
                result.put(rs.getObject("id", UUID.class), new Observation(
                        json.readTree(rs.getString("payload")), rs.getTimestamp("observed_at").toInstant()));
            }, PilotSnapshotStore.INSTALLATION);
        return result;
    }

    void recordChanges(Map<UUID, Observation> before, Instant observedAt) {
        capture().forEach((id, after) -> {
            var previous = before.get(id);
            if (previous != null && previous.values().equals(after.values())) return;
            String event = previous == null ? "SOURCE_FIRST_OBSERVED"
                    : !after.values().get("active").asBoolean() ? "SOURCE_NO_LONGER_OBSERVED"
                    : !previous.values().get("active").asBoolean() ? "SOURCE_REOBSERVED" : "SOURCE_CHANGED";
            jdbc.update("""
                INSERT INTO change_event(id,entity_type,entity_id,event_type,source,occurred_at,
                    precision,observed_after,observed_at,before_values,after_values,metadata)
                VALUES (?,'DEVICE',?,?,'VZLJOT_EXTERNAL',?,'OBSERVATION_ONLY',null,?,?::jsonb,?::jsonb,?::jsonb)
                """, UUID.randomUUID(), id, event, Timestamp.from(observedAt), Timestamp.from(observedAt),
                    previous == null ? null : previous.values().toString(), after.values().toString(),
                    json.writeValueAsString(Map.of("scope", "PILOT_INVENTORY", "installationId", PilotSnapshotStore.INSTALLATION,
                            "actorKnown", false, "sourceChangeTimeKnown", false,
                            "previousObservedAt", previous == null ? "" : previous.observedAt().toString())));
        });
    }
}
