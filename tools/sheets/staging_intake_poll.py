"""Plan and verify one bounded append-only staging intake page."""
import json

from read_staging_events import ExportError

MAX_BODY_BYTES = 2 * 1024 * 1024
MAX_LOG_ROW = 100001


def poll_once(workbook, event_tab, limit, checkpoint, fetch, submit):
    if type(limit) is not int or not 2 <= limit <= 500:
        raise ExportError('The staging intake page limit is invalid')
    position = checkpoint()
    if (not isinstance(position, dict) or not isinstance(position.get('workbookId'), str)
            or position['workbookId'] != workbook or type(position.get('eventTabId')) is not int
            or position['eventTabId'] != event_tab or type(position.get('lastLogRow')) is not int
            or not 1 <= position['lastLogRow'] <= MAX_LOG_ROW):
        raise ExportError('The application checkpoint does not match the staging intake target')

    anchor = position['lastLogRow']
    first = max(2, anchor)
    count = min(limit, MAX_LOG_ROW + 1 - first)
    rows = fetch(first, count)
    if not isinstance(rows, list) or len(rows) > count:
        raise ExportError('The staging event page does not match the requested interval')
    if not rows:
        if anchor != 1:
            raise ExportError('The staging event log is missing the previously retained row')
        return {'lastLogRow': 1, 'ingestedRows': 0, 'replayedRows': 0, 'states': {}}

    body, submitted = pack_prefix(rows, anchor >= 2)
    return validate_receipt(submit(first, body), first + submitted - 1, submitted)


def pack_prefix(rows, includes_anchor):
    total = 2
    encoded = []
    try:
        for row in rows:
            item = json.dumps(row, ensure_ascii=False, allow_nan=False, separators=(',', ':')).encode('utf-8')
            candidate = total + bool(encoded) + len(item)
            if candidate > MAX_BODY_BYTES:
                break
            total = candidate
            encoded.append(item)
    except (TypeError, ValueError, RecursionError):
        raise ExportError('The staging event page is not valid JSON') from None
    if not encoded or includes_anchor and len(rows) > 1 and len(encoded) == 1:
        raise ExportError('The next staging event does not fit within the intake byte limit')
    return b'[' + b','.join(encoded) + b']', len(encoded)


def validate_receipt(receipt, submitted_end, submitted):
    if not isinstance(receipt, dict):
        raise ExportError('The staging intake receipt is invalid')
    last = receipt.get('lastLogRow')
    ingested = receipt.get('ingestedRows')
    replayed = receipt.get('replayedRows')
    states = receipt.get('states')
    if (type(last) is not int or not submitted_end <= last <= MAX_LOG_ROW
            or type(ingested) is not int or type(replayed) is not int
            or min(ingested, replayed) < 0 or ingested + replayed != submitted
            or last > submitted_end and ingested != 0 or not isinstance(states, dict)
            or any(not isinstance(name, str) or type(count) is not int or count < 1
                   for name, count in states.items()) or sum(states.values()) != ingested):
        raise ExportError('The staging intake receipt did not match the submitted page')
    return receipt
