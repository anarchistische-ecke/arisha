package ru.vzljot.platform.inventory;

import java.util.UUID;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app.reassignment.recovery")
record ReassignmentRecoveryProperties(UUID installationId, String username, String password, String qualificationSha256,
        String ledgerDatabase, UUID ledgerEpoch, UUID sourceFork, UUID ledgerFork) {
    MssqlReassignmentLineage lineage() {
        return new MssqlReassignmentLineage(sourceFork, ledgerFork);
    }

    @Override public String toString() { return "ReassignmentRecoveryProperties[redacted]"; }
}
