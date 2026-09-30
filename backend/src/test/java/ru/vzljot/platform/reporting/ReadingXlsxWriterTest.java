package ru.vzljot.platform.reporting;

import static org.assertj.core.api.Assertions.*;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import ru.vzljot.platform.readings.ReadingModels.*;

class ReadingXlsxWriterTest {
    @Test void preservesExactDecimalsQualityTimestampsAndLiteralSourceTextAcrossFlushedRows() throws Exception {
        var time = Instant.parse("2026-09-20T23:00:00Z");
        var metadata = new Channels(UUID.randomUUID(), 413, List.of(new Channel("t1", "Temperature", "°C")), List.of("RAW_HOURLY"),
                new Source("VZLJOT", "=HYPERLINK(\"bad\")", "@literal", time, "Europe/Moscow", 3600), time, time.plusSeconds(3600), List.of());
        var rows = new ArrayList<Row>();
        rows.add(new Row(time, Map.of("t1", new Value(BigDecimal.ZERO, Quality.UNKNOWN))));
        rows.add(new Row(time.plusSeconds(3600), Map.of("t1", new Value(null, Quality.NULL_VALUE))));
        rows.add(new Row(time.plusSeconds(7200), Map.of("t1", new Value(null, Quality.MISSING_TIMESTAMP))));
        rows.add(new Row(time.plusSeconds(10800), Map.of("t1", new Value(new BigDecimal("123456789012345.67"), Quality.UNKNOWN))));
        rows.add(new Row(time.plusSeconds(14400), Map.of("t1", new Value(new BigDecimal("-12.5"), Quality.DEVICE_FLAGGED))));
        rows.add(new Row(time.plusSeconds(18000), Map.of("t1", new Value(new BigDecimal("1E-400"), Quality.UNKNOWN))));
        for (int i = 6; i < 150; i++) rows.add(new Row(time.plusSeconds(i * 3600L), Map.of("t1", new Value(BigDecimal.TEN, Quality.UNKNOWN))));
        var bytes = new ByteArrayOutputStream();
        try (var writer = new ReadingXlsxWriter(bytes, metadata, List.of("t1"))) {
            writer.write(rows.subList(0, 75)); writer.write(rows.subList(75, 150)); writer.finish();
        }
        try (var workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes.toByteArray()))) {
            var sheet = workbook.getSheet("Показания");
            assertThat(sheet.getLastRowNum()).isEqualTo(150);
            assertThat(sheet.getRow(0).getCell(8).getStringCellValue()).isEqualTo("t1 [°C]");
            assertThat(sheet.getRow(1).getCell(0).getStringCellValue()).isEqualTo(time.toString());
            assertThat(sheet.getRow(1).getCell(1).getStringCellValue()).isEqualTo("2026-09-21T02:00:00+03:00");
            assertThat(sheet.getRow(1).getCell(8).getNumericCellValue()).isZero();
            assertThat(sheet.getRow(2).getCell(8).getCellType()).isEqualTo(CellType.BLANK);
            assertThat(sheet.getRow(2).getCell(9).getStringCellValue()).isEqualTo("NULL_VALUE");
            assertThat(sheet.getRow(3).getCell(9).getStringCellValue()).isEqualTo("MISSING_TIMESTAMP");
            assertThat(sheet.getRow(4).getCell(8).getStringCellValue()).isEqualTo("123456789012345.67");
            assertThat(sheet.getRow(5).getCell(8).getNumericCellValue()).isEqualTo(-12.5);
            assertThat(sheet.getRow(6).getCell(8).getStringCellValue()).isEqualTo(new BigDecimal("1E-400").toPlainString());
            assertThat(sheet.getRow(150).getCell(8).getNumericCellValue()).isEqualTo(10);
            for (var row : sheet) for (var cell : row) assertThat(cell.getCellType()).isNotEqualTo(CellType.FORMULA);
            assertThat(sheet.getRow(1).getCell(5).getStringCellValue()).isEqualTo("=HYPERLINK(\"bad\")");
            assertThat(sheet.getRow(1).getCell(6).getStringCellValue()).isEqualTo("@literal");
            assertThat(sheet.getPaneInformation().isFreezePane()).isTrue();
            assertThat(workbook.getSheet("Сведения")).isNotNull();
        }
    }
}
