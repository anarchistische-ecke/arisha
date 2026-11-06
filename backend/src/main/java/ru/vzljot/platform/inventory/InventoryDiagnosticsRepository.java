package ru.vzljot.platform.inventory;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** One bounded aggregate statement over local state; no source identities or payload are selected. */
@Repository
public class InventoryDiagnosticsRepository {
    private final JdbcTemplate jdbc;
    InventoryDiagnosticsRepository(JdbcTemplate jdbc) { this.jdbc=jdbc; }
    static final String SQL="""
        WITH observation AS (SELECT ?::timestamptz AS at), health AS (
          SELECT o.owner,o.epoch,s.owner_epoch AS snapshot_epoch,s.last_success_at,
            r.owner_epoch AS runtime_epoch,r.started_at,r.lease_until,r.completed_at,
            r.consecutive_failures,r.started_count,r.success_count,r.failure_count,r.expired_count,r.superseded_count,
            CASE
              WHEN o.owner IS DISTINCT FROM 'FULL' THEN 'OWNER_CONFLICT'
              WHEN c.installation_id IS NULL AND (i.database_product IS DISTINCT FROM 'SYNTHETIC_FIXTURE'
                OR EXISTS(SELECT 1 FROM change_event h WHERE h.entity_type='INVENTORY_OWNERSHIP'
                  AND h.entity_id=i.id AND h.event_type='INVENTORY_OWNERSHIP_HANDED_OFF')) THEN 'ACTIVATION_CONFLICT'
              WHEN c.installation_id IS NOT NULL AND ((__ACTIVATION_SOURCE_VALID__) IS NOT TRUE
                OR c.owner_epoch<>o.epoch OR (__ACTIVATION_VALID__) IS NOT TRUE
                OR s.owner_epoch=o.epoch AND s.last_success_at IS NOT NULL
                  AND s.schema_fingerprint IS DISTINCT FROM c.reviewed_fingerprint) THEN 'ACTIVATION_CONFLICT'
              WHEN c.state='PAUSED' THEN 'PAUSED'
              WHEN s.installation_id IS NULL THEN 'NEVER_REFRESHED'
              WHEN s.owner_epoch<>o.epoch THEN 'EPOCH_MISMATCH'
              WHEN s.last_attempt_at>observation.at+interval '30 seconds'
                OR s.last_success_at>observation.at+interval '30 seconds'
                OR s.capture_started_at>s.capture_completed_at
                OR s.capture_completed_at>observation.at+interval '30 seconds' THEN 'CLOCK_INVALID'
              WHEN s.last_error IS NOT NULL THEN 'FAILED'
              WHEN s.last_success_at IS NULL THEN 'NEVER_REFRESHED'
              WHEN s.generation<1 OR s.content_hash IS NULL OR s.schema_fingerprint IS NULL
                OR s.capture_started_at IS NULL OR s.capture_completed_at IS NULL
                OR s.capture_completed_at<>s.last_success_at
                OR s.content_hash !~ '^[0-9a-f]{64}$' OR s.schema_fingerprint !~ '^[0-9a-f]{64}$' THEN 'SNAPSHOT_INVALID'
              WHEN s.last_success_at<=observation.at-interval '180 seconds' THEN 'STALE'
              ELSE 'FRESH' END AS state
          FROM vzljot_installation i CROSS JOIN observation
          LEFT JOIN inventory_publication_owner o ON o.installation_id=i.id
          LEFT JOIN inventory_snapshot_state s ON s.installation_id=i.id
          LEFT JOIN inventory_activation_control c ON c.installation_id=i.id
          LEFT JOIN change_event e ON e.id=c.last_event_id
          LEFT JOIN inventory_refresh_runtime r ON r.installation_id=i.id
          WHERE o.owner='FULL' OR s.installation_id IS NOT NULL OR c.installation_id IS NOT NULL
          OR EXISTS(SELECT 1 FROM change_event h WHERE h.entity_type='INVENTORY_OWNERSHIP'
            AND h.entity_id=i.id AND h.event_type='INVENTORY_OWNERSHIP_HANDED_OFF')
        )
        SELECT count(*) AS monitored,
          count(*) FILTER(WHERE owner='FULL') AS full_owners,
          count(*) FILTER(WHERE state='OWNER_CONFLICT') AS owner_conflict,
          count(*) FILTER(WHERE state='ACTIVATION_CONFLICT') AS activation_conflict,
          count(*) FILTER(WHERE state='PAUSED') AS paused,
          count(*) FILTER(WHERE state='EPOCH_MISMATCH') AS epoch_mismatch,
          count(*) FILTER(WHERE state='NEVER_REFRESHED') AS never_refreshed,
          count(*) FILTER(WHERE state='CLOCK_INVALID') AS clock_invalid,
          count(*) FILTER(WHERE state='FAILED') AS failed,
          count(*) FILTER(WHERE state='SNAPSHOT_INVALID') AS snapshot_invalid,
          count(*) FILTER(WHERE state='STALE') AS stale,
          count(*) FILTER(WHERE state='FRESH') AS fresh,
          count(*) FILTER(WHERE owner='FULL' AND runtime_epoch IS NULL) AS runtime_missing,
          count(*) FILTER(WHERE owner='FULL' AND runtime_epoch<>epoch) AS runtime_epoch_mismatch,
          count(*) FILTER(WHERE owner='FULL' AND runtime_epoch=epoch AND
            (started_at>(SELECT at FROM observation)+interval '30 seconds'
              OR completed_at>(SELECT at FROM observation)+interval '30 seconds')) AS runtime_clock_invalid,
          count(*) FILTER(WHERE owner='FULL' AND runtime_epoch=epoch AND started_at<=(SELECT at FROM observation)
            AND lease_until>(SELECT at FROM observation)) AS leased,
          count(*) FILTER(WHERE owner='FULL' AND runtime_epoch=epoch AND lease_until<=(SELECT at FROM observation)) AS lease_expired,
          coalesce(max(consecutive_failures) FILTER(WHERE owner='FULL' AND runtime_epoch=epoch),0) AS consecutive_failures,
          coalesce(sum(started_count),0) AS attempts_started,
          coalesce(sum(success_count),0) AS attempts_succeeded,
          coalesce(sum(failure_count),0) AS attempts_failed,
          coalesce(sum(expired_count),0) AS attempts_expired,
          coalesce(sum(superseded_count),0) AS attempts_superseded,
          max(extract(epoch FROM ((SELECT at FROM observation)-last_success_at)))
            FILTER(WHERE owner='FULL' AND snapshot_epoch=epoch AND last_success_at<=(SELECT at FROM observation)) AS snapshot_age
        FROM health
        """.replace("__ACTIVATION_VALID__",InventoryActivationAudit.VALID)
          .replace("__ACTIVATION_SOURCE_VALID__",InventoryActivationAudit.SOURCE_VALID);
    @Transactional(readOnly=true,timeout=5)
    public Map<String,Double> collect(Instant now) {
        // Complex audit expressions can trigger seconds of JIT compilation even
        // for empty scope after restore. Keep this setting local to this transaction.
        jdbc.execute("SET LOCAL jit=off");
        return jdbc.query(connection->{
            var statement=connection.prepareStatement(SQL);
            statement.setQueryTimeout(5);
            statement.setTimestamp(1,Timestamp.from(now));
            return statement;
        },rs->{
            if(!rs.next()) throw new IllegalStateException("Inventory aggregate missing");
            var values=new LinkedHashMap<String,Double>();
            for(int column=1;column<=rs.getMetaData().getColumnCount();column++) {
                double value=rs.getDouble(column);
                values.put(rs.getMetaData().getColumnLabel(column),rs.wasNull()?Double.NaN:value);
            }
            return Map.copyOf(values);
        });
    }
}
