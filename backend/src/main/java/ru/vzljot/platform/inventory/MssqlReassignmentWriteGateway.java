package ru.vzljot.platform.inventory;

import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.integration.VzljotSqlProperties;
import tools.jackson.databind.ObjectMapper;

@Component
@Profile("production")
@ConditionalOnProperty(name = {"app.inventory.production.enabled", "app.reassignment.write.enabled"}, havingValue = "true")
class MssqlReassignmentWriteGateway implements ReassignmentWriteGateway {
    private final ReassignmentWritePermit permits;
    private final ObjectProvider<ReassignmentAttemptEvidence> evidence;
    private final MssqlReassignmentTransaction transaction;
    private final Clock clock;
    private final boolean atomicReceiptConfigured;

    MssqlReassignmentWriteGateway(ReassignmentWriteProperties properties, InventoryProductionProperties inventoryProperties,
            InventoryProductionPermit inventory, VzljotSqlProperties reader, ObjectMapper json,
            ObjectProvider<ReassignmentAttemptEvidence> evidence, ReassignmentAttemptJournal journal,
            ReassignmentRecoveryProperties recovery, Clock clock) {
        this.permits = new ReassignmentWritePermit(properties, inventoryProperties, inventory, reader, json);
        this.evidence = evidence;
        this.clock = clock;
        atomicReceiptConfigured = MssqlReassignmentAtomicReceipt.configured(recovery.ledgerDatabase(),
            recovery.ledgerEpoch(), properties.writerDatabase()) && recovery.lineage().configured();
        var connection = new MssqlReassignmentWriteConnection(properties);
        transaction = new MssqlReassignmentTransaction(connection::open, (source, attempt, timeout) -> {
            var installation = attempt.plan().installationId();
            ReassignmentWritePermit.Review review;
            try {
                review = permits.read(installation);
            } catch (ApiException changed) {
                return false;
            }
            return review.contractSha256().equals(attempt.contractSha256())
                && inspector(installation, review) != null
                && MssqlReassignmentSourceQualification.inspect(source, timeout)
                    .matches(properties.writerDatabase(), properties.writerUsername(), review.metadataSha256());
        }, journal, new MssqlReassignmentAtomicReceipt(properties.writerDatabase(), recovery.ledgerDatabase(), recovery.ledgerEpoch(),
            recovery.lineage()), clock);
    }

    @Override public Optional<String> approvedContract(UUID installationId) {
        if (!atomicReceiptConfigured) return Optional.empty();
        try {
            var review = permits.authorize(installationId);
            return inspector(installationId, review) == null ? Optional.empty() : Optional.of(review.contractSha256());
        } catch (RuntimeException unavailable) {
            return Optional.empty();
        }
    }

    @Override public Result applyAndVerify(Attempt attempt) {
        if (approvedContract(attempt.plan().installationId()).filter(attempt.contractSha256()::equals).isEmpty()) {
            return new Result(Outcome.STALE, List.of(), null);
        }
        return transaction.execute(attempt);
    }

    @Override public Optional<ReviewEvidence> inspect(Attempt attempt) {
        if (!clock.instant().isBefore(attempt.deadline())) return Optional.empty();
        var installation = attempt.plan().installationId();
        try {
            var review = permits.authorize(installation);
            var inspector = inspector(installation, review);
            if (!review.contractSha256().equals(attempt.contractSha256()) || inspector == null
                    || !clock.instant().isBefore(attempt.deadline())) return Optional.empty();
            var result = inspector.inspect(attempt);
            return clock.instant().isBefore(attempt.deadline()) ? result : Optional.empty();
        } catch (RuntimeException unavailable) {
            return Optional.empty();
        }
    }

    private ReassignmentAttemptEvidence inspector(UUID installation, ReassignmentWritePermit.Review review) {
        var candidate = evidence.getIfUnique();
        return candidate != null && candidate.supports(installation, review.recoveryEvidenceSha256()) ? candidate : null;
    }
}
