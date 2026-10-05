package ru.vzljot.platform.administration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.MapPropertySource;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

class OperationalSchedulingTest {
    @Configuration(proxyBeanMethods = false)
    @EnableScheduling
    static class SchedulingEnabled {}

    static class BlockedExport {
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch release;
        BlockedExport(CountDownLatch release) { this.release = release; }
        @Scheduled(fixedDelay = 10)
        void generate() throws InterruptedException { entered.countDown(); release.await(); }
    }

    @Test void samplesContinueDuringBlockedExportAndDestination() throws Exception {
        verifyIsolation(true);
    }

    @Test void alertRetriesContinueDuringBlockedExportAndSampling() throws Exception {
        verifyIsolation(false);
    }

    private void verifyIsolation(boolean blockDelivery) throws Exception {
        var release = new CountDownLatch(1);
        var blocked = new CountDownLatch(1);
        var observed = new CountDownLatch(3);
        var observing = new AtomicBoolean();
        var export = new BlockedExport(release);
        var telemetry = mock(OperationalTelemetry.class);
        var delivery = mock(OperationalAlertDelivery.class);
        doAnswer(call -> {
            if (blockDelivery) { if (observing.get()) observed.countDown(); }
            else { blocked.countDown(); release.await(); }
            return null;
        }).when(telemetry).scheduledSample();
        doAnswer(call -> {
            if (blockDelivery) { blocked.countDown(); release.await(); }
            else if (observing.get()) observed.countDown();
            return null;
        }).when(delivery).runOnce();

        var context = new AnnotationConfigApplicationContext();
        context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("test-cadence", Map.of(
            "app.operations.sample-delay-ms", "10", "app.operations.alert-poll-delay-ms", "10")));
        context.register(SchedulingEnabled.class, OperationalScheduling.class);
        context.registerBean(BlockedExport.class, () -> export);
        context.registerBean(OperationalTelemetry.class, () -> telemetry);
        context.registerBean(OperationalAlertDelivery.class, () -> delivery);
        try {
            context.refresh();
            assertThat(export.entered.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(blocked.await(5, TimeUnit.SECONDS)).isTrue();
            // Count only ticks after both other execution lanes are physically blocked.
            observing.set(true);
            assertThat(observed.await(5, TimeUnit.SECONDS)).isTrue();
        } finally {
            release.countDown();
            context.close();
        }
    }
}
