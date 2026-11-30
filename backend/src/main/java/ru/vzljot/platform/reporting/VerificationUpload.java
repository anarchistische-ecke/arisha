package ru.vzljot.platform.reporting;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.zip.ZipInputStream;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

final class VerificationUpload {
    static final int MAX_ROWS = 500;
    private static final int MAX_TEXT = 500;
    private static final int MAX_EXPANDED_BYTES = 16 * 1024 * 1024;
    private static final Pattern DATE = Pattern.compile("([0-9]{1,2})\\.([0-9]{1,2})\\.([0-9]{2}|[0-9]{4})");
    private static final Pattern EXCEL_DATE = Pattern.compile("[0-9]{1,7}(?:[.,][0-9]{1,15})?");

    private VerificationUpload() {}

    static List<InputRow> csv(byte[] bytes, char separator, boolean hasHeader) throws IOException {
        var text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        if (text.startsWith("\uFEFF")) text = text.substring(1);
        var rows = VerificationUploadCsv.parse(text, separator);
        var result = new ArrayList<InputRow>();
        for (int index = hasHeader ? 1 : 0; index < rows.size(); index++) {
            var row = rows.get(index);
            var cells = row.cells();
            var name = cells.getFirst();
            var serial = cells.size() > 1 ? cells.get(1) : "";
            var date = cells.size() == 3 ? parseDate(cells.get(2), false) : null;
            add(result, input(row.line(), name, serial, date));
        }
        return result;
    }

    static List<InputRow> xlsx(byte[] bytes, boolean hasHeader) throws IOException {
        checkArchive(bytes);
        try (var workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            if (workbook.getNumberOfSheets() != 1) throw new IllegalArgumentException("Expected one worksheet");
            var result = new ArrayList<InputRow>();
            var format = new DataFormatter(Locale.ROOT);
            boolean skip = hasHeader;
            for (var row : workbook.getSheetAt(0)) {
                if (blank(row)) continue;
                if (skip) {
                    skip = false;
                    continue;
                }
                var name = row.getCell(0);
                var serial = row.getCell(1);
                var date = row.getCell(2);
                int line = row.getRowNum() + 1;
                if (extraColumns(row) || formula(name) || formula(serial) || formula(date)) {
                    add(result, new InputRow(line, "", "", null, "INVALID_CELLS"));
                    continue;
                }
                add(result, input(line, text(name, format, false), text(serial, format, true),
                    date == null ? null : parseDate(text(date, format, false), workbook.isDate1904())));
            }
            return result;
        }
    }

    private static boolean blank(Row row) {
        for (var cell : row) {
            if (hasValue(cell)) return false;
        }
        return true;
    }

    private static boolean extraColumns(Row row) {
        for (var cell : row) {
            if (cell.getColumnIndex() > 2 && hasValue(cell)) return true;
        }
        return false;
    }

    private static boolean hasValue(Cell cell) {
        return cell.getCellType() != CellType.BLANK
            && !(cell.getCellType() == CellType.STRING && cell.getStringCellValue().isBlank());
    }

    private static boolean formula(Cell cell) {
        return cell != null && cell.getCellType() == CellType.FORMULA;
    }

    private static String text(Cell cell, DataFormatter format, boolean serial) {
        if (cell == null) return "";
        if (cell.getCellType() == CellType.STRING) return cell.getStringCellValue();
        if (cell.getCellType() != CellType.NUMERIC) return "";
        double value = cell.getNumericCellValue();
        if (!Double.isFinite(value)) return "";
        if (!serial) return BigDecimal.valueOf(value).stripTrailingZeros().toPlainString();
        if (value < 0 || value >= 1e15 || value != Math.floor(value)) return "";
        var displayed = format.formatCellValue(cell);
        return displayed.matches("[0-9]+") ? displayed : "";
    }

    private static InputRow input(int row, String name, String serial, LocalDate date) {
        if (name.length() > MAX_TEXT || serial.length() > MAX_TEXT || name.indexOf('\0') >= 0 || serial.indexOf('\0') >= 0) {
            return new InputRow(row, "", "", null, "INVALID_CELLS");
        }
        String reason = name.isBlank() || serial.isBlank() ? "MISSING_NAME_OR_SERIAL"
            : date == null ? "INVALID_DATE" : null;
        return new InputRow(row, name.strip(), serial.strip(), date, reason);
    }

    private static void add(List<InputRow> result, InputRow row) {
        if (result.size() == MAX_ROWS) throw new IllegalArgumentException("Too many verification rows");
        result.add(row);
    }

    private static LocalDate parseDate(String raw, boolean date1904) {
        String value = raw.strip();
        var parts = DATE.matcher(value);
        try {
            if (parts.matches()) {
                int year = Integer.parseInt(parts.group(3));
                if (parts.group(3).length() == 2) year += 2000;
                if (year == 0) return null;
                return LocalDate.of(year, Integer.parseInt(parts.group(2)), Integer.parseInt(parts.group(1)));
            }
            if (EXCEL_DATE.matcher(value).matches()) {
                long serial = new BigDecimal(value.replace(',', '.')).longValue();
                if (serial < 1 || serial >= 2_958_466 || !date1904 && serial == 60) return null;
                var epoch = date1904 ? LocalDate.of(1904, 1, 1)
                    : LocalDate.of(1899, 12, serial < 60 ? 31 : 30);
                var date = epoch.plusDays(serial);
                return date.getYear() <= 9999 ? date : null;
            }
        } catch (DateTimeException invalid) {
            return null;
        }
        return null;
    }

    private static void checkArchive(byte[] bytes) throws IOException {
        byte[] buffer = new byte[8192];
        int total = 0;
        int entries = 0;
        try (var zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                String name = entry.getName().toLowerCase(Locale.ROOT);
                if (++entries > 128 || name.contains("vbaproject") || name.startsWith("xl/externallinks/")) {
                    throw new IllegalArgumentException("Unsupported verification workbook");
                }
                for (int size = zip.read(buffer); size != -1; size = zip.read(buffer)) {
                    total += size;
                    if (total > MAX_EXPANDED_BYTES) throw new IllegalArgumentException("Expanded workbook is too large");
                }
            }
        }
        if (entries == 0) throw new IllegalArgumentException("Expected an XLSX document");
    }

    record InputRow(int row, String name, String serial, LocalDate proposed, String reason) {}
}
