package ru.vzljot.platform.sheetbridge;

import static org.assertj.core.api.Assertions.assertThat;
import static ru.vzljot.platform.sheetbridge.SheetReadingFreshness.State.*;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import ru.vzljot.platform.sheetbridge.SheetReadingFreshness.Device;
import ru.vzljot.platform.sheetbridge.SheetReadingFreshness.Window;

class SheetReadingFreshnessTest {
    private static final Instant NOW = Instant.parse("2026-11-30T10:00:00Z");
    private static final Instant HOUR_AGO = NOW.minusSeconds(3600);
    private static final Instant TWO_HOURS_AGO = NOW.minusSeconds(7200);
    private static final Window CURRENT = new Window(NOW.minusSeconds(14_400), NOW.plusSeconds(3600), NOW);
    private static final Device RECENT = new Device(true, HOUR_AGO, TWO_HOURS_AGO);
    private static final Device UNCOVERED = new Device(false, null, null);

    @Test
    void distinguishesNoDevicesDisabledCoverageAndMissingPublication() {
        assertThat(SheetReadingFreshness.classify(true, List.of(), CURRENT, NOW)).isEqualTo(NO_ACTIVE_DEVICES);
        assertThat(SheetReadingFreshness.classify(false, List.of(RECENT), CURRENT, NOW)).isEqualTo(PILOT_DISABLED);
        assertThat(SheetReadingFreshness.classify(true, List.of(UNCOVERED), CURRENT, NOW)).isEqualTo(OUTSIDE_PILOT);
        assertThat(SheetReadingFreshness.classify(true, List.of(RECENT, UNCOVERED), CURRENT, NOW))
            .isEqualTo(PARTIAL_PILOT_COVERAGE);
        assertThat(SheetReadingFreshness.classify(true, List.of(RECENT), null, NOW)).isEqualTo(NO_PUBLISHED_PILOT);
    }

    @Test
    void aNewlyCapturedHistoricalWindowDoesNotProveFreshness() {
        var archive = new Window(TWO_HOURS_AGO.minusSeconds(86_400), TWO_HOURS_AGO, NOW.minusSeconds(10));
        var old = new Device(true, TWO_HOURS_AGO.minusSeconds(3600), TWO_HOURS_AGO.minusSeconds(3600));
        assertThat(SheetReadingFreshness.classify(true, List.of(old), archive, NOW))
            .isEqualTo(HISTORICAL_PILOT_WINDOW);
    }

    @Test
    void requiresTwoRecentNumericChannelsPerDeviceAndChecksTimeBounds() {
        assertThat(SheetReadingFreshness.classify(true, List.of(RECENT), CURRENT, NOW))
            .isEqualTo(RECENT_PILOT_TIMESTAMPS);
        var stale = new Device(true, NOW, TWO_HOURS_AGO.minusSeconds(1));
        assertThat(SheetReadingFreshness.classify(true, List.of(RECENT, stale), CURRENT, NOW))
            .isEqualTo(STALE_PILOT_TIMESTAMPS);
        var missing = new Device(true, HOUR_AGO, null);
        assertThat(SheetReadingFreshness.classify(true, List.of(missing), CURRENT, NOW))
            .isEqualTo(NO_NUMERIC_PILOT_READINGS);
        var afterCapture = new Device(true, NOW.plusSeconds(1), HOUR_AGO);
        assertThat(SheetReadingFreshness.classify(true, List.of(afterCapture), CURRENT, NOW))
            .isEqualTo(PILOT_TIME_UNVERIFIED);
    }
}
