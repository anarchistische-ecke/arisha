package ru.vzljot.platform.sheetbridge;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import tools.jackson.databind.ObjectMapper;

@Component
class SheetProjectionObservations {

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    SheetProjectionObservations(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    record Key(UUID id, String field, int version, String raw) {}

    Set<Integer> matching(String workbook, int eventTab, int sourceTab, String kind, List<Key> candidates) {
        if (candidates.isEmpty()) {
            return Set.of();
        }

        String candidatesJson = json.writeValueAsString(candidates);

        String sql = """
                SELECT CAST(candidate.ordinal - 1 AS integer) AS idx
                FROM jsonb_array_elements(?::jsonb) WITH ORDINALITY AS candidate(item, ordinal)
                CROSS JOIN LATERAL (
                    SELECT o.payload
                    FROM sheet_shadow_observation o
                    WHERE o.workbook_id = ?
                      AND o.event_tab_id = ?
                      AND o.target_kind = ?
                      AND o.payload->>'tabId' = ?
                      AND o.payload->>'recordId' = candidate.item->>'id'
                      AND o.payload->>'fieldCode' = candidate.item->>'field'
                      AND o.payload->>'baseVersion' = candidate.item->>'version'
                      AND o.state <> 'DUPLICATE_EVENT'
                    ORDER BY o.log_row DESC
                    LIMIT 1
                ) latest
                WHERE latest.payload->>'newRawValue' = candidate.item->>'raw'
                  AND latest.payload->>'newValueSource' IN ('EDIT_EVENT', 'CELL_DISPLAY')
                """;

        List<Integer> indexes = jdbc.queryForList(
                sql,
                Integer.class,
                candidatesJson,
                workbook,
                eventTab,
                kind,
                String.valueOf(sourceTab));

        return Set.copyOf(indexes);
    }
}
