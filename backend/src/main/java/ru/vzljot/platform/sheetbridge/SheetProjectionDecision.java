package ru.vzljot.platform.sheetbridge;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
class SheetProjectionDecision {
    private final JdbcTemplate jdbc;

    SheetProjectionDecision(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    Receipt find(String workbook, int eventTab, int tab, UUID historyId) {
        return jdbc.query("""
            WITH decision AS (
                SELECT r.workbook_id, r.event_tab_id, o.payload->>'tabId' AS tab_id, o.target_kind AS kind,
                    (o.payload->>'recordId')::uuid AS record_id, o.payload->>'fieldCode' AS field_code,
                    (o.payload->>'baseVersion')::integer AS sheet_version, r.version_after,
                    o.payload->>'newRawValue' AS observed_raw, r.resolved_at, r.log_row
                FROM sheet_shadow_resolution r
                JOIN sheet_shadow_observation o USING (workbook_id,event_tab_id,log_row)
                WHERE r.workbook_id=? AND r.event_tab_id=? AND r.history_event_id=?
                    AND o.payload->>'newValueSource' IN ('EDIT_EVENT','CELL_DISPLAY')
                UNION ALL
                SELECT r.workbook_id, r.event_tab_id, e.metadata->>'sheetTabId', e.entity_type, e.entity_id,
                    e.metadata->>'field', r.version_before, r.version_after, r.observed_raw, r.resolved_at, NULL
                FROM sheet_shadow_detected_resolution r
                JOIN change_event e ON e.id=r.history_event_id
                WHERE r.workbook_id=? AND r.event_tab_id=? AND r.history_event_id=?
                    AND e.metadata->>'evidenceSource'='RECONCILIATION_REVIEW'
            )
            SELECT d.kind,d.record_id,d.field_code,d.sheet_version,d.version_after,d.observed_raw,d.resolved_at,
                c.last_log_row, tail.event_id,
                EXISTS (SELECT 1 FROM sheet_shadow_observation newer
                    WHERE newer.workbook_id=d.workbook_id AND newer.event_tab_id=d.event_tab_id
                        AND newer.payload->>'tabId'=d.tab_id AND newer.payload->>'recordId'=d.record_id::text
                        AND newer.payload->>'fieldCode'=d.field_code AND newer.state<>'DUPLICATE_EVENT'
                        AND (CASE WHEN d.log_row IS NULL THEN newer.ingested_at >= d.resolved_at
                            ELSE newer.log_row > d.log_row END))
            FROM decision d
            JOIN sheet_shadow_checkpoint c USING (workbook_id,event_tab_id)
            LEFT JOIN sheet_shadow_observation tail
                ON tail.workbook_id=c.workbook_id AND tail.event_tab_id=c.event_tab_id AND tail.log_row=c.last_log_row
            WHERE d.tab_id=?
            """, (rs, row) -> new Receipt(historyId, workbook, eventTab, tab, rs.getString(1),
                rs.getObject(2, UUID.class), rs.getString(3), rs.getInt(4), rs.getInt(5), rs.getString(6),
                rs.getTimestamp(7).toInstant(), rs.getInt(8), rs.getObject(9, UUID.class), rs.getBoolean(10)),
            workbook, eventTab, historyId, workbook, eventTab, historyId, Integer.toString(tab))
            .stream().findFirst().orElse(null);
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Receipt(UUID historyEventId, String workbookId, int eventTabId, int tabId, String targetKind, UUID recordId,
        String fieldCode, int sheetVersion, int applicationVersion, String observedRaw, Instant resolvedAt, int lastLogRow,
        UUID lastEventId, boolean superseded) {
        @Override public String toString() { return "Receipt[historyEventId=" + historyEventId + "]"; }
    }
}
