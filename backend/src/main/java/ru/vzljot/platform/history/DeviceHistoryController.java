package ru.vzljot.platform.history;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import ru.vzljot.platform.common.ApiException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@RestController
@PreAuthorize("hasAuthority('inventory.read')")
public class DeviceHistoryController {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    public DeviceHistoryController(JdbcTemplate jdbc, ObjectMapper json) { this.jdbc=jdbc; this.json=json; }

    @GetMapping("/api/v1/devices/{id}/history")
    public History history(@PathVariable UUID id) {
        if (!Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM vz_device_ref WHERE id=?)", Boolean.class, id)))
            throw new ApiException(HttpStatus.NOT_FOUND, "RESOURCE_NOT_FOUND", "Прибор не найден.");
        var rows = jdbc.query("""
            SELECT id,event_type,observed_at,before_values,after_values,metadata
            FROM change_event WHERE entity_type='DEVICE' AND entity_id=? AND source='VZLJOT_EXTERNAL'
            ORDER BY observed_at DESC,id DESC LIMIT 51
            """, (r,n) -> new Event(r.getObject("id", UUID.class), r.getString("event_type"),
                    r.getTimestamp("observed_at").toInstant(),
                    r.getString("before_values") == null ? null : json.readTree(r.getString("before_values")),
                    json.readTree(r.getString("after_values")), json.readTree(r.getString("metadata"))), id);
        return new History(rows.stream().limit(50).toList(), rows.size()>50, "OBSERVATION_ONLY");
    }
    public record History(List<Event> items, boolean hasMore, String precision) {}
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.ALWAYS)
    public record Event(UUID id, String eventType, Instant observedAt, JsonNode beforeValues, JsonNode afterValues, JsonNode metadata) {}
}
