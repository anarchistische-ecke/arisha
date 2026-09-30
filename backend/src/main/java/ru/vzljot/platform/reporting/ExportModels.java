package ru.vzljot.platform.reporting;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import ru.vzljot.platform.readings.ReadingModels.Channels;
import ru.vzljot.platform.readings.ReadingModels.Query;

public final class ExportModels {
    private ExportModels() {}

    public record Request(@NotNull Instant start, @NotNull Instant end,
                          @NotEmpty @Size(max = 50) List<@NotNull @Size(min = 1, max = 80) String> channels,
                          @NotNull String resolution, @NotNull String format) {}

    public record Artifact(UUID id, UUID jobId, String relativePath, String filename,
                           long sizeBytes, String sha256, String mediaType,
                           Instant createdAt, Instant retainUntil, Instant expiredAt) {}

    public record ArtifactSummary(UUID id, String filename, long sizeBytes, String sha256,
                                  Instant retainUntil, boolean expired) {}

    public record Job(UUID id, String type, String format, UUID deviceId, String state, long progressCurrent,
                      long progressTotal, Instant queuedAt, Instant startedAt, Instant finishedAt,
                      Instant heartbeatAt, UUID requestedBy, Query query, Channels sourceSnapshot,
                      String resultSummary, String errorCode, ArtifactSummary artifact) {}

    public record JobListItem(Job job, String deviceName) {}
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.ALWAYS)
    public record JobPage(List<JobListItem> items, String nextCursor, long activeCount) {}

    record StoredJob(Job job, String requestHash, UUID runToken) {}
}
