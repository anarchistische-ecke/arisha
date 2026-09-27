package ru.vzljot.platform.integration;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app.vzljot-sql")
public record VzljotSqlProperties(boolean enabled, String host, int port, String database,
                                  String username, String password, String trustStore,
                                  String trustStorePassword) {
    // Never render credentials through the record's generated toString().
    @Override public String toString() { return "VzljotSqlProperties[redacted]"; }
}
