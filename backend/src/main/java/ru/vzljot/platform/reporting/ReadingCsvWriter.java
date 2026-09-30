package ru.vzljot.platform.reporting;

import java.io.IOException;
import java.io.Writer;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import ru.vzljot.platform.readings.ReadingModels.*;

/** UTF-8 with BOM, RFC 4180 quoting and CRLF. Numeric cells are never formula strings. */
final class ReadingCsvWriter implements ReadingFileWriter {
    private static final ZoneId MOSCOW = ZoneId.of("Europe/Moscow");
    private final Writer writer;
    private final Channels metadata;
    private final List<Channel> channels;

    ReadingCsvWriter(Writer writer, Channels metadata, List<String> selected) throws IOException {
        this.writer = writer;
        this.metadata = metadata;
        this.channels = selected.stream().map(code -> metadata.channels().stream().filter(c -> c.code().equals(code)).findFirst().orElseThrow()).toList();
        writer.write('\ufeff');
        var headers = new ArrayList<>(List.of("timestamp_utc", "timestamp_moscow", "device_id", "vzljot_device_id",
                "source_kind", "source_table", "mapping_version", "source_updated_at"));
        channels.forEach(channel -> { headers.add(channel.code() + " [" + channel.unit() + "]"); headers.add(channel.code() + " quality"); });
        line(headers.stream().map(ReadingCsvWriter::textCell).toList());
    }

    public void write(List<Row> rows) throws IOException {
        for (var row : rows) {
            var cells = new ArrayList<>(List.of(textCell(row.timestamp().toString()),
                    textCell(DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(row.timestamp().atZone(MOSCOW))),
                    textCell(metadata.deviceId().toString()), Integer.toString(metadata.vzljotDeviceId()),
                    textCell(metadata.source().kind()), textCell(metadata.source().table()),
                    textCell(metadata.source().mappingVersion()), textCell(metadata.source().sourceUpdatedAt().toString())));
            for (var channel : channels) {
                var value = row.values().get(channel.code());
                cells.add(value.value() == null ? "" : value.value().toPlainString());
                cells.add(textCell(value.quality().name()));
            }
            line(cells);
        }
    }

    public void finish() throws IOException { writer.flush(); }
    public void close() throws IOException { writer.close(); }

    static String textCell(String value) {
        var inspected = value.stripLeading();
        if (!inspected.isEmpty() && "=+-@".indexOf(inspected.charAt(0)) >= 0
                || !value.isEmpty() && (value.charAt(0) == '\t' || value.charAt(0) == '\r' || value.charAt(0) == '\n')) {
            value = "'" + value;
        }
        return "\"" + value.replace("\"", "\"\"") + "\"";
    }

    private void line(List<String> cells) throws IOException { writer.write(String.join(",", cells)); writer.write("\r\n"); }
}
