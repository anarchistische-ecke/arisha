package ru.vzljot.platform.inventory;

import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class ReassignmentWritePolicy {
    private final boolean enabled;
    private final ObjectProvider<Authority> authorities;

    ReassignmentWritePolicy(@Value("${app.reassignment.confirmation-enabled:false}") boolean enabled,
            ObjectProvider<Authority> authorities) {
        this.enabled = enabled;
        this.authorities = authorities;
    }

    boolean configured() {
        return enabled && authorities.getIfUnique() != null;
    }

    Optional<String> contract(UUID installationId) {
        var authority = enabled ? authorities.getIfUnique() : null;
        return authority == null ? Optional.empty()
            : authority.approvedContract(installationId).filter(hash -> hash.matches("[0-9a-f]{64}"));
    }

    /** Implemented with the installed reassignment adapter and its reviewed write contract. */
    interface Authority {
        Optional<String> approvedContract(UUID installationId);
    }
}
