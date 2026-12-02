package ru.vzljot.platform.inventory;

import java.io.IOException;
import java.time.Clock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import ru.vzljot.platform.common.Sha256;
import ru.vzljot.platform.integration.VzljotSqlProperties;

@Configuration(proxyBeanMethods = false)
@Profile("production")
@ConditionalOnProperty(name = {"app.inventory.production.enabled", "app.reassignment.write.enabled"}, havingValue = "true")
class MssqlReassignmentRecoveryConfiguration {
    @Bean
    ReassignmentAttemptEvidence reassignmentAttemptEvidence(ReassignmentWriteProperties writer,
            ReassignmentRecoveryProperties recovery, VzljotSqlProperties inventoryReader,
            ReassignmentAttemptJournal journal, Clock clock) {
        return new MssqlReassignmentAttemptEvidence(recovery.installationId(), approvalHash(writer, recovery, inventoryReader),
            journal::read, new MssqlReassignmentEvidenceSource(writer, recovery), clock);
    }

    static String approvalHash(ReassignmentWriteProperties writer, ReassignmentRecoveryProperties recovery,
            VzljotSqlProperties inventoryReader) {
        var user = recovery.username();
        if (recovery.installationId() == null || user == null || user.isBlank() || user.length() > 128
                || !user.equals(user.strip()) || user.contains("|") || user.chars().anyMatch(Character::isISOControl)
                || user.equalsIgnoreCase(writer.writerUsername()) || user.equalsIgnoreCase(inventoryReader.username())
                || recovery.password() == null || recovery.password().isBlank()
                || !MssqlReassignmentAtomicReceipt.configured(recovery.ledgerDatabase(), recovery.ledgerEpoch(),
                    writer.writerDatabase())
                || !recovery.lineage().configured()
                || !ReassignmentCommandEvidence.digestValid(recovery.qualificationSha256())) return null;
        try {
            return Sha256.hex(String.join("|", "ARISHA-REASSIGNMENT-READER-4", recovery.installationId().toString(),
                ReassignmentWritePermit.writerIdentity(writer), user, recovery.qualificationSha256(),
                recovery.ledgerDatabase(), recovery.ledgerEpoch().toString(),
                recovery.sourceFork().toString(), recovery.ledgerFork().toString()));
        } catch (IOException | RuntimeException unavailable) {
            return null;
        }
    }
}
