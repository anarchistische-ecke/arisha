package ru.vzljot.platform.inventory;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.common.Sha256;
import ru.vzljot.platform.history.HistoryWriter;
import ru.vzljot.platform.identity.AuthenticatedUser;
import ru.vzljot.platform.inventory.InventoryModels.DeviceSummary;

/** Bounded XLSX view of the active device snapshot, including exact registry selections. */
@Service
class DeviceListExportService {
    private static final int MAX_ROWS = 10_000;
    private static final DateTimeFormatter FILENAME_TIME = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'")
            .withZone(ZoneOffset.UTC);
    private final InventoryService inventory;
    private final InventoryRepository repository;
    private final HistoryWriter history;
    private final Clock clock;

    DeviceListExportService(InventoryService inventory, InventoryRepository repository,
                            HistoryWriter history, Clock clock) {
        this.inventory = inventory;
        this.repository = repository;
        this.history = history;
        this.clock = clock;
    }

    record Export(byte[] content, String filename, String sha256, int rows) {}

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    @PreAuthorize("hasAuthority('inventory.read')")
    Export create(String query, String type, Boolean attached, String attachmentState,
                  String sort, String direction, AuthenticatedUser actor) {
        return create(query,type,attached,attachmentState,sort,direction,actor,null,null,null);
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    @PreAuthorize("hasAuthority('inventory.read')")
    Export create(String query,String type,Boolean attached,String attachmentState,String sort,String direction,
            AuthenticatedUser actor,String verificationFrom,String verificationTo,String verificationState) {
        var verification=VerificationFilter.parse(verificationFrom,verificationTo,verificationState);
        var first = inventory.devices(query, type, attached, attachmentState, null, 100, sort, direction,verificationFrom,verificationTo,verificationState);
        if (first.totalEstimate() != null && first.totalEstimate() > MAX_ROWS) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "DEVICE_EXPORT_TOO_LARGE",
                    "Экспорт ограничен 10 000 приборами; уточните фильтры.");
        }
        var rows = new ArrayList<DeviceSummary>();
        var page = first;
        do {
            rows.addAll(page.items());
            if (rows.size() > MAX_ROWS) throw new IllegalStateException("Device export exceeded row limit");
            page = page.nextCursor() == null ? null
                    : inventory.devices(query, type, attached, attachmentState, page.nextCursor(), 100, sort, direction,verificationFrom,verificationTo,verificationState);
        } while (page != null);
        if (first.totalEstimate() != null && rows.size() != first.totalEstimate()) {
            throw new IllegalStateException("Device export snapshot count changed");
        }
        return render(rows, "Локальный снимок приложения; полнота зависит от активированного охвата. Несколько привязок не означают одну выбранную.",
                "devices-", Map.of("filterHash", Sha256.hex(String.valueOf(query) + "|" + type + "|" + attached + "|" + attachmentState + "|" + sort + "|" + direction + "|" + verification)), actor);
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    @PreAuthorize("hasAuthority('inventory.read')")
    Export createSelected(List<UUID> ids, AuthenticatedUser actor) {
        if (ids == null || ids.isEmpty() || ids.size() > 500 || ids.stream().anyMatch(id -> id == null)
                || new HashSet<>(ids).size() != ids.size()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_DEVICE_SELECTION",
                    "Выберите от 1 до 500 разных приборов.");
        }
        var rows = repository.selectedDevices(ids);
        if (rows.size() != ids.size()) {
            throw new ApiException(HttpStatus.CONFLICT, "DEVICE_SELECTION_STALE",
                    "Выбор содержит прибор, которого больше нет в текущем снимке. Обновите список.");
        }
        var canonical = ids.stream().map(UUID::toString).sorted().toList();
        return render(rows, "Выбранные приборы из текущего локального снимка; полнота зависит от активированного охвата. Несколько привязок не означают одну выбранную.",
                "devices-selected-", Map.of("selectionHash", Sha256.hex(String.join("|", canonical))), actor);
    }

    private Export render(List<DeviceSummary> rows, String scopeNote, String filenamePrefix,
                          Map<String, Object> context, AuthenticatedUser actor) {
        var generatedAt = clock.instant();
        int count=rows.size();
        byte[] bytes;
        try (var output=new ByteArrayOutputStream()) {
            DeviceInventoryWorkbook.write(rows,generatedAt,scopeNote,output,progress->{},Map.of());
            bytes=output.toByteArray();
            var digest = sha256(bytes);
            var details = new java.util.HashMap<String, Object>(context);
            details.put("rows", count);
            details.put("sha256", digest);
            history.record(new HistoryWriter.Change("DEVICE_LIST_EXPORT", null, "DEVICE_LIST_EXPORT_DOWNLOADED",
                    "APPLICATION", actor.userId(), generatedAt, "EXACT", null, generatedAt,
                    null, null, details,
                    Map.of("rows", count, "sha256", digest)));
            return new Export(bytes, filenamePrefix + FILENAME_TIME.format(generatedAt) + ".xlsx", digest, count);
        } catch (IOException failure) {
            throw new IllegalStateException("Device workbook creation failed", failure);
        }
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
