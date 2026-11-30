package ru.vzljot.platform.sheetbridge;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;

final class SheetShadowConflictRows {

    private SheetShadowConflictRows() {
    }

    static List<Row> list(JdbcTemplate jdbc, ObjectMapper json, String workbookId,
            int eventTabId, int afterLogRow, int limit) {
        return jdbc.query(
                """
                select log_row, target_kind, state, current_version, ingested_at, payload
                from sheet_shadow_observation
                where workbook_id = ?
                  and event_tab_id = ?
                  and log_row > ?
                  and state not in (?, ?)
                order by log_row asc
                limit ?
                """,
                (rs, rowNum) -> mapRow(rs, json),
                workbookId,
                eventTabId,
                afterLogRow,
                SheetShadowIntake.State.VERSION_MATCH.name(),
                SheetShadowIntake.State.DUPLICATE_EVENT.name(),
                limit);
    }

    private static Row mapRow(ResultSet rs, ObjectMapper json) throws SQLException {
        int logRow = rs.getInt("log_row");
        SheetShadowIntake.Kind kind = SheetShadowIntake.Kind.valueOf(rs.getString("target_kind"));
        SheetShadowIntake.State state = SheetShadowIntake.State.valueOf(rs.getString("state"));
        Integer versionAtIntake = rs.getObject("current_version", Integer.class);
        Instant ingestedAt = rs.getTimestamp("ingested_at").toInstant();
        SheetEditEvent event = json.readValue(rs.getString("payload"), SheetEditEvent.class);
        return new Row(logRow, kind, state, versionAtIntake, ingestedAt, event);
    }

    record Row(int logRow, SheetShadowIntake.Kind kind, SheetShadowIntake.State state,
            Integer versionAtIntake, Instant ingestedAt, SheetEditEvent event) {}
}
