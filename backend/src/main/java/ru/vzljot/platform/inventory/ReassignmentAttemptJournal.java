package ru.vzljot.platform.inventory;

import java.util.Optional;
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

    Optional<Binding> read(Attempt attempt, int timeoutSeconds) {
        var transaction = transaction(timeoutSeconds);
        transaction.setReadOnly(true);
        return transaction.execute(status -> jdbc.query("""
            SELECT bound.source_transaction_id, prepared.source_link_id, prepared.source_node_id
            FROM device_reassignment_attempt_journal bound
            LEFT JOIN device_reassignment_attempt_journal prepared
               ON prepared.command_id=bound.command_id AND prepared.attempt_id=bound.attempt_id
               AND prepared.contract_sha256=bound.contract_sha256 AND prepared.phase='PRECOMMIT'
               AND prepared.source_transaction_id=bound.source_transaction_id
            WHERE bound.command_id=? AND bound.attempt_id=? AND bound.contract_sha256=? AND bound.phase='BOUND'
            """, (rows, row) -> {
                var linkId = rows.getObject("source_link_id", Integer.class);
                var link = linkId == null ? null : new ExpectedLink(linkId, rows.getInt("source_node_id"));
                return new Binding(rows.getLong("source_transaction_id"), link);
            }, attempt.commandId(), attempt.attemptId(), attempt.contractSha256()).stream().findFirst());
    }

    private void append(Attempt attempt, long transactionId, String phase, ExpectedLink link, int timeoutSeconds) {
        transaction(timeoutSeconds).executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL synchronous_commit TO on");
            jdbc.update("""
                INSERT INTO device_reassignment_attempt_journal
                    (command_id, attempt_id, phase, contract_sha256, source_transaction_id, source_link_id, source_node_id)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """, attempt.commandId(), attempt.attemptId(), phase, attempt.contractSha256(), transactionId,
                link == null ? null : link.sourceLinkId(), link == null ? null : link.sourceNodeId());
        });
    }

    private TransactionTemplate transaction(int timeoutSeconds) {
        var transaction = new TransactionTemplate(manager);
        transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        transaction.setTimeout(timeoutSeconds);
        return transaction;
    }

    record Binding(long transactionId, ExpectedLink precommitLink) {}
}
