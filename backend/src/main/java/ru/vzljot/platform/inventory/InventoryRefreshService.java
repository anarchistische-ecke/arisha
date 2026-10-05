package ru.vzljot.platform.inventory;

import java.util.UUID;
import java.util.Optional;
import java.time.Instant;
import java.util.function.Supplier;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import ru.vzljot.platform.common.ApiException;

/** Shared bounded coordinator; every admission/publication is guarded by its runtime registration. */
@Service
@InventoryRuntime
public class InventoryRefreshService {
    private final InventoryRefreshState state;
    private final InventorySnapshotPublisher publisher;
    private final InventoryCaptureExecutor captures;
    InventoryRefreshService(InventoryRefreshState state, InventorySnapshotPublisher publisher,InventoryCaptureExecutor captures) {
        this.state=state; this.publisher=publisher;this.captures=captures;
    }
    public record Status(String state,String owner,long ownerEpoch,long generation,
            Instant lastAttemptAt,Instant lastSuccessAt,String reasonCode,long staleAfterSeconds) {}
    @PreAuthorize("hasAuthority('integrations.manage')")
    public Status statusFixture(UUID installation) {
        state.guardFixture(installation); return state.status(installation); }
    public record RuntimeStatus(long ownerEpoch,Instant startedAt,Instant leaseUntil,Instant nextAttemptAt,
            Instant completedAt,Long lastDurationMs,long consecutiveFailures,long started,long succeeded,
            long failed,long expired,long superseded) {}
    @PreAuthorize("hasAuthority('integrations.manage')")
    public RuntimeStatus runtimeFixture(UUID installation) {
        state.guardFixture(installation);
        var runtime=state.runtime(installation);
        return runtime==null?null:new RuntimeStatus(runtime.ownerEpoch(),runtime.startedAt(),runtime.leaseUntil(),
            runtime.nextAttemptAt(),runtime.completedAt(),runtime.lastDurationMs(),runtime.consecutiveFailures(),
            runtime.started(),runtime.succeeded(),runtime.failed(),runtime.expired(),runtime.superseded());
    }
    @PreAuthorize("hasAuthority('integrations.manage')")
    public InventorySnapshotPublisher.Result refreshFixture(UUID installation,Supplier<InventorySnapshot> source) {
        rejectAmbientTransaction();
        state.guardFixture(installation);
        var attempt=state.beginDue(installation,false).orElseThrow(()->InventorySnapshot.failure("INVENTORY_REFRESH_DEFERRED"));
        return capture(attempt,source);
    }
    /** One due attempt per tick, no sleeping/retry loop or production capture registration. */
    @PreAuthorize("hasAuthority('integrations.manage')")
    public Optional<InventorySnapshotPublisher.Result> refreshDueFixture(UUID installation,Supplier<InventorySnapshot> source) {
        rejectAmbientTransaction();
        state.guardFixture(installation);
        return state.beginDue(installation,true).map(attempt->capture(attempt,source));
    }
    /** Internal timer entry, restricted to the fixture scheduler's immutable registration. */
    Optional<InventorySnapshotPublisher.Result> refreshScheduledFixture(UUID installation,long expectedEpoch,Supplier<InventorySnapshot> source) {
        rejectAmbientTransaction();
        state.guardFixture(installation);
        return state.beginDueAtEpoch(installation,true,expectedEpoch).map(attempt->capture(attempt,source));
    }
    Optional<InventorySnapshotPublisher.Result> refreshNative(UUID installation,long expectedEpoch,
            boolean scheduled,Supplier<InventorySnapshot> source) {
        rejectAmbientTransaction();
        return state.beginDueAtEpoch(installation,scheduled,expectedEpoch).map(attempt->capture(attempt,source));
    }
    private void rejectAmbientTransaction() {
        // Capture must never hold a caller's PostgreSQL transaction or connection locks.
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw InventorySnapshot.failure("INVENTORY_CAPTURE_TRANSACTION_FORBIDDEN");
    }
    private InventorySnapshotPublisher.Result capture(InventoryRefreshState.Attempt attempt,Supplier<InventorySnapshot> source) {
        try { return publisher.publish(attempt,captures.capture(attempt.installation(),source)); }
        catch (RuntimeException failure) {
            String code=failure instanceof ApiException api && api.code().matches("(?:INVENTORY|VZLJOT)_[A-Z_]{1,60}")
                    ? api.code() : "INVENTORY_REFRESH_FAILED";
            var sanitized=InventorySnapshot.failure(code);
            try { state.failed(attempt,code); }
            catch (RuntimeException statusFailure) {
                sanitized.addSuppressed(InventorySnapshot.failure("INVENTORY_STATUS_WRITE_FAILED"));
            }
            throw sanitized;
        }
    }
}
