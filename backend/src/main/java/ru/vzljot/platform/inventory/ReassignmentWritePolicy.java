package ru.vzljot.platform.inventory;

import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class ReassignmentWritePolicy {
    private final boolean enabled;
    private final ObjectProvider<ReassignmentWriteGateway> authorities;

    ReassignmentWritePolicy(@Value("${app.reassignment.confirmation-enabled:false}") boolean enabled,
            ObjectProvider<ReassignmentWriteGateway> authorities) {
        this.enabled = enabled;
        this.authorities = authorities;
    }

    ReassignmentWriteGateway gateway() {
        return enabled ? reviewGateway() : null;
    }

    ReassignmentWriteGateway reviewGateway() {
        return authorities.getIfUnique();
    }

    boolean configured() {
        return gateway() != null;
    }

    Optional<String> contract(UUID installationId) {
        var gateway = gateway();
        return gateway == null ? Optional.empty() : contract(gateway, installationId);
    }

    static Optional<String> contract(ReassignmentWriteGateway gateway, UUID installationId) {
        return gateway.approvedContract(installationId).filter(hash -> hash.matches("[0-9a-f]{64}"));
    }
}
