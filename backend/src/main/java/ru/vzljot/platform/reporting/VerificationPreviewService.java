package ru.vzljot.platform.reporting;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.text.Normalizer;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import ru.vzljot.platform.common.Sha256;
import tools.jackson.databind.ObjectMapper;

@Service
class VerificationPreviewService {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    VerificationPreviewService(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @PreAuthorize("hasAuthority('verification.bulk')")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = 15)
    public Preview preview(String sourceSha256, String format, boolean hasHeader, String separator,
            List<VerificationUpload.InputRow> rows) {
        var requested = rows.stream().filter(row -> row.reason() == null).map(row -> normalize(row.serial()))
            .filter(serial -> !serial.isEmpty()).collect(Collectors.toSet());
        var inventory = candidates(requested);
        var matches = rows.stream().map(row -> match(row, inventory)).toList();
        var occurrences = new HashMap<UUID, Integer>();
        matches.stream().filter(row -> row.device() != null)
            .forEach(row -> occurrences.merge(row.device().id(), 1, Integer::sum));
        var preview = matches.stream().map(row -> {
            if (row.device() != null && occurrences.get(row.device().id()) > 1) {
                return new Finding(row.row(), row.name(), row.serial(), row.proposedDate(), State.INVALID,
                    "DUPLICATE_DEVICE_IN_UPLOAD", row.device());
            }
            return row;
        }).toList();
        var counts = new EnumMap<State, Integer>(State.class);
        for (var state : State.values()) counts.put(state, 0);
        preview.forEach(row -> counts.merge(row.state(), 1, Integer::sum));
        String previewSha256 = Sha256.hex(json.writeValueAsString(List.of(1, sourceSha256, format, hasHeader, separator, preview)));
        return new Preview(sourceSha256, previewSha256, preview.size(), counts, preview);
    }

    private Map<String, List<Device>> candidates(Set<String> requested) {
        var matches = new HashMap<String, List<Device>>();
        if (requested.isEmpty()) return matches;
        jdbc.query(connection -> {
            var statement = connection.prepareStatement("""
                SELECT id,name,serial,next_verification_date,source_hash
                FROM vz_device_ref WHERE active AND serial IS NOT NULL
                """);
            statement.setFetchSize(500);
            return statement;
        }, (RowCallbackHandler) rs -> {
            var serial = normalize(rs.getString("serial"));
            if (requested.contains(serial)) {
                var device = new Device(rs.getObject("id", UUID.class), rs.getString("name"), rs.getString("serial"),
                    rs.getObject("next_verification_date", LocalDate.class), rs.getString("source_hash"));
                matches.computeIfAbsent(serial, ignored -> new ArrayList<>()).add(device);
            }
        });
        return matches;
    }

    private static Finding match(VerificationUpload.InputRow row, Map<String, List<Device>> inventory) {
        String serial = normalize(row.serial());
        String name = normalize(row.name());
        if (row.reason() != null || serial.isEmpty() || name.isEmpty()) {
            return finding(row, State.INVALID, row.reason() == null ? "MISSING_NAME_OR_SERIAL" : row.reason(), null);
        }
        var choices = inventory.getOrDefault(serial, List.of());
        if (choices.isEmpty()) return finding(row, State.MISSING, "SERIAL_NOT_FOUND", null);
        if (choices.size() > 1) {
            choices = choices.stream().filter(device -> normalize(device.name()).equals(name)).toList();
            if (choices.size() != 1) return finding(row, State.AMBIGUOUS, "SERIAL_NOT_UNIQUE", null);
        }
        var device = choices.getFirst();
        return finding(row, State.VALID, row.proposed().equals(device.currentDate()) ? "UNCHANGED" : "READY", device);
    }

    private static Finding finding(VerificationUpload.InputRow row, State state, String reason, Device device) {
        return new Finding(row.row(), row.name(), row.serial(), row.proposed(), state, reason, device);
    }

    static String normalize(String value) {
        String normal = Normalizer.normalize(value, Normalizer.Form.NFKC).toUpperCase(Locale.ROOT);
        StringBuilder result = new StringBuilder(normal.length());
        String cyrillic = "АВСЕНКМОРТУХ";
        String latin = "ABCEHKMOPTYX";
        normal.codePoints().filter(point -> !Character.isWhitespace(point)).forEach(point -> {
            int same = cyrillic.indexOf(point);
            result.appendCodePoint(same < 0 ? point : latin.charAt(same));
        });
        return result.toString();
    }

    enum State { VALID, MISSING, AMBIGUOUS, INVALID }
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Device(UUID id, String name, String serial, LocalDate currentDate, String sourceHash) {}
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Finding(int row, String name, String serial, LocalDate proposedDate, State state, String reason, Device device) {}
    record Preview(String sourceSha256, String previewSha256, int totalRows, Map<State, Integer> counts, List<Finding> rows) {}
}
