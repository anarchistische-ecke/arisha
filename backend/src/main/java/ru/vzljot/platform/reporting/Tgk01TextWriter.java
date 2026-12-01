package ru.vzljot.platform.reporting;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;
import java.util.regex.Pattern;

final class Tgk01TextWriter {
    private static final Pattern SCIENTIFIC = Pattern.compile("[+-]?(?:[0-9]+\\.?[0-9]*|\\.[0-9]+)[eE][+-]?[0-9]+");
    private static final Pattern FILENAME_REPLACEMENTS = Pattern.compile("[ .\\\\/:*?\"<>|]");
    private static final int MAX_EXPANDED_LENGTH = 4096;

    private final BufferedWriter writer;
    private final int columnCount;
    private boolean finished;

    Tgk01TextWriter(OutputStream output, Map<String, String> settings, String scheme, Title title, int columnCount)
            throws IOException {
        int width = switch (scheme) {
            case "SI-1" -> 20;
            case "SI-4" -> 26;
            case "SI-5" -> 33;
            default -> throw new IllegalArgumentException("Unsupported TGK01 report scheme");
        };
        if (columnCount != width) throw new IllegalArgumentException("TGK01 column count does not match the scheme");
        this.columnCount = columnCount;
        this.writer = new BufferedWriter(new OutputStreamWriter(output, StandardCharsets.UTF_8.newEncoder()));

        header(settings, "contract", 1, sanitize(settings.get("report.contract")));
        header(settings, "scheme", 2, sanitize(title.actualScheme()));
        header(settings, "type", 3, sanitize(title.actualType()));
        header(settings, "serial", 4, sanitize(title.serialNumber()));
        for (int number = 11; number <= 17; number++) {
            String key = "param" + number;
            header(settings, key, number, settings.getOrDefault("report." + key, ""));
        }
        line("$$$data_start$$$");
        line(settings.getOrDefault("scheme." + scheme + ".header", ""));
        line(settings.getOrDefault("scheme." + scheme + ".units", ""));
    }

    void writeRow(List<String> row) throws IOException {
        requireOpen();
        if (row.size() != columnCount) throw new IllegalArgumentException("Wrong number of TGK01 columns");
        var cells = new StringJoiner("\t");
        for (String raw : row) cells.add(normalize(raw));
        line(cells.toString());
    }

    /** Flushes the complete report. The caller owns the output stream. */
    void finish() throws IOException {
        requireOpen();
        finished = true;
        line("$$$data_end$$$");
        writer.flush();
    }

    /** Returns the reference display name. Storage and archive entries need their own path policy. */
    static String referenceFilename(String equipmentName) {
        String trimmed = equipmentName == null ? "" : equipmentName.trim();
        return (trimmed.isEmpty() ? "report" : FILENAME_REPLACEMENTS.matcher(trimmed).replaceAll("_")) + ".txt";
    }

    private void requireOpen() {
        if (finished) throw new IllegalStateException("TGK01 report is already finished");
    }

    private void header(Map<String, String> settings, String key, int marker, String value) throws IOException {
        line(settings.getOrDefault("header." + key + ".label", "") + "  $$$" + marker + "$$$" + value);
    }

    private void line(String text) throws IOException {
        writer.write(text);
        writer.write("\r\n");
    }

    private static String sanitize(String text) {
        return text == null ? "" : text.replace('\t', ' ').replace('\r', ' ').replace('\n', ' ');
    }

    private static String normalize(String raw) {
        if (raw == null) return "-";
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return "-";
        if (!SCIENTIFIC.matcher(trimmed).matches()) return trimmed;

        BigDecimal number;
        try {
            number = new BigDecimal(trimmed);
        } catch (NumberFormatException invalid) {
            return trimmed;
        }
        long scale = number.scale();
        long digits = number.precision();
        long unsignedLength;
        if (scale <= 0) {
            unsignedLength = number.signum() == 0 ? 1 : digits - scale;
        } else {
            unsignedLength = scale < digits ? digits + 1 : scale + 2;
        }
        if (unsignedLength + (number.signum() < 0 ? 1 : 0) > MAX_EXPANDED_LENGTH) {
            throw new IllegalArgumentException("Expanded TGK01 value exceeds the report field limit");
        }
        return number.toPlainString();
    }

    record Title(String actualType, String actualScheme, String serialNumber) {}
}
