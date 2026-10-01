"""Exercise source throttling only in the disposable restored database/app."""
import hashlib
import ipaddress
import json
import secrets


def verify_login_source(request, sql, restart, csrf, username, password):
    marker = 'restore_source_' + secrets.token_hex(8)
    spoofed = ('198.51.100.71', '203.0.113.72')
    headers = ['Forwarded: for=' + spoofed[0] + ';proto=https', 'X-Forwarded-For: ' + spoofed[1]]
    status, _ = request('/api/v1/session/login', 'POST',
                        {'username': marker, 'password': password}, csrf, headers=headers)
    if status != 401:
        raise RuntimeError('Restored unknown-account probe failed')
    address = sql("SELECT ip_address FROM login_audit WHERE username_attempted='" + marker + "'")
    if str(ipaddress.ip_address(address)) in spoofed:
        raise RuntimeError('Restored proxy trusted a spoofed client address')
    source_hash = hashlib.sha256(address.strip().lower().encode()).hexdigest()
    # Seed the limit instead of spending sixty password hashes. Only this isolated
    # source row changes; all supplied SQL runs in the disposable restored DB.
    sql("UPDATE login_source_throttle SET attempt_count=60, window_expires_at=now()+interval '5 minutes' "
        "WHERE source_hash='" + source_hash + "'")

    def blocked():
        status, raw = request('/api/v1/session/login', 'POST',
                              {'username': username, 'password': password}, csrf,
                              headers=['Forwarded: for=198.51.100.73;proto=https',
                                       'X-Forwarded-For: 203.0.113.74, 203.0.113.75'])
        if status != 429 or json.loads(raw).get('code') != 'LOGIN_SOURCE_THROTTLED':
            raise RuntimeError('Restored source limit was bypassed')

    blocked()
    restart()
    blocked()
    sql("UPDATE login_source_throttle SET window_expires_at=now()-interval '1 second' "
        "WHERE source_hash='" + source_hash + "'")
    status, raw = request('/api/v1/session/login', 'POST', {'username': username, 'password': password}, csrf)
    if status != 200 or not json.loads(raw).get('authenticated'):
        raise RuntimeError('Restored source window did not recover after expiry')
    status, _ = request('/api/v1/session/logout', 'POST', csrf=csrf)
    if status != 204:
        raise RuntimeError('Restored source test logout failed')
