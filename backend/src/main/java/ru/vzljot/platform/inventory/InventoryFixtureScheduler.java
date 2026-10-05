package ru.vzljot.platform.inventory;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import ru.vzljot.platform.common.ApiException;

/** Opt-in disposable-fixture timers. No built-in source provider or production bean. */
@Component
@Profile("verification & !production")
@ConditionalOnProperty(name="app.inventory.fixture-schedule.enabled",havingValue="true")
public class InventoryFixtureScheduler {
    public record Target(UUID installation,long ownerEpoch,Supplier<InventorySnapshot> source) {
        public Target {
            if(installation==null || ownerEpoch<0 || source==null)
                throw new IllegalArgumentException("Invalid fixture schedule target");
        }
    }
    /** Supplied only by a disposable fixture harness, never discovered from source rows. */
    public interface Sources { List<Target> targets(); }
    private record Registration(Target target,AtomicBoolean running) {}
    private final List<Registration> registrations;
    private final InventoryRefreshService service;
    private final ScheduledExecutorService timers;
    private final AtomicBoolean started=new AtomicBoolean();
    private final AtomicBoolean closed=new AtomicBoolean();

    InventoryFixtureScheduler(InventoryRefreshService service,InventoryRefreshState state,Sources sources) {
        this.service=service;
        var targets=List.copyOf(sources.targets());
        if(targets.isEmpty() || targets.size()>2 || targets.stream().map(Target::installation).distinct().count()!=targets.size())
            throw new IllegalArgumentException("Invalid fixture schedule registration");
        // Read-only startup checks precede thread creation and all attempt mutation.
        for(var target:targets) {
            var status=state.status(target.installation());
            if("PAUSED".equals(status.state())) throw InventorySnapshot.failure("INVENTORY_REFRESH_PAUSED");
            if("ACTIVATION_CONFLICT".equals(status.state())) throw InventorySnapshot.failure("INVENTORY_ACTIVATION_CONFLICT");
            if(!"FULL".equals(status.owner()) || status.ownerEpoch()!=target.ownerEpoch())
                throw InventorySnapshot.failure("INVENTORY_PUBLICATION_OWNER_CONFLICT");
        }
        registrations=targets.stream().map(t->new Registration(t,new AtomicBoolean())).toList();
        timers=Executors.newScheduledThreadPool(targets.size(),Thread.ofPlatform().daemon(true)
            .inheritInheritableThreadLocals(false).name("inventory-fixture-timer-",0).factory());
    }
    @PostConstruct
    synchronized void start() {
        if(closed.get() || !started.compareAndSet(false,true)) return;
        for(var registration:registrations)
            timers.scheduleWithFixedDelay(()->tick(registration),1,1,TimeUnit.SECONDS);
    }
    private void tick(Registration registration) {
        if(closed.get() || !registration.running().compareAndSet(false,true)) return;
        try {
            if(closed.get()) return;
            var target=registration.target();
            service.refreshScheduledFixture(target.installation(),target.ownerEpoch(),target.source());
        } catch(RuntimeException failure) {
            String code=failure instanceof ApiException api && api.code()!=null
                && api.code().matches("(?:INVENTORY|VZLJOT)_[A-Z_]{1,60}")?api.code():"INVENTORY_REFRESH_FAILED";
            LoggerFactory.getLogger(InventoryFixtureScheduler.class).warn("Fixture inventory timer failed; reason={}",code);
        } finally { registration.running().set(false); }
    }
    // Deterministic ticks for disposable fault/recovery exercises, using the same registration.
    void tickFixture(int index) { tick(registrations.get(index)); }
    @PreDestroy
    public synchronized void close() { closed.set(true);timers.shutdownNow(); }
}
