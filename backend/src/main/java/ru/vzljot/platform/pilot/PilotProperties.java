package ru.vzljot.platform.pilot;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app.pilot")
public record PilotProperties(boolean enabled, List<Integer> deviceIds, Instant start, Instant end) {
    public static final int MAX_DAYS = 31;
    public PilotProperties {
        deviceIds = deviceIds == null ? List.of() : List.copyOf(deviceIds);
        if (enabled && (deviceIds.isEmpty() || deviceIds.size() > 3
                || deviceIds.stream().anyMatch(id -> id == null || id <= 0)
                || deviceIds.stream().distinct().count() != deviceIds.size()
                || start == null || end == null || !start.isBefore(end)
                || Duration.between(start, end).compareTo(Duration.ofDays(MAX_DAYS)) > 0
                || !start.equals(start.truncatedTo(ChronoUnit.HOURS))
                || !end.equals(end.truncatedTo(ChronoUnit.HOURS)))) {
            throw new IllegalArgumentException("Pilot needs 1–3 distinct positive device IDs and an hour-aligned period of at most 31 days");
        }
    }
    public int hours() { return Math.toIntExact(Duration.between(start, end).toHours()); }
}
