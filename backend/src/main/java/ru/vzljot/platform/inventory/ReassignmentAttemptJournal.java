package ru.vzljot.platform.inventory;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import ru.vzljot.platform.inventory.ReassignmentPreviewService.ExpectedLink;
import ru.vzljot.platform.inventory.ReassignmentWriteGateway.Attempt;

@Component
final class ReassignmentAttemptJournal implements MssqlReassignmentTransaction.Journal {
    private final JdbcTemplate jdbc;
    private final PlatformTransactionManager manager;

    ReassignmentAttemptJournal(JdbcTemplate jdbc, PlatformTransactionManager manager) {
        this.jdbc = jdbc;
        this.manager = manager;
    }

    @Override public void bound(Attempt attempt, long transactionId, int timeoutSeconds) {
        append(attempt, transactionId, "BOUND", null, timeoutSeconds);
    }

    @Override public void precommit(Attempt attempt, long transactionId, ExpectedLink link, int timeoutSeconds) {
        append(attempt, transactionId, "PRECOMMIT", link, timeoutSeconds);
    }

    private void append(Attempt attempt, long transactionId, String phase, ExpectedLink link, int timeoutSeconds) {
        var transaction = new TransactionTemplate(manager);
        transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        transaction.setTimeout(timeoutSeconds);
        transaction.executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL synchronous_commit TO on");
            jdbc.update("""
                INSERT INTO device_reassignment_attempt_journal
                    (command_id, attempt_id, phase, contract_sha256, source_transaction_id, source_link_id, source_node_id)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """, attempt.commandId(), attempt.attemptId(), phase, attempt.contractSha256(), transactionId,
                link == null ? null : link.sourceLinkId(), link == null ? null : link.sourceNodeId());
        });
    }
}
