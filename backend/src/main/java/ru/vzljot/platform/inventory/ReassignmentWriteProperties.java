package ru.vzljot.platform.inventory;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app.reassignment.write")
record ReassignmentWriteProperties(boolean enabled, String permitFile, String permitSha256, String writerHost,
        int writerPort, String writerDatabase, String writerUsername, String writerPassword,
        String writerTrustStore, String writerTrustStorePassword) {

    @Override public String toString() { return "ReassignmentWriteProperties[redacted]"; }
}
