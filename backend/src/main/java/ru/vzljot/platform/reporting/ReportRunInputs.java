package ru.vzljot.platform.reporting;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import ru.vzljot.platform.common.Sha256;
import ru.vzljot.platform.integration.VzljotSqlConnection;
import tools.jackson.databind.ObjectMapper;

@Component
class ReportRunInputs {
    private static final int MAX_ITEMS = 200;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final VzljotSqlConnection source;

    ReportRunInputs(JdbcTemplate jdbc, ObjectMapper json, VzljotSqlConnection source) {
        this.jdbc = jdbc;
        this.json = json;
        this.source = source;
    }

    Prepared prepare(ReportRunService.Request request) {
        String commit = reference(request.profileId(), request.settings());
        var equipment = capture(request.deviceIds());
        var frozen = new ReportRunService.Inputs(commit, request.start(), request.endInclusive(), request.settings(), equipment);
        String serialized = json.writeValueAsString(frozen);
        if (serialized.getBytes(StandardCharsets.UTF_8).length > 1024 * 1024) {
            throw ReportRunService.invalid("Слишком большой снимок задания.");
        }
        return new Prepared(serialized, Sha256.hex(serialized), equipment.size());
    }

    String reference(UUID profileId, Map<String, String> settings) {
        var profile = jdbc.query("""
            SELECT reference_commit,definition FROM report_profile WHERE id=? AND code='TGK01'
            """, (rs, row) -> new Profile(rs.getString("reference_commit"),
                json.readValue(rs.getString("definition"), ReportProfileController.Definition.class)), profileId)
            .stream().findFirst().orElseThrow(ReportRunService::notFound);
        if (!profile.definition().configurationKeys().containsAll(settings.keySet())) {
            throw ReportRunService.invalid("Настройки содержат неизвестные параметры профиля TGK01.");
        }
        return profile.commit();
    }

    private List<ReportRunService.Selection> capture(List<Integer> devices) {
        String sql = """
            SELECT TOP (201) helper.ID,device.Id,device.Name,kind.Name,helper.SchemeMeasure,
                helper.EquipTypeActual,helper.SchemeMeasureActual,helper.SerialNumber
            FROM dbo.EquipTGK01 helper
                JOIN dbo.Equip device ON device.Id=helper.EquipID
                JOIN dbo.EquipType kind ON kind.Id=device.EquipTypeId
            """ + (devices.isEmpty() ? "" : " WHERE device.Id IN (" + String.join(",", java.util.Collections.nCopies(devices.size(), "?")) + ") ")
            + " ORDER BY device.Id,helper.ID";

        var result = source.read(connection -> {
            var selections = new ArrayList<ReportRunService.Selection>();
            try (var query = connection.prepareStatement(sql)) {
                query.setQueryTimeout(15);
                for (int i = 0; i < devices.size(); i++) query.setInt(i + 1, devices.get(i));
                try (var rows = query.executeQuery()) {
                    while (rows.next()) {
                        var title = new Tgk01TextWriter.Title(rows.getString(6), rows.getString(7), rows.getString(8));
                        var equipment = new Tgk01ReportRenderer.Equipment(rows.getInt(2), rows.getString(3),
                            rows.getString(4), scheme(rows.getString(5)), title);
                        selections.add(new ReportRunService.Selection(rows.getInt(1), equipment));
                    }
                }
            }
            return selections;
        });
        if (result.isEmpty() || result.size() > MAX_ITEMS) throw ReportRunService.invalid("Нужно выбрать от 1 до 200 строк оборудования TGK01.");
        var captured = result.stream().map(item -> item.equipment().externalId()).collect(java.util.stream.Collectors.toSet());
        if (!captured.containsAll(devices)) throw ReportRunService.invalid("Некоторые выбранные приборы отсутствуют в справочнике TGK01.");
        return List.copyOf(result);
    }

    private static String scheme(String raw) {
        if (raw == null) return null;
        return switch (raw.trim()) {
            case "СИ-1" -> "SI-1";
            case "СИ-4" -> "SI-4";
            case "СИ-5" -> "SI-5";
            default -> null;
        };
    }

    record Prepared(String content, String sha256, int count) {}
    private record Profile(String commit, ReportProfileController.Definition definition) {}
}
