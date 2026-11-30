"""Reusable opt-in HTTPS transport for host alert webhooks."""

import datetime
import http.client
import json
import re
import uuid
from urllib.parse import urlsplit

_TOKEN_RE = re.compile(r"[A-Za-z0-9._~+/-]{1,512}={0,2}")
_CODE_RE = re.compile(r"[A-Z][A-Z0-9_]{0,63}")
_TRANSITIONS = ("OPENED", "RECOVERED")
_CONTROL_RE = re.compile(r"[\s\x00-\x1f\x7f]")


class HostAlertWebhook:
    """POST host alert transitions to a fixed HTTPS endpoint."""

    def __init__(self, url: str, token: str) -> None:
        if not isinstance(url, str) or not isinstance(token, str):
            raise ValueError("invalid webhook settings")
        if not _TOKEN_RE.fullmatch(token):
            raise ValueError("invalid webhook settings")
        if _CONTROL_RE.search(url):
            raise ValueError("invalid webhook settings")
        try:
            parts = urlsplit(url)
            port = parts.port
        except ValueError:
            raise ValueError("invalid webhook settings") from None
        if (parts.scheme != "https" or not parts.hostname or "@" in parts.netloc
                or "?" in url or "#" in url or not url.isascii()
                or parts.netloc.endswith(":") or port == 0):
            raise ValueError("invalid webhook settings")
        self._host = parts.hostname
        self._port = port
        self._path = parts.path or "/"
        self._token = token

    def deliver(
        self,
        alert_id: uuid.UUID,
        code: str,
        transition: str,
        observed_at: datetime.datetime,
    ) -> None:
        if not isinstance(alert_id, uuid.UUID):
            raise ValueError("invalid alert data")
        if not isinstance(code, str) or not _CODE_RE.fullmatch(code):
            raise ValueError("invalid alert data")
        if transition not in _TRANSITIONS:
            raise ValueError("invalid alert data")
        if not isinstance(observed_at, datetime.datetime):
            raise ValueError("invalid alert data")
        if observed_at.tzinfo is None or observed_at.utcoffset() is None:
            raise ValueError("invalid alert data")
        canonical = str(alert_id)
        created = observed_at.astimezone(datetime.timezone.utc).isoformat().replace("+00:00", "Z")
        body = json.dumps(
            {
                "alertId": canonical,
                "code": code,
                "transition": transition,
                "createdAt": created,
            },
            separators=(",", ":"),
        ).encode("utf-8")
        headers = {
            "Authorization": "Bearer " + self._token,
            "Idempotency-Key": canonical,
            "Content-Type": "application/json",
        }
        conn = http.client.HTTPSConnection(self._host, self._port, timeout=10)
        try:
            conn.request("POST", self._path, body=body, headers=headers)
            with conn.getresponse() as response:
                status = response.status
        except (OSError, http.client.HTTPException, ValueError):
            raise RuntimeError("webhook delivery failed") from None
        finally:
            conn.close()
        if not 200 <= status < 300:
            raise RuntimeError("webhook delivery failed")
