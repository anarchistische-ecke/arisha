package ru.vzljot.platform.issues;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.*;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import ru.vzljot.platform.common.ApiException;

/** Read-only projections: never infer operational state or promote retained Sheet cells. */
@Service
@PreAuthorize("hasAuthority('inventory.read')")
@Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
public class IssueRollupService {
    static final int PREVIEW_LIMIT=5;
    private static final ZoneId MOSCOW=ZoneId.of("Europe/Moscow");
    private static final String ACTIVE="i.state NOT IN ('RESOLVED','CANCELLED')";
    private static final String PRIORITY="CASE i.field_values->>'priority' WHEN 'LOW' THEN 1 WHEN 'NORMAL' THEN 2 WHEN 'HIGH' THEN 3 WHEN 'CRITICAL' THEN 4 END";
    private final JdbcTemplate jdbc;
    private final Clock clock;
    IssueRollupService(JdbcTemplate jdbc,Clock clock) {this.jdbc=jdbc;this.clock=clock;}
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Batch(String entityType,Instant computedAt,int previewLimit,List<Rollup> items) {}
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Rollup(UUID entityId,long totalCount,long openCount,long resolvedCount,long cancelledCount,long overdueCount,
        String highestOpenPriority,String earliestDueDate,Instant lastUpdatedAt,int previewedActiveCount,boolean activeHasMore,
        String faultSummary,String requiredAction,String verificationResult,String materialNeed,String requiredEquipment,
        String procurementStatus,String workDateSummary,LastResolved lastResolved) {}
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record LastResolved(UUID id,long number,Instant resolvedAt,String resolutionSummary,String verificationResult) {}
    private record Counts(UUID id,long total,long open,long resolved,long cancelled,long overdue,Integer priority,String due,Instant updated) {}
    private record Preview(UUID entity,long number,String description,String action,String workResult,String materials,
        String equipment,String quantity,String procurement,String planned,String actual) {}

    public Batch get(String entityType,List<UUID> ids) {
        if(!Set.of("UUTE","DEVICE").contains(entityType==null?"":entityType) || ids==null || ids.isEmpty() || ids.size()>100
            || ids.stream().anyMatch(Objects::isNull) || new HashSet<>(ids).size()!=ids.size())
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY,"ISSUE_ROLLUP_SCOPE_INVALID","Выберите от 1 до 100 разных УУТЭ или приборов.");
        String relation="UUTE".equals(entityType)?"uute_binding_id":"device_id";
        String table="UUTE".equals(entityType)?"uute_binding":"vz_device_ref";
        String slots=String.join(",",Collections.nCopies(ids.size(),"?"));
        var now=clock.instant();String today=LocalDate.ofInstant(now,MOSCOW).toString();
        var args=new ArrayList<Object>();args.add(today);args.addAll(ids);
        var counts=jdbc.query("SELECT target.id entity_id,count(i.id) total_count,"+
            "count(i.id) FILTER(WHERE "+ACTIVE+") open_count,"+
            "count(i.id) FILTER(WHERE i.state='RESOLVED') resolved_count,"+
            "count(i.id) FILTER(WHERE i.state='CANCELLED') cancelled_count,"+
            "count(i.id) FILTER(WHERE "+ACTIVE+" AND i.field_values->>'dueDate'<?) overdue_count,"+
            "max("+PRIORITY+") FILTER(WHERE "+ACTIVE+") priority,"+
            "min(i.field_values->>'dueDate') FILTER(WHERE "+ACTIVE+") due_date,max(i.updated_at) updated_at "+
            "FROM "+table+" target LEFT JOIN issue i ON i."+relation+"=target.id WHERE target.id IN ("+slots+") GROUP BY target.id",
            (rs,n)->new Counts(rs.getObject("entity_id",UUID.class),rs.getLong("total_count"),rs.getLong("open_count"),rs.getLong("resolved_count"),
                rs.getLong("cancelled_count"),rs.getLong("overdue_count"),rs.getObject("priority",Integer.class),rs.getString("due_date"),instant(rs,"updated_at")),args.toArray());
        if(counts.size()!=ids.size())throw new ApiException(HttpStatus.NOT_FOUND,"ISSUE_ROLLUP_TARGET_NOT_FOUND","Один из выбранных объектов реестра не найден.");
        var previews=jdbc.query("""
            SELECT * FROM (
              SELECT i.%s entity_id,i.sequence_number,
                CASE WHEN length(i.field_values->>'description')>240 THEN left(i.field_values->>'description',239)||'…' ELSE i.field_values->>'description' END description,CASE WHEN length(i.field_values->>'requiredAction')>240 THEN left(i.field_values->>'requiredAction',239)||'…' ELSE i.field_values->>'requiredAction' END required_action,
                CASE WHEN length(i.field_values->>'workResult')>240 THEN left(i.field_values->>'workResult',239)||'…' ELSE i.field_values->>'workResult' END work_result,CASE WHEN length(i.field_values->>'materialRequirement')>240 THEN left(i.field_values->>'materialRequirement',239)||'…' ELSE i.field_values->>'materialRequirement' END materials,
                CASE WHEN length(i.field_values->>'equipmentName')>240 THEN left(i.field_values->>'equipmentName',239)||'…' ELSE i.field_values->>'equipmentName' END equipment,i.field_values->>'equipmentQuantity' quantity,
                coalesce(d.label,i.field_values->>'procurementCode') procurement,
                i.field_values->>'plannedWorkDate' planned,i.field_values->>'actualWorkDate' actual,
                row_number() OVER(PARTITION BY i.%s ORDER BY %s DESC NULLS LAST,
                  i.field_values->>'dueDate' ASC NULLS LAST,i.created_at DESC,i.id DESC) position
              FROM issue i LEFT JOIN operational_dictionary d ON d.dictionary_key='issueProcurement'
                AND d.entry_code=i.field_values->>'procurementCode'
              WHERE %s AND i.%s IN (%s)
            ) bounded WHERE position<=%d ORDER BY entity_id,position
            """.formatted(relation,relation,PRIORITY,ACTIVE,relation,slots,PREVIEW_LIMIT),
            (rs,n)->new Preview(rs.getObject("entity_id",UUID.class),rs.getLong("sequence_number"),rs.getString("description"),
                rs.getString("required_action"),rs.getString("work_result"),rs.getString("materials"),rs.getString("equipment"),
                rs.getString("quantity"),rs.getString("procurement"),rs.getString("planned"),rs.getString("actual")),ids.toArray());
        var latest=jdbc.query("""
            SELECT * FROM (
              SELECT i.%s entity_id,i.id,i.sequence_number,i.resolved_at,
                CASE WHEN length(i.field_values->>'resolutionSummary')>400 THEN left(i.field_values->>'resolutionSummary',399)||'…' ELSE i.field_values->>'resolutionSummary' END resolution_summary,
                CASE WHEN length(i.field_values->>'verificationResult')>400 THEN left(i.field_values->>'verificationResult',399)||'…' ELSE i.field_values->>'verificationResult' END verification_result,
                row_number() OVER(PARTITION BY i.%s ORDER BY i.resolved_at DESC,i.id DESC) position
              FROM issue i WHERE i.state='RESOLVED' AND i.%s IN (%s)
            ) bounded WHERE position=1
            """.formatted(relation,relation,relation,slots),(rs,n)->Map.entry(rs.getObject("entity_id",UUID.class),
                new LastResolved(rs.getObject("id",UUID.class),rs.getLong("sequence_number"),instant(rs,"resolved_at"),
                    rs.getString("resolution_summary"),rs.getString("verification_result"))),ids.toArray());
        var byId=new HashMap<UUID,Counts>();counts.forEach(c->byId.put(c.id(),c));
        var byEntity=new HashMap<UUID,List<Preview>>();previews.forEach(p->byEntity.computeIfAbsent(p.entity(),unused->new ArrayList<>()).add(p));
        var resolved=new HashMap<UUID,LastResolved>();latest.forEach(e->resolved.put(e.getKey(),e.getValue()));
        var result=new ArrayList<Rollup>();
        for(var id:ids) {
            var c=byId.get(id);var rows=byEntity.getOrDefault(id,List.of());var closed=resolved.get(id);
            String verification=join(rows,Preview::workResult);
            if(closed!=null) {
                String note=closed.verificationResult()==null?closed.resolutionSummary():closed.verificationResult();
                if(note!=null)verification=append(verification,"INC-"+closed.number()+" (устранена "+LocalDate.ofInstant(closed.resolvedAt(),MOSCOW)+"): "+note);
            }
            result.add(new Rollup(id,c.total(),c.open(),c.resolved(),c.cancelled(),c.overdue(),priority(c.priority()),c.due(),c.updated(),rows.size(),c.open()>rows.size(),
                join(rows,Preview::description),join(rows,Preview::action),verification,join(rows,Preview::materials),
                join(rows,p->p.equipment()==null?null:p.equipment()+(p.quantity()==null?"":" × "+p.quantity())),join(rows,Preview::procurement),
                join(rows,p->p.planned()==null && p.actual()==null?null:(p.planned()==null?"":"план: "+p.planned())+(p.actual()==null?"":(p.planned()==null?"":"; ")+"факт: "+p.actual())),closed));
        }
        return new Batch(entityType,now,PREVIEW_LIMIT,List.copyOf(result));
    }
    private static String join(List<Preview> rows,java.util.function.Function<Preview,String> value) {
        var result=new ArrayList<String>();
        for(var row:rows) {var text=value.apply(row);if(text!=null && !text.isBlank())result.add("INC-"+row.number()+": "+text);}
        return result.isEmpty()?null:String.join("\n",result);
    }
    private static String append(String before,String after) {return before==null?after:before+"\n"+after;}
    private static String priority(Integer rank) {return rank==null?null:switch(rank) {case 1->"LOW";case 2->"NORMAL";case 3->"HIGH";case 4->"CRITICAL";default->throw new IllegalStateException("Invalid issue priority aggregate");};}
    private static Instant instant(ResultSet rs,String name) throws SQLException {var value=rs.getTimestamp(name);return value==null?null:value.toInstant();}
}
