package ru.vzljot.platform.sheetbridge;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class SheetProjectionCellsTest {
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void retainsTypedLiteralsAndDistinguishesUnavailableFromBlank() {
        var profile = Map.<String, JsonNode>of(
            "portalLoaded", json.valueToTree("NO"),
            "readiness", json.valueToTree("NOT_READY"),
            "readinessReason", json.valueToTree("requires review"),
            "rsoInspectionDates", json.readTree("[\"2026-11-10\",\"2026-11-20\"]"),
            "accessNotes", json.valueToTree("  007  "));
        assertThat(project(profile, "portalLoaded").intValue()).isZero();
        assertThat(project(profile, "readiness").asText()).isEqualTo("Не готов: requires review");
        assertThat(project(profile, "rsoInspectionDates").asText()).isEqualTo("2026-11-10\n2026-11-20");
        assertThat(project(profile, "accessNotes").asText()).isEqualTo("  007  ");
        assertThat(project(profile, "projectState").isNull()).isTrue();
        assertThat(project(Map.of("readinessReason", json.valueToTree("orphan")), "readiness")).isNull();
        assertThat(project(Map.of("projectState", json.valueToTree("UNKNOWN_CODE")), "projectState")).isNull();
    }

    private JsonNode project(Map<String, JsonNode> fields, String code) {
        return SheetProjectionCells.expected(json, true, fields, code,
            (dictionary, value) -> dictionary.equals("readiness") && value.equals("NOT_READY") ? "Не готов" : null);
    }
}
