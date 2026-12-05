package ru.vzljot.platform.inventory;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.*;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.vzljot.platform.common.Sha256;
import ru.vzljot.platform.history.HistoryWriter;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** One commit for topology, source history, attachment intervals, outbox and snapshot pointer. */
@Service
@InventoryRuntime
public class InventorySnapshotPublisher {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final HistoryWriter history;
    private final InventoryRefreshState state;
    private final Clock clock;
    private final InventoryPublicationOwnership ownership;
    private final InventoryRefreshAttempts attempts;
    private final ReassignmentPublications reassignmentPublications;
    InventorySnapshotPublisher(JdbcTemplate jdbc,ObjectMapper json,HistoryWriter history,
            InventoryRefreshState state,Clock clock,InventoryPublicationOwnership ownership,InventoryRefreshAttempts attempts,
            ReassignmentPublications reassignmentPublications) {
        this.jdbc=jdbc; this.json=json; this.history=history; this.state=state; this.clock=clock; this.ownership=ownership;this.attempts=attempts;
        this.reassignmentPublications=reassignmentPublications;
    }
    public record Result(long generation,String contentHash,Instant observedAt) {}
    private record Entity(String type,UUID id) {}
    private record Observation(JsonNode values,Instant observedAt) {}
    private record Interval(UUID id,UUID device,UUID node,int attachment) {}
    private record Pair(UUID device,UUID node,int attachment) {}
    private static final Map<String,String> TABLES=Map.of(
            "ADDRESS","vz_address_ref","NODE","vz_node_ref","DEVICE","vz_device_ref",
            "NODE_EQUIP","vz_node_equip_ref","METERING_SCHEME","vz_measure_scheme_ref");

    static UUID id(UUID installation,String kind,int sourceId) {
        return UUID.nameUUIDFromBytes((installation+"/"+kind+"/"+sourceId).getBytes(StandardCharsets.UTF_8));
    }
    @Transactional
    public Result publish(InventoryRefreshState.Attempt attempt,InventorySnapshot snapshot) {
        var installation=attempt.installation(); state.guard(installation);
        var lease=ownership.lock(installation,InventoryPublicationOwnership.Owner.FULL);
        if(lease.owner()!=InventoryPublicationOwnership.Owner.FULL || lease.epoch()!=attempt.ownerEpoch())
            throw InventorySnapshot.failure("INVENTORY_PUBLICATION_OWNER_CONFLICT");
        var reviewed=state.reviewedFingerprint(installation,lease.epoch());
        if(reviewed!=null && !reviewed.equals(snapshot.schemaFingerprint()))
            throw InventorySnapshot.failure("INVENTORY_SCHEMA_CHANGED");
        var pointer=jdbc.queryForMap("SELECT * FROM inventory_snapshot_state WHERE installation_id=? FOR UPDATE",installation);
        if (attempt.ownerEpoch()!=((Number)pointer.get("owner_epoch")).longValue() || !attempt.token().equals(pointer.get("attempt_id")) || attempt.generation()!=((Number)pointer.get("generation")).longValue())
            throw InventorySnapshot.failure("INVENTORY_REFRESH_SUPERSEDED");
        attempts.assertPublishable(attempt);
        var observed=snapshot.captureCompletedAt();
        var previousSuccess=(Timestamp)pointer.get("last_success_at");
        if (snapshot.captureStartedAt().isBefore(attempt.startedAt()) || observed.isAfter(clock.instant())
                || previousSuccess!=null && snapshot.captureStartedAt().isBefore(previousSuccess.toInstant()))
            throw InventorySnapshot.failure("INVENTORY_CAPTURE_TIME_INVALID");
        var stamp=Timestamp.from(observed);
        var previousObserved=previousSuccess==null?null:previousSuccess.toInstant();
        // Capture times are deliberately excluded: reordered/unchanged captures have the same content hash.
        var contentHash=hash(List.of(InventorySnapshot.MAPPING,snapshot.schemaFingerprint(),snapshot.addresses(),snapshot.nodes(),
                snapshot.devices(),snapshot.attachments(),snapshot.schemes()));
        var events=previousSuccess!=null && contentHash.equals(pointer.get("content_hash"))
                ? Map.<UUID,UUID>of()
                : publishTopology(installation,snapshot,observed,previousObserved);
        intervals(installation,snapshot,observed,previousObserved,events);
        reassignmentPublications.observe(installation,attempt.generation()+1,snapshot.captureStartedAt(),observed);
        jdbc.update("""
            UPDATE inventory_snapshot_state SET generation=generation+1,last_success_at=?,last_error=null,
                content_hash=?,schema_fingerprint=?,capture_started_at=?,capture_completed_at=? WHERE installation_id=?
            """,stamp,contentHash,snapshot.schemaFingerprint(),Timestamp.from(snapshot.captureStartedAt()),stamp,installation);
        jdbc.update("""
            UPDATE vzljot_installation SET schema_fingerprint=?,recognized_mapping_version=?,
                last_successful_connection_at=?,updated_at=? WHERE id=?
            """,snapshot.schemaFingerprint(),InventorySnapshot.MAPPING,stamp,stamp,installation);
        attempts.succeeded(attempt);
        return new Result(attempt.generation()+1,contentHash,observed);
    }

    private Map<UUID,UUID> publishTopology(UUID installation,InventorySnapshot snapshot,Instant observed,Instant previousObserved) {
        var stamp=Timestamp.from(observed);
        var lastFullObservation=jdbc.queryForObject("""
            SELECT CASE WHEN recognized_mapping_version=? THEN last_successful_connection_at END
            FROM vzljot_installation WHERE id=?
            """,Timestamp.class,InventorySnapshot.MAPPING,installation);
        var before=capture(installation,lastFullObservation);
        // Deactivate first so a source can retire/recreate the same pair under another ID.
        // last_seen_at retains the last positive observation; observed_at records disappearance.
        TABLES.values().forEach(table -> jdbc.update("UPDATE "+table+
                " SET active=false,observed_at=?,last_seen_at=greatest(last_seen_at,?) WHERE installation_id=? AND active",
                stamp,lastFullObservation,installation));
        var addresses=new HashMap<Integer,InventorySnapshot.Address>();
        snapshot.addresses().forEach(a->addresses.put(a.id(),a));
        for(var a:snapshot.addresses()) {
            var path=new LinkedList<String>();
            for(var current=a;current!=null;current=current.parentId()==null?null:addresses.get(current.parentId())) path.addFirst(current.name());
            jdbc.update("""
                INSERT INTO vz_address_ref(id,installation_id,external_address_id,parent_external_address_id,
                    name,canonical_full_path,source_hash,source_payload,observed_at,last_seen_at,active)
                VALUES (?,?,?,?,?,?,?,?::jsonb,?,?,true)
                ON CONFLICT(id) DO UPDATE SET parent_id=null,parent_external_address_id=excluded.parent_external_address_id,
                    name=excluded.name,canonical_full_path=excluded.canonical_full_path,source_hash=excluded.source_hash,
                    source_payload=excluded.source_payload,observed_at=excluded.observed_at,last_seen_at=excluded.last_seen_at,active=true
                """,id(installation,"address",a.id()),installation,a.id(),a.parentId(),a.name(),String.join(" / ",path),hash(a),payload(a),stamp,stamp);
        }
        for(var a:snapshot.addresses()) jdbc.update("UPDATE vz_address_ref SET parent_id=? WHERE id=?",
                a.parentId()==null?null:id(installation,"address",a.parentId()),id(installation,"address",a.id()));
        for(var n:snapshot.nodes()) jdbc.update("""
            INSERT INTO vz_node_ref(id,installation_id,external_node_id,address_id,name,hidden,source_hash,source_payload,observed_at,last_seen_at,active)
            VALUES (?,?,?,?,?,?,?,?::jsonb,?,?,true)
            ON CONFLICT(id) DO UPDATE SET address_id=excluded.address_id,name=excluded.name,hidden=excluded.hidden,
                source_hash=excluded.source_hash,source_payload=excluded.source_payload,observed_at=excluded.observed_at,
                last_seen_at=excluded.last_seen_at,active=true
            """,id(installation,"node",n.id()),installation,n.id(),n.addressId()==null?null:id(installation,"address",n.addressId()),n.name(),n.hidden(),hash(n),payload(n),stamp,stamp);
        for(var d:snapshot.devices()) jdbc.update("""
            INSERT INTO vz_device_ref(id,installation_id,external_device_id,name,normalized_name,serial,normalized_serial,
                external_type_id,type_name,external_modification_id,modification_name,last_verification_date,next_verification_date,
                source_hash,source_payload,observed_at,last_seen_at,active)
            VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?::jsonb,?,?,true)
            ON CONFLICT(id) DO UPDATE SET name=excluded.name,normalized_name=excluded.normalized_name,serial=excluded.serial,
                normalized_serial=excluded.normalized_serial,external_type_id=excluded.external_type_id,type_name=excluded.type_name,
                external_modification_id=excluded.external_modification_id,modification_name=excluded.modification_name,
                last_verification_date=excluded.last_verification_date,next_verification_date=excluded.next_verification_date,
                source_hash=excluded.source_hash,source_payload=excluded.source_payload,observed_at=excluded.observed_at,
                last_seen_at=excluded.last_seen_at,active=true
            """,id(installation,"device",d.id()),installation,d.id(),d.name(),normalize(d.name()),d.serial(),normalize(d.serial()),
                d.typeId(),d.typeName(),d.modificationId(),d.modificationName(),date(d.lastVerification()),date(d.nextVerification()),
                hash(d),payload(d),stamp,stamp);
        for(var a:snapshot.attachments()) jdbc.update("""
            INSERT INTO vz_node_equip_ref(id,installation_id,external_node_equip_id,node_id,device_id,
                source_hash,source_payload,observed_at,last_seen_at,active)
            VALUES (?,?,?,?,?,?,?::jsonb,?,?,true)
            ON CONFLICT(id) DO UPDATE SET node_id=excluded.node_id,device_id=excluded.device_id,source_hash=excluded.source_hash,
                source_payload=excluded.source_payload,observed_at=excluded.observed_at,last_seen_at=excluded.last_seen_at,active=true
            """,id(installation,"attachment",a.id()),installation,a.id(),id(installation,"node",a.nodeId()),id(installation,"device",a.deviceId()),hash(a),payload(a),stamp,stamp);
        for(var s:snapshot.schemes()) jdbc.update("""
            INSERT INTO vz_measure_scheme_ref(id,installation_id,external_measure_scheme_id,node_id,external_scheme_definition_id,
                external_node_equip_id,name,active_from,active_to,excluded,source_hash,source_payload,observed_at,last_seen_at,active)
            VALUES (?,?,?,?,?,?,?,?,?,?,?,?::jsonb,?,?,true)
            ON CONFLICT(id) DO UPDATE SET node_id=excluded.node_id,external_scheme_definition_id=excluded.external_scheme_definition_id,
                external_node_equip_id=excluded.external_node_equip_id,name=excluded.name,active_from=excluded.active_from,
                active_to=excluded.active_to,excluded=excluded.excluded,source_hash=excluded.source_hash,
                source_payload=excluded.source_payload,observed_at=excluded.observed_at,last_seen_at=excluded.last_seen_at,active=true
            """,id(installation,"scheme",s.id()),installation,s.id(),id(installation,"node",s.nodeId()),s.definitionId(),s.attachmentId(),
                s.name(),date(s.start()),date(s.end()),s.excluded(),hash(s),payload(s),stamp,stamp);
        return recordChanges(installation,before,observed,previousObserved);
    }

    private Map<Entity,Observation> capture(UUID installation,Timestamp lastFullObservation) {
        var result=new LinkedHashMap<Entity,Observation>();
        TABLES.forEach((type,table)->jdbc.query("SELECT id,observed_at,jsonb_build_object('active',active,'values',source_payload) payload FROM "+table+" WHERE installation_id=?",
                rs->{result.put(new Entity(type,rs.getObject("id",UUID.class)),observation(json.readTree(rs.getString("payload")),rs.getTimestamp("observed_at").toInstant(),lastFullObservation));},installation));
        jdbc.query("""
            SELECT d.id,d.observed_at,jsonb_build_object('externalDeviceId',d.external_device_id,'name',d.name,'serial',d.serial,
                'externalTypeId',d.external_type_id,'typeName',d.type_name,'active',d.active,'values',d.source_payload,
                'attachments',coalesce((SELECT jsonb_agg(jsonb_build_object('externalAttachmentId',a.external_node_equip_id,
                    'externalNodeId',n.external_node_id,'nodeName',n.name,'addressPath',p.canonical_full_path) ORDER BY a.external_node_equip_id)
                    FROM vz_node_equip_ref a JOIN vz_node_ref n ON n.id=a.node_id LEFT JOIN vz_address_ref p ON p.id=n.address_id
                    WHERE a.device_id=d.id AND a.active),'[]'::jsonb)) payload
            FROM vz_device_ref d WHERE d.installation_id=?
            """,rs->{result.put(new Entity("DEVICE",rs.getObject("id",UUID.class)),observation(json.readTree(rs.getString("payload")),rs.getTimestamp("observed_at").toInstant(),lastFullObservation));},installation);
        return result;
    }
    private Observation observation(JsonNode values,Instant rowObserved,Timestamp lastFullObservation) {
        if(lastFullObservation!=null && values.path("active").asBoolean() && lastFullObservation.toInstant().isAfter(rowObserved))
            return new Observation(values,lastFullObservation.toInstant());
        return new Observation(values,rowObserved);
    }

    private Map<UUID,UUID> recordChanges(UUID installation,Map<Entity,Observation> before,Instant observed,Instant previousSuccess) {
        var deviceEvents=new HashMap<UUID,UUID>();
        capture(installation,null).forEach((entity,after)->{
            var previous=before.get(entity);
            if(previous!=null && previous.values().equals(after.values())) return;
            var event=previous==null?"SOURCE_FIRST_OBSERVED":!after.values().get("active").asBoolean()?"SOURCE_NO_LONGER_OBSERVED"
                    :!previous.values().get("active").asBoolean()?"SOURCE_REOBSERVED":"SOURCE_CHANGED";
            var eventId=history.record(new HistoryWriter.Change(entity.type(),entity.id(),event,"VZLJOT_EXTERNAL",null,observed,
                    "OBSERVATION_ONLY",previous==null?null:previousSuccess==null?previous.observedAt():previousSuccess,observed,
                    previous==null?null:previous.values(),after.values(),Map.of("scope","INVENTORY_SNAPSHOT","installationId",installation,
                    "actorKnown",false,"sourceChangeTimeKnown",false),Map.of("installationId",installation)));
            if(entity.type().equals("DEVICE")) deviceEvents.put(entity.id(),eventId);
        });
        return deviceEvents;
    }
    private void intervals(UUID installation,InventorySnapshot snapshot,Instant observed,Instant previousSuccess,Map<UUID,UUID> events) {
        var current=new HashSet<Pair>();
        snapshot.attachments().forEach(a->current.add(new Pair(id(installation,"device",a.deviceId()),id(installation,"node",a.nodeId()),a.id())));
        var open=jdbc.query("""
            SELECT i.id,i.device_id,i.node_id,i.source_node_equip_id FROM device_attachment_interval i
            JOIN vz_device_ref d ON d.id=i.device_id WHERE d.installation_id=? AND i.valid_to IS NULL
            """,(rs,row)->new Interval(rs.getObject(1,UUID.class),rs.getObject(2,UUID.class),rs.getObject(3,UUID.class),rs.getInt(4)),installation);
        var retained=new HashSet<Pair>();
        for(var interval:open) {
            var pair=new Pair(interval.device(),interval.node(),interval.attachment());
            if(current.contains(pair)) retained.add(pair);
            else jdbc.update("UPDATE device_attachment_interval SET valid_to=?,closing_event_id=? WHERE id=?",
                    Timestamp.from(observed),events.get(interval.device()),interval.id());
        }
        for(var pair:current) if(!retained.contains(pair)) jdbc.update("""
            INSERT INTO device_attachment_interval(id,device_id,node_id,source_node_equip_id,valid_from,observed_after,observed_at,
                precision,source,opening_event_id) VALUES (?,?,?,?,null,?,?,'POLLING_DETECTED','VZLJOT_EXTERNAL',?)
            """,UUID.randomUUID(),pair.device(),pair.node(),pair.attachment(),previousSuccess==null?null:Timestamp.from(previousSuccess),
                Timestamp.from(observed),events.get(pair.device()));
    }
    private String payload(Object value) { return json.writeValueAsString(value); }
    private String hash(Object value) { return Sha256.hex(payload(value)); }
    private static java.time.LocalDate date(LocalDateTime value) { return value==null?null:value.toLocalDate(); }
    private static String normalize(String value) { return value==null?null:value.replaceAll("\\s+", "").toUpperCase(Locale.ROOT); }
}
