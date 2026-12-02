package ru.vzljot.platform.inventory;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;
import ru.vzljot.platform.common.Sha256;
import ru.vzljot.platform.inventory.ReassignmentPreviewService.ExpectedLink;
import ru.vzljot.platform.inventory.ReassignmentWriteGateway.Attempt;
import ru.vzljot.platform.inventory.ReassignmentWriteGateway.Outcome;
import ru.vzljot.platform.inventory.ReassignmentWriteGateway.Result;

/** Candidate transaction used with an independently approved source identity and contract. */
final class MssqlReassignmentTransaction {
    private static final Result UNCERTAIN = new Result(Outcome.UNCERTAIN, List.of(), null);
    private static final Result STALE = new Result(Outcome.STALE, List.of(), null);
    private static final Comparator<ExpectedLink> LINK_ORDER = Comparator.comparingInt(ExpectedLink::sourceLinkId);
    private final ConnectionSource source;
    private final ContractGuard contract;
    private final Journal journal;
    private final Receipt receipt;
    private final Clock clock;

    MssqlReassignmentTransaction(ConnectionSource source, ContractGuard contract, Journal journal, Receipt receipt, Clock clock) {
        this.source = source;
        this.contract = contract;
        this.journal = journal;
        this.receipt = receipt;
        this.clock = clock;
    }

    Result execute(Attempt attempt) {
        if (attempt == null || attempt.commandId() == null || attempt.attemptId() == null || attempt.deadline() == null) {
            return STALE;
        }
        var plan = attempt.plan();
        if (plan == null || plan.installationId() == null || plan.version() != 1 || plan.sourceDeviceId() <= 0 || plan.sourceDestinationNodeId() <= 0
                || attempt.contractSha256() == null || !attempt.contractSha256().matches("[0-9a-f]{64}")
                || !valid(plan.currentLinks())) {
            return STALE;
        }

        var budget = new Budget(clock, attempt.deadline());
        var expected = plan.currentLinks().stream().sorted(LINK_ORDER).toList();
        List<ExpectedLink> applied;
        try {
            applied = write(attempt, expected, budget);
        } catch (SQLException | RuntimeException failure) {
            return UNCERTAIN;
        }
        if (applied == null) return STALE;

        // Reread through a separate connection after the server has acknowledged commit.
        try (var connection = source.open(budget.connectionSeconds())) {
            connection.setNetworkTimeout(Runnable::run, budget.seconds() * 1000);
            connection.setTransactionIsolation(Connection.TRANSACTION_SERIALIZABLE);
            var actual = new MssqlReassignmentStatements(connection, budget::seconds).links(plan.sourceDeviceId(), false);
            budget.seconds();
            if (!applied.equals(actual)) return UNCERTAIN;
            return new Result(Outcome.APPLIED, actual, digest(attempt, expected, actual.getFirst()));
        } catch (SQLException | RuntimeException failedReadback) {
            return UNCERTAIN;
        }
    }

    private List<ExpectedLink> write(Attempt attempt, List<ExpectedLink> expected, Budget budget) throws SQLException {
        int device = attempt.plan().sourceDeviceId();
        int destination = attempt.plan().sourceDestinationNodeId();
        try (var connection = source.open(budget.connectionSeconds())) {
            var seconds = budget.seconds();
            connection.setNetworkTimeout(Runnable::run, seconds * 1000);
            connection.setTransactionIsolation(Connection.TRANSACTION_SERIALIZABLE);
            connection.setAutoCommit(false);
            boolean committing = false;
            try {
                try (var settings = connection.createStatement()) {
                    settings.setQueryTimeout(budget.seconds());
                    settings.execute("SET XACT_ABORT ON; SET LOCK_TIMEOUT 3000");
                }
                if (!authorized(connection, attempt, budget)) {
                    connection.rollback();
                    return null;
                }
                var sql = new MssqlReassignmentStatements(connection, budget::seconds);
                if (!sql.deviceExists(device) || !sql.destinationExists(destination)
                        || !expected.equals(sql.links(device, true))) {
                    connection.rollback();
                    return null;
                }

                var retained = retained(expected, destination);
                if (retained.size() > 1 || (retained.size() == 1 && expected.size() == 1)) {
                    connection.rollback();
                    return null;
                }
                for (var link : expected) {
                    if (link.sourceNodeId() != destination && sql.hasDependencies(link.sourceLinkId())) {
                        connection.rollback();
                        return null;
                    }
                }
                if (!authorized(connection, attempt, budget)) {
                    connection.rollback();
                    return null;
                }
                sql.tagAttempt(attempt.attemptId());
                long transactionId = sql.attemptTransactionId(attempt.attemptId());
                receipt.fence(connection, attempt, transactionId, budget.seconds());
                journal.bound(attempt, transactionId, budget.seconds());

                var destinationLink = retained.isEmpty()
                    ? new ExpectedLink(sql.insert(device, destination), destination) : retained.getFirst();
                for (var link : expected) {
                    if (link.sourceNodeId() != destination && sql.delete(device, link) != 1) {
                        throw new SQLException("Source attachment removal count changed.");
                    }
                }
                var verified = sql.links(device, true);
                if (!verified.equals(List.of(destinationLink))) throw new SQLException("Source attachment verification failed.");

                if (sql.attemptTransactionId(attempt.attemptId()) != transactionId) {
                    throw new SQLException("Source transaction identity changed before commit.");
                }
                journal.precommit(attempt, transactionId, destinationLink, budget.seconds());
                receipt.store(connection, attempt, transactionId, destinationLink, budget.seconds());
                connection.setNetworkTimeout(Runnable::run, budget.seconds() * 1000);
                committing = true;
                connection.commit();
                return verified;
            } catch (SQLException | RuntimeException failure) {
                if (!committing) {
                    try {
                        connection.rollback();
                    } catch (SQLException rollbackFailure) {
                        failure.addSuppressed(rollbackFailure);
                    }
                }
                throw failure;
            }
        }
    }

    private boolean authorized(Connection connection, Attempt attempt, Budget budget) throws SQLException {
        int seconds = budget.seconds();
        connection.setNetworkTimeout(Runnable::run, seconds * 1000);
        return contract.approved(connection, attempt, seconds);
    }

    private static List<ExpectedLink> retained(List<ExpectedLink> links, int destination) {
        return links.stream().filter(link -> link.sourceNodeId() == destination).toList();
    }

    private static boolean valid(List<ExpectedLink> links) {
        return links != null && links.size() <= 500
            && links.stream().allMatch(link -> link != null && link.sourceLinkId() > 0 && link.sourceNodeId() > 0)
            && links.stream().map(ExpectedLink::sourceLinkId).distinct().count() == links.size();
    }

    private static String digest(Attempt attempt, List<ExpectedLink> before, ExpectedLink after) {
        var plan = attempt.plan();
        return Sha256.hex(String.join("|", "ARISHA-REASSIGNMENT-1", attempt.commandId().toString(),
            attempt.attemptId().toString(), attempt.contractSha256(), plan.installationId().toString(),
            Integer.toString(plan.sourceDeviceId()), Integer.toString(plan.sourceDestinationNodeId()),
            before.stream().map(link -> link.sourceLinkId() + ":" + link.sourceNodeId()).collect(Collectors.joining(",")),
            after.sourceLinkId() + ":" + after.sourceNodeId()));
    }

    @FunctionalInterface
    interface ConnectionSource {
        /** Opens a new, unpooled write-identity connection in the supplied budget. */
        Connection open(int timeoutSeconds) throws SQLException;
    }

    @FunctionalInterface
    interface ContractGuard {
        /** Checks installed source identity, reviewed metadata and effective source grants within this transaction. */
        boolean approved(Connection connection, Attempt attempt, int timeoutSeconds) throws SQLException;
    }

    interface Journal {
        /** Retains the transaction coordinate before mutation. Returns only after durable commit. */
        void bound(Attempt attempt, long transactionId, int timeoutSeconds);

        /** Retains the exact locked readback before the source commit. */
        void precommit(Attempt attempt, long transactionId, ExpectedLink link, int timeoutSeconds);
    }

    interface Receipt {
        void fence(Connection connection, Attempt attempt, long transactionId, int timeoutSeconds) throws SQLException;
        void store(Connection connection, Attempt attempt, long transactionId, ExpectedLink link, int timeoutSeconds)
            throws SQLException;
    }

    private static final class Budget {
        private final Clock clock;
        private final Instant deadline;
        private final long start = System.nanoTime();
        private final Duration maximum;

        private Budget(Clock clock, Instant deadline) {
            this.clock = clock;
            this.deadline = deadline;
            this.maximum = remaining();
        }

        int connectionSeconds() {
            return Math.min(20, remainingSeconds());
        }

        int seconds() {
            return Math.min(5, remainingSeconds());
        }

        private int remainingSeconds() {
            long left = Math.min(remaining().toNanos(), maximum.toNanos() - (System.nanoTime() - start));
            if (left < Duration.ofSeconds(1).toNanos() || Thread.currentThread().isInterrupted()) {
                throw new IllegalStateException("Source reassignment deadline reached.");
            }
            return (int) (left / Duration.ofSeconds(1).toNanos());
        }

        private Duration remaining() {
            var now = clock.instant();
            if (!deadline.isAfter(now)) return Duration.ZERO;
            var left = Duration.between(now, deadline);
            return left.compareTo(Duration.ofMinutes(2)) > 0 ? Duration.ofMinutes(2) : left;
        }
    }
}
