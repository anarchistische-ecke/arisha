package ru.vzljot.platform.inventory;

import java.util.UUID;
import ru.vzljot.platform.integration.VzljotSqlAdmission;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.context.annotation.Profile;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.access.prepost.PreAuthorize;
import ru.vzljot.platform.identity.AuthenticatedUser;

@Service
@Profile("production")
@ConditionalOnProperty(name="app.inventory.production.enabled",havingValue="true")
class InventoryProductionRefresh {
    private final InventoryProductionPermit permit;private final InventoryRefreshService engine;
    private final InventoryRefreshState state;private final InventoryOperatorAuthorization authorization;
    private final InventorySourceGateway source;
    InventoryProductionRefresh(InventoryProductionPermit permit,InventoryRefreshService engine,InventoryRefreshState state,
            InventoryOperatorAuthorization authorization,
            @org.springframework.beans.factory.annotation.Qualifier("inventoryProductionSource") InventorySourceGateway source) {
        this.permit=permit;this.engine=engine;this.state=state;this.authorization=authorization;this.source=source;
    }
    @PreAuthorize("hasAuthority('integrations.manage')")
    public View status(UUID installation) {
        permit.guard(installation);var review=permit.review();
        return new View(state.status(installation),review.policyHash(),review.projectionFingerprint());
    }
    public record View(InventoryRefreshService.Status status,String policyHash,String projectionFingerprint) {}
    @PreAuthorize("hasAuthority('integrations.manage')")
    public InventorySnapshotPublisher.Result refresh(AuthenticatedUser actor,UUID installation,long epoch,String proof,String reason) {
        permit.guard(installation);
        authorization.consumeRefresh(actor,proof,reason);
        return engine.refreshNative(installation,epoch,false,()->source.capture(permit.review().projectionFingerprint()))
            .orElseThrow(()->InventorySnapshot.failure("INVENTORY_REFRESH_DEFERRED"));
    }
    Optional<InventorySnapshotPublisher.Result> tick() {
        var review=permit.review();var installation=review.installation();
        var health=state.status(installation);
        if(!"FULL".equals(health.owner()) || "PAUSED".equals(health.state())) return Optional.empty();
        return engine.refreshNative(installation,health.ownerEpoch(),true,
                () -> VzljotSqlAdmission.capture(() -> source.capture(review.projectionFingerprint()),
                        () -> InventorySnapshot.failure("INVENTORY_CAPTURE_INTERRUPTED")));
    }
}
