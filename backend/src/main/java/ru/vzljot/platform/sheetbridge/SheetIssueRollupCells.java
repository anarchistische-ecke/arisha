package ru.vzljot.platform.sheetbridge;

import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import ru.vzljot.platform.issues.IssueRollupService.Rollup;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

final class SheetIssueRollupCells {
    private static final Map<String, Function<Rollup, String>> ACCESSORS = Map.of(
            "rollupFaultSummary", Rollup::faultSummary,
            "rollupRequiredAction", Rollup::requiredAction,
            "rollupVerificationResult", Rollup::verificationResult,
            "rollupMaterialNeed", Rollup::materialNeed,
            "rollupRequiredEquipment", Rollup::requiredEquipment,
            "rollupProcurementStatus", Rollup::procurementStatus,
            "rollupWorkDateSummary", Rollup::workDateSummary);

    static final Set<String> FIELDS = ACCESSORS.keySet();

    private SheetIssueRollupCells() {}

    static JsonNode expected(ObjectMapper json, Rollup rollup, String field) {
        if (rollup == null) {
            return null;
        }
        Function<Rollup, String> accessor = ACCESSORS.get(field);
        if (accessor == null) {
            return null;
        }
        String value = accessor.apply(rollup);
        if (value == null || value.isEmpty()) {
            return json.getNodeFactory().nullNode();
        }
        return json.getNodeFactory().stringNode(value);
    }
}
