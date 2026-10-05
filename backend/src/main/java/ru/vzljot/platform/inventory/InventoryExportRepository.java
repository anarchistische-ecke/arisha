package ru.vzljot.platform.inventory;

import java.sql.*;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.history.HistoryWriter;
import ru.vzljot.platform.reporting.ExportModels.Artifact;
import ru.vzljot.platform.reporting.ExportModels.ArtifactSummary;
import tools.jackson.databind.ObjectMapper;
import static ru.vzljot.platform.inventory.InventoryExportModels.*;

@Repository
class InventoryExportRepository {
    private static final String SELECT="""
        SELECT j.id,j.requested_by,j.idempotency_key,j.request_hash,j.parameters,j.source_metadata,j.snapshot_sha256,
          j.state,j.progress_current,j.progress_total,j.queued_at,j.input_retain_until,j.inputs_expired_at,
          j.started_at,j.finished_at,j.heartbeat_at,j.run_token,j.error_code,j.result_summary,
          a.id artifact_id,a.filename,a.size_bytes,a.sha256,a.retain_until,
          (a.expired_at IS NOT NULL OR a.retain_until<=now()) artifact_expired
        FROM inventory_export_job j LEFT JOIN inventory_export_artifact a ON a.job_id=j.id
        """;
    final JdbcTemplate jdbc;final ObjectMapper json;final HistoryWriter history;
    InventoryExportRepository(JdbcTemplate jdbc,ObjectMapper json,HistoryWriter history){this.jdbc=jdbc;this.json=json;this.history=history;}
    void lockRequest(UUID actor,String key){jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?,0))",rs->{},actor+":inventory-export:"+key);}
    void lockActor(UUID actor){jdbc.query("SELECT id FROM app_user WHERE id=? FOR SHARE",rs->{},actor);}
    boolean permitted(UUID actor){return Boolean.TRUE.equals(jdbc.queryForObject("""
        SELECT EXISTS(SELECT 1 FROM app_user u JOIN user_role r ON r.user_id=u.id WHERE u.id=?
        AND u.enabled AND NOT u.force_password_change AND r.role_code IN
        ('VIEWER','OPERATOR','DEVICE_MANAGER','REPORT_MANAGER','ADMINISTRATOR'))
        """,Boolean.class,actor));}
    boolean administrator(UUID actor){return Boolean.TRUE.equals(jdbc.queryForObject("""
        SELECT EXISTS(SELECT 1 FROM app_user u JOIN user_role r ON r.user_id=u.id WHERE u.id=?
        AND u.enabled AND NOT u.force_password_change AND r.role_code='ADMINISTRATOR')
        """,Boolean.class,actor));}
    Optional<Stored> find(UUID id){return jdbc.query(SELECT+" WHERE j.id=?",this::stored,id).stream().findFirst();}
    Optional<Stored> replay(UUID actor,String key){return jdbc.query(SELECT+" WHERE j.requested_by=? AND j.idempotency_key=?",this::stored,actor,key).stream().findFirst();}
    void capacity(UUID actor){
        jdbc.query("SELECT pg_advisory_xact_lock(7246031102)",rs->{});
        if(jdbc.queryForObject("SELECT count(*) FROM inventory_export_job WHERE state IN ('QUEUED','RUNNING')",Long.class)>=100
            || jdbc.queryForObject("SELECT count(*) FROM inventory_export_job WHERE requested_by=? AND state IN ('QUEUED','RUNNING')",Long.class,actor)>=10)
            throw InventoryExportService.error(org.springframework.http.HttpStatus.TOO_MANY_REQUESTS,"INVENTORY_EXPORT_QUEUE_FULL","Очередь экспорта заполнена. Дождитесь завершения заданий.");
    }
    UUID insert(UUID actor,String key,String hash,Request request,Snapshot snapshot,String snapshotHash,
                Instant queued,Instant retain){
        var id=UUID.randomUUID();
        jdbc.update("""
            INSERT INTO inventory_export_job(id,requested_by,idempotency_key,request_hash,parameters,source_snapshot,
                source_metadata,snapshot_sha256,state,progress_total,queued_at,input_retain_until)
            VALUES (?,?,?,?,?::jsonb,?::jsonb,?::jsonb,?,'QUEUED',?,?,?)
            """,id,actor,key,hash,json.writeValueAsString(request),json.writeValueAsString(snapshot),
            json.writeValueAsString(new Metadata(snapshot.capturedAt(),snapshot.sources())),snapshotHash,snapshot.devices().size(),Timestamp.from(queued),Timestamp.from(retain));
        audit(id,actor,"INVENTORY_EXPORT_REQUESTED",Map.of("rows",snapshot.devices().size(),"snapshotSha256",snapshotHash,"format","XLSX"));
        return id;
    }
    Snapshot snapshot(UUID id,boolean lock){
        var rows=jdbc.query("SELECT source_snapshot::text FROM inventory_export_job WHERE id=?"+(lock?" FOR UPDATE":""),
            (rs,n)->rs.getString(1),id);
        if(rows.isEmpty()||rows.getFirst()==null)throw InventoryExportService.error(org.springframework.http.HttpStatus.GONE,"EXPORT_INPUTS_EXPIRED","Срок хранения снимка истёк. Создайте экспорт по текущим данным.");
        return json.readValue(rows.getFirst(),Snapshot.class);
    }
    List<Source> sources(List<UUID> deviceIds){
        if(deviceIds.isEmpty())return List.of();
        var placeholders=String.join(",",Collections.nCopies(deviceIds.size(),"?"));
        return jdbc.query("""
        SELECT DISTINCT i.id,o.owner,o.epoch,i.recognized_mapping_version,s.content_hash,s.schema_fingerprint,s.last_success_at
        FROM vzljot_installation i LEFT JOIN inventory_publication_owner o ON o.installation_id=i.id
        LEFT JOIN inventory_snapshot_state s ON s.installation_id=i.id
        JOIN vz_device_ref d ON d.installation_id=i.id WHERE d.id IN (
        """+placeholders+") ORDER BY i.id",(rs,n)->new Source(rs.getObject(1,UUID.class),rs.getString(2),rs.getObject(3,Long.class),rs.getString(4),rs.getString(5),rs.getString(6),instant(rs,7)),deviceIds.toArray());}
    Page list(UUID actor,boolean all,String state,Instant before,UUID beforeId,int limit,java.util.function.Function<Job,String> cursor){
        var where=new StringBuilder(" WHERE true");var args=new ArrayList<Object>();
        if(!all){where.append(" AND j.requested_by=?");args.add(actor);}
        if("ACTIVE".equals(state))where.append(" AND j.state IN ('QUEUED','RUNNING')");
        else if(state!=null){where.append(" AND j.state=?");args.add(state);}
        if(before!=null){where.append(" AND (j.queued_at,j.id)<(?,?)");args.add(Timestamp.from(before));args.add(beforeId);}
        args.add(limit+1);
        var rows=jdbc.query(SELECT+where+" ORDER BY j.queued_at DESC,j.id DESC LIMIT ?",this::stored,args.toArray());
        var items=rows.stream().limit(limit).map(row->new Item(row.job())).toList();
        // Count active jobs within the chosen owner scope, independent of page/state filter.
        long active=all?jdbc.queryForObject("SELECT count(*) FROM inventory_export_job WHERE state IN ('QUEUED','RUNNING')",Long.class)
            :jdbc.queryForObject("SELECT count(*) FROM inventory_export_job WHERE requested_by=? AND state IN ('QUEUED','RUNNING')",Long.class,actor);
        return new Page(items,rows.size()>limit?cursor.apply(items.getLast().job()):null,active);
    }
    Optional<Stored> claim(){
        if(!Boolean.TRUE.equals(jdbc.queryForObject("SELECT pg_try_advisory_xact_lock(7246031103)",Boolean.class)))return Optional.empty();
        if(jdbc.queryForObject("SELECT count(*) FROM inventory_export_job WHERE state='RUNNING'",Long.class)>=2)return Optional.empty();
        var ids=jdbc.query("SELECT id FROM inventory_export_job WHERE state='QUEUED' ORDER BY queued_at,id FOR UPDATE SKIP LOCKED LIMIT 1",(rs,n)->rs.getObject(1,UUID.class));
        if(ids.isEmpty())return Optional.empty();var id=ids.getFirst();
        jdbc.update("UPDATE inventory_export_job SET state='RUNNING',started_at=now(),heartbeat_at=now(),run_token=? WHERE id=? AND state='QUEUED'",UUID.randomUUID(),id);
        return find(id);
    }
    boolean heartbeat(Stored stored,int count){return jdbc.update("""
        UPDATE inventory_export_job SET progress_current=?,heartbeat_at=now()
        WHERE id=? AND run_token=? AND state='RUNNING' AND heartbeat_at>now()-interval '5 minutes'
        """,count,stored.job().id(),stored.runToken())==1;}
    void succeed(Stored stored,Artifact artifact){
        if(jdbc.update("""
            UPDATE inventory_export_job SET state='SUCCEEDED',progress_current=progress_total,finished_at=now(),
                heartbeat_at=now(),result_summary='XLSX готов. Сохранены строки на момент запроса.'
            WHERE id=? AND run_token=? AND state='RUNNING' AND heartbeat_at>now()-interval '5 minutes'
            """,stored.job().id(),stored.runToken())!=1)throw new IllegalStateException("Inventory export claim lost");
        jdbc.update("""
            INSERT INTO inventory_export_artifact(id,job_id,relative_path,filename,size_bytes,sha256,media_type,created_at,retain_until)
            VALUES (?,?,?,?,?,?,?,?,?)
            """,artifact.id(),artifact.jobId(),artifact.relativePath(),artifact.filename(),artifact.sizeBytes(),artifact.sha256(),artifact.mediaType(),Timestamp.from(artifact.createdAt()),Timestamp.from(artifact.retainUntil()));
        audit(stored.job().id(),stored.job().requestedBy(),"INVENTORY_EXPORT_SUCCEEDED",Map.of("artifactId",artifact.id(),"sha256",artifact.sha256(),"rows",stored.job().progressTotal(),"format","XLSX"));
    }
    void fail(Stored stored,String code){if(jdbc.update("""
        UPDATE inventory_export_job SET state='FAILED',error_code=?,result_summary='Не удалось создать файл. Проверьте состояние задания и повторите.',finished_at=now()
        WHERE id=? AND run_token=? AND state='RUNNING'
        """,code,stored.job().id(),stored.runToken())==1)audit(stored.job().id(),stored.job().requestedBy(),"INVENTORY_EXPORT_FAILED",Map.of("code",code));}
    Job cancel(Stored stored,UUID actor){
        int changed=jdbc.update("""
            UPDATE inventory_export_job SET state='CANCELLED',finished_at=now(),result_summary='Задание отменено.',run_token=NULL
            WHERE id=? AND state IN ('QUEUED','RUNNING')
            """,stored.job().id());
        if(changed!=1){
            var current=find(stored.job().id()).orElseThrow().job();
            if(current.state().equals("CANCELLED"))return current;
            throw InventoryExportService.error(org.springframework.http.HttpStatus.CONFLICT,"EXPORT_NOT_CANCELLABLE","Задание уже завершено.");
        }
        audit(stored.job().id(),actor,"INVENTORY_EXPORT_CANCELLED",Map.of("state","CANCELLED"));
        return find(stored.job().id()).orElseThrow().job();
    }
    void recoverInterrupted(){
        var rows=jdbc.query("""
            UPDATE inventory_export_job SET state='FAILED',error_code='EXPORT_INTERRUPTED',finished_at=now(),
            result_summary='Экспорт прерван. Можно повторить сохранённый снимок.'
            WHERE state='RUNNING' AND heartbeat_at<=now()-interval '5 minutes' RETURNING id,requested_by
            """,(rs,n)->new UUID[]{rs.getObject(1,UUID.class),rs.getObject(2,UUID.class)});
        rows.forEach(row->audit(row[0],row[1],"INVENTORY_EXPORT_FAILED",Map.of("code","EXPORT_INTERRUPTED")));
    }
    void expireInputs(){jdbc.update("""
        UPDATE inventory_export_job SET source_snapshot=NULL,inputs_expired_at=now()
        WHERE inputs_expired_at IS NULL AND input_retain_until<=now() AND state IN ('SUCCEEDED','FAILED','CANCELLED')
        """);}
    void expireQueued(){
        var rows=jdbc.query("""
            UPDATE inventory_export_job SET state='FAILED',error_code='EXPORT_INPUTS_EXPIRED',finished_at=now(),
                result_summary='Срок хранения снимка истёк. Создайте новый экспорт по текущим данным.'
            WHERE state='QUEUED' AND input_retain_until<=now() RETURNING id,requested_by
            """,(rs,n)->new UUID[]{rs.getObject(1,UUID.class),rs.getObject(2,UUID.class)});
        rows.forEach(row->audit(row[0],row[1],"INVENTORY_EXPORT_FAILED",Map.of("code","EXPORT_INPUTS_EXPIRED")));
    }
    Optional<Artifact> artifact(UUID id){return jdbc.query("SELECT * FROM inventory_export_artifact WHERE id=?",this::mapArtifact,id).stream().findFirst();}
    List<Artifact> expiredArtifacts(){return jdbc.query("SELECT * FROM inventory_export_artifact WHERE expired_at IS NULL AND retain_until<=now() LIMIT 100",this::mapArtifact);}
    void markExpired(UUID id){jdbc.update("UPDATE inventory_export_artifact SET expired_at=now() WHERE id=? AND expired_at IS NULL",id);}
    boolean referenced(String path){return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM inventory_export_artifact WHERE relative_path=?)",Boolean.class,path));}
    void audit(UUID job,UUID actor,String event,Map<String,Object> metadata){
        var now=Instant.now();history.record(new HistoryWriter.Change("INVENTORY_EXPORT",job,event,"APPLICATION",actor,now,"EXACT",null,now,null,null,metadata,Map.of("jobId",job)));
    }
    private Stored stored(ResultSet rs,int row)throws SQLException{
        var request=json.readValue(rs.getString("parameters"),Request.class);
        var inputs=new Inputs(request.mode(),request.deviceIds()==null?0:request.deviceIds().size(),request.q(),request.type(),request.attached(),request.attachmentState(),request.sort(),request.direction(),request.verificationFrom(),request.verificationTo(),request.verificationState());
        var artifactId=rs.getObject("artifact_id",UUID.class);
        var artifact=artifactId==null?null:new ArtifactSummary(artifactId,rs.getString("filename"),rs.getLong("size_bytes"),rs.getString("sha256"),instant(rs,"retain_until"),rs.getBoolean("artifact_expired"));
        var retain=instant(rs,"input_retain_until");
        return new Stored(new Job(rs.getObject("id",UUID.class),"INVENTORY_EXPORT","XLSX",rs.getObject("requested_by",UUID.class),rs.getString("state"),rs.getInt("progress_current"),rs.getInt("progress_total"),
            instant(rs,"queued_at"),instant(rs,"started_at"),instant(rs,"finished_at"),instant(rs,"heartbeat_at"),inputs,json.readValue(rs.getString("source_metadata"),Metadata.class),rs.getString("snapshot_sha256"),retain,
            rs.getTimestamp("inputs_expired_at")!=null||!retain.isAfter(Instant.now()),rs.getString("error_code"),rs.getString("result_summary"),artifact),request,rs.getString("request_hash"),rs.getObject("run_token",UUID.class));
    }
    private Artifact mapArtifact(ResultSet rs,int row)throws SQLException{return new Artifact(rs.getObject("id",UUID.class),rs.getObject("job_id",UUID.class),rs.getString("relative_path"),rs.getString("filename"),rs.getLong("size_bytes"),rs.getString("sha256"),rs.getString("media_type"),instant(rs,"created_at"),instant(rs,"retain_until"),instant(rs,"expired_at"));}
    private static Instant instant(ResultSet rs,String name)throws SQLException{var t=rs.getTimestamp(name);return t==null?null:t.toInstant();}
    private static Instant instant(ResultSet rs,int index)throws SQLException{var t=rs.getTimestamp(index);return t==null?null:t.toInstant();}
}
