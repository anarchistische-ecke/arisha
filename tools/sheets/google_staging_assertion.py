"""Build Google service-account OAuth JWT assertions for read-only Sheets access.

The caller is responsible for validating key IDs and issuers, performing any
network requests, and handling errors. This module only assembles the signed
assertion using a caller-supplied signing callback.
"""

import base64
import json
from typing import Callable


TOKEN_URL = "https://oauth2.googleapis.com/token"
READ_SCOPE = "https://www.googleapis.com/auth/spreadsheets.readonly"


def _b64url(data: bytes) -> str:
    """Encode bytes as base64url text without '=' padding."""
    return base64.urlsafe_b64encode(data).rstrip(b"=").decode("ascii")


def _compact_json(obj: dict) -> bytes:
    """Encode a mapping as compact ASCII JSON bytes."""
    return json.dumps(obj, separators=(",", ":"), ensure_ascii=True).encode("ascii")


def assertion(
    issuer: str,
    key_id: str,
    issued_at: int,
    sign: Callable[[bytes], bytes],
) -> str:
    """Return a signed RS256 JWT assertion for Google's OAuth token endpoint."""
    header = {"alg": "RS256", "typ": "JWT", "kid": key_id}
    claims = {
        "iss": issuer,
        "scope": READ_SCOPE,
        "aud": TOKEN_URL,
        "iat": issued_at,
        "exp": issued_at + 300,
    }

    signing_input = _b64url(_compact_json(header)) + "." + _b64url(_compact_json(claims))
    signature = sign(signing_input.encode("ascii"))
    return signing_input + "." + _b64url(signature)
