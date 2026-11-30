package ru.vzljot.platform.sheetbridge;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;

final class SheetShadowConflictRows {
    private static final String SELECT = """
        SELECT o.log_row, o.target_kind, o.state, o.current_version, o.ingested_at, o.payload,
            r.choice, r.version_before, r.version_after, r.resolved_by, r.resolved_at,
            r.history_event_id, r.request_sha256
        FROM sheet_shadow_observation o
        LEFT JOIN sheet_shadow_resolution r USING (workbook_id, event_tab_id, log_row)
        WHERE o.workbook_id = ? AND o.event_tab_id = ?
          AND o.state NOT IN ('VERSION_MATCH', 'DUPLICATE_EVENT')
        """;

    private SheetShadowConflictRows() {
    }

    static List<Row> list(JdbcTemplate jdbc, ObjectMapper json, String workbookId,
            int eventTabId, int afterLogRow, int limit) {
        return jdbc.query(SELECT + " AND o.log_row > ? ORDER BY o.log_row LIMIT ?",
                (rs, rowNum) -> mapRow(rs, json),
                workbookId, eventTabId, afterLogRow, limit);
    }

    static Row find(JdbcTemplate jdbc, ObjectMapper json, String workbookId, int eventTabId, int logRow) {
        return jdbc.query(SELECT + " AND o.log_row = ?", (rs, rowNum) -> mapRow(rs, json),
                workbookId, eventTabId, logRow).stream().findFirst().orElse(null);
    }

    private static Row mapRow(ResultSet rs, ObjectMapper json) throws SQLException {
        int logRow = rs.getInt("log_row");
        SheetShadowIntake.Kind kind = SheetShadowIntake.Kind.valueOf(rs.getString("target_kind"));
        SheetShadowIntake.State state = SheetShadowIntake.State.valueOf(rs.getString("state"));
        Integer versionAtIntake = rs.getObject("current_version", Integer.class);
        Instant ingestedAt = rs.getTimestamp("ingested_at").toInstant();
        SheetEditEvent event = json.readValue(rs.getString("payload"), SheetEditEvent.class);
        var history = rs.getObject("history_event_id", UUID.class);
        var receipt = history == null ? null : new SheetShadowIntake.Resolution(
            SheetShadowIntake.Choice.valueOf(rs.getString("choice")), rs.getInt("version_before"),
            rs.getInt("version_after"), rs.getObject("resolved_by", UUID.class),
            rs.getTimestamp("resolved_at").toInstant(), history);
        return new Row(logRow, kind, state, versionAtIntake, ingestedAt, event, receipt, rs.getString("request_sha256"));
    }

    record Row(int logRow, SheetShadowIntake.Kind kind, SheetShadowIntake.State state,
            Integer versionAtIntake, Instant ingestedAt, SheetEditEvent event,
            SheetShadowIntake.Resolution resolution, String requestHash) {}
}
