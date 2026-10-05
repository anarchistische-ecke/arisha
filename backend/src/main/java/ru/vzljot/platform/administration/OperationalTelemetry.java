package ru.vzljot.platform.administration;

import static ru.vzljot.platform.administration.OperationalModels.*;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.lang.management.ManagementFactory;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** Observes only local aggregates; no source capture, user data or tag values leave this boundary. */
@Component
class OperationalTelemetry {
    static final int MAX_SAMPLES=20160;
    static final List<String> INVENTORY_STATES=List.of("owner_conflict","activation_conflict","paused","epoch_mismatch",
        "never_refreshed","clock_invalid","failed","snapshot_invalid","stale","fresh");
    static final Set<String> INCIDENT_CODES=Set.of("INVENTORY_OWNER_CONFLICT","INVENTORY_ACTIVATION_CONFLICT",
        "INVENTORY_EPOCH_MISMATCH","INVENTORY_NEVER_REFRESHED","INVENTORY_CLOCK_INVALID","INVENTORY_FAILED",
        "INVENTORY_SNAPSHOT_INVALID","INVENTORY_STALE","INVENTORY_DIAGNOSTICS_UNAVAILABLE",
        "EXPORT_WORKER_STALE","EXPORT_QUEUE_STALE","HTTP_SERVER_ERRORS");
    final JdbcTemplate jdbc;final MeterRegistry metrics;final Clock clock;final ObjectMapper json;
    final TransactionTemplate transactions;final TransactionTemplate reads;final boolean schedulerEnabled;
    OperationalTelemetry(JdbcTemplate jdbc,MeterRegistry metrics,Clock clock,ObjectMapper json,
            TransactionTemplate transactions,@org.springframework.beans.factory.annotation.Value("${app.operations.sampling-enabled:true}") boolean enabled){
        this.jdbc=new JdbcTemplate(Objects.requireNonNull(jdbc.getDataSource()));this.jdbc.setQueryTimeout(5);
        this.metrics=metrics;this.clock=clock;this.json=json;
        this.transactions=new TransactionTemplate(Objects.requireNonNull(transactions.getTransactionManager()));
        this.transactions.setTimeout(10);this.schedulerEnabled=enabled;
        this.reads=new TransactionTemplate(Objects.requireNonNull(transactions.getTransactionManager()));
        this.reads.setReadOnly(true);this.reads.setTimeout(5);this.reads.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }
    @Scheduled(scheduler="operationalTelemetryScheduler",fixedDelayString="${app.operations.sample-delay-ms:60000}",initialDelayString="${app.operations.sample-delay-ms:60000}")
    void scheduledSample(){if(schedulerEnabled)try{sample();}catch(RuntimeException failed){org.slf4j.LoggerFactory.getLogger(getClass()).warn("Operational sample unavailable");}}
    Snapshot collect(){return reads.execute(status->aggregate());}
    private Snapshot aggregate(){
        var now=clock.instant().truncatedTo(java.time.temporal.ChronoUnit.MICROS);var queues=new LinkedHashMap<String,JobQueue>();
        queues.put("readings",queue("reading_export_job",now));queues.put("inventory",queue("inventory_export_job",now));
        var outbox=jdbc.queryForMap("SELECT count(*) AS pending,min(created_at) AS oldest FROM outbox_event WHERE published_at IS NULL");
        var http=http();var jvm=jvm();var inventory=new LinkedHashMap<String,MetricValue>();
        inventory.put("available",gauge("vzljot.inventory.diagnostics.available",null));
        inventory.put("fullOwners",gauge("vzljot.inventory.full.owners",null));
        for(var state:INVENTORY_STATES)inventory.put(state,gauge("vzljot.inventory.health",state));
        var reasons=new TreeSet<String>();
        if(!inventory.get("available").available()||inventory.get("available").value()!=1)reasons.add("INVENTORY_DIAGNOSTICS_UNAVAILABLE");
        else for(var state:INVENTORY_STATES)if(!Set.of("paused","fresh").contains(state)&&inventory.get(state).available()&&inventory.get(state).value()>0)
            reasons.add("INVENTORY_"+state.toUpperCase(Locale.ROOT));
        if(queues.values().stream().anyMatch(queue->queue.staleRunning()>0))reasons.add("EXPORT_WORKER_STALE");
        if(queues.values().stream().anyMatch(queue->queue.oldestQueuedAgeSeconds()!=null&&queue.oldestQueuedAgeSeconds()>=300))reasons.add("EXPORT_QUEUE_STALE");
        if(Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM operational_incident WHERE code='HTTP_SERVER_ERRORS' AND active)",Boolean.class)))reasons.add("HTTP_SERVER_ERRORS");
        // HTTP counters are cumulative per process. The persisted incident represents the last sampling window.
        String state=reasons.isEmpty()?"OK":reasons.contains("INVENTORY_DIAGNOSTICS_UNAVAILABLE")?"UNKNOWN":"WARNING";
        return new Snapshot(now,state,Collections.unmodifiableMap(http),Collections.unmodifiableMap(jvm),
            Collections.unmodifiableMap(queues),((Number)outbox.get("pending")).longValue(),age(outbox.get("oldest"),now),
            Collections.unmodifiableMap(inventory),List.copyOf(reasons));
    }
    Snapshot sample(){
        var snapshot=collect();
        return transactions.execute(status->{
            if(!Boolean.TRUE.equals(jdbc.queryForObject("SELECT pg_try_advisory_xact_lock(7246031601)",Boolean.class)))return snapshot;
            var last=jdbc.query("SELECT payload::text FROM operational_telemetry ORDER BY sampled_at DESC LIMIT 1",(rs,n)->json.readValue(rs.getString(1),Snapshot.class));
            if(!last.isEmpty()&&!snapshot.sampledAt().isAfter(last.getFirst().sampledAt()))throw new IllegalStateException("Operational clock did not advance");
            var reasons=new TreeSet<>(snapshot.reasonCodes());reasons.remove("HTTP_SERVER_ERRORS");
            var current=snapshot.http().get("serverErrors");
            if(last.isEmpty()&&current.available()&&current.value()>0)reasons.add("HTTP_SERVER_ERRORS");
            if(!last.isEmpty()){
                var previous=last.getFirst().http().get("serverErrors");
                var oldStart=last.getFirst().jvm().get("startedAtEpochSeconds");var start=snapshot.jvm().get("startedAtEpochSeconds");
                if(previous.available()&&current.available()&&oldStart.available()&&start.available()
                    &&(!start.value().equals(oldStart.value())?current.value()>0:current.value()>previous.value()))reasons.add("HTTP_SERVER_ERRORS");
            }
            var observed=new Snapshot(snapshot.sampledAt(),reasons.isEmpty()?"OK":reasons.contains("INVENTORY_DIAGNOSTICS_UNAVAILABLE")?"UNKNOWN":"WARNING",
                snapshot.http(),snapshot.jvm(),snapshot.jobs(),snapshot.outboxPending(),snapshot.outboxOldestAgeSeconds(),snapshot.inventory(),List.copyOf(reasons));
            if(json.writeValueAsBytes(observed).length>8192)throw new IllegalStateException("Operational aggregate too large");
            jdbc.update("INSERT INTO operational_telemetry(sampled_at,payload) VALUES (?,?::jsonb)",Timestamp.from(observed.sampledAt()),json.writeValueAsString(observed));
            incidents(observed);
            jdbc.update("DELETE FROM operational_telemetry WHERE sampled_at<?",Timestamp.from(observed.sampledAt().minusSeconds(14*86400L)));
            jdbc.update("DELETE FROM operational_telemetry WHERE sampled_at IN (SELECT sampled_at FROM operational_telemetry ORDER BY sampled_at DESC OFFSET ?)",MAX_SAMPLES);
            // Closed/superseded observations expire; current pending delivery is bounded per fixed reason code.
            jdbc.update("DELETE FROM operational_alert WHERE coalesce(delivered_at,superseded_at)<?",Timestamp.from(observed.sampledAt().minusSeconds(14*86400L)));
            jdbc.update("DELETE FROM operational_alert WHERE id IN (SELECT id FROM operational_alert WHERE delivered_at IS NOT NULL OR superseded_at IS NOT NULL ORDER BY created_at DESC,id DESC OFFSET 1000)");
            return observed;
        });
    }
    void incidents(Snapshot snapshot){
        for(var code:new TreeSet<>(INCIDENT_CODES)){
            boolean active=snapshot.reasonCodes().contains(code);
            var rows=jdbc.query("SELECT active,generation FROM operational_incident WHERE code=? FOR UPDATE",(rs,n)->new Object[]{rs.getBoolean(1),rs.getLong(2)},code);
            if(rows.isEmpty()&&!active)continue;
            if(!rows.isEmpty()&&(Boolean)rows.getFirst()[0]==active)continue;
            long generation=rows.isEmpty()?1:(Long)rows.getFirst()[1]+(active?1:0);
            jdbc.update("INSERT INTO operational_incident(code,active,generation,changed_at) VALUES (?,?,?,?) ON CONFLICT(code) DO UPDATE SET active=EXCLUDED.active,generation=EXCLUDED.generation,changed_at=EXCLUDED.changed_at",code,active,generation,Timestamp.from(snapshot.sampledAt()));
            // Preserve the newest transitions within a bounded queue even when a destination stays unavailable.
            jdbc.update("UPDATE operational_alert SET superseded_at=?,claim_token=NULL,claim_until=NULL WHERE code=? AND delivered_at IS NULL AND superseded_at IS NULL AND generation<?",Timestamp.from(snapshot.sampledAt()),code,Math.max(1,generation-9));
            jdbc.update("INSERT INTO operational_alert(id,code,generation,transition,created_at,next_attempt_at) VALUES (?,?,?,?,?,?)",UUID.randomUUID(),code,generation,active?"OPENED":"RECOVERED",Timestamp.from(snapshot.sampledAt()),Timestamp.from(snapshot.sampledAt()));
        }
    }
    private JobQueue queue(String table,Instant now){
        // table is one of the two literal internal constants above, never a request value.
        return jdbc.query("""
            SELECT count(*) FILTER(WHERE state='QUEUED'),count(*) FILTER(WHERE state='RUNNING'),
                count(*) FILTER(WHERE state='FAILED' AND finished_at>=?::timestamptz-interval '1 day'),
                count(*) FILTER(WHERE state='SUCCEEDED' AND finished_at>=?::timestamptz-interval '1 day'),
                count(*) FILTER(WHERE state='CANCELLED' AND finished_at>=?::timestamptz-interval '1 day'),
                min(queued_at) FILTER(WHERE state='QUEUED'),min(started_at) FILTER(WHERE state='RUNNING'),
                count(*) FILTER(WHERE state='RUNNING' AND coalesce(heartbeat_at,started_at,queued_at)<=?::timestamptz-interval '5 minutes')
            FROM """+" "+table+" WHERE state IN ('QUEUED','RUNNING') OR finished_at>=?::timestamptz-interval '1 day'",rs->{rs.next();return new JobQueue(rs.getLong(1),rs.getLong(2),rs.getLong(3),rs.getLong(4),rs.getLong(5),age(rs.getTimestamp(6),now),age(rs.getTimestamp(7),now),rs.getLong(8));},Timestamp.from(now),Timestamp.from(now),Timestamp.from(now),Timestamp.from(now),Timestamp.from(now));
    }
    private Map<String,MetricValue> http(){
        long count=0,errors=0;double duration=0,max=0;
        for(var meter:metrics.getMeters())if(meter instanceof Timer timer&&meter.getId().getName().equals("http.server.requests")){
            long calls=timer.count();count+=calls;duration+=timer.totalTime(TimeUnit.MILLISECONDS);max=Math.max(max,timer.max(TimeUnit.MILLISECONDS));
            var status=meter.getId().getTag("status");if(status!=null&&status.matches("5[0-9]{2}"))errors+=calls;
        }
        var result=new LinkedHashMap<String,MetricValue>();result.put("requests",known(count));result.put("serverErrors",known(errors));
        result.put("meanDurationMs",count==0?unknown():known(duration/count));result.put("maxDurationMs",count==0?unknown():known(max));return result;
    }
    private Map<String,MetricValue> jvm(){
        var heap=ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();var result=new LinkedHashMap<String,MetricValue>();
        result.put("heapUsedBytes",known(heap.getUsed()));result.put("heapMaxBytes",heap.getMax()<0?unknown():known(heap.getMax()));
        result.put("liveThreads",known(ManagementFactory.getThreadMXBean().getThreadCount()));
        result.put("uptimeSeconds",known(ManagementFactory.getRuntimeMXBean().getUptime()/1000.0));
        result.put("startedAtEpochSeconds",known(ManagementFactory.getRuntimeMXBean().getStartTime()/1000.0));
        result.put("cpuUsage",gauge("process.cpu.usage",null));return result;
    }
    private MetricValue gauge(String name,String state){
        var search=metrics.find(name);if(state!=null)search=search.tag("state",state);var gauge=search.gauge();
        if(gauge==null)return unknown();try{return known(gauge.value());}catch(RuntimeException unavailable){return unknown();}
    }
    static MetricValue known(double value){return Double.isFinite(value)&&value>=0?new MetricValue(true,value):unknown();}
    static MetricValue unknown(){return new MetricValue(false,null);}
    static Double age(Object timestamp,Instant now){if(timestamp==null)return null;var at=((Timestamp)timestamp).toInstant();return at.isAfter(now)?null:(now.toEpochMilli()-at.toEpochMilli())/1000.0;}
}
