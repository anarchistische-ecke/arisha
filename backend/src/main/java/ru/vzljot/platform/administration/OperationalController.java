package ru.vzljot.platform.administration;

import static ru.vzljot.platform.administration.OperationalModels.*;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.identity.AuthenticatedUser;

@RestController
@RequestMapping("/api/v1/administration/operations")
@PreAuthorize("hasAuthority('integrations.manage')")
class OperationalController {
    final OperationalTelemetry telemetry;final OperationalAlertDelivery delivery;
    OperationalController(OperationalTelemetry telemetry,OperationalAlertDelivery delivery){this.telemetry=telemetry;this.delivery=delivery;}
    @GetMapping("/current") public Snapshot current(@AuthenticationPrincipal AuthenticatedUser actor){guard(actor);return safely(telemetry::collect);}
    @GetMapping("/alerts") public Delivery alerts(@AuthenticationPrincipal AuthenticatedUser actor){guard(actor);return safely(delivery::status);}
    @GetMapping("/history") public History history(@AuthenticationPrincipal AuthenticatedUser actor,
            @RequestParam(defaultValue="60") int limit,@RequestParam(required=false) String cursor){
        guard(actor);if(limit<1||limit>100)throw invalid();
        Instant before=null;if(cursor!=null)try{if(cursor.length()>40)throw invalid();before=Instant.parse(cursor);}catch(RuntimeException bad){throw invalid();}
        var cutoff=before;
        return safely(()->{
            var values=cutoff==null?telemetry.jdbc.query("SELECT payload::text,sampled_at FROM operational_telemetry ORDER BY sampled_at DESC LIMIT ?",(rs,n)->parse(rs.getString(1),rs.getTimestamp(2).toInstant()),limit+1)
                :telemetry.jdbc.query("SELECT payload::text,sampled_at FROM operational_telemetry WHERE sampled_at<? ORDER BY sampled_at DESC LIMIT ?",(rs,n)->parse(rs.getString(1),rs.getTimestamp(2).toInstant()),Timestamp.from(cutoff),limit+1);
            var items=values.stream().limit(limit).toList();return new History(items,values.size()>limit?items.getLast().sampledAt().toString():null);
        });
    }
    private Snapshot parse(String raw,Instant storedAt){
        var value=telemetry.json.readValue(raw,Snapshot.class);
        if(!storedAt.equals(value.sampledAt())||!Set.of("OK","WARNING","UNKNOWN").contains(value.state())
            ||!value.http().keySet().equals(Set.of("requests","serverErrors","meanDurationMs","maxDurationMs"))
            ||!value.jvm().keySet().equals(Set.of("heapUsedBytes","heapMaxBytes","liveThreads","uptimeSeconds","startedAtEpochSeconds","cpuUsage"))
            ||!value.jobs().keySet().equals(Set.of("readings","inventory"))
            ||!value.inventory().keySet().equals(new HashSet<>(java.util.stream.Stream.concat(java.util.stream.Stream.of("available","fullOwners"),OperationalTelemetry.INVENTORY_STATES.stream()).toList()))
            ||!OperationalTelemetry.INCIDENT_CODES.containsAll(value.reasonCodes())||value.outboxPending()<0||invalidAge(value.outboxOldestAgeSeconds()))throw new IllegalStateException("Operational history invalid");
        for(var map:List.of(value.http(),value.jvm(),value.inventory()))for(var item:map.values())
            if(item==null||(item.available()?(item.value()==null||!Double.isFinite(item.value())||item.value()<0):item.value()!=null))throw new IllegalStateException("Operational metric invalid");
        for(var queue:value.jobs().values())if(queue.queued()<0||queue.running()<0||queue.failedLastDay()<0||queue.succeededLastDay()<0||queue.cancelledLastDay()<0||queue.staleRunning()<0||invalidAge(queue.oldestQueuedAgeSeconds())||invalidAge(queue.oldestRunningAgeSeconds()))throw new IllegalStateException("Operational queue invalid");
        return value;
    }
    private static boolean invalidAge(Double age){return age!=null&&(!Double.isFinite(age)||age<0);}
    void guard(AuthenticatedUser actor){
        if(actor==null||actor.forcePasswordChange()||!Boolean.TRUE.equals(safely(()->telemetry.jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM app_user u JOIN user_role r ON r.user_id=u.id WHERE u.id=? AND u.enabled AND NOT u.force_password_change AND r.role_code='ADMINISTRATOR')",Boolean.class,actor.userId()))))throw new ApiException(HttpStatus.FORBIDDEN,"ACCESS_DENIED","Недостаточно прав для мониторинга.");
    }
    static <T>T safely(java.util.function.Supplier<T> query){try{return query.get();}catch(RuntimeException unavailable){throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE,"OPERATIONAL_DATA_UNAVAILABLE","Сведения мониторинга недоступны. Последние данные могут быть устаревшими.");}}
    static ApiException invalid(){return new ApiException(HttpStatus.UNPROCESSABLE_ENTITY,"VALIDATION_FAILED","Укажите размер страницы 1–100 и корректный курсор мониторинга.");}
}
