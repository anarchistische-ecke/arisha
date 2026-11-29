package ru.vzljot.platform.sheetbridge;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.UUID;
import java.util.regex.Pattern;

import tools.jackson.databind.JsonNode;

record SheetEditEvent(
        int schemaVersion,
        UUID eventId,
        UUID batchId,
        String workbookId,
        int tabId,
        UUID recordId,
        String fieldCode,
        Integer baseVersion,
        Instant observedAt,
        String actorEmail,
        int sourceRow,
        int sourceColumn,
        String oldRawValue,
        boolean oldValueKnown,
        String newRawValue,
        ValueSource newValueSource,
        BindingState bindingState) {

    private static final String INVALID = "Invalid Sheet edit event";
    private static final int FIELD_COUNT = 17;
    private static final Pattern WORKBOOK_ID = Pattern.compile("[A-Za-z0-9_-]{10,128}");
    private static final Pattern FIELD_CODE = Pattern.compile("[a-z][A-Za-z0-9]{0,63}");
    private static final int MAX_RAW = 50_000;
    private static final int MAX_EMAIL = 254;

    enum BindingState {
        BOUND, UNBOUND
    }

    enum ValueSource {
        EDIT_EVENT, CELL_DISPLAY, CELL_FORMULA
    }

    static SheetEditEvent decode(JsonNode row) {
        try {
            if (row == null || !row.isArray() || row.size() != FIELD_COUNT) {
                throw new IllegalArgumentException(INVALID);
            }
            int schemaVersion = intValue(row.get(0));
            if (schemaVersion != 1) {
                throw new IllegalArgumentException(INVALID);
            }
            UUID eventId = uuid(row.get(1));
            UUID batchId = uuid(row.get(2));
            String workbookId = string(row.get(3));
            if (!WORKBOOK_ID.matcher(workbookId).matches()) {
                throw new IllegalArgumentException(INVALID);
            }
            int tabId = intValue(row.get(4));
            if (tabId < 0) {
                throw new IllegalArgumentException(INVALID);
            }
            BindingState bindingState = BindingState.valueOf(string(row.get(16)));
            UUID recordId = null;
            Integer baseVersion = null;
            if (bindingState == BindingState.BOUND) {
                recordId = uuid(row.get(5));
                baseVersion = intValue(row.get(7));
                if (baseVersion < 0) {
                    throw new IllegalArgumentException(INVALID);
                }
            } else {
                if (!blank(row.get(5)) || !blank(row.get(7))) {
                    throw new IllegalArgumentException(INVALID);
                }
            }
            String fieldCode = string(row.get(6));
            if (!FIELD_CODE.matcher(fieldCode).matches()) {
                throw new IllegalArgumentException(INVALID);
            }
            String observed = string(row.get(8));
            if (observed.length() > 30 || !observed.endsWith("Z")) {
                throw new IllegalArgumentException(INVALID);
            }
            Instant observedAt = Instant.parse(observed);
            String actorEmail = actorEmail(row.get(9));
            int sourceRow = intValue(row.get(10));
            if (sourceRow < 2) {
                throw new IllegalArgumentException(INVALID);
            }
            int sourceColumn = intValue(row.get(11));
            if (sourceColumn < 1 || sourceColumn > 100) {
                throw new IllegalArgumentException(INVALID);
            }
            String oldRawValue = raw(row.get(12));
            if (!row.get(13).isBoolean()) {
                throw new IllegalArgumentException(INVALID);
            }
            boolean oldValueKnown = row.get(13).booleanValue();
            if (!oldValueKnown && !oldRawValue.isEmpty()) {
                throw new IllegalArgumentException(INVALID);
            }
            String newRawValue = raw(row.get(14));
            ValueSource newValueSource = ValueSource.valueOf(string(row.get(15)));
            if (newValueSource == ValueSource.CELL_FORMULA && !newRawValue.startsWith("=")) {
                throw new IllegalArgumentException(INVALID);
            }
            return new SheetEditEvent(schemaVersion, eventId, batchId, workbookId, tabId, recordId,
                    fieldCode, baseVersion, observedAt, actorEmail, sourceRow, sourceColumn,
                    oldValueKnown ? oldRawValue : null, oldValueKnown, newRawValue, newValueSource, bindingState);
        } catch (IllegalArgumentException | DateTimeParseException invalid) {
            throw new IllegalArgumentException(INVALID);
        }
    }

    private static boolean blank(JsonNode node) {
        return node == null || node.isNull() || (node.isString() && node.asText().isEmpty());
    }

    private static String string(JsonNode node) {
        if (node == null || !node.isString()) {
            throw new IllegalArgumentException(INVALID);
        }
        return node.asText();
    }

    private static int intValue(JsonNode node) {
        if (node == null || !node.isIntegralNumber() || !node.canConvertToInt()) {
            throw new IllegalArgumentException(INVALID);
        }
        return node.intValue();
    }

    private static UUID uuid(JsonNode node) {
        String value = string(node);
        if (value.length() != 36) {
            throw new IllegalArgumentException(INVALID);
        }
        UUID parsed = UUID.fromString(value);
        if (!parsed.toString().equalsIgnoreCase(value)) {
            throw new IllegalArgumentException(INVALID);
        }
        return parsed;
    }

    private static String raw(JsonNode node) {
        if (node == null || node.isNull()) {
            return "";
        }
        if (!node.isString()) {
            throw new IllegalArgumentException(INVALID);
        }
        String value = node.asText();
        if (value.length() > MAX_RAW || value.indexOf('\0') >= 0) {
            throw new IllegalArgumentException(INVALID);
        }
        return value;
    }

    private static String actorEmail(JsonNode node) {
        if (blank(node)) {
            return null;
        }
        String value = string(node);
        int at = value.indexOf('@');
        if (value.length() > MAX_EMAIL || at <= 0 || at == value.length() - 1 || at != value.lastIndexOf('@')) {
            throw new IllegalArgumentException(INVALID);
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (Character.isWhitespace(c) || Character.isSpaceChar(c) || Character.isISOControl(c)) {
                throw new IllegalArgumentException(INVALID);
            }
        }
        return value;
    }

}
