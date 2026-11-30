package ru.vzljot.platform.sheetbridge;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

final class SheetReadingFreshness {
    private static final Duration STALE_THRESHOLD = Duration.ofHours(2);

    private SheetReadingFreshness() {}

    record Device(boolean covered, Instant latestT1, Instant latestT2) {}

    record Window(Instant start, Instant end, Instant capturedAt) {}

    enum State {
        NO_ACTIVE_DEVICES,
        PILOT_DISABLED,
        OUTSIDE_PILOT,
        PARTIAL_PILOT_COVERAGE,
        NO_PUBLISHED_PILOT,
        PILOT_TIME_UNVERIFIED,
        NO_NUMERIC_PILOT_READINGS,
        HISTORICAL_PILOT_WINDOW,
        STALE_PILOT_TIMESTAMPS,
        RECENT_PILOT_TIMESTAMPS
    }

    static State classify(boolean enabled, List<Device> devices, Window window, Instant now) {
        if (devices.isEmpty()) {
            return State.NO_ACTIVE_DEVICES;
        }
        if (!enabled) {
            return State.PILOT_DISABLED;
        }

        boolean anyCovered = false;
        boolean anyUncovered = false;
        for (Device device : devices) {
            if (device.covered()) {
                anyCovered = true;
            } else {
                anyUncovered = true;
            }
        }

        if (!anyCovered) {
            return State.OUTSIDE_PILOT;
        }
        if (anyUncovered) {
            return State.PARTIAL_PILOT_COVERAGE;
        }

        if (window == null) {
            return State.NO_PUBLISHED_PILOT;
        }
        if (window.capturedAt().isAfter(now)) {
            return State.PILOT_TIME_UNVERIFIED;
        }

        for (Device device : devices) {
            if (hasInvalidTimestamp(device.latestT1(), window)
                    || hasInvalidTimestamp(device.latestT2(), window)) {
                return State.PILOT_TIME_UNVERIFIED;
            }
        }

        Instant staleBefore = now.minus(STALE_THRESHOLD);
        if (!window.end().isAfter(staleBefore)) {
            return State.HISTORICAL_PILOT_WINDOW;
        }

        for (Device device : devices) {
            if (device.latestT1() == null || device.latestT2() == null) {
                return State.NO_NUMERIC_PILOT_READINGS;
            }
        }

        for (Device device : devices) {
            if (device.latestT1().isBefore(staleBefore) || device.latestT2().isBefore(staleBefore)) {
                return State.STALE_PILOT_TIMESTAMPS;
            }
        }

        return State.RECENT_PILOT_TIMESTAMPS;
    }

    private static boolean hasInvalidTimestamp(Instant timestamp, Window window) {
        if (timestamp == null) {
            return false;
        }
        return timestamp.isBefore(window.start())
                || !timestamp.isBefore(window.end())
                || timestamp.isAfter(window.capturedAt());
    }
}
