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
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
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
    private static final String[] HEADERS = {"device_id", "vzljot_device_id", "name", "serial",
            "type", "modification", "last_verification_date", "next_verification_date",
            "attachment_count", "primary_address", "source_updated_at"};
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
        var workbook = new SXSSFWorkbook(100);
        workbook.setCompressTempFiles(true);
        try {
            var sheet = workbook.createSheet("Приборы");
            var title = workbook.createCellStyle();
            var titleFont = workbook.createFont();
            titleFont.setBold(true);
            titleFont.setFontHeightInPoints((short) 14);
            title.setFont(titleFont);
            var header = workbook.createCellStyle();
            var headerFont = workbook.createFont();
            headerFont.setBold(true);
            header.setFont(headerFont);
            header.setFillForegroundColor(IndexedColors.PALE_BLUE.getIndex());
            header.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            sheet.createRow(0).createCell(0).setCellValue("Реестр приборов Vzljot");
            sheet.getRow(0).getCell(0).setCellStyle(title);
            sheet.createRow(1).createCell(0).setCellValue(scopeNote);
            sheet.createRow(2).createCell(0).setCellValue("Экспорт UTC: " + generatedAt);
            var headerRow = sheet.createRow(4);
            for (int index = 0; index < HEADERS.length; index++) {
                var cell = headerRow.createCell(index);
                cell.setCellValue(HEADERS[index]);
                cell.setCellStyle(header);
                sheet.setColumnWidth(index, switch (index) {
                    case 0 -> 39 * 256;
                    case 2, 9 -> 48 * 256;
                    case 10 -> 29 * 256;
                    default -> 23 * 256;
                });
            }
            sheet.createFreezePane(0, 5);
            int count = 0;
            for (var device : rows) {
                count++;
                var row = sheet.createRow(count + 4);
                text(row, 0, device.id().toString());
                row.createCell(1).setCellValue(device.vzljotDeviceId());
                text(row, 2, device.name());
                text(row, 3, device.serial());
                text(row, 4, device.type());
                text(row, 5, device.modification());
                text(row, 6, device.lastVerificationDate() == null ? null : device.lastVerificationDate().toString());
                text(row, 7, device.nextVerificationDate() == null ? null : device.nextVerificationDate().toString());
                row.createCell(8).setCellValue(device.attachmentCount());
                text(row, 9, device.primaryAddress());
                text(row, 10, device.sourceUpdatedAt() == null ? null : device.sourceUpdatedAt().toString());
            }
            sheet.setAutoFilter(new org.apache.poi.ss.util.CellRangeAddress(4, Math.max(5, count + 4), 0, HEADERS.length - 1));
            byte[] bytes;
            try (var output = new ByteArrayOutputStream()) {
                workbook.write(output);
                bytes = output.toByteArray();
            }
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
        } finally {
            try { workbook.close(); } catch (IOException ignored) {}
            workbook.dispose();
        }
    }

    private static void text(org.apache.poi.ss.usermodel.Row row, int column, String value) {
        if (value != null) row.createCell(column).setCellValue(value);
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
