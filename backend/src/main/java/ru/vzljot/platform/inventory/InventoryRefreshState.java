package ru.vzljot.platform.inventory;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;
import ru.vzljot.platform.pilot.PilotSnapshotStore;

/** Short transactions separate capture health from atomic snapshot publication. */
@Service
@Profile("verification & !production")
class InventoryRefreshState {
    private final JdbcTemplate jdbc;
    private final Clock clock;
    InventoryRefreshState(JdbcTemplate jdbc, Clock clock) { this.jdbc=jdbc; this.clock=clock; }
    record Attempt(UUID installation, UUID token, long generation, Instant startedAt) {}

    @Transactional(propagation=Propagation.REQUIRES_NEW)
    public Attempt begin(UUID installation) {
        guard(installation);
        var token=UUID.randomUUID(); var now=clock.instant();
        long generation=jdbc.queryForObject("""
            INSERT INTO inventory_snapshot_state(installation_id,attempt_id,last_attempt_at)
            VALUES (?,?,?) ON CONFLICT(installation_id) DO UPDATE
                SET attempt_id=excluded.attempt_id,last_attempt_at=excluded.last_attempt_at
            RETURNING generation
            """, Long.class,installation,token,Timestamp.from(now));
        return new Attempt(installation,token,generation,now);
    }
    void guard(UUID installation) {
        if (installation == null || PilotSnapshotStore.INSTALLATION.equals(installation)
                || !Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT EXISTS(SELECT 1 FROM vzljot_installation WHERE id=? AND database_product='SYNTHETIC_FIXTURE')
                    """,Boolean.class,installation))) throw InventorySnapshot.failure("INVENTORY_LIVE_ACTIVATION_PENDING");
    }
    @Transactional(propagation=Propagation.REQUIRES_NEW)
    public void failed(Attempt attempt,String code) {
        jdbc.update("UPDATE inventory_snapshot_state SET last_error=? WHERE installation_id=? AND attempt_id=?",
                code,attempt.installation(),attempt.token());
    }
}
