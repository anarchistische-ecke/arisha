package ru.vzljot.platform.inventory;

import static org.assertj.core.api.Assertions.*;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class InventoryProductionGateTest {
    @Test void productionProfileCannotCreateFixturePublisherEvenWithVerificationAlsoEnabled() {
        new ApplicationContextRunner().withPropertyValues("spring.profiles.active=production,verification")
            .withUserConfiguration(InventoryRefreshState.class,InventorySnapshotPublisher.class,InventoryRefreshService.class,InventoryFixtureOwnership.class)
            .run(context->{
                assertThat(context).hasNotFailed().doesNotHaveBean(InventoryRefreshState.class)
                    .doesNotHaveBean(InventorySnapshotPublisher.class).doesNotHaveBean(InventoryRefreshService.class).doesNotHaveBean(InventoryFixtureOwnership.class);
            });
    }
}
