package ru.vzljot.platform.reporting;

import static org.assertj.core.api.Assertions.*;
import java.io.StringWriter;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import ru.vzljot.platform.readings.ReadingModels.*;

class ReadingCsvWriterTest {
    @Test
    void preservesValuesQualityTimezoneAndSyntheticProvenance() throws Exception {
        var time = Instant.parse("2026-09-20T23:00:00Z");
        var metadata = new Channels(UUID.randomUUID(), 1101, List.of(new Channel("M1", "Масса", "т")), List.of("RAW_HOURLY"),
                new Source("SYNTHETIC", "synthetic.hourly", "test", time, "Europe/Moscow", 3600), time, time.plusSeconds(3600), List.of());
        var output = new StringWriter();
        var csv = new ReadingCsvWriter(output, metadata, List.of("M1"));
        csv.write(List.of(new Row(time, Map.of("M1", new Value(BigDecimal.ZERO, Quality.OK))),
                new Row(time.plusSeconds(3600), Map.of("M1", new Value(null, Quality.NULL_VALUE))),
                new Row(time.plusSeconds(7200), Map.of("M1", new Value(null, Quality.MISSING_TIMESTAMP))),
                new Row(time.plusSeconds(10800), Map.of("M1", new Value(new BigDecimal("-12.5000"), Quality.DEVICE_FLAGGED)))));
        var text = output.toString();
        assertThat(text).startsWith("\ufeff\"timestamp_utc\"").endsWith("\r\n");
        assertThat(text.replace("\r\n", "")).doesNotContain("\n");
        assertThat(text).contains("\"2026-09-21T02:00:00+03:00\"", "\"SYNTHETIC\"", "\"M1 [т]\"", ",0,\"OK\"",
                ",,\"NULL_VALUE\"", ",,\"MISSING_TIMESTAMP\"", ",-12.5000,\"DEVICE_FLAGGED\"");
    }

    @Test
    void escapesTextAndNeutralizesSpreadsheetFormulas() {
        for (var value : List.of("=SUM(A1)", " +1+2", "-1+2", "@function", "\t=1", "\r=1", "\n=1")) {
            assertThat(ReadingCsvWriter.textCell(value)).startsWith("\"'");
        }
        assertThat(ReadingCsvWriter.textCell("unit, \"quoted\"\r\nline")).isEqualTo("\"unit, \"\"quoted\"\"\r\nline\"");
    }
}
