"""Calculate a capped Google retry delay without sleeping."""
from email.utils import parsedate_to_datetime

MAX_DELAY_SECONDS = 5.0


def retry_delay(attempt, retry_after, now, jitter):
    delay = min(MAX_DELAY_SECONDS, 2 ** attempt + jitter)
    if not isinstance(retry_after, str):
        return delay
    value = retry_after.strip(' \t')
    if value.isascii() and value.isdecimal():
        seconds = value.lstrip('0') or '0'
        if len(seconds) > 1 or seconds > '5':
            return None
        return max(delay, float(seconds))
    if not value or len(value) > 128:
        return delay
    try:
        date = parsedate_to_datetime(value)
        if date.tzinfo is None:
            return delay
        hint = max(0.0, date.timestamp() - now)
    except (AttributeError, TypeError, ValueError, IndexError, OverflowError, OSError):
        return delay
    return None if hint > MAX_DELAY_SECONDS else max(hint, delay)
