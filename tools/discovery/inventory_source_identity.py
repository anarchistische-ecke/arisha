"""Canonical configured native SELECT endpoint/principal/truststore identity, no secrets."""
import hashlib
from pathlib import Path
import re


def source_identity_fields(root, fields):
    def require(condition):
        if not condition:
            raise ValueError('Invalid configured source identity')
    require(fields.get('VZLJOT_SQL_ENABLED') == 'true')
    for key in ('VZLJOT_SQL_HOST', 'VZLJOT_SQL_PORT', 'VZLJOT_SQL_DATABASE', 'VZLJOT_SQL_USER', 'VZLJOT_SQL_TRUST_STORE'):
        value = fields.get(key)
        require(isinstance(value, str) and value and not any(ord(c) < 32 or c in '|$#' for c in value))
    port = fields['VZLJOT_SQL_PORT']
    require(re.fullmatch('[0-9]{1,5}', port) is not None and 1 <= int(port) <= 65535)
    trust = Path(fields['VZLJOT_SQL_TRUST_STORE'])
    require(trust.is_absolute() and trust.parent == Path('/app/certs'))
    host_trust = root / 'deploy/certs' / trust.name
    for part in [host_trust, *host_trust.parents]:
        require(not part.is_symlink())
    require(host_trust.is_file() and host_trust.stat().st_size <= 1024 * 1024)
    trust_hash = hashlib.sha256(host_trust.read_bytes()).hexdigest()
    return hashlib.sha256('|'.join([fields['VZLJOT_SQL_HOST'].lower(), str(int(port)),
        fields['VZLJOT_SQL_DATABASE'], fields['VZLJOT_SQL_USER'], trust_hash]).encode()).hexdigest()
