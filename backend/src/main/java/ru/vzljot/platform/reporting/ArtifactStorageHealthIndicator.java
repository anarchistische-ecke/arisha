package ru.vzljot.platform.reporting;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.stereotype.Component;

@Component("artifactStorageHealthIndicator")
class ArtifactStorageHealthIndicator implements HealthIndicator {
    private final ArtifactStorage storage;
    private final long minimumFreeBytes;

    ArtifactStorageHealthIndicator(ArtifactStorage storage,
            @Value("${app.exports.minimum-free-bytes:67108864}") long minimumFreeBytes) {
        if (minimumFreeBytes < 0) throw new IllegalArgumentException("Minimum artifact free space must not be negative");
        this.storage = storage;
        this.minimumFreeBytes = minimumFreeBytes;
    }

    @Override
    public Health health() {
        try {
            storage.checkWritable(minimumFreeBytes);
            return Health.up().build();
        } catch (java.io.IOException | SecurityException failure) {
            // Health is public: no filesystem paths, credentials, or exception messages.
            return Health.down().withDetail("reason", "ARTIFACT_STORAGE_UNAVAILABLE").build();
        }
    }
}
