package ru.vzljot.platform.administration;

import static ru.vzljot.platform.administration.OperationalModels.*;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** Claims and delivers durable operational transitions outside the claim transaction. */
@Component
class OperationalAlertDelivery {
    interface Destination { void deliver(UUID id,String code,String transition,Instant createdAt); }
    final JdbcTemplate jdbc;final Clock clock;final TransactionTemplate transactions;final String destination;
    final Destination receiver;final AtomicBoolean active=new AtomicBoolean();
    @org.springframework.beans.factory.annotation.Autowired
    OperationalAlertDelivery(JdbcTemplate jdbc,Clock clock,TransactionTemplate transactions,
            ObjectMapper json,
            @Value("${app.operations.alert-destination:DISABLED}") String destination,
            @Value("${app.operations.alert-webhook-url:}") String webhookUrl,
            @Value("${app.operations.alert-webhook-token:}") String webhookToken){
        this(jdbc,clock,transactions,destination,
            "WEBHOOK".equals(destination) ? new OperationalAlertWebhook(webhookUrl,webhookToken,json)::deliver : null);
    }
    OperationalAlertDelivery(JdbcTemplate jdbc,Clock clock,TransactionTemplate transactions,String destination){
        this(jdbc,clock,transactions,destination,null);
    }
    OperationalAlertDelivery(JdbcTemplate jdbc,Clock clock,TransactionTemplate transactions,String destination,Destination receiver){
        if(!Set.of("DISABLED","SIMULATED","WEBHOOK").contains(destination))throw new IllegalArgumentException("Operational destination unsupported");
        if(destination.equals("WEBHOOK")&&receiver==null)throw new IllegalArgumentException("Operational webhook receiver required");
        this.jdbc=new JdbcTemplate(Objects.requireNonNull(jdbc.getDataSource()));this.jdbc.setQueryTimeout(5);this.clock=clock;this.destination=destination;
        this.transactions=new TransactionTemplate(Objects.requireNonNull(transactions.getTransactionManager()));this.transactions.setTimeout(10);
        if(receiver==null&&destination.equals("SIMULATED")){
            var receiptTransactions=new TransactionTemplate(Objects.requireNonNull(transactions.getTransactionManager()));
            receiptTransactions.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            receiptTransactions.setTimeout(10);
            this.receiver=(id,code,transition,createdAt)->receiptTransactions.executeWithoutResult(status->
                this.jdbc.update("INSERT INTO operational_alert_simulated_receipt(alert_id,received_at) VALUES (?,?) ON CONFLICT(alert_id) DO NOTHING",
                    id,Timestamp.from(clock.instant())));
        }else this.receiver=receiver;
    }
    @Scheduled(scheduler="operationalAlertScheduler",fixedDelayString="${app.operations.alert-poll-delay-ms:5000}")
    void runOnce(){
        if(destination.equals("DISABLED")||!active.compareAndSet(false,true))return;
        try{
            var pending=transactions.execute(status->claim());
            if(pending.isEmpty())return;
            var claim=pending.get();
            try{
                receiver.deliver(claim.id(),claim.code(),claim.transition(),claim.createdAt());
                transactions.executeWithoutResult(status->acknowledge(claim));
            }catch(RuntimeException unavailable){
                transactions.executeWithoutResult(status->failed(claim));
            }
        }catch(RuntimeException unavailable){org.slf4j.LoggerFactory.getLogger(getClass()).warn("Operational alert delivery unavailable");}
        finally{active.set(false);}
    }
    Optional<Claim> claim(){
        var now=Timestamp.from(clock.instant());
        var token=UUID.randomUUID();
        var claims=jdbc.query("""
            SELECT id,code,transition,created_at,attempt_count FROM operational_alert
            WHERE delivered_at IS NULL AND superseded_at IS NULL AND next_attempt_at<=?
              AND (claim_until IS NULL OR claim_until<=?)
            ORDER BY next_attempt_at,created_at,id FOR UPDATE SKIP LOCKED LIMIT 1
            """,(rs,n)->new Claim(rs.getObject(1,UUID.class),token,rs.getInt(5)+1,
                rs.getString(2),rs.getString(3),rs.getTimestamp(4).toInstant()),now,now);
        if(claims.isEmpty())return Optional.empty();
        var claim=claims.getFirst();
        jdbc.update("UPDATE operational_alert SET claim_token=?,claim_until=?,attempt_count=? WHERE id=?",
            token,Timestamp.from(clock.instant().plusSeconds(300)),claim.attempt(),claim.id());
        return Optional.of(claim);
    }
    void acknowledge(Claim claim){
        if(jdbc.update("UPDATE operational_alert SET delivered_at=?,claim_token=NULL,claim_until=NULL,last_error=NULL WHERE id=? AND claim_token=? AND delivered_at IS NULL AND superseded_at IS NULL AND claim_until>?",Timestamp.from(clock.instant()),claim.id(),claim.token(),Timestamp.from(clock.instant()))!=1)throw new IllegalStateException("Operational alert claim lost");
    }
    void failed(Claim claim){
        long seconds=Math.min(3600,1L<<Math.min(12,claim.attempt()));
        jdbc.update("UPDATE operational_alert SET next_attempt_at=?,claim_token=NULL,claim_until=NULL,last_error='DELIVERY_FAILED' WHERE id=? AND claim_token=? AND delivered_at IS NULL AND superseded_at IS NULL",Timestamp.from(clock.instant().plusSeconds(seconds)),claim.id(),claim.token());
    }
    Delivery status(){
        var items=jdbc.query("SELECT id,code,transition,created_at,delivered_at,superseded_at,attempt_count,next_attempt_at,last_error FROM operational_alert ORDER BY created_at DESC,id DESC LIMIT 50",(rs,n)->{
            String code=rs.getString(2),transition=rs.getString(3),error=rs.getString(9);
            if(!OperationalTelemetry.INCIDENT_CODES.contains(code)||!Set.of("OPENED","RECOVERED").contains(transition)||(error!=null&&!error.equals("DELIVERY_FAILED")))throw new IllegalStateException("Operational alert invalid");
            return new Alert(rs.getObject(1,UUID.class),code,transition,rs.getTimestamp(4).toInstant(),rs.getTimestamp(5)==null?null:rs.getTimestamp(5).toInstant(),rs.getTimestamp(6)==null?null:rs.getTimestamp(6).toInstant(),rs.getInt(7),rs.getTimestamp(8).toInstant(),error);
        });
        long pending=jdbc.queryForObject("SELECT count(*) FROM operational_alert WHERE delivered_at IS NULL AND superseded_at IS NULL",Long.class);
        return new Delivery(items,pending,destination);
    }
}
