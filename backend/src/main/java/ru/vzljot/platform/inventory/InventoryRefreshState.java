package ru.vzljot.platform.inventory;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import java.util.Optional;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;
import static ru.vzljot.platform.inventory.InventoryPublicationOwnership.Owner.*;

/** Short transactions separate capture health from atomic snapshot publication. */
@Service
@InventoryRuntime
class InventoryRefreshState {
    private static final String CONTROL_VALID=InventoryActivationAudit.VALID;
    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final InventoryPublicationOwnership ownership;
    private final InventoryRefreshAttempts attempts;
    private final org.springframework.beans.factory.ObjectProvider<InventoryProductionPermit> production;
    InventoryRefreshState(JdbcTemplate jdbc, Clock clock,InventoryPublicationOwnership ownership,InventoryRefreshAttempts attempts,
            org.springframework.beans.factory.ObjectProvider<InventoryProductionPermit> production) {
        this.jdbc=jdbc; this.clock=clock; this.ownership=ownership;this.attempts=attempts;this.production=production;
    }
    record Attempt(UUID installation, UUID token, long generation, Instant startedAt,long ownerEpoch) {}

    @Transactional(propagation=Propagation.REQUIRES_NEW)
    public Attempt begin(UUID installation) {
        guard(installation);
        var lease=ownership.lock(installation,FULL);
        if(lease.owner()!=FULL) throw InventorySnapshot.failure("INVENTORY_PUBLICATION_OWNER_CONFLICT");
        reviewedFingerprint(installation,lease.epoch());
        var token=UUID.randomUUID(); var now=clock.instant();
        long generation=jdbc.queryForObject("""
            INSERT INTO inventory_snapshot_state(installation_id,attempt_id,last_attempt_at,owner_epoch)
            VALUES (?,?,?,?) ON CONFLICT(installation_id) DO UPDATE
                SET attempt_id=excluded.attempt_id,last_attempt_at=excluded.last_attempt_at,owner_epoch=excluded.owner_epoch,
                    last_success_at=CASE WHEN inventory_snapshot_state.owner_epoch=excluded.owner_epoch THEN inventory_snapshot_state.last_success_at END,
                    content_hash=CASE WHEN inventory_snapshot_state.owner_epoch=excluded.owner_epoch THEN inventory_snapshot_state.content_hash END,
                    schema_fingerprint=CASE WHEN inventory_snapshot_state.owner_epoch=excluded.owner_epoch THEN inventory_snapshot_state.schema_fingerprint END,
                    capture_started_at=CASE WHEN inventory_snapshot_state.owner_epoch=excluded.owner_epoch THEN inventory_snapshot_state.capture_started_at END,
                    capture_completed_at=CASE WHEN inventory_snapshot_state.owner_epoch=excluded.owner_epoch THEN inventory_snapshot_state.capture_completed_at END,
                    last_error=CASE WHEN inventory_snapshot_state.owner_epoch=excluded.owner_epoch THEN inventory_snapshot_state.last_error END
            RETURNING generation
            """, Long.class,installation,token,Timestamp.from(now),lease.epoch());
        var attempt=new Attempt(installation,token,generation,now,lease.epoch());
        attempts.begun(attempt);
        return attempt;
    }
    @Transactional(propagation=Propagation.REQUIRES_NEW)
    public Optional<Attempt> beginDue(UUID installation,boolean scheduled) {
        return beginDueAtEpoch(installation,scheduled,null);
    }
    @Transactional(propagation=Propagation.REQUIRES_NEW)
    public Optional<Attempt> beginDueAtEpoch(UUID installation,boolean scheduled,Long expectedEpoch) {
        guard(installation);
        var lease=ownership.lock(installation,FULL);
        if(lease.owner()!=FULL || expectedEpoch!=null && lease.epoch()!=expectedEpoch)
            throw InventorySnapshot.failure("INVENTORY_PUBLICATION_OWNER_CONFLICT");
        reviewedFingerprint(installation,lease.epoch());
        return attempts.available(installation,lease.epoch(),scheduled)?Optional.of(begin(installation)):Optional.empty();
    }
    @Transactional(readOnly=true,propagation=Propagation.REQUIRES_NEW)
    public InventoryRefreshAttempts.Runtime runtime(UUID installation) {
        guard(installation);
        return attempts.read(installation);
    }
    void guard(UUID installation) {
        var permit=production.getIfAvailable();
        if(permit!=null) { permit.guard(installation);return; }
        guardFixture(installation);
    }
    void guardFixture(UUID installation) {
        if (installation == null || !Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT EXISTS(SELECT 1 FROM vzljot_installation WHERE id=? AND database_product='SYNTHETIC_FIXTURE')
                    """,Boolean.class,installation))) throw InventorySnapshot.failure("INVENTORY_LIVE_ACTIVATION_PENDING");
    }
    /** Called while holding the shared owner lock. Legacy low-level fixtures have no control row. */
    String reviewedFingerprint(UUID installation,long epoch) {
        var control=activationControl(installation,epoch);
        if(control==null) return null;
        if(!"ACTIVE".equals(control.get("state"))) throw InventorySnapshot.failure("INVENTORY_REFRESH_PAUSED");
        return (String)control.get("reviewed_fingerprint");
    }
    java.util.Map<String,Object> activationControl(UUID installation,long epoch) {
        var rows=jdbc.queryForList("SELECT c.*, ("+CONTROL_VALID+") control_valid FROM inventory_activation_control c LEFT JOIN change_event e ON e.id=c.last_event_id WHERE c.installation_id=?",installation);
        if(rows.isEmpty()) {
            if(production.getIfAvailable()!=null) throw InventorySnapshot.failure("INVENTORY_ACTIVATION_CONFLICT");
            if(Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM change_event WHERE entity_type='INVENTORY_OWNERSHIP' AND entity_id=? AND event_type='INVENTORY_OWNERSHIP_HANDED_OFF')",Boolean.class,installation)))
                throw InventorySnapshot.failure("INVENTORY_ACTIVATION_CONFLICT");
            return null;
        }
        var control=rows.getFirst();
        if(((Number)control.get("owner_epoch")).longValue()!=epoch || !Boolean.TRUE.equals(control.get("control_valid")))
            throw InventorySnapshot.failure("INVENTORY_ACTIVATION_CONFLICT");
        var permit=production.getIfAvailable();
        if(permit!=null && !permit.review().policyHash().equals(control.get("policy_hash")))
            throw InventorySnapshot.failure("INVENTORY_ACTIVATION_CONFLICT");
        return control;
    }
    @Transactional(readOnly=true,propagation=Propagation.REQUIRES_NEW)
    public InventoryRefreshService.Status status(UUID installation) {
        guard(installation);
        return jdbc.queryForObject("""
            SELECT o.owner,o.epoch,s.owner_epoch,s.generation,s.last_attempt_at,s.last_success_at,s.last_error,
                c.state control_state,c.owner_epoch control_epoch,(%s) control_valid,
                EXISTS(SELECT 1 FROM change_event a WHERE a.entity_type='INVENTORY_OWNERSHIP'
                    AND a.entity_id=i.id AND a.event_type='INVENTORY_OWNERSHIP_HANDED_OFF') governed
            FROM vzljot_installation i LEFT JOIN inventory_publication_owner o ON o.installation_id=i.id
            LEFT JOIN inventory_snapshot_state s ON s.installation_id=i.id
            LEFT JOIN inventory_activation_control c ON c.installation_id=i.id
            LEFT JOIN change_event e ON e.id=c.last_event_id WHERE i.id=?
            """.formatted(CONTROL_VALID),(rs,row)->{
                String owner=rs.getString("owner"),error=rs.getString("last_error");
                var success=rs.getTimestamp("last_success_at"); var attempt=rs.getTimestamp("last_attempt_at");
                long epoch=rs.getLong("epoch");
                var now=clock.instant();
                boolean controlConflict=rs.getString("control_state")==null && rs.getBoolean("governed")
                    || rs.getString("control_state")!=null && (epoch!=rs.getLong("control_epoch") || !rs.getBoolean("control_valid"));
                String health=!"FULL".equals(owner)?"OWNERSHIP_PENDING"
                    :controlConflict?"ACTIVATION_CONFLICT"
                    :"PAUSED".equals(rs.getString("control_state"))?"PAUSED"
                    :success==null || epoch!=rs.getLong("owner_epoch")?error==null?"NEVER_PUBLISHED":"FAILED"
                    :error!=null?"FAILED":success.toInstant().isAfter(now)?"UNKNOWN"
                    :!success.toInstant().isAfter(now.minusSeconds(300))?"STALE":"FRESH";
                String reason=switch(health) {
                    case "OWNERSHIP_PENDING"->"INVENTORY_PUBLICATION_OWNER_CONFLICT";
                    case "ACTIVATION_CONFLICT"->"INVENTORY_ACTIVATION_CONFLICT";
                    case "PAUSED"->"INVENTORY_REFRESH_PAUSED";
                    case "NEVER_PUBLISHED"->"INVENTORY_NOT_REFRESHED";
                    case "STALE"->"INVENTORY_SNAPSHOT_OLD";
                    case "UNKNOWN"->"INVENTORY_CAPTURE_TIME_INVALID";
                    case "FAILED"->error;
                    default->null;
                };
                return new InventoryRefreshService.Status(health,owner==null?"UNASSIGNED":owner,epoch,rs.getLong("generation"),
                    attempt==null?null:attempt.toInstant(),success==null?null:success.toInstant(),reason,300);
            },installation);
    }
    @Transactional(propagation=Propagation.REQUIRES_NEW)
    public void failed(Attempt attempt,String code) {
        var lease=ownership.lock(attempt.installation(),FULL);
        if(lease.owner()!=FULL || lease.epoch()!=attempt.ownerEpoch()) return;
        attempts.failed(attempt,code);
    }
}
