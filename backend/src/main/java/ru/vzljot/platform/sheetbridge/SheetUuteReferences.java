package ru.vzljot.platform.sheetbridge;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
class SheetUuteReferences {

    private static final String SNAPSHOT_SQL = """
            SELECT ub.id,
                   p.uute_binding_id AS reference_id,
                   p.legacy_display_ordinal::text AS legacy_display_ordinal,
                   p.contract_number,
                   p.settlement_center,
                   p.zhes,
                   p.rso,
                   a.canonical_full_path,
                   p.gup_tek_address,
                   p.two_k_address,
                   p.two_k_heat_center_type,
                   p.eirc_erp_address,
                   p.raw_calculator_number,
                   p.si_code,
                   p.calculator_type_text
            FROM uute_binding ub
            JOIN vz_node_ref n ON n.id = ub.node_id
            LEFT JOIN vz_address_ref a ON a.id = n.address_id AND a.active AND n.active
            LEFT JOIN uute_reference_profile p ON p.uute_binding_id = ub.id
            WHERE ub.active
              AND ub.review_state = 'REVIEWED'
              AND ub.id IN (:ids)
            """;

    private static final String CANONICAL_ADDRESS = "referenceCanonicalAddress";
    private static final Map<String, String> REFERENCE_COLUMNS = Map.ofEntries(
        Map.entry("referenceLegacyOrdinal", "legacy_display_ordinal"),
        Map.entry("referenceContractNumber", "contract_number"),
        Map.entry("referenceSettlementCenter", "settlement_center"),
        Map.entry("referenceZhes", "zhes"),
        Map.entry("referenceRso", "rso"),
        Map.entry(CANONICAL_ADDRESS, "canonical_full_path"),
        Map.entry("referenceGupTekAddress", "gup_tek_address"),
        Map.entry("referenceTwoKAddress", "two_k_address"),
        Map.entry("referenceTwoKHeatCenterType", "two_k_heat_center_type"),
        Map.entry("referenceEircErpAddress", "eirc_erp_address"),
        Map.entry("referenceCalculatorNumber", "raw_calculator_number"),
        Map.entry("referenceSiCode", "si_code"),
        Map.entry("referenceCalculatorType", "calculator_type_text"));

    static final Set<String> FIELDS = REFERENCE_COLUMNS.keySet();

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper json;

    SheetUuteReferences(NamedParameterJdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    Map<UUID, Map<String, JsonNode>> snapshot(Set<UUID> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        Map<UUID, Map<String, JsonNode>> result = new LinkedHashMap<>();
        jdbc.query(SNAPSHOT_SQL, Map.of("ids", ids), rs -> {
            Map<String, JsonNode> fields = new LinkedHashMap<>();

            String canonicalAddress = rs.getString("canonical_full_path");
            if (canonicalAddress != null && !canonicalAddress.isBlank()) {
                fields.put(CANONICAL_ADDRESS, json.getNodeFactory().stringNode(canonicalAddress));
            }

            boolean hasReference = rs.getObject("reference_id") != null;
            if (hasReference) {
                for (Map.Entry<String, String> entry : REFERENCE_COLUMNS.entrySet()) {
                    if (!CANONICAL_ADDRESS.equals(entry.getKey())) {
                        String value = rs.getString(entry.getValue());
                        fields.put(entry.getKey(), value == null || value.isEmpty()
                            ? json.getNodeFactory().nullNode() : json.getNodeFactory().stringNode(value));
                    }
                }
            }

            result.put(rs.getObject("id", UUID.class), fields);
        });
        return result;
    }

}
