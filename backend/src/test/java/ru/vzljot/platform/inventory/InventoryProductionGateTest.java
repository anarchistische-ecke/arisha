package ru.vzljot.platform.inventory;

import static org.assertj.core.api.Assertions.*;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class InventoryProductionGateTest {
    @Test void productionProfileCannotCreateFixturePublisherEvenWithVerificationAlsoEnabled() {
        new ApplicationContextRunner().withPropertyValues("spring.profiles.active=production,verification","app.inventory.fixture-schedule.enabled=true")
            .withUserConfiguration(InventoryFixtureScheduler.class,InventoryRefreshState.class,InventorySnapshotPublisher.class,InventoryRefreshService.class,InventoryFixtureOwnership.class,InventoryRefreshAttempts.class,InventoryCaptureExecutor.class)
            .run(context->{
                assertThat(context).hasNotFailed().doesNotHaveBean(InventoryFixtureScheduler.class).doesNotHaveBean(InventoryRefreshState.class)
                    .doesNotHaveBean(InventorySnapshotPublisher.class).doesNotHaveBean(InventoryRefreshService.class).doesNotHaveBean(InventoryFixtureOwnership.class).doesNotHaveBean(InventoryRefreshAttempts.class).doesNotHaveBean(InventoryCaptureExecutor.class);
            });
    }
    @Test void productionHasReadOnlyDiagnosticsWithoutRegisteringAnyFixtureWriter() {
        new ApplicationContextRunner().withPropertyValues("spring.profiles.active=production,verification")
            .withBean(org.springframework.jdbc.core.JdbcTemplate.class,()->org.mockito.Mockito.mock(org.springframework.jdbc.core.JdbcTemplate.class))
            .withBean(io.micrometer.core.instrument.MeterRegistry.class,io.micrometer.core.instrument.simple.SimpleMeterRegistry::new)
            .withBean(java.time.Clock.class,java.time.Clock::systemUTC)
            .withUserConfiguration(InventoryDiagnosticsRepository.class,InventoryDiagnosticsMetrics.class,
                InventoryRefreshState.class,InventorySnapshotPublisher.class,InventoryRefreshService.class,InventoryFixtureOwnership.class,InventoryRefreshAttempts.class,InventoryCaptureExecutor.class)
            .run(context->{
                assertThat(context).hasNotFailed().hasSingleBean(InventoryDiagnosticsRepository.class).hasSingleBean(InventoryDiagnosticsMetrics.class)
                    .doesNotHaveBean(InventoryRefreshState.class).doesNotHaveBean(InventorySnapshotPublisher.class)
                    .doesNotHaveBean(InventoryRefreshService.class).doesNotHaveBean(InventoryFixtureOwnership.class).doesNotHaveBean(InventoryRefreshAttempts.class).doesNotHaveBean(InventoryCaptureExecutor.class);
                var jdbc=context.getBean(org.springframework.jdbc.core.JdbcTemplate.class);
                org.mockito.Mockito.verify(jdbc).afterPropertiesSet();
                org.mockito.Mockito.verifyNoMoreInteractions(jdbc);
            });
    }
}
