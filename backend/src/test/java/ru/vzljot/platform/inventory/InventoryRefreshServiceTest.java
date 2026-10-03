package ru.vzljot.platform.inventory;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import ru.vzljot.platform.common.ApiException;

class InventoryRefreshServiceTest {
    final InventoryCaptureExecutor captures=new InventoryCaptureExecutor();
    @org.junit.jupiter.api.AfterEach void cleanup() { captures.close(); }
    @Test void secondaryStatusFailureKeepsOriginalSanitizedFailure() {
        var state=mock(InventoryRefreshState.class);var publisher=mock(InventorySnapshotPublisher.class);
        var installation=UUID.randomUUID();var attempt=new InventoryRefreshState.Attempt(installation,UUID.randomUUID(),0,InventorySnapshotTest.NOW,0);
        when(state.beginDue(installation,false)).thenReturn(java.util.Optional.of(attempt));
        doThrow(new IllegalStateException("private database detail")).when(state).failed(any(),any());
        var service=new InventoryRefreshService(state,publisher,captures);
        assertThatThrownBy(()->service.refreshFixture(installation,()->{throw InventorySnapshot.failure("INVENTORY_SOURCE_LIMIT_EXCEEDED");}))
            .isInstanceOfSatisfying(ApiException.class,e->{
                assertThat(e.code()).isEqualTo("INVENTORY_SOURCE_LIMIT_EXCEEDED");
                assertThat(e.getSuppressed()).hasSize(1);
                assertThat(((ApiException)e.getSuppressed()[0]).code()).isEqualTo("INVENTORY_STATUS_WRITE_FAILED");
                assertThat(e.getSuppressed()[0].getMessage()).doesNotContain("private");
            });
        verifyNoInteractions(publisher);
    }
    @Test void ambientTransactionIsRejectedBeforeAttemptOrCapture() {
        var state=mock(InventoryRefreshState.class);var publisher=mock(InventorySnapshotPublisher.class);
        var service=new InventoryRefreshService(state,publisher,captures);
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            assertThatThrownBy(()->service.refreshFixture(UUID.randomUUID(),()->{throw new AssertionError("Capture must not run");}))
                .isInstanceOfSatisfying(ApiException.class,e->assertThat(e.code()).isEqualTo("INVENTORY_CAPTURE_TRANSACTION_FORBIDDEN"));
        } finally { TransactionSynchronizationManager.setActualTransactionActive(false); }
        verifyNoInteractions(state,publisher);
    }
}
