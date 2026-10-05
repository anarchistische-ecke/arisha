package ru.vzljot.platform.inventory;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.jdbc.core.JdbcTemplate;
import ru.vzljot.platform.identity.AuthenticatedUser;
import ru.vzljot.platform.history.HistoryWriter;
import tools.jackson.databind.ObjectMapper;
import static ru.vzljot.platform.inventory.InventoryPublicationOwnership.Owner.*;

@Service
@Profile("production")
@ConditionalOnProperty(name="app.inventory.production.enabled",havingValue="true")
@PreAuthorize("hasAuthority('integrations.manage')")
class InventoryProductionOwnership {
    private final InventoryProductionPermit permit;private final InventoryPublicationOwnership ownership;
    private final JdbcTemplate jdbc;private final HistoryWriter history;private final InventoryOperatorAuthorization authorization;
    private final ObjectMapper json;private final Clock clock;
    InventoryProductionOwnership(InventoryProductionPermit permit,InventoryPublicationOwnership ownership,JdbcTemplate jdbc,
            HistoryWriter history,InventoryOperatorAuthorization authorization,ObjectMapper json,Clock clock) {
        this.permit=permit;this.ownership=ownership;this.jdbc=jdbc;this.history=history;this.authorization=authorization;this.json=json;this.clock=clock;
    }
    @Transactional
    public long handoff(AuthenticatedUser actor,UUID installation,long expectedEpoch,String expectedPolicy,String proof,String reason) {
        authorization.consume(actor,proof,"inventory.handoff",reason);
        permit.guard(installation);var review=permit.review();requirePolicy(review,expectedPolicy);
        var lease=ownership.lock(installation,FULL);
        if(lease.owner()!=PILOT || lease.epoch()!=expectedEpoch) throw InventorySnapshot.failure("INVENTORY_PUBLICATION_OWNER_CONFLICT");
        if(!jdbc.queryForList("SELECT installation_id FROM inventory_activation_control WHERE installation_id=?",installation).isEmpty())
            throw InventorySnapshot.failure("INVENTORY_ACTIVATION_CONFLICT");
        long epoch=advance(installation);
        var event=record(actor,review,"INVENTORY_OWNERSHIP_HANDED_OFF",expectedEpoch,epoch,"PILOT","PILOT","ACTIVE",null,reason);
        jdbc.update("""
            INSERT INTO inventory_activation_control(installation_id,owner_epoch,state,policy_hash,reviewed_fingerprint,review,last_event_id,updated_at)
            VALUES (?,?,'ACTIVE',?,?,?::jsonb,?,?)
            """,installation,epoch,review.policyHash(),review.projectionFingerprint(),json.writeValueAsString(review.metadata()),event,Timestamp.from(clock.instant()));
        return epoch;
    }
    @Transactional
    public long pause(AuthenticatedUser actor,UUID installation,long epoch,String policy,String proof,String reason) {
        return transition(actor,installation,epoch,policy,proof,reason,true);
    }
    @Transactional
    public long resume(AuthenticatedUser actor,UUID installation,long epoch,String policy,String proof,String reason) {
        return transition(actor,installation,epoch,policy,proof,reason,false);
    }
    private long transition(AuthenticatedUser actor,UUID installation,long expectedEpoch,String expectedPolicy,String proof,String reason,boolean pause) {
        authorization.consume(actor,proof,pause?"inventory.pause":"inventory.resume",reason);
        permit.guard(installation);var review=permit.review();
        var lease=ownership.lock(installation,FULL);
        if(lease.owner()!=FULL || lease.epoch()!=expectedEpoch) throw InventorySnapshot.failure("INVENTORY_PUBLICATION_OWNER_CONFLICT");
        var controls=jdbc.queryForList("SELECT c.*,("+InventoryActivationAudit.VALID+") valid FROM inventory_activation_control c LEFT JOIN change_event e ON e.id=c.last_event_id WHERE c.installation_id=? FOR UPDATE OF c",installation);
        if(controls.isEmpty()) throw InventorySnapshot.failure("INVENTORY_ACTIVATION_CONFLICT");
        var control=controls.getFirst();
        if(!Boolean.TRUE.equals(control.get("valid")) || ((Number)control.get("owner_epoch")).longValue()!=expectedEpoch
                || !(pause?"ACTIVE":"PAUSED").equals(control.get("state"))
                || !Objects.equals(expectedPolicy,control.get("policy_hash"))) throw InventorySnapshot.failure("INVENTORY_ACTIVATION_CONFLICT");
        var metadata=json.readTree(control.get("review").toString());
        if(!InventoryProductionReview.VERSION.equals(metadata.path("version").asString())
                || !review.sourceIdentitySha256().equals(metadata.path("sourceIdentitySha256").asString()))
            throw InventorySnapshot.failure("INVENTORY_SOURCE_BINDING_CONFLICT");
        // Pause preserves the original descriptor, including during an allowed image rollback.
        // Reviewed replacement is allowed only on resume from PAUSED, with the same source binding.
        if(pause) review=new InventoryProductionReview(installation,(String)control.get("reviewed_fingerprint"),
            metadata.path("evidenceSha256").asString(),metadata.path("applicationImageSha256").asString(),
            metadata.path("compatibleRollbackImageSha256").asString(),metadata.path("compatibilityEvidenceSha256").asString(),
            metadata.path("sourceIdentitySha256").asString(),metadata.path("scopeDateDecisionSha256").asString(),
            metadata.path("legacyRetirementEvidenceSha256").asString(),metadata.path("permitSha256").asString());
        long epoch=advance(installation);String next=pause?"PAUSED":"ACTIVE";
        var event=record(actor,review,pause?"INVENTORY_REFRESH_PAUSED":"INVENTORY_REFRESH_RESUMED",expectedEpoch,epoch,
            "FULL",pause?"ACTIVE":"PAUSED",next,(String)control.get("policy_hash"),reason);
        jdbc.update("""
            UPDATE inventory_activation_control SET owner_epoch=?,state=?,policy_hash=?,reviewed_fingerprint=?,review=?::jsonb,last_event_id=?,updated_at=? WHERE installation_id=?
            """,epoch,next,review.policyHash(),review.projectionFingerprint(),json.writeValueAsString(review.metadata()),event,Timestamp.from(clock.instant()),installation);
        return epoch;
    }
    private long advance(UUID installation) {
        return jdbc.queryForObject("UPDATE inventory_publication_owner SET owner='FULL',epoch=epoch+1,updated_at=? WHERE installation_id=? RETURNING epoch",
            Long.class,Timestamp.from(clock.instant()),installation);
    }
    private UUID record(AuthenticatedUser actor,InventoryProductionReview review,String type,long beforeEpoch,long epoch,
            String beforeOwner,String beforeState,String next,String previousPolicy,String reason) {
        var metadata=new LinkedHashMap<String,Object>(review.metadata());metadata.put("fixtureOnly",false);
        metadata.put("actorKind","APPLICATION_USER");metadata.put("projectionFingerprint",review.projectionFingerprint());
        // Reason belongs to the audited before/after context; canonical descriptor metadata stays exact.
        var before=new LinkedHashMap<String,Object>();before.put("owner",beforeOwner);before.put("epoch",beforeEpoch);before.put("state",beforeState);
        if(previousPolicy!=null) before.put("policyHash",previousPolicy);
        var after=new LinkedHashMap<String,Object>();after.put("owner","FULL");after.put("epoch",epoch);after.put("state",next);
        after.put("policyHash",review.policyHash());after.put("reason",reason.strip());
        var now=clock.instant();return history.record(new HistoryWriter.Change("INVENTORY_OWNERSHIP",review.installation(),type,"APPLICATION",
            actor.userId(),now,"EXACT",null,now,before,after,metadata,Map.of("ownerEpoch",epoch,"policyHash",review.policyHash())));
    }
    private static void requirePolicy(InventoryProductionReview review,String expected) {
        if(!review.policyHash().equals(expected)) throw InventorySnapshot.failure("INVENTORY_ACTIVATION_CONFLICT");
    }
}
