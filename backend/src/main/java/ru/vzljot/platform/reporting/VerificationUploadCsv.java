package ru.vzljot.platform.reporting;

import java.util.ArrayList;
import java.util.List;

/**
 * Strict CSV parser for verification uploads.
 *
 * <p>Input is expected to be already decoded as UTF-8 with any BOM removed by the caller.
 * Only comma and semicolon are supported as delimiters.
 */
final class VerificationUploadCsv {

    private static final int MAX_ROWS = VerificationUpload.MAX_ROWS + 1;
    private static final int MAX_COLUMNS = 3;
    private static final int MAX_CELL_LENGTH = 500;

    private VerificationUploadCsv() {
    }

    record SheetRow(int line, List<String> cells) {
    }

    static List<SheetRow> parse(String text, char delimiter) {
        if (text == null) {
            throw new IllegalArgumentException("Invalid CSV");
        }
        if (delimiter != ',' && delimiter != ';') {
            throw new IllegalArgumentException("Invalid CSV");
        }

        List<SheetRow> rows = new ArrayList<>();
        int length = text.length();
        int index = 0;
        int physicalLine = 1;

        while (index < length) {
            int recordStartLine = physicalLine;
            List<String> cells = new ArrayList<>();
            StringBuilder cell = new StringBuilder();
            boolean inQuotes = false;
            boolean fieldHasContent = false;
            boolean recordHasContent = false;
            boolean recordFinished = false;

            while (index < length && !recordFinished) {
                char c = text.charAt(index);

                if (inQuotes) {
                    if (c == '"') {
                        int next = index + 1;
                        if (next < length && text.charAt(next) == '"') {
                            appendCellChar(cell, '"');
                            index += 2;
                        } else {
                            inQuotes = false;
                            index++;
                            // After a closing quote only delimiter, CR, or LF may follow.
                            if (index < length) {
                                char after = text.charAt(index);
                                if (after != delimiter && after != '\r' && after != '\n') {
                                    throw new IllegalArgumentException("Invalid CSV");
                                }
                            }
                        }
                    } else if (c == '\r') {
                        if (index + 1 < length && text.charAt(index + 1) == '\n') {
                            index += 2;
                        } else {
                            index++;
                        }
                        appendCellChar(cell, '\n');
                        physicalLine++;
                    } else if (c == '\n') {
                        appendCellChar(cell, '\n');
                        physicalLine++;
                        index++;
                    } else {
                        appendCellChar(cell, c);
                        index++;
                    }
                } else {
                    if (c == delimiter) {
                        finishCell(cells, cell);
                        index++;
                        fieldHasContent = false;
                        recordHasContent = true;
                    } else if (c == '\r' || c == '\n') {
                        if (c == '\r' && index + 1 < length && text.charAt(index + 1) == '\n') {
                            index += 2;
                        } else {
                            index++;
                        }
                        physicalLine++;
                        recordFinished = true;
                    } else if (c == '"') {
                        if (fieldHasContent) {
                            throw new IllegalArgumentException("Invalid CSV");
                        }
                        inQuotes = true;
                        fieldHasContent = true;
                        recordHasContent = true;
                        index++;
                    } else {
                        appendCellChar(cell, c);
                        fieldHasContent = true;
                        recordHasContent = true;
                        index++;
                    }
                }
            }

            if (inQuotes) {
                throw new IllegalArgumentException("Invalid CSV");
            }

            if (recordFinished) {
                if (recordHasContent) {
                    finishCell(cells, cell);
                    addRow(rows, recordStartLine, cells);
                }
            } else {
                // End of input without trailing newline.
                finishCell(cells, cell);
                addRow(rows, recordStartLine, cells);
            }
        }

        return rows;
    }

    private static void appendCellChar(StringBuilder cell, char c) {
        if (cell.length() >= MAX_CELL_LENGTH) {
            throw new IllegalArgumentException("Invalid CSV");
        }
        cell.append(c);
    }

    private static void finishCell(List<String> cells, StringBuilder cell) {
        if (cells.size() >= MAX_COLUMNS) {
            throw new IllegalArgumentException("Invalid CSV");
        }
        cells.add(cell.toString());
        cell.setLength(0);
    }

    private static void addRow(List<SheetRow> rows, int line, List<String> cells) {
        if (cells.size() == 1 && cells.getFirst().isBlank()) return;
        if (rows.size() >= MAX_ROWS) {
            throw new IllegalArgumentException("Invalid CSV");
        }
        rows.add(new SheetRow(line, List.copyOf(cells)));
    }
}
