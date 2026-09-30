package ru.vzljot.platform.readings;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.common.ApiPage.Warning;
import ru.vzljot.platform.readings.ReadingModels.*;

@Service
public class ReadingsService {
    private final ReadingDeviceRepository devices;
    private final ReadingsProvider provider;

    ReadingsService(ReadingDeviceRepository devices, ReadingsProvider provider) {
        this.devices = devices;
        this.provider = provider;
    }

    public Channels channels(UUID id) { return provider.channels(device(id)); }

    public Page read(UUID id, Instant start, Instant end, List<String> requestedChannels,
                     String resolution, String cursor, int limit) {
        return page(id, start, end, requestedChannels, resolution, cursor, limit, false);
    }

    /** Internal worker API; export authorization is enforced when the durable job is created. */
    public Page exportPage(Query query, String cursor, String expectedMappingVersion) {
        var page = page(query.deviceId(), query.start(), query.end(), query.channels(), query.resolution(), cursor, 500, true);
        if (!page.source().mappingVersion().equals(expectedMappingVersion)) {
            throw new ApiException(HttpStatus.CONFLICT, "READING_SOURCE_CHANGED", "Источник изменился после создания экспорта. Создайте новое задание.");
        }
        return page;
    }

    public Query validateExport(UUID id, Instant start, Instant end, List<String> requestedChannels, String resolution) {
        return page(id, start, end, requestedChannels, resolution, null, 1, true).query();
    }

    private Page page(UUID id, Instant start, Instant end, List<String> requestedChannels,
                      String resolution, String cursor, int limit, boolean export) {
        if (start == null || end == null || !start.isBefore(end)) {
            throw invalid("INVALID_READING_PERIOD", "Начало периода должно быть раньше конца.");
        }
        if (limit < 1 || limit > 500) throw invalid("INVALID_PAGE_LIMIT", "Размер страницы должен быть от 1 до 500.");
        var device = device(id);
        var metadata = provider.channels(device);
        if (!metadata.resolutions().contains(resolution)) {
            throw invalid("READING_RESOLUTION_UNSUPPORTED", "Поддерживаются только исходные часовые показания.");
        }
        var channels = requestedChannels == null ? metadata.channels().stream().map(Channel::code).toList()
                : requestedChannels.stream().distinct().sorted().toList();
        var allowed = metadata.channels().stream().map(Channel::code).toList();
        if (channels.isEmpty() || !allowed.containsAll(channels)) {
            throw invalid("READING_CHANNEL_UNSUPPORTED", "Выберите хотя бы один канал из списка доступных.");
        }
        channels = channels.stream().sorted().toList();
        var query = new Query(id, start, end, channels, resolution);
        if (export && Duration.between(start, end).compareTo(Duration.ofDays(366)) > 0) {
            throw invalid("EXPORT_RANGE_TOO_LARGE", "Один экспорт может содержать не более 366 дней.");
        }
        if (!export && Duration.between(start, end).compareTo(Duration.ofDays(31)) > 0) {
            throw new ApiException(HttpStatus.CONTENT_TOO_LARGE, "READING_RANGE_REQUIRES_EXPORT",
                    "На экране доступно не более 31 дня. Для этого периода создайте фоновый экспорт CSV или XLSX.", query);
        }
        var after = ReadingCursor.decode(cursor, query, metadata.source().mappingVersion());
        var fetched = provider.read(device, query, after, limit + 1);
        var more = fetched.size() > limit;
        var items = more ? List.copyOf(fetched.subList(0, limit)) : fetched;
        var next = more ? ReadingCursor.encode(query, metadata.source().mappingVersion(), items.getLast().timestamp()) : null;
        var warnings = new ArrayList<>(metadata.warnings());
        if (items.stream().anyMatch(row -> row.values().values().stream().anyMatch(value -> value.quality() == Quality.MISSING_TIMESTAMP))) {
            warnings.add(new Warning("READING_GAPS", "На этой странице есть часы без архивной записи."));
        }
        if (items.stream().anyMatch(row -> row.values().values().stream().anyMatch(value -> value.quality() == Quality.NULL_VALUE))) {
            warnings.add(new Warning("READING_NULL_VALUES", "В отдельных архивных записях отсутствуют значения каналов."));
        }
        if (items.stream().anyMatch(row -> row.values().values().stream().anyMatch(value -> value.quality() == Quality.DEVICE_FLAGGED))) {
            warnings.add(new Warning("READING_QUALITY_FLAGS", "Есть показания с флагом качества прибора."));
        }
        var first = start.truncatedTo(ChronoUnit.HOURS);
        if (first.isBefore(start)) first = first.plus(1, ChronoUnit.HOURS);
        long total = first.isBefore(end) ? Duration.between(first, end.minusNanos(1)).toHours() + 1 : 0;
        return new Page(items, next, total, metadata.source().sourceUpdatedAt(), List.copyOf(warnings), query,
                metadata.source(), metadata.channels().stream().filter(channel -> query.channels().contains(channel.code())).toList());
    }

    private DeviceSource device(UUID id) {
        return devices.find(id).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND,
                "RESOURCE_NOT_FOUND", "Прибор не найден."));
    }

    private ApiException invalid(String code, String message) {
        return new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, code, message);
    }
}
