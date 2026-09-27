package ru.vzljot.platform.identity;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app.security")
public record IdentityProperties(
        String cookieName,
        boolean secureCookie,
        Duration idleTimeout,
        Duration absoluteTimeout,
        Duration reauthenticationTimeout,
        int maxFailedLogins,
        Duration lockDuration) {
}

