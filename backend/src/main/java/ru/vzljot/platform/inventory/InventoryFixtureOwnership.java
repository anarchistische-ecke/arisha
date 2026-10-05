package ru.vzljot.platform.inventory;

import java.util.UUID;
import java.util.Map;
import java.time.Clock;
import java.sql.Timestamp;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.access.AccessDeniedException;
import ru.vzljot.platform.identity.AuthenticatedUser;
import ru.vzljot.platform.history.HistoryWriter;
import tools.jackson.databind.ObjectMapper;
import static ru.vzljot.platform.inventory.InventoryPublicationOwnership.Owner.*;

/** Audited handoff and reversible refresh pause in labelled disposable fixtures only. */
@Service
@Profile("verification & !production")
@PreAuthorize("hasAuthority('integrations.manage')")
public class InventoryFixtureOwnership {
    private final JdbcTemplate jdbc;
    private final InventoryRefreshState state;
    private final InventoryPublicationOwnership ownership;
    private final HistoryWriter history;
    private final Clock clock;
    private final ObjectMapper json;
    InventoryFixtureOwnership(JdbcTemplate jdbc,InventoryRefreshState state,InventoryPublicationOwnership ownership,
            HistoryWriter history,Clock clock,ObjectMapper json) {
        this.jdbc=jdbc;this.state=state;this.ownership=ownership;this.history=history;this.clock=clock;this.json=json;
    }
    @Transactional
    public long handoffFixture(UUID installation,long expectedEpoch,InventoryHandoffReview review) {
        state.guardFixture(installation);
        requireReview(installation,review);
        var lease=ownership.lock(installation,FULL);
        if(lease.owner()!=PILOT || lease.epoch()!=expectedEpoch) throw InventorySnapshot.failure("INVENTORY_PUBLICATION_OWNER_CONFLICT");
        if(!jdbc.queryForList("SELECT installation_id FROM inventory_activation_control WHERE installation_id=?",installation).isEmpty())
            throw InventorySnapshot.failure("INVENTORY_ACTIVATION_CONFLICT");
        long epoch=advance(installation);
        var event=record(installation,"INVENTORY_OWNERSHIP_HANDED_OFF",lease.epoch(),epoch,"PILOT","ACTIVE",null,review,null);
        jdbc.update("""
            INSERT INTO inventory_activation_control(installation_id,owner_epoch,state,policy_hash,
                reviewed_fingerprint,review,last_event_id,updated_at) VALUES (?,?,'ACTIVE',?,?,?::jsonb,?,?)
            """,installation,epoch,review.policyHash(),review.projectionFingerprint(),json.writeValueAsString(review.metadata()),event,Timestamp.from(clock.instant()));
        return epoch;
    }
    @Transactional
    public long pauseFixture(UUID installation,long expectedEpoch,String expectedPolicyHash) {
        return transition(installation,expectedEpoch,expectedPolicyHash,null,true);
    }
    @Transactional
    public long resumeFixture(UUID installation,long expectedEpoch,InventoryHandoffReview review) {
        requireReview(installation,review);
        return transition(installation,expectedEpoch,review.policyHash(),review,false);
    }
    private long transition(UUID installation,long expectedEpoch,String expectedPolicyHash,InventoryHandoffReview review,boolean pause) {
        state.guardFixture(installation);
        var lease=ownership.lock(installation,FULL);
        if(lease.owner()!=FULL || lease.epoch()!=expectedEpoch) throw InventorySnapshot.failure("INVENTORY_PUBLICATION_OWNER_CONFLICT");
        var rows=jdbc.queryForList("SELECT * FROM inventory_activation_control WHERE installation_id=? FOR UPDATE",installation);
        if(rows.isEmpty()) throw InventorySnapshot.failure("INVENTORY_HANDOFF_REVIEW_REQUIRED");
        var control=rows.getFirst();
        state.activationControl(installation,expectedEpoch);
        if(((Number)control.get("owner_epoch")).longValue()!=expectedEpoch
                || !(pause?"ACTIVE":"PAUSED").equals(control.get("state"))
                || !control.get("policy_hash").equals(expectedPolicyHash)
                || !pause && !control.get("reviewed_fingerprint").equals(review.projectionFingerprint()))
            throw InventorySnapshot.failure("INVENTORY_ACTIVATION_CONFLICT");
        long epoch=advance(installation);
        String next=pause?"PAUSED":"ACTIVE";
        var event=record(installation,pause?"INVENTORY_REFRESH_PAUSED":"INVENTORY_REFRESH_RESUMED",
            expectedEpoch,epoch,"FULL",next,(String)control.get("policy_hash"),review,control);
        jdbc.update("UPDATE inventory_activation_control SET owner_epoch=?,state=?,last_event_id=?,updated_at=? WHERE installation_id=?",
            epoch,next,event,Timestamp.from(clock.instant()),installation);
        return epoch;
    }
    private long advance(UUID installation) {
        return jdbc.queryForObject("UPDATE inventory_publication_owner SET owner='FULL',epoch=epoch+1,updated_at=? WHERE installation_id=? RETURNING epoch",
            Long.class,Timestamp.from(clock.instant()),installation);
    }
    private UUID record(UUID installation,String type,long beforeEpoch,long epoch,String beforeOwner,String next,
            String existingHash,InventoryHandoffReview review,Map<String,Object> retainedControl) {
        var authentication=SecurityContextHolder.getContext().getAuthentication();
        var actor=authentication!=null && authentication.getPrincipal() instanceof AuthenticatedUser user?user:null;
        if(actor!=null && actor.forcePasswordChange()) throw new AccessDeniedException("Password rotation required");
        var now=clock.instant();String hash=review==null?existingHash:review.policyHash();
        var metadata=new java.util.LinkedHashMap<String,Object>();
        metadata.put("fixtureOnly",true);metadata.put("actorKind",actor==null?"FIXTURE_PRINCIPAL":"APPLICATION_USER");
        if(review!=null) { metadata.putAll(review.metadata());metadata.put("projectionFingerprint",review.projectionFingerprint()); }
        else {
            metadata.putAll(json.readValue(retainedControl.get("review").toString(),new tools.jackson.core.type.TypeReference<Map<String,Object>>() {}));
            metadata.put("projectionFingerprint",retainedControl.get("reviewed_fingerprint"));
        }
        var before=new java.util.LinkedHashMap<String,Object>();
        before.put("owner",beforeOwner);before.put("epoch",beforeEpoch);
        before.put("state",type.equals("INVENTORY_OWNERSHIP_HANDED_OFF")?"PILOT":next.equals("ACTIVE")?"PAUSED":"ACTIVE");
        if(existingHash!=null) before.put("policyHash",existingHash);
        return history.record(new HistoryWriter.Change("INVENTORY_OWNERSHIP",installation,type,"APPLICATION",
            actor==null?null:actor.userId(),now,"EXACT",null,now,
            before,
            Map.of("owner","FULL","epoch",epoch,"state",next,"policyHash",hash),metadata,Map.of("ownerEpoch",epoch,"policyHash",hash)));
    }
    private static void requireReview(UUID installation,InventoryHandoffReview review) {
        if(review==null || !review.installation().equals(installation)) throw InventorySnapshot.failure("INVENTORY_HANDOFF_REVIEW_REQUIRED");
    }
}
