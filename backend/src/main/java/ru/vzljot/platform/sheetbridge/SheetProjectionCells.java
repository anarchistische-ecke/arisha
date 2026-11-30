package ru.vzljot.platform.sheetbridge;

import java.util.ArrayList;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

final class SheetProjectionCells {
    private static final Set<String> UUTE_DICTIONARIES = Set.of(
        "workPrinciple", "operationalState", "communicationState", "readiness", "projectState");
    private static final Map<String, String> ISSUE_DICTIONARIES = Map.of(
        "categoryCode", "issueCategory", "procurementCode", "issueProcurement");

    private SheetProjectionCells() {}

    // Java null means no approved representation. JSON null means a blank cell.
    static JsonNode expected(ObjectMapper json, boolean uute, Map<String, JsonNode> fields,
            String field, BiFunction<String, String, String> labels) {
        var value = fields.get(field);
        var blank = json.getNodeFactory().nullNode();
        var reason = uute && field.equals("readiness") ? fields.get("readinessReason") : null;
        if (reason != null && !reason.isNull() && !reason.isString()) return null;
        boolean hasReason = reason != null && reason.isString() && !reason.asText().isBlank();
        if (value == null || value.isNull()) return hasReason ? null : blank;

        if (uute && field.equals("portalLoaded")) {
            if (!value.isString()) return null;
            return switch (value.asText()) {
                case "YES" -> json.valueToTree(1);
                case "NO" -> json.valueToTree(0);
                case "UNKNOWN" -> blank;
                default -> null;
            };
        }
        String dictionary = uute ? (UUTE_DICTIONARIES.contains(field) ? field : null) : ISSUE_DICTIONARIES.get(field);
        if (dictionary != null) {
            if (!value.isString()) return null;
            var label = labels.apply(dictionary, value.asText());
            if (label == null) return null;
            return json.valueToTree(hasReason ? label + ": " + reason.asText() : label);
        }
        if (uute && field.equals("rsoInspectionDates")) {
            if (!value.isArray()) return null;
            var dates = new ArrayList<String>();
            for (var item : value) {
                if (!item.isString()) return null;
                dates.add(item.asText());
            }
            return dates.isEmpty() ? blank : json.valueToTree(String.join("\n", dates));
        }
        if (field.equals(uute ? "signalValue" : "equipmentQuantity")) {
            return value.isNumber() ? value : null;
        }
        if (!value.isString()) return null;
        return value.asText().isEmpty() ? blank : value;
    }
}
