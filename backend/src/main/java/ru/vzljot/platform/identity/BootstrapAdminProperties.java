package ru.vzljot.platform.identity;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app.bootstrap-admin")
public record BootstrapAdminProperties(
        boolean enabled,
        String username,
        String displayName,
        String password) {
    @Override public String toString() { return "BootstrapAdminProperties[credentials redacted]"; }
}
