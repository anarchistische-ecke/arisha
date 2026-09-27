package ru.vzljot.platform.integration;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** Read-only local evidence. This never probes an external system. */
@Service
public class IntegrationStatusService {
    private static final Duration STALE_AFTER = Duration.ofMinutes(10);
    private final JdbcTemplate jdbc;
    private final IntegrationProperties properties;
    private final Clock clock;
    private final ru.vzljot.platform.pilot.PilotProperties pilot;

    public IntegrationStatusService(JdbcTemplate jdbc, IntegrationProperties properties, Clock clock, ru.vzljot.platform.pilot.PilotProperties pilot) {
        this.jdbc = jdbc;
        this.properties = properties;
        this.clock = clock;
        this.pilot = pilot;
    }

    public Status status() {
        var now = clock.instant();
        var snapshot = jdbc.queryForObject("""
                WITH inventory AS (
                    SELECT installation_id, observed_at FROM vz_address_ref WHERE active
                    UNION ALL SELECT installation_id, observed_at FROM vz_node_ref WHERE active
                    UNION ALL SELECT installation_id, observed_at FROM vz_measure_scheme_ref WHERE active
                    UNION ALL SELECT installation_id, observed_at FROM vz_device_ref WHERE active
                    UNION ALL SELECT installation_id, observed_at FROM vz_node_equip_ref WHERE active
                )
                SELECT count(*) AS records,
                       count(*) FILTER (WHERE installation_id = '10000000-0000-0000-0000-000000000001') AS synthetic,
                       min(observed_at) AS oldest, max(observed_at) AS newest
                FROM inventory
                """, (rs, row) -> snapshot(rs.getLong("records"), rs.getLong("synthetic"),
                rs.getTimestamp("oldest") == null ? null : rs.getTimestamp("oldest").toInstant(),
                rs.getTimestamp("newest") == null ? null : rs.getTimestamp("newest").toInstant(), now));
        var connectors = List.of(
                readConnector(),
                new Connector("VZLJOT_WRITE", "DISABLED", "WRITE_GATE_LOCKED"),
                new Connector("GOOGLE_SHEETS", properties.googleSheetsEnabled() ? "UNAVAILABLE" : "DISABLED",
                        properties.googleSheetsEnabled() ? "LIVE_ADAPTER_NOT_IMPLEMENTED" : "DISABLED_BY_CONFIGURATION"));
        var state = connectors.stream().anyMatch(c -> c.state().equals("UNAVAILABLE"))
                || snapshot.freshness().equals("UNKNOWN") ? "UNAVAILABLE"
                : snapshot.freshness().equals("STALE") ? "STALE"
                : pilot.enabled() ? "PILOT" : "DISABLED";
        return new Status(now, state, connectors, snapshot);
    }

    private Connector readConnector() {
        if (pilot.enabled()) {
            var result = jdbc.query("SELECT last_success_at,last_error FROM pilot_refresh_status WHERE id=1", (r,n) ->
                    new Connector("VZLJOT_READ", r.getString(2) != null || r.getTimestamp(1) == null ? "UNAVAILABLE" : "PILOT",
                            r.getString(2) != null ? "PILOT_REFRESH_FAILED" : r.getTimestamp(1) == null ? "PILOT_NOT_REFRESHED" : "PILOT_SNAPSHOT_ONLY"));
            return result.isEmpty() ? new Connector("VZLJOT_READ","UNAVAILABLE","PILOT_NOT_REFRESHED") : result.getFirst();
        }
        return new Connector("VZLJOT_READ", properties.vzljotReadEnabled() ? "UNAVAILABLE" : "DISABLED",
                properties.vzljotReadEnabled() ? "LIVE_ADAPTER_NOT_IMPLEMENTED" : "DISABLED_BY_CONFIGURATION");
    }

    static Snapshot snapshot(long records, long synthetic, Instant oldest, Instant newest, Instant now) {
        var origin = records == 0 ? "EMPTY" : synthetic == records ? "SYNTHETIC" : synthetic == 0 ? "SNAPSHOT" : "MIXED";
        var freshness = records == 0 ? "EMPTY"
                : oldest == null || newest == null || newest.isAfter(now) ? "UNKNOWN"
                : oldest.isBefore(now.minus(STALE_AFTER)) ? "STALE" : "FRESH";
        return new Snapshot(origin, freshness, records, synthetic, oldest, newest, STALE_AFTER.toSeconds());
    }

    public record Status(Instant checkedAt, String state, List<Connector> connectors, Snapshot snapshot) {}
    public record Connector(String code, String state, String reasonCode) {}
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Snapshot(String origin, String freshness, long recordCount, long syntheticRecordCount,
                           Instant oldestObservedAt, Instant newestObservedAt, long staleAfterSeconds) {}
}
