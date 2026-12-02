package ru.vzljot.platform.inventory;

import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import ru.vzljot.platform.common.Sha256;
import ru.vzljot.platform.inventory.ReassignmentAttemptJournal.Binding;
import ru.vzljot.platform.inventory.ReassignmentPreviewService.ExpectedLink;
import ru.vzljot.platform.inventory.ReassignmentWriteGateway.Attempt;
import ru.vzljot.platform.inventory.ReassignmentWriteGateway.Disposition;
import ru.vzljot.platform.inventory.ReassignmentWriteGateway.ReviewEvidence;

final class MssqlReassignmentAttemptEvidence implements ReassignmentAttemptEvidence {
    private static final Comparator<ExpectedLink> LINK_ORDER = Comparator.comparingInt(ExpectedLink::sourceLinkId)
        .thenComparingInt(ExpectedLink::sourceNodeId);
    private final UUID installation;
    private final String approvalHash;
    private final JournalReader journal;
    private final Source source;
    private final Clock clock;

    MssqlReassignmentAttemptEvidence(UUID installation, String approvalHash, JournalReader journal, Source source, Clock clock) {
        this.installation = installation;
        this.approvalHash = approvalHash;
        this.journal = journal;
        this.source = source;
        this.clock = clock;
    }

    @Override public boolean supports(UUID requestedInstallation, String requestedApprovalHash) {
        return requestedInstallation != null && requestedInstallation.equals(installation)
            && ReassignmentCommandEvidence.digestValid(approvalHash) && approvalHash.equals(requestedApprovalHash);
    }

    @Override public Optional<ReviewEvidence> inspect(Attempt attempt) {
        if (attempt == null || attempt.plan() == null || !supports(attempt.plan().installationId(), approvalHash)
                || attempt.commandId() == null || attempt.attemptId() == null || attempt.deadline() == null
                || !ReassignmentCommandEvidence.digestValid(attempt.contractSha256())
                || attempt.plan().sourceDeviceId() <= 0) return Optional.empty();
        try {
            var binding = journal.read(attempt, seconds(attempt)).orElse(null);
            if (binding == null || binding.transactionId() <= 0) return Optional.empty();
            var receipt = source.receipt(attempt, binding.transactionId(), seconds(attempt));
            if (receipt.state() == ReceiptState.UNPROVEN_ABSENT && receipt.link() == null) {
                var event = source.terminal(binding.transactionId(), attempt.attemptId(), seconds(attempt)).orElse(null);
                if (event == null || event.outcome() != TerminalOutcome.ROLLBACK
                        || !ReassignmentCommandEvidence.digestValid(event.recordSha256())) return Optional.empty();
                return evidence(attempt, binding, "XE_ROLLBACK", event.recordSha256(), Disposition.NOT_APPLIED, List.of());
            }
            if (receipt.state() == ReceiptState.SETTLED_ABSENT && receipt.link() == null) {
                var before = attempt.plan().currentLinks().stream().sorted(LINK_ORDER).toList();
                var actual = source.links(attempt.plan().sourceDeviceId(), seconds(attempt));
                if (!before.equals(actual.stream().sorted(LINK_ORDER).toList())) return Optional.empty();
                var fingerprint = before.stream().map(link -> link.sourceLinkId() + ":" + link.sourceNodeId())
                    .collect(Collectors.joining(","));
                return evidence(attempt, binding, "SETTLED_ABSENCE", Sha256.hex(fingerprint),
                    Disposition.NOT_APPLIED, List.of());
            }
            var expected = binding.precommitLink();
            if (receipt.state() != ReceiptState.COMMITTED || receipt.link() == null || !receipt.link().equals(expected)
                    || !ReassignmentCommandEvidence.readbackMatches(attempt.plan(), List.of(receipt.link()))) {
                return Optional.empty();
            }
            var actual = source.links(attempt.plan().sourceDeviceId(), seconds(attempt));
            return List.of(expected).equals(actual)
                ? evidence(attempt, binding, "ATOMIC_RECEIPT", "-", Disposition.APPLIED, actual) : Optional.empty();
        } catch (SQLException | RuntimeException unavailable) {
            return Optional.empty();
        }
    }

    private Optional<ReviewEvidence> evidence(Attempt attempt, Binding binding, String origin, String recordHash,
            Disposition disposition, List<ExpectedLink> links) {
        var link = binding.precommitLink();
        var digest = Sha256.hex(String.join("|", "ARISHA-REASSIGNMENT-RECOVERY-2", approvalHash,
            installation.toString(), attempt.commandId().toString(), attempt.attemptId().toString(),
            attempt.contractSha256(), Integer.toString(attempt.plan().sourceDeviceId()),
            Long.toString(binding.transactionId()), origin, recordHash,
            link == null ? "-" : link.sourceLinkId() + ":" + link.sourceNodeId()));
        return clock.instant().isBefore(attempt.deadline())
            ? Optional.of(new ReviewEvidence(disposition, List.copyOf(links), digest)) : Optional.empty();
    }

    private int seconds(Attempt attempt) {
        var seconds = Duration.between(clock.instant(), attempt.deadline()).toSeconds();
        if (seconds < 1 || Thread.currentThread().isInterrupted()) {
            throw new IllegalStateException("Reassignment evidence deadline reached.");
        }
        return (int) Math.min(5, seconds);
    }

    @FunctionalInterface
    interface JournalReader {
        Optional<Binding> read(Attempt attempt, int timeoutSeconds);
    }

    interface Source {
        /** Errors leave the attempt unresolved. */
        ReceiptObservation receipt(Attempt attempt, long transactionId, int timeoutSeconds) throws SQLException;
        Optional<Terminal> terminal(long transactionId, UUID attemptId, int timeoutSeconds) throws SQLException;
        List<ExpectedLink> links(int sourceDeviceId, int timeoutSeconds) throws SQLException;
    }

    enum TerminalOutcome { COMMIT, ROLLBACK }
    record Terminal(TerminalOutcome outcome, String recordSha256) {}
    enum ReceiptState { COMMITTED, SETTLED_ABSENT, UNPROVEN_ABSENT }
    record ReceiptObservation(ReceiptState state, ExpectedLink link) {}
}
