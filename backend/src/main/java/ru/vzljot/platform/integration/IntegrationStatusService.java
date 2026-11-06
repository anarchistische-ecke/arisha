package ru.vzljot.platform.integration;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** Read-only local evidence. This never probes an external system. */
@Service
public class IntegrationStatusService {
    private static final Duration STALE_AFTER = Duration.ofMinutes(10);
    private final JdbcTemplate jdbc;
    private final IntegrationProperties properties;
    private final Clock clock;
    private final IntegrationRefreshHealth refresh;

    public IntegrationStatusService(JdbcTemplate jdbc, IntegrationProperties properties, Clock clock, IntegrationRefreshHealth refresh) {
        this.jdbc = jdbc;
        this.properties = properties;
        this.clock = clock;
        this.refresh = refresh;
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ,timeout=5)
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
        var refreshes=refresh.collect(now);
        var connectors = List.of(
                readConnector(refreshes),
                new Connector("VZLJOT_WRITE", "DISABLED", "WRITE_GATE_LOCKED"),
                new Connector("GOOGLE_SHEETS", properties.googleSheetsEnabled() ? "UNAVAILABLE" : "DISABLED",
                        properties.googleSheetsEnabled() ? "LIVE_ADAPTER_NOT_IMPLEMENTED" : "DISABLED_BY_CONFIGURATION"));
        String state=connectors.stream().map(Connector::state).max(java.util.Comparator.comparingInt(IntegrationStatusService::rank)).orElse("DISABLED");
        if(snapshot.freshness().equals("UNKNOWN") && rank(state)<rank("UNKNOWN")) state="UNKNOWN";
        if(snapshot.freshness().equals("STALE") && rank(state)<rank("STALE")) state="STALE";
        return new Status(now, state, connectors, snapshot, refreshes);
    }

    private Connector readConnector(List<IntegrationRefreshHealth.Refresh> refreshes) {
        if(!refreshes.isEmpty()) {
            var worst=refreshes.stream().max(java.util.Comparator.comparingInt(r->rank(r.state()))).orElseThrow();
            return new Connector("VZLJOT_READ",worst.state(),worst.reasonCode());
        }
        return new Connector("VZLJOT_READ", properties.vzljotReadEnabled() ? "UNAVAILABLE" : "DISABLED",
                properties.vzljotReadEnabled() ? "LIVE_ADAPTER_NOT_IMPLEMENTED" : "DISABLED_BY_CONFIGURATION");
    }

    static int rank(String state) {
        return switch(state) {
            case "DISABLED"->0;case "HEALTHY"->1;case "PILOT"->2;case "UNKNOWN"->3;
            case "DEGRADED"->4;case "STALE"->5;case "UNAVAILABLE"->6;
            default->throw new IllegalArgumentException("Unknown refresh state");
        };
    }

    static Snapshot snapshot(long records, long synthetic, Instant oldest, Instant newest, Instant now) {
        var origin = records == 0 ? "EMPTY" : synthetic == records ? "SYNTHETIC" : synthetic == 0 ? "SNAPSHOT" : "MIXED";
        var freshness = records == 0 ? "EMPTY"
                : oldest == null || newest == null || newest.isAfter(now) ? "UNKNOWN"
                : oldest.isBefore(now.minus(STALE_AFTER)) ? "STALE" : "FRESH";
        return new Snapshot(origin, freshness, records, synthetic, oldest, newest, STALE_AFTER.toSeconds());
    }

    public record Status(Instant checkedAt, String state, List<Connector> connectors, Snapshot snapshot,
                         List<IntegrationRefreshHealth.Refresh> refreshes) {}
    public record Connector(String code, String state, String reasonCode) {}
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Snapshot(String origin, String freshness, long recordCount, long syntheticRecordCount,
                           Instant oldestObservedAt, Instant newestObservedAt, long staleAfterSeconds) {}
}
