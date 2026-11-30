package ru.vzljot.platform.sheetbridge;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import ru.vzljot.platform.issues.IssuePolicy;
import ru.vzljot.platform.issues.IssueRollupService;
import ru.vzljot.platform.issues.IssueService;
import ru.vzljot.platform.operations.OperationalDictionaryService;
import ru.vzljot.platform.operations.OperationalProfileService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
class SheetShadowProjection {
    private static final int MAX_ROWS = 100;
    private static final int MAX_FIELDS = 44;
    private static final String APPLICATION_DATE_COMPARISON = "calcApplicationDateComparison";
    private final ObjectMapper json;
    private final OperationalProfileService profiles;
    private final IssueService issues;
    private final OperationalDictionaryService dictionaries;
    private final SheetUuteReferences references;
    private final IssueRollupService rollups;
    private final SheetUuteDevices devices;
    private final SheetUuteReadingStatus readings;
    private final SheetProjectionObservations observations;

    SheetShadowProjection(ObjectMapper json, OperationalProfileService profiles, IssueService issues,
            OperationalDictionaryService dictionaries, SheetUuteReferences references, IssueRollupService rollups,
            SheetUuteDevices devices, SheetUuteReadingStatus readings, SheetProjectionObservations observations) {
        this.json = json;
        this.profiles = profiles;
        this.issues = issues;
        this.dictionaries = dictionaries;
        this.references = references;
        this.rollups = rollups;
        this.devices = devices;
        this.readings = readings;
        this.observations = observations;
    }

    Comparison compare(String workbookId, int eventTabId, SheetShadowIntake.Kind kind, int tabId,
            JsonNode fields, JsonNode rows, boolean resolutionEnabled) {
        if (!fields.isArray() || fields.isEmpty() || fields.size() > MAX_FIELDS
                || !rows.isArray() || rows.isEmpty() || rows.size() > MAX_ROWS) throw SheetShadowIntake.invalid();
        var codes = new ArrayList<String>();
        var seen = new HashSet<String>();
        boolean uute = kind == SheetShadowIntake.Kind.UUTE;
        for (var field : fields) {
            String code = field.asText();
            boolean protectedField = uute && (SheetUuteReferences.FIELDS.contains(code)
                || SheetIssueRollupCells.FIELDS.contains(code) || SheetUuteDevices.FIELD.equals(code)
                || SheetUuteReadingStatus.FIELD.equals(code)
                || APPLICATION_DATE_COMPARISON.equals(code));
            if (!field.isString() || (!kind.allows(code) && !protectedField) || !seen.add(code)) {
                throw SheetShadowIntake.invalid();
            }
            codes.add(code);
        }

        var inputs = new ArrayList<ObservedRow>();
        var counts = new HashMap<UUID, Integer>();
        int previousRow = 1;
        for (var row : rows) {
            var input = decode(row, codes);
            if (input.row() <= previousRow) throw SheetShadowIntake.invalid();
            previousRow = input.row();
            inputs.add(input);
            if (input.id() != null) counts.merge(input.id(), 1, Integer::sum);
        }
        var labels = new HashMap<DictionaryCode, String>();
        for (var item : dictionaries.list().items()) {
            labels.put(new DictionaryCode(item.dictionary(), item.code()), item.label());
        }
        var targets = new HashMap<UUID, Target>();
        for (var input : inputs) {
            if (input.id() == null || counts.get(input.id()) > 1) continue;
            var target = target(uute, input.id());
            if (target != null) targets.put(input.id(), target);
        }
        var eligible = targets.entrySet().stream().filter(entry -> entry.getValue().eligible())
            .map(Map.Entry::getKey).collect(Collectors.toSet());
        var referenceValues = uute && codes.stream().anyMatch(SheetUuteReferences.FIELDS::contains)
            ? references.snapshot(eligible)
            : Map.<UUID, Map<String, JsonNode>>of();
        var deviceValues = uute && codes.contains(SheetUuteDevices.FIELD)
            ? devices.snapshot(eligible) : Map.<UUID, JsonNode>of();
        var readingValues = uute && codes.contains(SheetUuteReadingStatus.FIELD)
            ? readings.snapshot(eligible) : Map.<UUID, JsonNode>of();
        var rollupValues = new HashMap<UUID, IssueRollupService.Rollup>();
        if (uute && !eligible.isEmpty() && codes.stream().anyMatch(SheetIssueRollupCells.FIELDS::contains)) {
            for (var rollup : rollups.get("UUTE", List.copyOf(eligible)).items()) {
                rollupValues.put(rollup.entityId(), rollup);
            }
        }
        var result = inputs.stream().map(input -> {
            if (input.id() == null) return withoutFields(input, RowState.UNBOUND, null);
            if (counts.get(input.id()) > 1) return withoutFields(input, RowState.DUPLICATE_BINDING, null);
            var target = targets.get(input.id());
            if (target == null) return withoutFields(input, RowState.TARGET_MISSING, null);
            if (!target.eligible()) return withoutFields(input, RowState.TARGET_NOT_REVIEWED, target.version());
            int versionOrder = Integer.compare(input.version(), target.version());
            var state = versionOrder < 0 ? RowState.VERSION_BEHIND
                : versionOrder > 0 ? RowState.VERSION_AHEAD : RowState.VERSION_MATCH;
            var cells = new LinkedHashMap<String, Cell>();
            for (var code : codes) {
                JsonNode expected;
                if (SheetUuteReferences.FIELDS.contains(code)) {
                    expected = referenceValues.getOrDefault(input.id(), Map.of()).get(code);
                } else if (SheetIssueRollupCells.FIELDS.contains(code)) {
                    expected = SheetIssueRollupCells.expected(json, rollupValues.get(input.id()), code);
                } else if (SheetUuteDevices.FIELD.equals(code)) {
                    expected = deviceValues.get(input.id());
                } else if (SheetUuteReadingStatus.FIELD.equals(code)) {
                    expected = readingValues.get(input.id());
                } else if (APPLICATION_DATE_COMPARISON.equals(code)) {
                    expected = json.getNodeFactory().stringNode(target.applicationDateComparison());
                } else {
                    expected = SheetProjectionCells.expected(json, uute, target.fields(), code,
                        (dictionary, value) -> labels.get(new DictionaryCode(dictionary, value)));
                }
                cells.put(code, compareCell(input.cells().get(code), expected));
            }
            return new ComparedRow(input.row(), input.id(), input.version(), target.version(), state, cells);
        }).toList();
        markEditEvidence(workbookId, eventTabId, kind, tabId, targets, result, resolutionEnabled);
        return new Comparison(tabId, kind, result);
    }

    private void markEditEvidence(String workbookId, int eventTabId, SheetShadowIntake.Kind kind, int tabId,
            Map<UUID, Target> targets, List<ComparedRow> rows, boolean resolutionEnabled) {
        var probes = new ArrayList<EvidenceProbe>();
        for (var row : rows) {
            if (row.state() != RowState.VERSION_MATCH || !targets.get(row.recordId()).editable()) continue;
            row.cells().forEach((code, cell) -> {
                if (cell.state() != CellState.DIFFERENT || !kind.allows(code)) return;
                var text = cell.observed().path("stringValue");
                if (!cell.observed().isNull() && !text.isString()) return;
                String raw = cell.observed().isNull() ? "" : text.asText();
                if (raw.codePoints().noneMatch(value -> value == 0
                        || value >= Character.MIN_SURROGATE && value <= Character.MAX_SURROGATE)) {
                    probes.add(new EvidenceProbe(row, code,
                        new SheetProjectionObservations.Key(row.recordId(), code, row.sheetVersion(), raw)));
                }
            });
        }
        var recorded = observations.matching(workbookId, eventTabId, tabId, kind.name(),
            probes.stream().map(EvidenceProbe::key).toList());
        for (int index = 0; index < probes.size(); index++) {
            var probe = probes.get(index);
            var original = probe.row().cells().get(probe.code());
            var evidence = recorded.contains(index) ? EditEvidence.RECORDED_EVENT : EditEvidence.UNEXPLAINED_EDIT;
            List<SheetShadowIntake.Choice> choices = null;
            if (resolutionEnabled && evidence == EditEvidence.UNEXPLAINED_EDIT) {
                choices = SheetShadowIntake.safeLiteral(kind, probe.code(), probe.key().raw())
                    ? List.of(SheetShadowIntake.Choice.KEEP_APPLICATION, SheetShadowIntake.Choice.USE_SHEET,
                        SheetShadowIntake.Choice.USE_CORRECTED)
                    : List.of(SheetShadowIntake.Choice.KEEP_APPLICATION, SheetShadowIntake.Choice.USE_CORRECTED);
            }
            probe.row().cells().put(probe.code(), new Cell(original.state(), original.observed(), original.expected(),
                evidence, choices));
        }
    }

    private Target target(boolean uute, UUID id) {
        return uute
            ? profiles.find(id).map(value -> new Target(value.version(), value.editable(), value.editable(), value.fields(),
                value.applicationDateComparison())).orElse(null)
            : issues.find(id).map(value -> new Target(value.version(), true, !IssuePolicy.terminal(value.state()),
                value.fields(), null)).orElse(null);
    }

    private ObservedRow decode(JsonNode row, List<String> codes) {
        var number = row.path("row");
        var id = row.path("recordId");
        var version = row.path("version");
        var values = row.path("cells");
        if (!row.isObject() || row.size() != 4 || !wholeNumber(number, 2, 100_001)
                || !values.isObject() || values.size() != codes.size() || id.isNull() != version.isNull()) {
            throw SheetShadowIntake.invalid();
        }
        UUID recordId = null;
        if (!id.isNull()) {
            if (!id.isString() || id.asText().length() != 36
                    || !wholeNumber(version, 0, Integer.MAX_VALUE)) throw SheetShadowIntake.invalid();
            try {
                recordId = UUID.fromString(id.asText());
                if (!recordId.toString().equalsIgnoreCase(id.asText())) throw SheetShadowIntake.invalid();
            } catch (IllegalArgumentException invalid) {
                throw SheetShadowIntake.invalid();
            }
        }
        for (var code : codes) {
            if (!validCell(values.path(code))) throw SheetShadowIntake.invalid();
        }
        return new ObservedRow(number.intValue(), recordId, recordId == null ? null : version.intValue(), values);
    }

    private static boolean validCell(JsonNode cell) {
        if (cell.isNull()) return true;
        if (!cell.isObject() || cell.size() != 1) return false;
        var entry = cell.properties().iterator().next();
        var value = entry.getValue();
        return switch (entry.getKey()) {
            case "formulaValue" -> value.isString() && value.asText().length() <= 50_000
                && value.asText().startsWith("=");
            case "stringValue" -> value.isString() && value.asText().length() <= 50_000;
            case "numberValue" -> value.isNumber() && Double.isFinite(value.doubleValue());
            case "boolValue" -> value.isBoolean();
            default -> false;
        };
    }

    private static boolean wholeNumber(JsonNode node, int minimum, int maximum) {
        return node.isIntegralNumber() && node.canConvertToInt() && node.intValue() >= minimum
            && node.intValue() <= maximum;
    }

    private static Cell compareCell(JsonNode observed, JsonNode expected) {
        if (observed.has("formulaValue")) return new Cell(CellState.FORMULA, observed, expected);
        if (expected == null) return new Cell(CellState.UNPROJECTABLE, observed, null);
        var actual = observed.isNull() ? observed : observed.properties().iterator().next().getValue();
        boolean equal = expected.isNull() ? actual.isNull() || actual.isString() && actual.asText().isEmpty()
            : expected.isNumber() && actual.isNumber() ? expected.decimalValue().compareTo(actual.decimalValue()) == 0
            : expected.equals(actual);
        return new Cell(equal ? CellState.MATCH : CellState.DIFFERENT, observed, expected);
    }

    private static ComparedRow withoutFields(ObservedRow row, RowState state, Integer version) {
        return new ComparedRow(row.row(), row.id(), row.version(), version, state, Map.of());
    }

    enum RowState { UNBOUND, DUPLICATE_BINDING, TARGET_MISSING, TARGET_NOT_REVIEWED, VERSION_BEHIND, VERSION_AHEAD, VERSION_MATCH }
    enum CellState { MATCH, DIFFERENT, FORMULA, UNPROJECTABLE }
    enum EditEvidence { RECORDED_EVENT, UNEXPLAINED_EDIT }
    record Comparison(int tabId, SheetShadowIntake.Kind targetKind, List<ComparedRow> rows) {}
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record ComparedRow(int row, UUID recordId, Integer sheetVersion, Integer applicationVersion, RowState state,
        Map<String, Cell> cells) {}
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Cell(CellState state, JsonNode observed, JsonNode expected,
        @JsonInclude(JsonInclude.Include.NON_NULL) EditEvidence editEvidence,
        @JsonInclude(JsonInclude.Include.NON_NULL) List<SheetShadowIntake.Choice> resolutionChoices) {
        Cell(CellState state, JsonNode observed, JsonNode expected) {
            this(state, observed, expected, null, null);
        }
        @Override public String toString() { return "Cell[state=" + state + "]"; }
    }
    private record ObservedRow(int row, UUID id, Integer version, JsonNode cells) {}
    private record Target(int version, boolean eligible, boolean editable, Map<String, JsonNode> fields,
        String applicationDateComparison) {}
    private record EvidenceProbe(ComparedRow row, String code, SheetProjectionObservations.Key key) {}
    private record DictionaryCode(String dictionary, String code) {}
}
