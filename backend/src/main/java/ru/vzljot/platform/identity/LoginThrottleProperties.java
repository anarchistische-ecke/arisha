package ru.vzljot.platform.identity;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app.security.login-source")
public record LoginThrottleProperties(int maxAttempts, Duration window) {
    public LoginThrottleProperties {
        if (maxAttempts < 1 || maxAttempts > 10000 || window == null
                || window.compareTo(Duration.ofSeconds(1)) < 0
                || window.compareTo(Duration.ofHours(24)) > 0) {
            throw new IllegalArgumentException("Invalid login source limit/window");
        }
    }
}
