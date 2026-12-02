package ru.vzljot.platform.inventory;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import ru.vzljot.platform.inventory.MssqlReassignmentAttemptEvidence.Source;
import ru.vzljot.platform.inventory.MssqlReassignmentAttemptEvidence.Terminal;
import ru.vzljot.platform.inventory.MssqlReassignmentAttemptEvidence.TerminalOutcome;
import ru.vzljot.platform.inventory.ReassignmentAttemptJournal.Binding;
import ru.vzljot.platform.inventory.MssqlReassignmentAttemptEvidence.ReceiptObservation;
import ru.vzljot.platform.inventory.MssqlReassignmentAttemptEvidence.ReceiptState;
import ru.vzljot.platform.inventory.ReassignmentPreviewService.ExpectedLink;
import ru.vzljot.platform.inventory.ReassignmentWriteGateway.Attempt;
import ru.vzljot.platform.inventory.ReassignmentWriteGateway.Disposition;

final class MssqlReassignmentAttemptEvidenceTest {
    private static final UUID INSTALL = UUID.fromString("00000000-0000-0000-0000-00000000000a");
    private static final UUID DEVICE = UUID.fromString("00000000-0000-0000-0000-00000000000d");
    private static final UUID CMD = UUID.fromString("00000000-0000-0000-0000-0000000000c1");
    private static final UUID ATTEMPT_ID = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
    private static final Instant NOW = Instant.parse("2024-01-01T00:00:00Z");
    private static final String HASH = "a".repeat(64);
    private static final String RECORD = "b".repeat(64);
    private static final ExpectedLink LINK = new ExpectedLink(7, 11);
    private static final ExpectedLink OTHER = new ExpectedLink(8, 11);

    private final List<Integer> linkReads = new ArrayList<>();

    private Attempt attempt(Instant deadline) {
        var plan = new ReassignmentPreviewService.CommandPlan(1, INSTALL, DEVICE, 5, NOW, UUID.randomUUID(), 2,
            UUID.randomUUID(), 11, NOW, "r", List.of(LINK));
        return new Attempt(CMD, ATTEMPT_ID, HASH, deadline, plan);
    }

    private Source source(boolean rollback, ExpectedLink observed, String record) {
        return new Source() {
            @Override public ReceiptObservation receipt(Attempt attempt, long transactionId, int timeoutSeconds) {
                return new ReceiptObservation(ReceiptState.UNPROVEN_ABSENT, null);
            }
            @Override public Optional<Terminal> terminal(long tx, UUID id, int t) {
                return Optional.of(new Terminal(rollback ? TerminalOutcome.ROLLBACK : TerminalOutcome.COMMIT, record));
            }
            @Override public List<ExpectedLink> links(int sourceDeviceId, int t) {
                linkReads.add(sourceDeviceId);
                return List.of(observed);
            }
        };
    }

    private Source source(ReceiptObservation receipt, Source base) {
        return new Source() {
            @Override public ReceiptObservation receipt(Attempt attempt, long transactionId, int timeoutSeconds)
                    throws SQLException {
                return receipt;
            }
            @Override public Optional<Terminal> terminal(long tx, UUID id, int t) throws SQLException {
                return base.terminal(tx, id, t);
            }
            @Override public List<ExpectedLink> links(int sourceDeviceId, int t) throws SQLException {
                return base.links(sourceDeviceId, t);
            }
        };
    }

    private Source unreachableTerminal() {
        return unreachableTerminal(List.of(LINK));
    }

    private Source unreachableTerminal(List<ExpectedLink> observed) {
        return new Source() {
            @Override public ReceiptObservation receipt(Attempt attempt, long transactionId, int timeoutSeconds) {
                return new ReceiptObservation(ReceiptState.UNPROVEN_ABSENT, null);
            }
            @Override public Optional<Terminal> terminal(long tx, UUID id, int t) {
                throw new AssertionError("terminal must not be called");
            }
            @Override public List<ExpectedLink> links(int sourceDeviceId, int t) {
                linkReads.add(sourceDeviceId);
                return observed;
            }
        };
    }

    private MssqlReassignmentAttemptEvidence evidence(Optional<Binding> binding, Source source) {
        return new MssqlReassignmentAttemptEvidence(INSTALL, HASH,
            (Attempt a, int t) -> binding, source, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test void supportsScopeAndValidHashWithoutIo() {
        var e = evidence(Optional.of(new Binding(1, LINK)), source(false, LINK, RECORD));
        assertThat(e.supports(INSTALL, HASH)).isTrue();
        assertThat(e.supports(UUID.randomUUID(), HASH)).isFalse();
        assertThat(e.supports(INSTALL, "c".repeat(64))).isFalse();
        assertThat(e.supports(null, HASH)).isFalse();
        assertThat(linkReads).isEmpty();
    }

    @Test void failsClosedOnMissingBindingAmbiguousTerminalAndExpiry() {
        var a = attempt(NOW.plusSeconds(30));
        assertThat(evidence(Optional.empty(), source(false, LINK, RECORD)).inspect(a)).isEmpty();
        Source ambiguous = new Source() {
            @Override public ReceiptObservation receipt(Attempt attempt, long transactionId, int timeoutSeconds) {
                return new ReceiptObservation(ReceiptState.UNPROVEN_ABSENT, null);
            }
            @Override public Optional<Terminal> terminal(long tx, UUID id, int t) { return Optional.empty(); }
            @Override public List<ExpectedLink> links(int s, int t) { return List.of(LINK); }
        };
        assertThat(evidence(Optional.of(new Binding(1, LINK)), ambiguous).inspect(a)).isEmpty();
        assertThat(evidence(Optional.of(new Binding(1, LINK)), source(false, LINK, RECORD))
            .inspect(attempt(NOW.minusSeconds(1)))).isEmpty();
    }

    @Test void rollbackIsNotAppliedWithoutReadingLinks() {
        linkReads.clear();
        var out = evidence(Optional.of(new Binding(9, null)), source(true, LINK, RECORD)).inspect(attempt(NOW.plusSeconds(30)));
        assertThat(out.orElseThrow().disposition()).isEqualTo(Disposition.NOT_APPLIED);
        assertThat(out.orElseThrow().readback()).isEmpty();
        assertThat(linkReads).isEmpty();
    }

    @Test void commitRequiresMatchingPrecommitAndExactObservedLink() {
        var a = attempt(NOW.plusSeconds(30));
        var correct = source(new ReceiptObservation(ReceiptState.COMMITTED, LINK), unreachableTerminal());
        assertThat(evidence(Optional.of(new Binding(1, null)), correct).inspect(a)).isEmpty();
        assertThat(evidence(Optional.of(new Binding(1, OTHER)), correct).inspect(a)).isEmpty();
        var changed = source(new ReceiptObservation(ReceiptState.COMMITTED, LINK), source(false, OTHER, RECORD));
        assertThat(evidence(Optional.of(new Binding(1, LINK)), changed).inspect(a)).isEmpty();
    }

    @Test void signedCommitCannotSubstituteForMissingReceipt() {
        var a = attempt(NOW.plusSeconds(30));
        assertThat(evidence(Optional.of(new Binding(1, LINK)), source(false, LINK, RECORD)).inspect(a)).isEmpty();
        assertThat(linkReads).isEmpty();
    }

    @Test void rejectsBadDigestAndSqlFailure() {
        var a = attempt(NOW.plusSeconds(30));
        assertThat(evidence(Optional.of(new Binding(1, LINK)), source(true, LINK, "short")).inspect(a)).isEmpty();
        Source failing = new Source() {
            @Override public ReceiptObservation receipt(Attempt attempt, long transactionId, int timeoutSeconds) {
                return new ReceiptObservation(ReceiptState.UNPROVEN_ABSENT, null);
            }
            @Override public Optional<Terminal> terminal(long tx, UUID id, int t) throws SQLException {
                throw new SQLException("boom");
            }
            @Override public List<ExpectedLink> links(int s, int t) { return List.of(LINK); }
        };
        assertThat(evidence(Optional.of(new Binding(1, LINK)), failing).inspect(a)).isEmpty();
    }

    @Test void appliedFromReceiptWithoutTerminal() {
        var a = attempt(NOW.plusSeconds(30));
        var out = evidence(Optional.of(new Binding(1, LINK)),
            source(new ReceiptObservation(ReceiptState.COMMITTED, LINK), unreachableTerminal())).inspect(a).orElseThrow();
        assertThat(out.disposition()).isEqualTo(Disposition.APPLIED);
        assertThat(out.readback()).containsExactly(LINK);
    }

    @Test void receiptMismatchAndSqlFailureRemainUnknownWithoutTerminal() {
        var a = attempt(NOW.plusSeconds(30));
        assertThat(evidence(Optional.of(new Binding(1, LINK)),
            source(new ReceiptObservation(ReceiptState.COMMITTED, OTHER), unreachableTerminal())).inspect(a)).isEmpty();
        Source failing = new Source() {
            @Override public ReceiptObservation receipt(Attempt attempt, long transactionId, int timeoutSeconds)
                    throws SQLException {
                throw new SQLException("boom");
            }
            @Override public Optional<Terminal> terminal(long tx, UUID id, int t) {
                throw new AssertionError("terminal must not be called");
            }
            @Override public List<ExpectedLink> links(int s, int t) {
                throw new AssertionError("links must not be called");
            }
        };
        assertThat(evidence(Optional.of(new Binding(1, LINK)), failing).inspect(a)).isEmpty();
        assertThat(linkReads).isEmpty();
    }

    @Test void receiptPresentRollbackDoesNotCertifyNotApplied() {
        var a = attempt(NOW.plusSeconds(30));
        var out = evidence(Optional.of(new Binding(1, LINK)),
            source(new ReceiptObservation(ReceiptState.COMMITTED, LINK), source(true, LINK, RECORD))).inspect(a);
        assertThat(out.orElseThrow().disposition()).isEqualTo(Disposition.APPLIED);
    }

    @Test void rollbackDigestVariesWithRecordHash() {
        var a = attempt(NOW.plusSeconds(30));
        var first = evidence(Optional.of(new Binding(9, null)), source(true, LINK, RECORD)).inspect(a).orElseThrow();
        var again = evidence(Optional.of(new Binding(9, null)), source(true, LINK, RECORD)).inspect(a).orElseThrow();
        var other = evidence(Optional.of(new Binding(9, null)), source(true, LINK, "c".repeat(64))).inspect(a).orElseThrow();
        assertThat(again.evidenceSha256()).isEqualTo(first.evidenceSha256());
        assertThat(other.evidenceSha256()).isNotEqualTo(first.evidenceSha256());
    }

    @Test void settledAbsentWithExactOriginalLinksIsNotAppliedWithoutTerminal() {
        var a = attempt(NOW.plusSeconds(30));
        var out = evidence(Optional.of(new Binding(1, LINK)),
            source(new ReceiptObservation(ReceiptState.SETTLED_ABSENT, null), unreachableTerminal())).inspect(a);
        assertThat(out.orElseThrow().disposition()).isEqualTo(Disposition.NOT_APPLIED);
        assertThat(out.orElseThrow().readback()).isEmpty();
    }

    @Test void settledAbsentWithChangedEmptyOrUnrelatedLinksRemainsUnknown() {
        var a = attempt(NOW.plusSeconds(30));
        for (var observed : List.<List<ExpectedLink>>of(List.of(OTHER), List.of(), List.of(LINK, OTHER))) {
            var absence = source(new ReceiptObservation(ReceiptState.SETTLED_ABSENT, null), unreachableTerminal(observed));
            assertThat(evidence(Optional.of(new Binding(1, LINK)), absence).inspect(a)).isEmpty();
        }
    }

    @Test void settledAbsentWithoutJournalBindingRemainsUnknown() {
        var a = attempt(NOW.plusSeconds(30));
        assertThat(evidence(Optional.empty(),
            source(new ReceiptObservation(ReceiptState.SETTLED_ABSENT, null), unreachableTerminal())).inspect(a)).isEmpty();
    }
}
