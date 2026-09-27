package ru.vzljot.platform.readings;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.springframework.http.HttpStatus;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.readings.ReadingModels.*;

class ReadingsServiceTest {
    static final UUID DEVICE = UUID.fromString("50000000-0000-0000-0000-000000000001");
    static final DeviceSource SOURCE = new DeviceSource(DEVICE,
            UUID.fromString("10000000-0000-0000-0000-000000000001"), 1101, "1".repeat(64), "fixture-v1");
    static final Instant START = Instant.parse("2026-09-20T00:00:00Z");
    static final Instant END = Instant.parse("2026-09-21T00:00:00Z");
    ReadingDeviceRepository devices;
    ReadingsService service;
    SyntheticReadingsProvider provider;

    @BeforeEach
    void setup() {
        devices = mock(ReadingDeviceRepository.class);
        when(devices.find(DEVICE)).thenReturn(Optional.of(SOURCE));
        provider = new SyntheticReadingsProvider(Clock.fixed(END, ZoneOffset.UTC));
        service = new ReadingsService(devices, provider);
    }

    @Test
    void distinguishesGapsNullsZerosAndQualityFlagsWithoutReportTransformations() {
        var page = read(START, END, List.of("M1", "T1"), null, 100);
        assertThat(page.items()).hasSize(24);
        assertThat(page.totalEstimate()).isEqualTo(24);
        assertThat(page.items().getFirst().timestamp()).isEqualTo(START);
        assertThat(page.items().getLast().timestamp()).isEqualTo(END.minusSeconds(3600));
        assertThat(page.items().get(3).values().get("M1")).isEqualTo(new Value(null, Quality.MISSING_TIMESTAMP));
        assertThat(page.items().get(5).values().get("M1")).isEqualTo(new Value(null, Quality.NULL_VALUE));
        assertThat(page.items().get(5).values().get("T1").quality()).isEqualTo(Quality.OK);
        assertThat(page.items().get(7).values().get("M1").value()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(page.items().get(9).values().get("M1").quality()).isEqualTo(Quality.DEVICE_FLAGGED);
        assertThat(page.items().get(9).values().get("M1").value()).isNotNull();
        assertThat(page.source().kind()).isEqualTo("SYNTHETIC");
        assertThat(page.warnings()).extracting("code").containsExactly(
                "SYNTHETIC_DATA", "READING_GAPS", "READING_NULL_VALUES", "READING_QUALITY_FLAGS");
    }

    @Test
    void pagesWithoutDuplicatesAndAllowsDifferentPageSizes() {
        var all = read(START, END, null, null, 100);
        var rows = new ArrayList<Row>();
        String cursor = null;
        do {
            var page = read(START, END, null, cursor, cursor == null ? 3 : 7);
            rows.addAll(page.items());
            cursor = page.nextCursor();
        } while (cursor != null);
        assertThat(rows).containsExactlyElementsOf(all.items());
    }

    @Test
    void cursorCannotMixPeriodsChannelsDevicesOrMappingVersions() {
        var first = read(START, END, List.of("T1"), null, 3);
        assertCode(() -> read(START.plusSeconds(3600), END, List.of("T1"), first.nextCursor(), 3), "INVALID_READING_CURSOR");
        assertCode(() -> read(START, END, List.of("T2"), first.nextCursor(), 3), "INVALID_READING_CURSOR");
        assertCode(() -> read(START, END, List.of("T1"), "broken", 3), "INVALID_READING_CURSOR");
        assertCode(() -> read(START, END, List.of("T1"), "", 3), "INVALID_READING_CURSOR");
        var other = new Query(UUID.randomUUID(), START, END, List.of("T1"), "RAW_HOURLY");
        assertCode(() -> ReadingCursor.decode(first.nextCursor(), other, first.source().mappingVersion()), "INVALID_READING_CURSOR");
        assertCode(() -> ReadingCursor.decode(first.nextCursor(), first.query(), "changed"), "INVALID_READING_CURSOR");
    }

    @Test
    void channelOrderAndDuplicatesDoNotChangeCursorIdentity() {
        var first = read(START, END, List.of("T2", "T1", "T1"), null, 3);
        var next = read(START, END, List.of("T1", "T2"), first.nextCursor(), 3);
        assertThat(next.items().getFirst().timestamp()).isEqualTo(START.plusSeconds(3 * 3600));
    }

    @Test
    void rejectsOversizedRangesWithPrefilledExportRequest() {
        var largeEnd = START.plusSeconds(32 * 86400L);
        assertThatThrownBy(() -> read(START, largeEnd, List.of("T1"), null, 100))
                .isInstanceOfSatisfying(ApiException.class, error -> {
                    assertThat(error.status().value()).isEqualTo(413);
                    assertThat(error.code()).isEqualTo("READING_RANGE_REQUIRES_EXPORT");
                    assertThat(error.suggestedExport()).isEqualTo(new Query(DEVICE, START, largeEnd, List.of("T1"), "RAW_HOURLY"));
                });
        assertThat(read(START, START.plusSeconds(31 * 86400L), null, null, 500).totalEstimate()).isEqualTo(744);
    }

    @Test
    void validatesPeriodResolutionChannelsAndLimit() {
        assertCode(() -> read(END, START, null, null, 10), "INVALID_READING_PERIOD");
        assertCode(() -> read(START, START, null, null, 10), "INVALID_READING_PERIOD");
        assertCode(() -> read(START, END, List.of(), null, 10), "READING_CHANNEL_UNSUPPORTED");
        assertCode(() -> read(START, END, List.of("SourceTime; DROP TABLE Equip"), null, 10), "READING_CHANNEL_UNSUPPORTED");
        assertCode(() -> read(START, END, null, null, 501), "INVALID_PAGE_LIMIT");
        assertCode(() -> read(START, END, null, null, 0), "INVALID_PAGE_LIMIT");
        assertCode(() -> service.read(DEVICE, START, END, null, "DAILY", null, 10), "READING_RESOLUTION_UNSUPPORTED");
    }

    @Test
    void handlesPartialHoursAndEmptyIntervalsWithoutInventingTimestamps() {
        var partial = read(START.plusSeconds(1), START.plusSeconds(3601), null, null, 10);
        assertThat(partial.items()).extracting(Row::timestamp).containsExactly(START.plusSeconds(3600));
        assertThat(partial.totalEstimate()).isEqualTo(1);
        var empty = read(START.plusSeconds(1), START.plusSeconds(3599), null, null, 10);
        assertThat(empty.items()).isEmpty();
        assertThat(empty.totalEstimate()).isZero();
    }

    @Test
    void unavailablePeriodsAreGapsAndNeverInventReadings() {
        var page = read(END, END.plusSeconds(3600), null, null, 10);
        assertThat(page.items().getFirst().values().values())
                .allMatch(value -> value.value() == null && value.quality() == Quality.MISSING_TIMESTAMP);
    }

    @Test
    void rejectsUnknownDevicesAndKeepsProductionSourceUnavailable() {
        assertCode(() -> service.channels(UUID.randomUUID()), "RESOURCE_NOT_FOUND");
        assertCode(() -> new ReadingsService(devices, new UnavailableReadingsProvider()).channels(DEVICE), "READINGS_SOURCE_UNAVAILABLE");
        assertThatThrownBy(() -> new UnavailableReadingsProvider().read(SOURCE, null, null, 1))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.status()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
    }

    @Test
    void fixtureCannotServeAnUnrecognizedInstallationOrEquipment() {
        assertCode(() -> provider.channels(new DeviceSource(DEVICE, UUID.randomUUID(), 1101, "1".repeat(64), "fixture-v1")), "READINGS_SOURCE_UNAVAILABLE");
        assertCode(() -> provider.channels(new DeviceSource(DEVICE, SOURCE.installationId(), 1101, "unknown", "fixture-v1")), "READINGS_SOURCE_UNAVAILABLE");
        assertCode(() -> provider.channels(new DeviceSource(DEVICE, SOURCE.installationId(), 1102, SOURCE.schemaFingerprint(), "fixture-v1")), "READING_MAPPING_UNSUPPORTED");
    }

    Page read(Instant start, Instant end, List<String> channels, String cursor, int limit) {
        return service.read(DEVICE, start, end, channels, "RAW_HOURLY", cursor, limit);
    }

    static void assertCode(ThrowingCallable callable, String code) {
        assertThatThrownBy(callable).isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.code()).isEqualTo(code));
    }
}
