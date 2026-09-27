package ru.vzljot.platform.integration;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app.integrations")
public record IntegrationProperties(
        boolean vzljotReadEnabled,
        boolean vzljotWriteEnabled,
        boolean googleSheetsEnabled) {
}

