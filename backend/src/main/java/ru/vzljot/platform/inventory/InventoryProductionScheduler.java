package ru.vzljot.platform.inventory;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.stereotype.Component;
import org.springframework.context.annotation.Profile;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import ru.vzljot.platform.common.ApiException;

@Component
@Profile("production")
@ConditionalOnProperty(name={"app.inventory.production.enabled","app.inventory.production.schedule-enabled"},havingValue="true")
class InventoryProductionScheduler {
    private final InventoryProductionRefresh refresh;
    private final ScheduledExecutorService timer=Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform()
        .daemon(true).inheritInheritableThreadLocals(false).name("inventory-production-timer-",0).factory());
    private final AtomicBoolean running=new AtomicBoolean();private final AtomicBoolean closed=new AtomicBoolean();
    private String lastReason;
    InventoryProductionScheduler(InventoryProductionRefresh refresh) {this.refresh=refresh;}
    @PostConstruct void start() {timer.scheduleWithFixedDelay(this::tick,1,1,TimeUnit.SECONDS);}
    void tick() {
        if(closed.get() || !running.compareAndSet(false,true)) return;
        try { if(!closed.get()) {refresh.tick();lastReason=null;} }
        catch(RuntimeException failure) {
            var reason=failure instanceof ApiException api && api.code()!=null && api.code().matches("(?:INVENTORY|VZLJOT)_[A-Z_]{1,60}")
                ?api.code():"INVENTORY_REFRESH_FAILED";
            if(!reason.equals(lastReason)) org.slf4j.LoggerFactory.getLogger(getClass()).warn("Inventory refresh timer failed; reason={}",reason);
            lastReason=reason;
        } finally {running.set(false);}
    }
    @PreDestroy public void close() {closed.set(true);timer.shutdownNow();}
}
