package ru.vzljot.platform;

import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Assertions;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.test.annotation.DirtiesContext;

/** Each schema has its own application context. Evict it once its workers have stopped. */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
public abstract class IsolatedSchemaTest {
    @Autowired
    private List<ThreadPoolTaskScheduler> schedulers;

    /** Call before DROP SCHEMA so a queued poll cannot run against removed tables. */
    protected final void stopSchedulers() {
        for (ThreadPoolTaskScheduler scheduler : schedulers) {
            var executor = scheduler.getScheduledThreadPoolExecutor();
            executor.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
            executor.setContinueExistingPeriodicTasksAfterShutdownPolicy(false);
            executor.shutdown();
        }
        for (ThreadPoolTaskScheduler scheduler : schedulers) {
            try {
                if (!scheduler.getScheduledThreadPoolExecutor().awaitTermination(5, TimeUnit.SECONDS)) {
                    Assertions.fail("Scheduler failed to stop in five seconds, " + scheduler.getThreadNamePrefix());
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                Assertions.fail("Interrupted while stopping " + scheduler.getThreadNamePrefix(), ex);
            }
        }
    }
}
