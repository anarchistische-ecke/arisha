package ru.vzljot.platform.reporting;

import java.util.List;
import java.util.Map;
import java.util.UUID;

record ReportRunManifest(UUID runId, UUID profileId, String inputsSha256, String mode, String referenceCommit,
                         String start, String endInclusive, Map<String, String> settings, List<Item> items) {
    record Item(int selectionId, int externalDeviceId, String referenceFilename, String archivePath,
                Long rowCount, Long sizeBytes, String sha256, String errorCode) {}
}
