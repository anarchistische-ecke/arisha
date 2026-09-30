package ru.vzljot.platform.reporting;

import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import ru.vzljot.platform.readings.ReadingModels.*;

/** Bounded row window; cells from source text are strings, never formulas. */
final class ReadingXlsxWriter implements ReadingFileWriter {
    private final SXSSFWorkbook workbook = new SXSSFWorkbook(100);
    private final OutputStream output;
    private final Sheet sheet;
    private final Channels metadata;
    private final List<Channel> channels;
    private int nextRow = 1;

    ReadingXlsxWriter(OutputStream output, Channels metadata, List<String> selected) {
        this.output = output;
        this.metadata = metadata;
        this.channels = selected.stream().map(code -> metadata.channels().stream()
                .filter(c -> c.code().equals(code)).findFirst().orElseThrow()).toList();
        workbook.setCompressTempFiles(true);
        sheet = workbook.createSheet("Показания");
        sheet.createFreezePane(2, 1);
        var style = workbook.createCellStyle();
        style.setFillForegroundColor(IndexedColors.DARK_BLUE.getIndex());
        style.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        var font = workbook.createFont();
        font.setColor(IndexedColors.WHITE.getIndex());
        font.setBold(true);
        style.setFont(font);
        var headers = new ArrayList<>(List.of("timestamp_utc", "timestamp_moscow", "device_id", "vzljot_device_id",
                "source_kind", "source_table", "mapping_version", "source_updated_at"));
        channels.forEach(channel -> { headers.add(channel.code() + " [" + channel.unit() + "]"); headers.add(channel.code() + " quality"); });
        var header = sheet.createRow(0);
        for (int i = 0; i < headers.size(); i++) {
            var cell = header.createCell(i);
            cell.setCellValue(headers.get(i));
            cell.setCellStyle(style);
            sheet.setColumnWidth(i, (i == 2 || i == 6 ? 38 : i < 8 ? 27 : 24) * 256);
        }
        var notes = workbook.createSheet("Сведения");
        notes.setColumnWidth(0, 110 * 256);
        var explanations = List.of("Показания за выбранный период; конец периода не включается.",
                "UTC и московское время сохранены как текст с явным часовым поясом.",
                "Пустое значение различается по quality: NULL_VALUE или MISSING_TIMESTAMP. Ноль сохранён числом.",
                "Числа с точностью более 15 значащих цифр или потерей при преобразовании в Excel сохранены текстом.",
                "Тип источника, таблица, версия сопоставления и время источника сохранены в каждой строке.",
                "Quality сохранено без интерпретации; UNKNOWN не подтверждает качество прибора.");
        for (int i = 0; i < explanations.size(); i++) notes.createRow(i).createCell(0).setCellValue(explanations.get(i));
    }

    public void write(List<ru.vzljot.platform.readings.ReadingModels.Row> rows) {
        for (var reading : rows) {
            var row = sheet.createRow(nextRow++);
            row.createCell(0).setCellValue(reading.timestamp().toString());
            row.createCell(1).setCellValue(DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(reading.timestamp().atZone(ZoneId.of("Europe/Moscow"))));
            row.createCell(2).setCellValue(metadata.deviceId().toString());
            row.createCell(3).setCellValue(metadata.vzljotDeviceId());
            row.createCell(4).setCellValue(metadata.source().kind());
            row.createCell(5).setCellValue(metadata.source().table());
            row.createCell(6).setCellValue(metadata.source().mappingVersion());
            row.createCell(7).setCellValue(metadata.source().sourceUpdatedAt().toString());
            int column = 8;
            for (var channel : channels) {
                var value = reading.values().get(channel.code());
                var cell = row.createCell(column++);
                if (value.value() != null) number(cell, value.value());
                row.createCell(column++).setCellValue(value.quality().name());
            }
        }
    }

    private static void number(Cell cell, BigDecimal value) {
        var number = value.doubleValue();
        if (Double.isFinite(number) && value.stripTrailingZeros().precision() <= 15
                && BigDecimal.valueOf(number).compareTo(value) == 0) cell.setCellValue(number);
        else cell.setCellValue(value.toPlainString());
    }

    public void finish() throws IOException {
        sheet.setAutoFilter(new CellRangeAddress(0, nextRow - 1, 0, 7 + channels.size() * 2));
        workbook.write(output);
        output.flush();
    }

    public void close() throws IOException {
        try { workbook.close(); } finally { output.close(); }
    }
}
