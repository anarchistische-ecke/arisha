package ru.vzljot.platform.identity;

import java.util.Set;
import java.util.UUID;

public record AuthenticatedUser(
        UUID userId,
        UUID sessionId,
        String username,
        String displayName,
        Set<RoleCode> roles,
        Set<String> permissions,
        boolean forcePasswordChange) {
}

