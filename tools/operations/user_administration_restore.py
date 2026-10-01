"""Exercise account administration only inside the disposable HTTPS restore."""
import json
from pathlib import Path
import secrets


def verify_users(request, csrf, admin_password, directory):
    def checked(path, expected=200, method='GET', payload=None, token=csrf, cookie_file=None):
        status, raw = request(path, method, payload, token, cookie_file=cookie_file)
        if status != expected:
            raise RuntimeError('Restored account administration failed: ' + path + ' status ' + str(status))
        return json.loads(raw) if raw else None

    def proof():
        return checked('/api/v1/session/reauthenticate', method='POST', payload={
            'password': admin_password, 'action': 'users.manage'})['proof']

    def mutate(account, suffix='', method='POST', **fields):
        account = checked('/api/v1/administration/users/' + account['id'])
        return checked('/api/v1/administration/users/' + account['id'] + suffix, method=method,
                       payload={'expectedVersion': account['version'], 'reason': 'Isolated encrypted restore verification',
                                'reauthenticationProof': proof(), **fields})

    def no_secrets(value):
        encoded = json.dumps(value)
        if any(secret in encoded for secret in (temporary, changed, reset, admin_password)) or any(
                key in encoded for key in ('passwordHash', 'password_hash', 'reauthenticationProof', 'sessionToken')):
            raise RuntimeError('Restored account response exposed credentials')

    username = 'restore_staff_' + secrets.token_hex(8)
    temporary, changed, reset = (secrets.token_urlsafe(32) for _ in range(3))
    account = checked('/api/v1/administration/users', expected=201, method='POST', payload={
        'username': username, 'displayName': 'Restore-only staff', 'temporaryPassword': temporary,
        'roles': ['VIEWER'], 'reason': 'Isolated encrypted restore verification', 'reauthenticationProof': proof()})
    no_secrets(account)
    if not account['forcePasswordChange'] or account['roles'] != ['VIEWER']:
        raise RuntimeError('Restored new account did not require password rotation')
    staff_cookies = Path(directory) / 'staff-cookies.txt'
    checked('/api/v1/session', cookie_file=staff_cookies)
    staff_csrf = next((line.split('\t')[6] for line in staff_cookies.read_text().splitlines()
                       if len(line.split('\t')) == 7 and line.split('\t')[5] == 'XSRF-TOKEN'), None)
    if not staff_csrf:
        raise RuntimeError('Restored staff CSRF cookie missing')

    def staff(path, expected=200, method='GET', payload=None):
        return checked(path, expected, method, payload, staff_csrf, staff_cookies)

    def staff_login(password):
        return staff('/api/v1/session/login', method='POST', payload={'username': username, 'password': password})

    staff_login(temporary)
    if staff('/api/v1/devices', 403).get('code') != 'PASSWORD_CHANGE_REQUIRED':
        raise RuntimeError('Restored temporary password did not restrict workspace access')
    staff('/api/v1/session/change-password', method='POST', payload={'currentPassword': temporary, 'newPassword': changed})
    staff('/api/v1/devices?limit=1')
    staff('/api/v1/administration/users', 403)
    staff('/api/v1/administration/users/' + account['id'] + '/audit', 403)
    account = mutate(account, method='PUT', displayName=account['displayName'], enabled=True, roles=['OPERATOR'])
    staff('/api/v1/devices', 401)
    staff_login(changed)
    account = mutate(account, '/revoke-sessions')
    staff('/api/v1/devices', 401)
    staff_login(changed)
    account = mutate(account, '/reset-password', temporaryPassword=reset)
    staff('/api/v1/devices', 401)
    staff('/api/v1/session/login', 401, 'POST', {'username': username, 'password': changed})
    staff_login(reset)
    staff('/api/v1/devices', 403)
    account = mutate(account, method='PUT', displayName=account['displayName'], enabled=False, roles=['OPERATOR'])
    staff('/api/v1/devices', 401)
    staff('/api/v1/session/login', 401, 'POST', {'username': username, 'password': reset})
    audit = checked('/api/v1/administration/users/' + account['id'] + '/audit?limit=2')
    if len(audit['items']) != 2 or not audit['nextCursor']:
        raise RuntimeError('Restored account audit keyset first page failed')
    next_page = checked('/api/v1/administration/users/' + account['id'] + '/audit?limit=2&cursor=' + audit['nextCursor'])
    if len(next_page['items']) != 2 or {item['id'] for item in audit['items']} & {item['id'] for item in next_page['items']}:
        raise RuntimeError('Restored account audit pages repeated or omitted events')
    no_secrets(account); no_secrets(audit); no_secrets(next_page)
