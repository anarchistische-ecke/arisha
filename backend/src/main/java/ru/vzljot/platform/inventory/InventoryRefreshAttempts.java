package ru.vzljot.platform.inventory;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Durable, constant-size attempt accounting. Callers hold the installation ownership lock. */
@Service
@Profile("verification & !production")
@Transactional(propagation=Propagation.MANDATORY)
class InventoryRefreshAttempts {
    static final long LEASE_SECONDS=120, REFRESH_SECONDS=60;
    private final JdbcTemplate jdbc;
    private final Clock clock;
    InventoryRefreshAttempts(JdbcTemplate jdbc,Clock clock) { this.jdbc=jdbc;this.clock=clock; }
    record Runtime(UUID attempt,long ownerEpoch,Instant startedAt,Instant leaseUntil,Instant nextAttemptAt,
            Instant completedAt,Long lastDurationMs,long consecutiveFailures,long started,long succeeded,
            long failed,long expired,long superseded) {}
    Runtime read(UUID installation) {
        return jdbc.query("SELECT * FROM inventory_refresh_runtime WHERE installation_id=?",(rs,row)->
            new Runtime(rs.getObject("attempt_id",UUID.class),rs.getLong("owner_epoch"),instant(rs.getTimestamp("started_at")),
                instant(rs.getTimestamp("lease_until")),instant(rs.getTimestamp("next_attempt_at")),
                instant(rs.getTimestamp("completed_at")),rs.getObject("last_duration_ms",Long.class),
                rs.getLong("consecutive_failures"),rs.getLong("started_count"),rs.getLong("success_count"),
                rs.getLong("failure_count"),rs.getLong("expired_count"),rs.getLong("superseded_count")),installation)
            .stream().findFirst().orElse(null);
    }
    private static Instant instant(Timestamp timestamp) { return timestamp==null?null:timestamp.toInstant(); }
    static long retrySeconds(long failures) { return failures<=1?15:failures==2?30:60; }

    boolean available(UUID installation,long epoch,boolean scheduled) {
        var current=read(installation);var now=clock.instant();
        if(current==null || current.ownerEpoch()!=epoch) return true;
        if(now.isBefore(current.startedAt()) || current.completedAt()!=null && now.isBefore(current.completedAt()))
            throw InventorySnapshot.failure("INVENTORY_CAPTURE_TIME_INVALID");
        if(current.leaseUntil()!=null) {
            if(now.isBefore(current.leaseUntil())) return false;
            finish(installation,current,"INVENTORY_REFRESH_LEASE_EXPIRED",true);
            // Recovery records the failure before a later tick retries; no catch-up loop.
            return false;
        }
        return current.nextAttemptAt()==null || !now.isBefore(current.nextAttemptAt())
                || !scheduled && current.consecutiveFailures()==0;
    }
    void begun(InventoryRefreshState.Attempt attempt) {
        var current=read(attempt.installation());var now=attempt.startedAt();
        if(current!=null && (now.isBefore(current.startedAt()) || current.completedAt()!=null && now.isBefore(current.completedAt())))
            throw InventorySnapshot.failure("INVENTORY_CAPTURE_TIME_INVALID");
        jdbc.update("""
            INSERT INTO inventory_refresh_runtime(installation_id,owner_epoch,attempt_id,started_at,lease_until)
            VALUES (?,?,?,?,?) ON CONFLICT(installation_id) DO UPDATE SET
                owner_epoch=excluded.owner_epoch,attempt_id=excluded.attempt_id,started_at=excluded.started_at,
                lease_until=excluded.lease_until,next_attempt_at=null,completed_at=null,started_count=inventory_refresh_runtime.started_count+1,
                consecutive_failures=CASE WHEN inventory_refresh_runtime.owner_epoch=excluded.owner_epoch
                    THEN inventory_refresh_runtime.consecutive_failures ELSE 0 END,
                superseded_count=inventory_refresh_runtime.superseded_count+CASE WHEN inventory_refresh_runtime.lease_until IS NOT NULL THEN 1 ELSE 0 END
            """,attempt.installation(),attempt.ownerEpoch(),attempt.token(),Timestamp.from(now),Timestamp.from(now.plusSeconds(LEASE_SECONDS)));
    }
    void assertPublishable(InventoryRefreshState.Attempt attempt) {
        var current=read(attempt.installation());var now=clock.instant();
        if(current==null || !current.attempt().equals(attempt.token()) || current.ownerEpoch()!=attempt.ownerEpoch() || current.leaseUntil()==null)
            throw InventorySnapshot.failure("INVENTORY_REFRESH_SUPERSEDED");
        if(now.isBefore(current.startedAt())) throw InventorySnapshot.failure("INVENTORY_CAPTURE_TIME_INVALID");
        if(!now.isBefore(current.leaseUntil())) throw InventorySnapshot.failure("INVENTORY_REFRESH_LEASE_EXPIRED");
    }
    void succeeded(InventoryRefreshState.Attempt attempt) {
        // Checked again at commit boundary so slow publication rolls back all domain changes.
        assertPublishable(attempt);
        var now=clock.instant();
        jdbc.update("""
            UPDATE inventory_refresh_runtime SET lease_until=null,completed_at=?,last_duration_ms=?,
                next_attempt_at=?,consecutive_failures=0,success_count=success_count+1 WHERE installation_id=?
            """,Timestamp.from(now),Duration.between(attempt.startedAt(),now).toMillis(),
                Timestamp.from(now.plusSeconds(REFRESH_SECONDS)),attempt.installation());
    }
    void failed(InventoryRefreshState.Attempt attempt,String code) {
        var current=read(attempt.installation());
        if(current==null || !current.attempt().equals(attempt.token()) || current.ownerEpoch()!=attempt.ownerEpoch() || current.leaseUntil()==null) return;
        finish(attempt.installation(),current,code,!clock.instant().isBefore(current.leaseUntil()));
    }
    private void finish(UUID installation,Runtime current,String code,boolean expired) {
        var now=clock.instant();
        if(now.isBefore(current.startedAt())) throw InventorySnapshot.failure("INVENTORY_CAPTURE_TIME_INVALID");
        var failures=current.consecutiveFailures()+1;
        jdbc.update("""
            UPDATE inventory_refresh_runtime SET lease_until=null,completed_at=?,last_duration_ms=?,next_attempt_at=?,
                consecutive_failures=?,failure_count=failure_count+1,expired_count=expired_count+? WHERE installation_id=?
            """,Timestamp.from(now),Duration.between(current.startedAt(),now).toMillis(),Timestamp.from(now.plusSeconds(retrySeconds(failures))),
                failures,expired?1:0,installation);
        jdbc.update("UPDATE inventory_snapshot_state SET last_error=? WHERE installation_id=? AND attempt_id=? AND owner_epoch=?",
            code,installation,current.attempt(),current.ownerEpoch());
    }
}
