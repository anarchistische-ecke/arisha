package ru.vzljot.platform.pilot;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.vzljot.platform.common.Sha256;

@Service
public class PilotSnapshotStore {
    public static final UUID INSTALLATION = UUID.fromString("25dddb59-781d-48c4-9c2d-8f090b5b5df1");
    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final PilotInventoryHistory history;
    public PilotSnapshotStore(JdbcTemplate jdbc, Clock clock, PilotInventoryHistory history) {
        this.jdbc=jdbc; this.clock=clock; this.history=history;
    }
    public static UUID id(String kind, int sourceId) {
        return UUID.nameUUIDFromBytes((INSTALLATION+"/"+kind+"/"+sourceId).getBytes(StandardCharsets.UTF_8));
    }
    public record Result(String version, int devices, int readings, java.time.Instant observedAt) {}

    @Transactional
    public Result save(PilotSnapshot source, PilotProperties p) {
        var version="pilot-spt940-v1-"+Sha256.hex(source.toString()+"|"+p.start()+"|"+p.end());
        // Serializes refresh publication even if more than one app process is running.
        jdbc.execute("SELECT pg_advisory_xact_lock(7400940)");
        var now=clock.instant(); var stamp=Timestamp.from(now);
        var previousInventory = history.capture();
        jdbc.update("""
            INSERT INTO vzljot_installation(id,installation_code,database_product,schema_fingerprint,
                recognized_mapping_version,last_successful_connection_at,read_enabled,write_enabled,
                write_disabled_reason,created_at,updated_at)
            VALUES (?,'WINDOWS-VZLJOT-PILOT','Microsoft SQL Server',?,?,?,true,false,
                'Read-only SPT940 pilot; no vendor writes',?,?)
            ON CONFLICT (id) DO UPDATE SET schema_fingerprint=excluded.schema_fingerprint,
                recognized_mapping_version=excluded.recognized_mapping_version,
                last_successful_connection_at=excluded.last_successful_connection_at,
                read_enabled=true,updated_at=excluded.updated_at
            """,INSTALLATION,source.schemaFingerprint(),version,stamp,stamp,stamp);
        // Only this pilot installation is reconciled. Other installations/fixtures are untouched.
        for (var table: List.of("vz_node_equip_ref","vz_device_ref","vz_node_ref","vz_address_ref"))
            jdbc.update("UPDATE "+table+" SET active=false WHERE installation_id=?",INSTALLATION);
        var byId=new HashMap<Integer,PilotSnapshot.Address>();
        source.addresses().forEach(a->byId.put(a.id(),a));
        for(var a: source.addresses()) {
            var path=new LinkedList<String>();
            var seen=new HashSet<Integer>();
            for(var current=a; current!=null; current=current.parentId()==null?null:byId.get(current.parentId())) {
                if(!seen.add(current.id())) throw new IllegalArgumentException("Address cycle");
                path.addFirst(current.name());
            }
            jdbc.update("""
                INSERT INTO vz_address_ref(id,installation_id,external_address_id,parent_external_address_id,
                    name,canonical_full_path,source_hash,observed_at,last_seen_at,active)
                VALUES (?,?,?,?,?,?,?,?,?,true)
                ON CONFLICT(id) DO UPDATE SET parent_id=null,parent_external_address_id=excluded.parent_external_address_id,
                    name=excluded.name,canonical_full_path=excluded.canonical_full_path,source_hash=excluded.source_hash,
                    observed_at=excluded.observed_at,last_seen_at=excluded.last_seen_at,active=true
                """,id("address",a.id()),INSTALLATION,a.id(),a.parentId(),a.name(),String.join(" / ",path),Sha256.hex(a.toString()),stamp,stamp);
        }
        for(var a:source.addresses()) jdbc.update("UPDATE vz_address_ref SET parent_id=? WHERE id=?",
                a.parentId()==null?null:id("address",a.parentId()),id("address",a.id()));
        for(var n:source.nodes()) jdbc.update("""
            INSERT INTO vz_node_ref(id,installation_id,external_node_id,address_id,name,source_hash,observed_at,last_seen_at,active)
            VALUES (?,?,?,?,?,?,?,?,true)
            ON CONFLICT(id) DO UPDATE SET address_id=excluded.address_id,name=excluded.name,source_hash=excluded.source_hash,
                observed_at=excluded.observed_at,last_seen_at=excluded.last_seen_at,active=true
            """,id("node",n.id()),INSTALLATION,n.id(),n.addressId()==null?null:id("address",n.addressId()),n.name(),Sha256.hex(n.toString()),stamp,stamp);
        for(var d:source.devices()) jdbc.update("""
            INSERT INTO vz_device_ref(id,installation_id,external_device_id,name,normalized_name,serial,normalized_serial,
                external_type_id,type_name,source_hash,observed_at,last_seen_at,active)
            VALUES (?,?,?,?,?,?,?,?,?,?,?,?,true)
            ON CONFLICT(id) DO UPDATE SET name=excluded.name,normalized_name=excluded.normalized_name,serial=excluded.serial,
                normalized_serial=excluded.normalized_serial,external_type_id=excluded.external_type_id,type_name=excluded.type_name,
                source_hash=excluded.source_hash,observed_at=excluded.observed_at,last_seen_at=excluded.last_seen_at,active=true
            """,id("device",d.id()),INSTALLATION,d.id(),d.name(),normalize(d.name()),d.serial(),normalize(d.serial()),
                d.typeId(),d.typeName(),Sha256.hex(d.toString()),stamp,stamp);
        for(var a:source.attachments()) jdbc.update("""
            INSERT INTO vz_node_equip_ref(id,installation_id,external_node_equip_id,node_id,device_id,source_hash,observed_at,last_seen_at,active)
            VALUES (?,?,?,?,?,?,?,?,true)
            ON CONFLICT(id) DO UPDATE SET node_id=excluded.node_id,device_id=excluded.device_id,source_hash=excluded.source_hash,
                observed_at=excluded.observed_at,last_seen_at=excluded.last_seen_at,active=true
            """,id("attachment",a.id()),INSTALLATION,a.id(),id("node",a.nodeId()),id("device",a.deviceId()),Sha256.hex(a.toString()),stamp,stamp);
        history.recordChanges(previousInventory, now);
        int inserted=jdbc.update("""
            INSERT INTO pilot_snapshot(version,installation_id,schema_fingerprint,period_start,period_end,captured_at)
            VALUES (?,?,?,?,?,?) ON CONFLICT(version) DO NOTHING
            """,version,INSTALLATION,source.schemaFingerprint(),Timestamp.from(p.start()),Timestamp.from(p.end()),stamp);
        if(inserted>0) for(var r:source.readings()) jdbc.update("""
            INSERT INTO pilot_reading(snapshot_version,device_id,source_key,source_time,t1,t2) VALUES (?,?,?,?,?,?)
            """,version,id("device",r.deviceId()),r.sourceKey(),Timestamp.from(r.time()),r.t1(),r.t2());
        jdbc.update("UPDATE pilot_refresh_status SET last_success_at=?,last_error=null WHERE id=1",stamp);
        return new Result(version,source.devices().size(),source.readings().size(),now);
    }
    private static String normalize(String value) { return value==null?null:value.replaceAll("\\s+", "").toUpperCase(Locale.ROOT); }
}
