"""Build explicit, per-cell updateCells requests for staging repair batches.

Callers are responsible for verifying protected cells and any authorization
before invoking :func:`update_batch`. This module performs pure validation and
request construction only; it does no I/O.
"""

import math

from read_staging_events import ExportError


MAX_TAB_ID = 2147483647
MIN_ROW = 2
MAX_ROW = 100001
MIN_COLUMN = 1
MAX_COLUMN = 100
MAX_BATCH = 100
MAX_STRING_LENGTH = 50000


def _is_strict_int(value):
    return isinstance(value, int) and not isinstance(value, bool)


def _validate_tab_id(tab_id):
    if not _is_strict_int(tab_id):
        raise ExportError("tab_id must be an integer")
    if tab_id < 0 or tab_id > MAX_TAB_ID:
        raise ExportError("tab_id out of range")


def _validate_value(value):
    if value is None:
        return None
    if isinstance(value, dict) and value.keys() == {"stringValue"}:
        text = value["stringValue"]
        if isinstance(text, str) and len(text) <= MAX_STRING_LENGTH:
            return value
    if isinstance(value, dict) and value.keys() == {"numberValue"}:
        number = value["numberValue"]
        try:
            if type(number) in (int, float) and math.isfinite(number) and float(number) == number:
                return value
        except OverflowError:
            pass
    raise ExportError("Invalid literal staging repair value")


def _validate_change(change, seen):
    if not isinstance(change, dict) or change.keys() != {"row", "column", "value"}:
        raise ExportError("Invalid staging repair cell")
    row = change.get("row")
    column = change.get("column")
    if not _is_strict_int(row) or row < MIN_ROW or row > MAX_ROW:
        raise ExportError("row must be an integer in range")
    if not _is_strict_int(column) or column < MIN_COLUMN or column > MAX_COLUMN:
        raise ExportError("column must be an integer in range")
    key = (row, column)
    if key in seen:
        raise ExportError("duplicate coordinate")
    seen.add(key)
    user_entered_value = _validate_value(change.get("value"))
    return row, column, user_entered_value


def _build_request(tab_id, row, column, user_entered_value):
    cell = {}
    if user_entered_value is not None:
        cell["userEnteredValue"] = user_entered_value
    return {
        "updateCells": {
            "start": {
                "sheetId": tab_id,
                "rowIndex": row - 1,
                "columnIndex": column - 1,
            },
            "rows": [{"values": [cell]}],
            "fields": "userEnteredValue",
        }
    }


def update_batch(tab_id, changes):
    """Return ``{"requests": [...]}`` for the given cell changes."""
    _validate_tab_id(tab_id)
    if not isinstance(changes, list) or not changes:
        raise ExportError("changes must be a non-empty list")
    if len(changes) > MAX_BATCH:
        raise ExportError("too many changes")
    seen = set()
    requests = []
    for change in changes:
        row, column, user_entered_value = _validate_change(change, seen)
        requests.append(_build_request(tab_id, row, column, user_entered_value))
    return {"requests": requests}
