package ru.vzljot.platform.issues;

import static ru.vzljot.platform.issues.IssueModels.*;
import java.nio.charset.StandardCharsets;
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
import ru.vzljot.platform.identity.RoleCode;
import tools.jackson.databind.ObjectMapper;

@Service
@PreAuthorize("hasAuthority('inventory.read')")
@Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
public class IssueReadService {
    public record Filter(String q,UUID uuteId,UUID deviceId,UUID assigneeId,String priority,String state,String category,
        String zhes,String rso,String dueFrom,String dueTo,String due) {}
    private final JdbcTemplate jdbc;
    private final IssueService issues;
    private final ObjectMapper json;
    private final Clock clock;
    IssueReadService(JdbcTemplate jdbc,IssueService issues,ObjectMapper json,Clock clock) {this.jdbc=jdbc;this.issues=issues;this.json=json;this.clock=clock;}
    public Page<Summary> list(Filter raw,String cursor,int limit) {
        size(limit);var f=normalize(raw);var today=LocalDate.ofInstant(clock.instant(),ZoneId.of("Europe/Moscow"));
        var scope=Sha256.hex("issue-list-v1|"+json.writeValueAsString(f));var position=cursor(cursor,scope);
        var where=new StringBuilder(" WHERE true");var args=new ArrayList<Object>();
        if(f.q()!=null) {
            where.append(" AND position(? in lower(concat_ws(' ', 'INC-' || i.sequence_number, i.field_values->>'description',a.canonical_full_path,n.name,d.name,d.serial)))>0");args.add(f.q().toLowerCase(Locale.ROOT));
        }
        condition(where,args,"i.uute_binding_id",f.uuteId());condition(where,args,"i.device_id",f.deviceId());condition(where,args,"i.assignee_user_id",f.assigneeId());
        if("ACTIVE".equals(f.state()))where.append(" AND i.state NOT IN ('RESOLVED','CANCELLED')");else condition(where,args,"i.state",f.state());
        if("HIGH_OR_CRITICAL".equals(f.priority()))where.append(" AND i.field_values->>'priority' IN ('HIGH','CRITICAL')");else condition(where,args,"i.field_values->>'priority'",f.priority());
        condition(where,args,"i.field_values->>'categoryCode'",f.category());
        if(f.zhes()!=null) {where.append(" AND lower(p.zhes)=lower(?)");args.add(f.zhes());}
        if(f.rso()!=null) {where.append(" AND lower(p.rso)=lower(?)");args.add(f.rso());}
        if(f.dueFrom()!=null) {where.append(" AND i.field_values->>'dueDate'>=?");args.add(f.dueFrom());}
        if(f.dueTo()!=null) {where.append(" AND i.field_values->>'dueDate'<=?");args.add(f.dueTo());}
        if("MISSING".equals(f.due()))where.append(" AND i.field_values->>'dueDate' IS NULL");
        if("DATED".equals(f.due()))where.append(" AND i.field_values->>'dueDate' IS NOT NULL");
        if("OVERDUE".equals(f.due())) {where.append(" AND i.state NOT IN ('RESOLVED','CANCELLED') AND i.field_values->>'dueDate'<?");args.add(today.toString());}
        String joins="""
             FROM issue i JOIN uute_binding b ON b.id=i.uute_binding_id JOIN vz_node_ref n ON n.id=b.node_id
             LEFT JOIN vz_address_ref a ON a.id=n.address_id LEFT JOIN vz_measure_scheme_ref s ON s.id=b.measure_scheme_id
             LEFT JOIN vz_device_ref d ON d.id=i.device_id LEFT JOIN uute_reference_profile p ON p.uute_binding_id=b.id
             LEFT JOIN app_user u ON u.id=i.assignee_user_id
             LEFT JOIN operational_dictionary c ON c.dictionary_key='issueCategory' AND c.entry_code=i.field_values->>'categoryCode'
            """;
        long total=jdbc.queryForObject("SELECT count(*)"+joins+where,Long.class,args.toArray());
        if(position!=null) {where.append(" AND (i.created_at,i.id)<(?,?)");args.add(Timestamp.from(position.at()));args.add(position.id());}
        args.add(limit+1);
        var rows=jdbc.query("""
            SELECT i.id,i.sequence_number,i.uute_binding_id,i.device_id,a.canonical_full_path,n.name node_name,s.name scheme_name,
              d.name device_name,d.serial,i.state,i.assignee_user_id,u.display_name assignee_name,i.version,i.created_at,
              left(i.field_values->>'description',600) description,i.field_values->>'priority' priority,
              i.field_values->>'categoryCode' category_code,c.label category_label,i.field_values->>'dueDate' due_date
            """+joins+where+" ORDER BY i.created_at DESC,i.id DESC LIMIT ?",(rs,row)-> {
                var due=rs.getString("due_date");var state=rs.getString("state");
                return new Summary(rs.getObject("id",UUID.class),rs.getLong("sequence_number"),rs.getObject("uute_binding_id",UUID.class),rs.getObject("device_id",UUID.class),
                    rs.getString("canonical_full_path"),rs.getString("node_name"),rs.getString("scheme_name"),rs.getString("device_name"),rs.getString("serial"),rs.getString("description"),state,
                    rs.getString("priority"),rs.getString("category_code"),rs.getString("category_label"),rs.getObject("assignee_user_id",UUID.class),rs.getString("assignee_name"),due,
                    due!=null && due.compareTo(today.toString())<0 && !IssuePolicy.terminal(state),rs.getInt("version"),rs.getTimestamp("created_at").toInstant());
            },args.toArray());
        var items=rows.stream().limit(limit).toList();var last=items.isEmpty()?null:items.getLast();
        return new Page<>(items,rows.size()>limit?encode(scope,last.createdAt(),last.id()):null,total);
    }
    public Page<CommentEntry> comments(UUID id,String cursor,int limit) {
        size(limit);issues.get(id);var scope=Sha256.hex("issue-comments-v1|"+id);var position=cursor(cursor,scope);
        var args=new ArrayList<Object>();args.add(id);var where=" WHERE c.issue_id=?";
        if(position!=null) {where+=" AND (c.created_at,c.id)<(?,?)";args.add(Timestamp.from(position.at()));args.add(position.id());}
        args.add(limit+1);
        var rows=jdbc.query("""
            SELECT c.*,u.display_name author_name,(e.after_values->>'version')::integer issue_version
            FROM issue_comment c LEFT JOIN app_user u ON u.id=c.author_user_id JOIN change_event e ON e.id=c.event_id
            """+where+" ORDER BY c.created_at DESC,c.id DESC LIMIT ?",(rs,n)->new CommentEntry(
                new Comment(rs.getObject("id",UUID.class),id,rs.getObject("author_user_id",UUID.class),rs.getString("body"),rs.getBoolean("work_log"),rs.getString("source"),rs.getTimestamp("created_at").toInstant(),rs.getObject("issue_version",Integer.class)),rs.getString("author_name")),args.toArray());
        var items=rows.stream().limit(limit).toList();var last=items.isEmpty()?null:items.getLast().comment();
        return new Page<>(items,rows.size()>limit?encode(scope,last.createdAt(),last.id()):null,jdbc.queryForObject("SELECT count(*) FROM issue_comment WHERE issue_id=?",Long.class,id));
    }
    public Page<TransitionEntry> transitions(UUID id,String cursor,int limit) {
        size(limit);issues.get(id);var scope=Sha256.hex("issue-transitions-v1|"+id);var position=cursor(cursor,scope);
        var args=new ArrayList<Object>();args.add(id);var where=" WHERE t.issue_id=?";
        if(position!=null) {where+=" AND (t.created_at,t.id)<(?,?)";args.add(Timestamp.from(position.at()));args.add(position.id());}
        args.add(limit+1);
        var rows=jdbc.query("SELECT t.*,u.display_name actor_name FROM issue_transition t LEFT JOIN app_user u ON u.id=t.actor_user_id"+where+" ORDER BY t.created_at DESC,t.id DESC LIMIT ?",
            (rs,n)->new TransitionEntry(rs.getObject("id",UUID.class),rs.getString("from_state"),rs.getString("to_state"),rs.getObject("actor_user_id",UUID.class),rs.getString("actor_name"),rs.getString("source"),
                rs.getString("reason"),rs.getString("resolution_summary"),rs.getString("verification_result"),rs.getTimestamp("created_at").toInstant()),args.toArray());
        var items=rows.stream().limit(limit).toList();var last=items.isEmpty()?null:items.getLast();
        return new Page<>(items,rows.size()>limit?encode(scope,last.createdAt(),last.id()):null,jdbc.queryForObject("SELECT count(*) FROM issue_transition WHERE issue_id=?",Long.class,id));
    }
    public Assignees assignees(String query) {
        var q=text(query,200);var roles=Arrays.stream(RoleCode.values()).filter(r->r.permissions().contains("issues.edit")).map(Enum::name).toList();
        var args=new ArrayList<Object>(roles);var roleSlots=String.join(",",Collections.nCopies(roles.size(),"?"));
        String where=" WHERE can_assign OR has_history";
        if(q!=null) {where=" WHERE (can_assign OR has_history) AND position(? in lower(username || ' ' || display_name))>0";args.add(q.toLowerCase(Locale.ROOT));}
        var rows=jdbc.query("""
            WITH candidates AS (SELECT u.id,u.username,u.display_name,
              u.enabled AND EXISTS(SELECT 1 FROM user_role r WHERE r.user_id=u.id AND r.role_code IN (
            """+roleSlots+"""
              )) can_assign,EXISTS(SELECT 1 FROM issue i WHERE i.assignee_user_id=u.id) has_history FROM app_user u)
            SELECT * FROM candidates
            """+where+" ORDER BY lower(display_name),id LIMIT 101",(rs,n)->new Assignee(rs.getObject("id",UUID.class),rs.getString("username"),rs.getString("display_name"),rs.getBoolean("can_assign")),args.toArray());
        return new Assignees(rows.stream().limit(100).toList(),rows.size()>100);
    }
    private Filter normalize(Filter f) {
        if(f==null)f=new Filter(null,null,null,null,null,null,null,null,null,null,null,null);
        var priority=text(f.priority(),40);var state=text(f.state(),40);var due=text(f.due(),40);var category=text(f.category(),64);
        if(priority!=null && !IssuePolicy.PRIORITIES.contains(priority) && !priority.equals("HIGH_OR_CRITICAL")
            || state!=null && !IssuePolicy.STATES.contains(state) && !state.equals("ACTIVE")
            || due!=null && !Set.of("OVERDUE","MISSING","DATED").contains(due)
            || category!=null && !category.matches("[A-Z][A-Z0-9_]{0,63}"))throw invalid();
        var from=date(f.dueFrom());var to=date(f.dueTo());
        if(from!=null && to!=null && from.compareTo(to)>0 || "MISSING".equals(due) && (from!=null || to!=null))throw invalid();
        return new Filter(text(f.q(),200),f.uuteId(),f.deviceId(),f.assigneeId(),priority,state,category,text(f.zhes(),200),text(f.rso(),200),from,to,due);
    }
    private String text(String text,int max) {if(text==null || text.isBlank())return null;if(text.length()>max || text.indexOf('\0')>=0)throw invalid();return text.strip();}
    private String date(String value) {
        var v=text(value,10);if(v==null)return null;
        try {if(!v.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}") || LocalDate.parse(v).getYear()<1)throw invalid();return v;}
        catch(java.time.format.DateTimeParseException malformed) {throw invalid();}
    }
    private void condition(StringBuilder sql,List<Object> args,String name,Object value) {if(value!=null){sql.append(" AND ").append(name).append("=?");args.add(value);}}
    private record Cursor(Instant at,UUID id) {}
    private Cursor cursor(String value,String scope) {
        if(value==null)return null;
        try {
            var prefix="v1."+scope+".";if(value.length()>512 || !value.startsWith(prefix))throw new IllegalArgumentException();
            var parts=new String(Base64.getUrlDecoder().decode(value.substring(prefix.length())),StandardCharsets.UTF_8).split("\\|",-1);
            if(parts.length!=2)throw new IllegalArgumentException();var at=Instant.parse(parts[0]);
            if(at.isBefore(Instant.parse("0001-01-01T00:00:00Z")) || at.isAfter(Instant.parse("9999-12-31T23:59:59.999999999Z")))throw new IllegalArgumentException();
            return new Cursor(at,UUID.fromString(parts[1]));
        } catch(RuntimeException invalid) {throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY,"INVALID_CURSOR","Курсор неисправностей недействителен. Начните с первой страницы.");}
    }
    private String encode(String scope,Instant at,UUID id) {return "v1."+scope+"."+Base64.getUrlEncoder().withoutPadding().encodeToString((at+"|"+id).getBytes(StandardCharsets.UTF_8));}
    private void size(int limit) {if(limit<1 || limit>100)throw invalid();}
    private ApiException invalid() {return new ApiException(HttpStatus.UNPROCESSABLE_ENTITY,"ISSUE_FILTER_INVALID","Проверьте фильтры и размер страницы неисправностей.");}
}
