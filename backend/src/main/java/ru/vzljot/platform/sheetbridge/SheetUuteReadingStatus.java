package ru.vzljot.platform.sheetbridge;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import ru.vzljot.platform.pilot.PilotProperties;
import ru.vzljot.platform.pilot.PilotSnapshotStore;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
class SheetUuteReadingStatus {
    static final String FIELD = "calcReadingFreshness";
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper json;
    private final PilotProperties pilot;
    private final Clock clock;

    SheetUuteReadingStatus(NamedParameterJdbcTemplate jdbc, ObjectMapper json, PilotProperties pilot, Clock clock) {
        this.jdbc = jdbc;
        this.json = json;
        this.pilot = pilot;
        this.clock = clock;
    }

    Map<UUID, JsonNode> snapshot(Set<UUID> ids) {
        if (ids.isEmpty()) return Map.of();
        var now = clock.instant();
        var publication = pilot.enabled() ? published() : null;
        var devices = new HashMap<UUID, List<SheetReadingFreshness.Device>>();
        jdbc.query("""
            SELECT ub.id AS uute_id, d.id AS device_id, d.installation_id, d.external_device_id,
                   max(r.source_time) FILTER (WHERE r.t1 IS NOT NULL) AS latest_t1,
                   max(r.source_time) FILTER (WHERE r.t2 IS NOT NULL) AS latest_t2
            FROM uute_binding ub
            JOIN vz_node_equip_ref ne ON ne.node_id=ub.node_id AND ne.active
            JOIN vz_device_ref d ON d.id=ne.device_id AND d.active
            LEFT JOIN pilot_reading r ON r.device_id=d.id AND r.snapshot_version=:version
            WHERE ub.id IN (:ids) AND ub.active AND ub.review_state='REVIEWED'
            GROUP BY ub.id, d.id, d.installation_id
            """, Map.of("ids", ids, "version", publication == null ? "" : publication.version()), rs -> {
            int externalId = rs.getInt("external_device_id");
            boolean inPilot = PilotSnapshotStore.INSTALLATION.equals(rs.getObject("installation_id", UUID.class))
                && pilot.deviceIds().contains(externalId)
                && PilotSnapshotStore.id("device", externalId).equals(rs.getObject("device_id", UUID.class));
            devices.computeIfAbsent(rs.getObject("uute_id", UUID.class), unused -> new ArrayList<>())
                .add(new SheetReadingFreshness.Device(inPilot, instant(rs.getTimestamp("latest_t1")),
                    instant(rs.getTimestamp("latest_t2"))));
        });
        var result = new HashMap<UUID, JsonNode>();
        for (UUID id : ids) {
            var state = SheetReadingFreshness.classify(pilot.enabled(), devices.getOrDefault(id, List.of()),
                publication == null ? null : publication.window(), now);
            result.put(id, json.getNodeFactory().stringNode(state.name()));
        }
        return result;
    }

    private Published published() {
        return jdbc.query("""
            SELECT p.version, p.period_start, p.period_end, p.captured_at
            FROM pilot_refresh_status s JOIN pilot_snapshot p ON p.version=s.current_snapshot_version
            WHERE s.id=1 AND p.installation_id=:installation
            """, Map.of("installation", PilotSnapshotStore.INSTALLATION),
            (rs, row) -> new Published(rs.getString("version"),
                new SheetReadingFreshness.Window(instant(rs.getTimestamp("period_start")),
                    instant(rs.getTimestamp("period_end")), instant(rs.getTimestamp("captured_at")))))
            .stream().filter(value -> value.window().start().equals(pilot.start())
                && value.window().end().equals(pilot.end())).findFirst().orElse(null);
    }

    private static Instant instant(Timestamp value) {
        return value == null ? null : value.toInstant();
    }

    private record Published(String version, SheetReadingFreshness.Window window) {}
}
