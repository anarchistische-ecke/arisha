package ru.vzljot.platform.inventory;

import java.util.List;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import ru.vzljot.platform.common.ApiException;

record UuteWorkFilter(
        String operationalState,
        String readiness,
        String communicationState,
        String issueState) {

    private static final Pattern DICTIONARY_VALUE = Pattern.compile("[A-Z][A-Z0-9_]{0,63}");
    private static final String UNSET = "__UNSET__";
    private static final List<String> ISSUE_STATES = List.of(
            "ACTIVE", "NO_ACTIVE", "OPEN", "PLANNED",
            "IN_PROGRESS", "BLOCKED", "RESOLVED", "CANCELLED");

    UuteWorkFilter {
        operationalState = normalizeDictionary(operationalState);
        readiness = normalizeDictionary(readiness);
        communicationState = normalizeDictionary(communicationState);
        issueState = normalizeIssueState(issueState);
    }

    private static String normalizeDictionary(String value) {
        if (value == null || value.isBlank()) return null;
        var stripped = value.strip();
        if (!UNSET.equals(stripped) && !DICTIONARY_VALUE.matcher(stripped).matches()) throw invalid();
        return stripped;
    }

    private static String normalizeIssueState(String value) {
        if (value == null || value.isBlank()) return null;
        var stripped = value.strip();
        if (!ISSUE_STATES.contains(stripped)) throw invalid();
        return stripped;
    }

    private static ApiException invalid() {
        return new ApiException(
                HttpStatus.UNPROCESSABLE_ENTITY,
                "INVALID_UUTE_FILTER",
                "Проверьте фильтры УУТЭ.");
    }

    void appendTo(StringBuilder where, List<Object> args) {
        appendDictionary(where, args, operationalState, "operationalState");
        appendDictionary(where, args, readiness, "readiness");
        appendDictionary(where, args, communicationState, "communicationState");
        appendIssueState(where, args);
    }

    private static void appendDictionary(StringBuilder where, List<Object> args, String value, String key) {
        if (value == null) {
            return;
        }
        if (UNSET.equals(value)) {
            where.append(" AND (op.field_values->>'").append(key).append("' IS NULL)");
            return;
        }
        where.append(" AND op.field_values->>'").append(key).append("' = ?");
        args.add(value);
    }

    static final String ACTIVE_ISSUE = "i.state NOT IN ('RESOLVED', 'CANCELLED')";

    private void appendIssueState(StringBuilder where, List<Object> args) {
        if (issueState == null) return;
        where.append(" AND ");
        if ("NO_ACTIVE".equals(issueState)) where.append("NOT ");
        where.append("EXISTS (SELECT 1 FROM issue i WHERE i.uute_binding_id = ub.id AND ");
        if ("ACTIVE".equals(issueState) || "NO_ACTIVE".equals(issueState)) {
            where.append(ACTIVE_ISSUE);
        } else {
            where.append("i.state = ?");
            args.add(issueState);
        }
        where.append(")");
    }
}
