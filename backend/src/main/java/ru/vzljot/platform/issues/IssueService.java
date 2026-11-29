package ru.vzljot.platform.issues;

import static ru.vzljot.platform.issues.IssueModels.*;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.common.Sha256;
import ru.vzljot.platform.history.HistoryWriter;
import ru.vzljot.platform.identity.AuthenticatedUser;
import ru.vzljot.platform.identity.RoleCode;
import ru.vzljot.platform.operations.OperationalActorGuard;
import ru.vzljot.platform.operations.OperationalDictionaryService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Service
@PreAuthorize("hasAuthority('inventory.read')")
public class IssueService {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final IssueFields fields;
    private final OperationalActorGuard actors;
    private final HistoryWriter history;
    private final Clock clock;
    private final OperationalDictionaryService dictionaries;
    IssueService(JdbcTemplate jdbc,ObjectMapper json,IssueFields fields,OperationalActorGuard actors,HistoryWriter history,Clock clock,OperationalDictionaryService dictionaries) {
        this.jdbc=jdbc;this.json=json;this.fields=fields;this.actors=actors;this.history=history;this.clock=clock;this.dictionaries=dictionaries;
    }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Issue get(UUID id) {
        return find(id).orElseThrow(()->new ApiException(HttpStatus.NOT_FOUND,"ISSUE_NOT_FOUND","Неисправность не найдена."));
    }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Optional<Issue> find(UUID id) {
        return jdbc.query("SELECT i.*,u.display_name assignee_name FROM issue i LEFT JOIN app_user u ON u.id=i.assignee_user_id WHERE i.id=?",this::issue,id)
            .stream().findFirst();
    }
    @Transactional
    @PreAuthorize("hasAuthority('issues.edit')")
    public Issue create(AuthenticatedUser actor,String key,Create request) {
        var replay=receipt(actor,key,"CREATE",null,request,Issue.class);if(replay!=null)return replay;
        if(request==null || request.uuteId()==null)throw invalid();
        reason(request.reason());
        var observed=clock.instant();var detected=request.detectedAt()==null?observed:request.detectedAt();
        if(detected.isAfter(observed) || detected.isBefore(Instant.parse("0001-01-01T00:00:00Z")))
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY,"ISSUE_DETECTION_INVALID","Укажите существующее время обнаружения, не позднее текущего.");
        relation(request.uuteId(),request.deviceId());
        assignee(actor,request.assigneeId());
        var values=fields.apply(Map.of(),request.fields(),true);var id=UUID.randomUUID();var now=ts();
        jdbc.update("""
            INSERT INTO issue(id,uute_binding_id,device_id,state,assignee_user_id,field_values,detected_at,origin,created_by,updated_by,created_at,updated_at)
            VALUES (?,?,?,'OPEN',?,?::jsonb,?,'APPLICATION',?,?,?,?)
            """,id,request.uuteId(),request.deviceId(),request.assigneeId(),json.writeValueAsString(values),Timestamp.from(detected),actor.userId(),actor.userId(),now,now);
        var after=get(id);var event=event(actor,"ISSUE_CREATED",null,after,request.reason(),Map.of());
        save(actor,key,"CREATE",null,request,id,after,event);return after;
    }
    @Transactional
    @PreAuthorize("hasAuthority('issues.edit')")
    public Issue edit(AuthenticatedUser actor,UUID id,String key,Edit request) {
        var replay=receipt(actor,key,"EDIT",id,request,Issue.class);if(replay!=null)return replay;
        if(request==null || request.changes()==null || request.changeAssignee()==null
            || !request.changeAssignee() && request.assigneeId()!=null)throw invalid();
        reason(request.reason());var before=locked(id,request.expectedVersion());
        if(IssuePolicy.terminal(before.state()))throw ApiException.conflict("ISSUE_TERMINAL","Для изменения устранённой неисправности сначала возобновите работу. Отменённые записи сохраняются в истории.",before);
        var values=fields.apply(before.fields(),request.changes(),false);
        var assigned=before.assigneeId();
        if(request.changeAssignee()) {
            actors.lock(actor,"issues.assign");assigned=request.assigneeId();
            if(!Objects.equals(assigned,before.assigneeId()))assignee(actor,assigned);
        }
        if(values.equals(before.fields()) && Objects.equals(assigned,before.assigneeId()))throw unchanged();
        jdbc.update("UPDATE issue SET field_values=?::jsonb,assignee_user_id=?,version=version+1,updated_by=?,updated_at=? WHERE id=?",
            json.writeValueAsString(values),assigned,actor.userId(),ts(),id);
        var after=get(id);var event=event(actor,"ISSUE_UPDATED",before,after,request.reason(),Map.of());
        save(actor,key,"EDIT",id,request,id,after,event);return after;
    }
    @Transactional
    @PreAuthorize("hasAuthority('issues.edit')")
    public Issue transition(AuthenticatedUser actor,UUID id,String key,Transition request) {
        var replay=receipt(actor,key,"TRANSITION",id,request,Issue.class);if(replay!=null)return replay;
        if(request==null)throw invalid();var before=locked(id,request.expectedVersion());
        IssuePolicy.transition(before.state(),request.state(),request.reason(),request.resolutionSummary());
        IssueFields.text(request.verificationResult(),4000,false,"Проверьте текст результата проверки.");
        if(!"RESOLVED".equals(request.state()) && (request.resolutionSummary()!=null || request.verificationResult()!=null))throw invalid();
        var values=new TreeMap<>(before.fields());var resolved="RESOLVED".equals(request.state());
        if(resolved) {
            values.remove("verificationResult");
            values.put("resolutionSummary",json.valueToTree(request.resolutionSummary()));
            if(request.verificationResult()!=null && !request.verificationResult().isBlank())values.put("verificationResult",json.valueToTree(request.verificationResult()));
        } else {values.remove("resolutionSummary");values.remove("verificationResult");}
        var now=ts();
        jdbc.update("UPDATE issue SET state=?,field_values=?::jsonb,resolved_at=?,version=version+1,updated_by=?,updated_at=? WHERE id=?",
            request.state(),json.writeValueAsString(values),resolved?now:null,actor.userId(),now,id);
        var after=get(id);var event=event(actor,"ISSUE_STATE_CHANGED",before,after,request.reason(),Map.of());
        jdbc.update("""
            INSERT INTO issue_transition(id,issue_id,from_state,to_state,actor_user_id,reason,resolution_summary,verification_result,event_id,created_at)
            VALUES (?,?,?,?,?,?,?,?,?,?)
            """,UUID.randomUUID(),id,before.state(),after.state(),actor.userId(),request.reason().strip(),request.resolutionSummary(),request.verificationResult(),event,now);
        save(actor,key,"TRANSITION",id,request,id,after,event);return after;
    }
    @Transactional
    @PreAuthorize("hasAuthority('issues.edit')")
    public Comment comment(AuthenticatedUser actor,UUID id,String key,CommentRequest request) {
        var replay=receipt(actor,key,"COMMENT",id,request,Comment.class);if(replay!=null)return replay;
        if(request==null || request.workLog()==null)throw invalid();
        IssueFields.text(request.body(),10000,true,"Введите комментарий или запись о выполненной работе.");
        var before=locked(id,request.expectedVersion());var comment=UUID.randomUUID();var now=ts();
        jdbc.update("UPDATE issue SET version=version+1,updated_by=?,updated_at=? WHERE id=?",actor.userId(),now,id);
        var after=get(id);var event=event(actor,"ISSUE_COMMENT_ADDED",before,after,"Добавлена запись в журнал неисправности.",
            Map.of("commentId",comment,"commentBody",request.body(),"workLog",request.workLog()));
        jdbc.update("INSERT INTO issue_comment(id,issue_id,author_user_id,body,work_log,source,event_id,created_at) VALUES (?,?,?,?,?,'APPLICATION',?,?)",
            comment,id,actor.userId(),request.body(),request.workLog(),event,now);
        var response=jdbc.queryForObject("SELECT * FROM issue_comment WHERE id=?",(rs,n)->new Comment(comment,id,actor.userId(),rs.getString("body"),rs.getBoolean("work_log"),rs.getString("source"),rs.getTimestamp("created_at").toInstant(),after.version()),comment);
        save(actor,key,"COMMENT",id,request,id,response,event);return response;
    }
    private Issue locked(UUID id,Integer version) {
        if(id==null || version==null || version<0)throw invalid();
        jdbc.queryForList("SELECT id FROM issue WHERE id=? FOR UPDATE",id);
        var current=get(id);
        if(current.version()!=version)throw ApiException.conflict("ISSUE_VERSION_CONFLICT","Неисправность изменилась после открытия. Ваши изменения не сохранены. Сравните актуальные значения с вашим черновиком.",current);
        return current;
    }
    private void relation(UUID uute,UUID device) {
        var installations=jdbc.queryForList("SELECT n.installation_id FROM uute_binding b JOIN vz_node_ref n ON n.id=b.node_id WHERE b.id=?",UUID.class,uute);
        if(installations.size()!=1)throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY,"ISSUE_UUTE_REQUIRED","Выберите УУТЭ с проверенным сопоставлением.");
        // Relation readers coexist; topology publication/import still takes
        // this installation fence exclusively before changing membership.
        jdbc.queryForObject("SELECT pg_advisory_xact_lock_shared(7400941,?)",Object.class,installations.getFirst().hashCode());
        var rows=jdbc.queryForList("SELECT node_id FROM uute_binding WHERE id=? AND active AND review_state='REVIEWED' FOR SHARE",UUID.class,uute);
        if(rows.size()!=1)throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY,"ISSUE_UUTE_REQUIRED","Выберите действующий УУТЭ с проверенным сопоставлением.");
        if(device!=null && !Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT EXISTS(SELECT 1 FROM vz_node_equip_ref a JOIN vz_device_ref d ON d.id=a.device_id
              WHERE a.node_id=? AND a.device_id=? AND a.active AND d.active)
            """,Boolean.class,rows.getFirst(),device)))throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY,"ISSUE_DEVICE_MISMATCH","Выбранный прибор не входит в текущий состав УУТЭ.");
    }
    private void assignee(AuthenticatedUser actor,UUID assigned) {
        if(assigned==null)return;actors.lock(actor,"issues.assign");
        var roles=jdbc.queryForList("SELECT r.role_code FROM app_user u JOIN user_role r ON r.user_id=u.id WHERE u.id=? AND u.enabled",String.class,assigned);
        if(roles.stream().map(RoleCode::valueOf).noneMatch(role->role.permissions().contains("issues.edit")))
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY,"ISSUE_ASSIGNEE_UNAVAILABLE","Выберите действующего исполнителя с правом работы с неисправностями.");
    }
    private <T> T receipt(AuthenticatedUser actor,String key,String operation,UUID id,Object request,Class<T> type) {
        actors.lock(actor,"issues.edit");
        if(request==null || key==null || !key.matches("[A-Za-z0-9_-]{16,100}") || json.writeValueAsBytes(request).length>128*1024)throw invalid();
        var rows=jdbc.queryForList("SELECT request_sha256,response_snapshot FROM issue_command WHERE actor_user_id=? AND request_key=?",actor.userId(),key);
        if(rows.isEmpty())return null;
        if(!hash(operation,id,request).equals(rows.getFirst().get("request_sha256")))
            throw new ApiException(HttpStatus.CONFLICT,"ISSUE_KEY_REUSED","Этот ключ уже использован для другого изменения неисправности.");
        return json.readValue(rows.getFirst().get("response_snapshot").toString(),type);
    }
    private void save(AuthenticatedUser actor,String key,String operation,UUID target,Object request,UUID issue,Object response,UUID event) {
        jdbc.update("INSERT INTO issue_command(id,actor_user_id,request_key,request_sha256,issue_id,response_snapshot,event_id,created_at) VALUES (?,?,?,?,?,?::jsonb,?,?)",
            UUID.randomUUID(),actor.userId(),key,hash(operation,target,request),issue,json.writeValueAsString(response),event,ts());
    }
    private UUID event(AuthenticatedUser actor,String type,Issue before,Issue after,String reason,Map<String,Object> extra) {
        var now=clock.instant();var updated=new TreeMap<>(state(after));updated.putAll(extra);
        return history.record(new HistoryWriter.Change("ISSUE",after.id(),type,"APPLICATION",actor.userId(),now,"EXACT",null,now,
            before==null?null:state(before),updated,Map.of("reason",reason.strip(),"issueNumber",after.number(),"uuteId",after.uuteId(),
                "valueLabels",Map.of("before",labels(before),"after",labels(after))),Map.of()));
    }
    private Map<String,String> labels(Issue issue) {
        if(issue==null)return Map.of();var result=new TreeMap<String,String>();
        IssueFields.DICTIONARIES.forEach((field,dictionary)->{
            var value=issue.fields().get(field);if(value!=null && value.isString()) {
                var entry=dictionaries.find(dictionary,value.asText());if(entry!=null)result.put(field,entry.label());
            }
        });
        if(issue.assigneeId()!=null) {
            var names=jdbc.queryForList("SELECT display_name FROM app_user WHERE id=?",String.class,issue.assigneeId());
            if(!names.isEmpty())result.put("assigneeId",names.getFirst());
        }
        return result;
    }
    private Map<String,Object> state(Issue issue) {
        var result=new TreeMap<String,Object>();result.putAll(issue.fields());
        result.put("uuteId",issue.uuteId());result.put("deviceId",issue.deviceId());result.put("state",issue.state());result.put("assigneeId",issue.assigneeId());
        result.put("detectedAt",issue.detectedAt());result.put("resolvedAt",issue.resolvedAt());result.put("version",issue.version());return result;
    }
    private String hash(String operation,UUID id,Object request) {
        return Sha256.hex(json.writeValueAsString(canonical(json.valueToTree(Arrays.asList(operation,id,request)))));
    }
    private Object canonical(JsonNode node) {
        if(node.isObject()) {var result=new TreeMap<String,Object>();node.properties().forEach(e->result.put(e.getKey(),canonical(e.getValue())));return result;}
        if(node.isArray()) {var result=new ArrayList<Object>();node.forEach(value->result.add(canonical(value)));return result;}
        return node;
    }
    private Issue issue(ResultSet rs,int row) throws SQLException {
        var values=new TreeMap<String,JsonNode>();json.readTree(rs.getString("field_values")).properties().forEach(e->values.put(e.getKey(),e.getValue()));
        var state=rs.getString("state");
        return new Issue(rs.getObject("id",UUID.class),rs.getLong("sequence_number"),rs.getObject("uute_binding_id",UUID.class),rs.getObject("device_id",UUID.class),state,
            rs.getObject("assignee_user_id",UUID.class),rs.getString("assignee_name"),Map.copyOf(values),rs.getInt("version"),rs.getTimestamp("detected_at").toInstant(),
            rs.getTimestamp("resolved_at")==null?null:rs.getTimestamp("resolved_at").toInstant(),rs.getString("origin"),rs.getObject("created_by",UUID.class),
            rs.getObject("updated_by",UUID.class),rs.getTimestamp("created_at").toInstant(),rs.getTimestamp("updated_at").toInstant(),IssuePolicy.next(state));
    }
    private Timestamp ts() {return Timestamp.from(clock.instant());}
    private void reason(String reason) {IssueFields.text(reason,2000,true,"Укажите причину изменения неисправности.");}
    private ApiException invalid() {return new ApiException(HttpStatus.UNPROCESSABLE_ENTITY,"ISSUE_INVALID","Проверьте версию, изменяемые поля и причину изменения неисправности.");}
    private ApiException unchanged() {return new ApiException(HttpStatus.UNPROCESSABLE_ENTITY,"ISSUE_UNCHANGED","Значения неисправности не изменились.");}
}
