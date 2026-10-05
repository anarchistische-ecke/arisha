package ru.vzljot.platform.inventory;

import java.time.Clock;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** Read-only production diagnostics. Poll only on metric access, never capture or mutate state. */
@Component
public class InventoryDiagnosticsMetrics {
    private static final long CACHE_NANOS=TimeUnit.SECONDS.toNanos(5);
    private final InventoryDiagnosticsRepository repository;
    private final Clock clock;
    private final LongSupplier ticker;
    private Map<String,Double> values=Map.of();
    private boolean available,initialized;
    private long sampledAt;
    @Autowired
    InventoryDiagnosticsMetrics(InventoryDiagnosticsRepository repository,MeterRegistry metrics,Clock clock) {
        this(repository,metrics,clock,System::nanoTime);
    }
    InventoryDiagnosticsMetrics(InventoryDiagnosticsRepository repository,MeterRegistry metrics,Clock clock,LongSupplier ticker) {
        this.repository=repository;this.clock=clock;this.ticker=ticker;
        Gauge.builder("vzljot.inventory.diagnostics.available",this,m->m.available()).register(metrics);
        for(var key:java.util.List.of("monitored","full_owners","runtime_missing","runtime_epoch_mismatch","runtime_clock_invalid","leased","lease_expired","consecutive_failures","snapshot_age"))
            Gauge.builder("vzljot.inventory."+key.replace('_','.'),this,m->m.value(key)).register(metrics);
        for(var state:java.util.List.of("owner_conflict","activation_conflict","paused","epoch_mismatch","never_refreshed","clock_invalid","failed","snapshot_invalid","stale","fresh"))
            Gauge.builder("vzljot.inventory.health",this,m->m.value(state)).tag("state",state).register(metrics);
        for(var outcome:java.util.List.of("started","succeeded","failed","expired","superseded"))
            Gauge.builder("vzljot.inventory.attempts",this,m->m.value("attempts_"+outcome)).tag("outcome",outcome).register(metrics);
    }
    private synchronized void sample() {
        long now=ticker.getAsLong();
        if(initialized && now-sampledAt>=0 && now-sampledAt<CACHE_NANOS) return;
        try {
            values=repository.collect(clock.instant());available=true;
        } catch(RuntimeException failure) {
            // Unknown data must not look like zero failures or a previously healthy observation.
            values=Map.of();available=false;
        }
        sampledAt=ticker.getAsLong();initialized=true;
    }
    private synchronized double available() { sample();return available?1:0; }
    private synchronized double value(String key) { sample();return available?values.getOrDefault(key,Double.NaN):Double.NaN; }
}
