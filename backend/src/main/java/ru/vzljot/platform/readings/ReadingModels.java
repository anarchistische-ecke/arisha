package ru.vzljot.platform.readings;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import ru.vzljot.platform.common.ApiPage.Warning;

public final class ReadingModels {
    private ReadingModels() {}

    public record DeviceSource(UUID id, UUID installationId, int vzljotDeviceId,
                               String schemaFingerprint, String mappingVersion) {}

    public record Channel(String code, String name, String unit) {}

    public record Source(String kind, String table, String mappingVersion, Instant sourceUpdatedAt,
                         String timeZone, int intervalSeconds) {}

    public record Channels(UUID deviceId, int vzljotDeviceId, List<Channel> channels,
                           List<String> resolutions, Source source, Instant availableStart,
                           Instant availableEnd, List<Warning> warnings) {}

    public enum Quality { OK, UNKNOWN, NULL_VALUE, MISSING_TIMESTAMP, DEVICE_FLAGGED }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Value(BigDecimal value, Quality quality) {}

    public record Row(Instant timestamp, Map<String, Value> values) {}

    public record Query(UUID deviceId, Instant start, Instant end, List<String> channels,
                        String resolution) {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Page(List<Row> items, String nextCursor, long totalEstimate,
                       Instant sourceUpdatedAt, List<Warning> warnings, Query query,
                       Source source, List<Channel> channels) {}
}
