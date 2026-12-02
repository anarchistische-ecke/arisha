package ru.vzljot.platform.inventory;

import java.util.UUID;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app.reassignment.recovery")
record ReassignmentRecoveryProperties(UUID installationId, String username, String password, String qualificationSha256,
        String ledgerDatabase, UUID ledgerEpoch) {
    @Override public String toString() { return "ReassignmentRecoveryProperties[redacted]"; }
}
