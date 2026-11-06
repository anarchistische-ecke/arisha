package ru.vzljot.platform.integration;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import ru.vzljot.platform.inventory.InventoryDiagnosticsRepository;
import ru.vzljot.platform.inventory.InventoryProductionProperties;
import ru.vzljot.platform.pilot.PilotProperties;

/** Sanitized local refresh evidence; never queries a vendor or changes a schedule. */
@Service
public class IntegrationRefreshHealth {
    private final InventoryDiagnosticsRepository inventory;
    private final JdbcTemplate jdbc;
    private final PilotProperties pilot;
    private final boolean nativeEnabled, nativeAutomatic, pilotAutomatic, sourceEnabled;

    public IntegrationRefreshHealth(InventoryDiagnosticsRepository inventory, JdbcTemplate jdbc,
            PilotProperties pilot, InventoryProductionProperties production, VzljotSqlProperties sql,
            Environment environment,
            @Value("${app.inventory.production.schedule-enabled:true}") boolean nativeScheduled,
            @Value("${app.pilot.auto-refresh-enabled:false}") boolean pilotAutomatic) {
        this.inventory=inventory;this.jdbc=jdbc;this.pilot=pilot;this.sourceEnabled=sql.enabled();
        nativeEnabled=production.enabled() && environment.matchesProfiles("production");
        nativeAutomatic=nativeEnabled && nativeScheduled;
        this.pilotAutomatic=pilotAutomatic;
    }

    public List<Refresh> collect(Instant now) {
        var values=inventory.collect(now);
        var result=new ArrayList<Refresh>();
        if(count(values,"monitored")>0 || nativeEnabled)
            result.add(full(values,nativeEnabled,nativeAutomatic,sourceEnabled));
        if(pilot.enabled()) {
            var rows=jdbc.query("SELECT last_success_at,last_error IS NOT NULL AS failed FROM pilot_refresh_status WHERE id=1",
                (r,n)->readings(r.getTimestamp(1)==null?null:r.getTimestamp(1).toInstant(),r.getBoolean(2),
                    pilotAutomatic,sourceEnabled,now));
            result.add(rows.isEmpty()?readings(null,false,pilotAutomatic,sourceEnabled,now):rows.getFirst());
        }
        return List.copyOf(result);
    }

    static Refresh full(Map<String,Double> values,boolean enabled,boolean automatic,boolean source) {
        long monitored=count(values,"monitored");
        String mode=!enabled || !source?"DISABLED":automatic?"AUTOMATIC":"MANUAL";
        Double age=values.get("snapshot_age");
        age=age!=null && Double.isFinite(age) && age>=0?age:null;
        String state="UNKNOWN",reason="FULL_STATE_UNKNOWN";
        if(count(values,"owner_conflict")>0) {state="UNAVAILABLE";reason="FULL_OWNER_CONFLICT";}
        else if(count(values,"activation_conflict")>0) {state="UNAVAILABLE";reason="FULL_ACTIVATION_CONFLICT";}
        else if(count(values,"snapshot_invalid")>0) {state="UNAVAILABLE";reason="FULL_SNAPSHOT_INVALID";}
        else if(count(values,"failed")>0) {state="UNAVAILABLE";reason="FULL_REFRESH_FAILED";}
        else if(count(values,"clock_invalid")>0 || count(values,"runtime_clock_invalid")>0) reason="FULL_CLOCK_INVALID";
        else if(count(values,"paused")>0) {state="DEGRADED";reason="FULL_PAUSED";}
        else if(!source) {state="DEGRADED";reason="SOURCE_READ_DISABLED";}
        else if(!automatic) {state="DEGRADED";reason="FULL_AUTOMATIC_DISABLED";}
        else if(count(values,"stale")>0) {state="STALE";reason="FULL_REFRESH_STALE";}
        else if(count(values,"lease_expired")>0) {state="DEGRADED";reason="FULL_LEASE_EXPIRED";}
        else if(count(values,"runtime_missing")>0) {state="DEGRADED";reason="FULL_RUNTIME_MISSING";}
        else if(count(values,"runtime_epoch_mismatch")>0) {state="DEGRADED";reason="FULL_RUNTIME_EPOCH_MISMATCH";}
        else if(count(values,"epoch_mismatch")>0) reason="FULL_EPOCH_MISMATCH";
        else if(count(values,"never_refreshed")>0 || age==null) reason="FULL_NOT_REFRESHED";
        else if(age>=180) {state="STALE";reason="FULL_REFRESH_STALE";}
        else if(monitored>0 && monitored==count(values,"full_owners") && monitored==count(values,"fresh")) {
            state="HEALTHY";reason="FULL_SNAPSHOT_CURRENT";
        }
        return new Refresh("FULL_INVENTORY",mode,state,reason,monitored,age,180);
    }

    static Refresh readings(Instant success,boolean failed,boolean automatic,boolean source,Instant now) {
        Double age=success==null || success.isAfter(now)?null:Duration.between(success,now).getSeconds()+Duration.between(success,now).getNano()/1_000_000_000.0;
        String state,reason;
        if(success!=null && success.isAfter(now.plusSeconds(30))) {state="UNKNOWN";reason="PILOT_CLOCK_INVALID";}
        else if(failed) {state="UNAVAILABLE";reason="PILOT_REFRESH_FAILED";}
        else if(!source) {state="DEGRADED";reason="SOURCE_READ_DISABLED";}
        else if(age==null) {state="UNKNOWN";reason="PILOT_NOT_REFRESHED";}
        else if(age>=300) {state="STALE";reason="PILOT_REFRESH_STALE";}
        else {state=automatic?"HEALTHY":"PILOT";reason=automatic?"PILOT_AUTOMATIC_CURRENT":"PILOT_SNAPSHOT_ONLY";}
        return new Refresh("PILOT_READINGS",!source?"DISABLED":automatic?"AUTOMATIC":"MANUAL",state,reason,1,age,300);
    }

    private static long count(Map<String,Double> values,String name) {
        Double value=values.get(name);
        if(value==null || !Double.isFinite(value) || value<0 || value!=Math.rint(value))
            throw new IllegalStateException("Invalid refresh aggregate");
        return value.longValue();
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Refresh(String code,String mode,String state,String reasonCode,long monitoredInstallations,
                          Double sourceAgeSeconds,long staleAfterSeconds) {}
}
