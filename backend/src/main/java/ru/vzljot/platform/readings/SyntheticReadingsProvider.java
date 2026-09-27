package ru.vzljot.platform.readings;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.common.ApiPage.Warning;
import ru.vzljot.platform.readings.ReadingModels.*;

/** An in-memory development fixture, never an adapter for any vendor archive. */
@Component
@Profile("dev")
class SyntheticReadingsProvider implements ReadingsProvider {
    private static final UUID INSTALLATION = UUID.fromString("10000000-0000-0000-0000-000000000001");
    private static final Map<UUID, Integer> DEVICES = Map.of(
            UUID.fromString("50000000-0000-0000-0000-000000000001"), 1101,
            UUID.fromString("50000000-0000-0000-0000-000000000003"), 1103);
    private static final List<Channel> CHANNELS = List.of(
            new Channel("T1", "Температура подачи", "°C"),
            new Channel("T2", "Температура обратки", "°C"),
            new Channel("M1", "Масса теплоносителя", "т"));
    private final Instant end;

    SyntheticReadingsProvider(Clock clock) {
        // Keep the fixture and cursor version fixed for the lifetime of this process.
        end = clock.instant().truncatedTo(ChronoUnit.HOURS);
    }

    @Override
    public Channels channels(DeviceSource device) {
        if (!INSTALLATION.equals(device.installationId())
                || !"1".repeat(64).equals(device.schemaFingerprint())
                || !"fixture-v1".equals(device.mappingVersion())) {
            throw UnavailableReadingsProvider.unavailable();
        }
        if (!Integer.valueOf(device.vzljotDeviceId()).equals(DEVICES.get(device.id()))) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "READING_MAPPING_UNSUPPORTED",
                    "Для этого прибора нет проверенного набора каналов показаний.");
        }
        return new Channels(device.id(), device.vzljotDeviceId(), CHANNELS, List.of("RAW_HOURLY"),
                new Source("SYNTHETIC", "synthetic.hourly", "synthetic-hourly-v1-" + end.getEpochSecond(),
                        end, "Europe/Moscow", 3600), end.minus(31, ChronoUnit.DAYS), end,
                List.of(new Warning("SYNTHETIC_DATA",
                        "Учебные показания: сгенерированы в памяти, не получены из Vzljot.")));
    }

    @Override
    public List<Row> read(DeviceSource device, Query query, Instant after, int limit) {
        var metadata = channels(device);
        var timestamp = query.start().truncatedTo(ChronoUnit.HOURS);
        if (timestamp.isBefore(query.start())) timestamp = timestamp.plus(1, ChronoUnit.HOURS);
        if (after != null) timestamp = after.plus(1, ChronoUnit.HOURS);
        var rows = new ArrayList<Row>();
        while (timestamp.isBefore(query.end()) && rows.size() < limit) {
            var hour = Math.floorMod(timestamp.getEpochSecond() / 3600, 24);
            var missing = timestamp.isBefore(metadata.availableStart()) || !timestamp.isBefore(end) || hour == 3;
            var values = new LinkedHashMap<String, Value>();
            for (var channel : query.channels()) {
                if (missing) {
                    values.put(channel, new Value(null, Quality.MISSING_TIMESTAMP));
                } else if (channel.equals("M1") && hour == 5) {
                    values.put(channel, new Value(null, Quality.NULL_VALUE));
                } else {
                    double number = switch (channel) {
                        case "T1" -> 62 + 4 * Math.sin(hour * Math.PI / 12);
                        case "T2" -> 45 + 3 * Math.sin(hour * Math.PI / 12);
                        case "M1" -> hour == 7 ? 0 : 12 + hour / 10.0;
                        default -> throw new IllegalArgumentException("Unmapped channel");
                    };
                    values.put(channel, new Value(BigDecimal.valueOf(number).setScale(2, RoundingMode.HALF_UP),
                            hour == 9 ? Quality.DEVICE_FLAGGED : Quality.OK));
                }
            }
            rows.add(new Row(timestamp, values));
            timestamp = timestamp.plus(1, ChronoUnit.HOURS);
        }
        return List.copyOf(rows);
    }
}
