package ru.vzljot.platform.inventory;

import java.util.UUID;
import java.time.Instant;
import java.util.function.Supplier;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import ru.vzljot.platform.common.ApiException;

/** Fixture-only coordinator. No HTTP endpoint, scheduler, or production bean activates this mapping. */
@Service
@Profile("verification & !production")
public class InventoryRefreshService {
    private final InventoryRefreshState state;
    private final InventorySnapshotPublisher publisher;
    InventoryRefreshService(InventoryRefreshState state, InventorySnapshotPublisher publisher) {
        this.state=state; this.publisher=publisher;
    }
    public record Status(String state,String owner,long ownerEpoch,long generation,
            Instant lastAttemptAt,Instant lastSuccessAt,String reasonCode,long staleAfterSeconds) {}
    @PreAuthorize("hasAuthority('integrations.manage')")
    public Status statusFixture(UUID installation) { return state.status(installation); }
    @PreAuthorize("hasAuthority('integrations.manage')")
    public InventorySnapshotPublisher.Result refreshFixture(UUID installation,Supplier<InventorySnapshot> source) {
        // Capture must never hold a caller's PostgreSQL transaction or connection locks.
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw InventorySnapshot.failure("INVENTORY_CAPTURE_TRANSACTION_FORBIDDEN");
        var attempt=state.begin(installation);
        try { return publisher.publish(attempt,source.get()); }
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
