package ru.vzljot.platform.identity;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class RoleCodeTest {
    @Test
    void administratorHasEveryRepresentativeAction() {
        assertThat(RoleCode.ADMINISTRATOR.permissions())
                .contains("users.manage", "integrations.manage", "device.reassign", "reports.run",
                        "inventory.read", "readings.read");
    }

    @Test
    void viewerCanOnlyReadFoundationCapabilities() {
        assertThat(RoleCode.VIEWER.permissions())
                .containsExactlyInAnyOrder("inventory.read", "readings.read", "reports.download");
    }
}
