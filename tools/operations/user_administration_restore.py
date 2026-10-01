"""Exercise account administration only inside the disposable HTTPS restore."""
import json
from pathlib import Path
import secrets


def verify_users(request, csrf, admin_password, directory, password_policy=False):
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
    creation = {
        'username': username, 'displayName': 'Restore-only staff', 'temporaryPassword': temporary,
        'roles': ['VIEWER'], 'reason': 'Isolated encrypted restore verification', 'reauthenticationProof': proof()}
    if password_policy:
        rejected = checked('/api/v1/administration/users', 422, 'POST', {**creation, 'temporaryPassword': '123456789012'})
        if rejected.get('code') != 'PASSWORD_COMPROMISED' or '123456789012' in json.dumps(rejected):
            raise RuntimeError('Restored compromised account-creation rejection failed')
        if checked('/api/v1/administration/users?q=' + username)['items']:
            raise RuntimeError('Rejected password created an account')
    # A rejected password must leave the same single-use proof available.
    account = checked('/api/v1/administration/users', expected=201, method='POST', payload=creation)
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
    if password_policy:
        rejected = staff('/api/v1/session/change-password', 422, 'POST', {'currentPassword': temporary, 'newPassword': '123456789012'})
        if rejected.get('code') != 'PASSWORD_COMPROMISED' or not staff('/api/v1/session')['forcePasswordChange']:
            raise RuntimeError('Restored compromised rotation changed the session/rotation state')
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
    if password_policy:
        before = checked('/api/v1/administration/users/' + account['id'])
        reset_body = {'expectedVersion': before['version'], 'reason': 'Isolated password policy verification',
                      'reauthenticationProof': proof(), 'temporaryPassword': '123456789012'}
        reset_path = '/api/v1/administration/users/' + account['id'] + '/reset-password'
        rejected = checked(reset_path, 422, 'POST', reset_body)
        if rejected.get('code') != 'PASSWORD_COMPROMISED' or checked('/api/v1/administration/users/' + account['id']) != before:
            raise RuntimeError('Restored compromised reset changed account state')
        staff('/api/v1/devices?limit=1')
        reset_body['temporaryPassword'] = reset
        account = checked(reset_path, method='POST', payload=reset_body)
    else:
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
