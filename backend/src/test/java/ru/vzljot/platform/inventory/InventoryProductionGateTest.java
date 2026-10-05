package ru.vzljot.platform.inventory;

import static org.assertj.core.api.Assertions.*;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class InventoryProductionGateTest {
    @Test void productionProfileCannotCreateFixturePublisherEvenWithVerificationAlsoEnabled() {
        new ApplicationContextRunner().withPropertyValues("spring.profiles.active=production,verification","app.inventory.fixture-schedule.enabled=true")
            .withUserConfiguration(InventoryFixtureScheduler.class,InventoryRefreshState.class,InventorySnapshotPublisher.class,InventoryRefreshService.class,InventoryFixtureOwnership.class,InventoryRefreshAttempts.class,InventoryCaptureExecutor.class,InventoryProductionPermit.class,InventoryProductionOwnership.class,InventoryProductionRefresh.class,InventoryProductionScheduler.class,InventoryProductionController.class,InventoryProductionSource.class)
            .run(context->{
                assertThat(context).hasNotFailed().doesNotHaveBean(InventoryProductionPermit.class).doesNotHaveBean(InventoryProductionOwnership.class)
                    .doesNotHaveBean(InventoryProductionRefresh.class).doesNotHaveBean(InventoryProductionScheduler.class).doesNotHaveBean(InventoryProductionController.class)
                    .doesNotHaveBean(InventorySourceGateway.class).doesNotHaveBean(InventoryFixtureScheduler.class).doesNotHaveBean(InventoryRefreshState.class)
                    .doesNotHaveBean(InventorySnapshotPublisher.class).doesNotHaveBean(InventoryRefreshService.class).doesNotHaveBean(InventoryFixtureOwnership.class).doesNotHaveBean(InventoryRefreshAttempts.class).doesNotHaveBean(InventoryCaptureExecutor.class);
            });
    }
    @Test void enablingProductionWithoutTheRequiredPermitFailsStartupBeforeAnySourceRegistration() {
        var jdbc=org.mockito.Mockito.mock(org.springframework.jdbc.core.JdbcTemplate.class);
        new ApplicationContextRunner().withPropertyValues("spring.profiles.active=production","app.inventory.production.enabled=true")
            .withBean(InventoryProductionProperties.class,()->new InventoryProductionProperties(true,"/missing-inventory-permit.json","a".repeat(64),"b".repeat(64)))
            .withBean(ru.vzljot.platform.integration.VzljotSqlProperties.class,()->new ru.vzljot.platform.integration.VzljotSqlProperties(true,"fixture.host",1433,"fixture_database","fixture_reader","fixture-password","/missing-fixture-trust.p12","unused"))
            .withBean(tools.jackson.databind.ObjectMapper.class,()->tools.jackson.databind.json.JsonMapper.builder().build())
            .withBean(org.springframework.jdbc.core.JdbcTemplate.class,()->jdbc)
            .withUserConfiguration(InventoryProductionPermit.class)
            .run(context->{
                assertThat(context).hasFailed();
                assertThat(context.getStartupFailure()).hasRootCauseInstanceOf(ru.vzljot.platform.common.ApiException.class)
                    .rootCause().isInstanceOfSatisfying(ru.vzljot.platform.common.ApiException.class,e->assertThat(e.code()).isEqualTo("INVENTORY_PRODUCTION_PERMIT_INVALID"));
                org.mockito.Mockito.verify(jdbc).afterPropertiesSet();
                org.mockito.Mockito.verifyNoMoreInteractions(jdbc);
            });
    }
    @Test void productionHasReadOnlyDiagnosticsWithoutRegisteringAnyFixtureWriter() {
        new ApplicationContextRunner().withPropertyValues("spring.profiles.active=production,verification")
            .withBean(org.springframework.jdbc.core.JdbcTemplate.class,()->org.mockito.Mockito.mock(org.springframework.jdbc.core.JdbcTemplate.class))
            .withBean(io.micrometer.core.instrument.MeterRegistry.class,io.micrometer.core.instrument.simple.SimpleMeterRegistry::new)
            .withBean(java.time.Clock.class,java.time.Clock::systemUTC)
            .withUserConfiguration(InventoryDiagnosticsRepository.class,InventoryDiagnosticsMetrics.class,
                InventoryRefreshState.class,InventorySnapshotPublisher.class,InventoryRefreshService.class,InventoryFixtureOwnership.class,InventoryRefreshAttempts.class,InventoryCaptureExecutor.class,InventoryProductionPermit.class,InventoryProductionOwnership.class,InventoryProductionRefresh.class,InventoryProductionScheduler.class,InventoryProductionController.class,InventoryProductionSource.class)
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
