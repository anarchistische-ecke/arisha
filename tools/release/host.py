#!/usr/bin/env python3
"""Orchestrate the existing guarded release on the Arisha production host."""

import argparse
from datetime import datetime, timezone
import fcntl
from http.cookiejar import CookieJar
import json
import os
from pathlib import Path
import re
import ssl
import subprocess
import sys
import tempfile
import time
from urllib.error import HTTPError
from urllib.parse import unquote, urlsplit
from urllib.request import (
    build_opener, HTTPCookieProcessor, HTTPRedirectHandler, HTTPSHandler, ProxyHandler, Request,
)
from uuid import UUID

ROOT = Path(__file__).resolve().parents[2]
RELEASES = Path('artifacts/releases')
QUEUE = RELEASES / 'one-button'
CURRENT = QUEUE / 'current.json'
CONFIG = ROOT / '.env.one-button-release.json'
ENV = ROOT / '.env.production'

sys.path.insert(0, str(ROOT / 'tools/operations'))
from compose_runtime import compose
from inventory_production_release import full_controls, sha
from release_build import validate
from release_prepare import tested_tools


def require(condition, message):
    if not condition:
        raise RuntimeError(message)


def read(path):
    return json.loads(path.read_bytes())


def atomic(path, content, mode=0o600):
    with tempfile.NamedTemporaryFile(dir=path.parent, delete=False) as stream:
        temp = Path(stream.name)
        try:
            os.fchmod(stream.fileno(), mode)
            stream.write(content)
            stream.flush()
            os.fsync(stream.fileno())
            stream.close()
            os.replace(temp, path)
        finally:
            temp.unlink(missing_ok=True)


def write(path, value):
    atomic(path, (json.dumps(value, indent=2) + '\n').encode())


def retained(value, parent=RELEASES):
    path = Path(value)
    require(not path.is_absolute() and '..' not in path.parts and path.is_relative_to(parent)
            and path.resolve() == ROOT / path, 'Invalid retained release path')
    return path


def image():
    return subprocess.check_output(['docker', 'inspect', '--format', '{{.Image}}',
                                    'vzljot-operations-app-1'], text=True, timeout=15).strip()


def set_env(raw, updates):
    lines = raw.decode().splitlines(keepends=True)
    for key, value in updates.items():
        found = [i for i, line in enumerate(lines) if line.partition('=')[0].strip() == key]
        require(len(found) == 1, f'Expected one production environment entry for {key}')
        lines[found[0]] = f'{key}={value}\n'
    return ''.join(lines).encode()


def run(directory, step, *args):
    print(step, flush=True)
    # Commands receive no credentials. Only the in-process HTTPS client can read them.
    with (directory / (step + '.log')).open('ab') as log:
        result = subprocess.run(args, stdin=subprocess.DEVNULL, stdout=log, stderr=log)
    require(result.returncode == 0, f'{step} failed. See {directory / (step + ".log")}')


def tool(directory, step, program, *args):
    run(directory, step, sys.executable, ROOT / 'tools/operations' / (program + '.py'), *args)


def release_id(path):
    return read(path / 'release.json')['image_id']


def non_frontend_paths(paths):
    allowed = ('frontend/', 'docs/', 'tools/release/')
    return {name for name in paths if not name.startswith(allowed) and name != '.github/workflows/verify.yml'}


def frontend_changes(old, new):
    return non_frontend_paths(name for name in old.keys() | new.keys() if old.get(name) != new.get(name))


def baseline():
    record = read(CURRENT)
    for key in ('candidate', 'rollback', 'upgrade', 'compatibility'):
        retained(record[key])
    retained(record['permit'], Path('deploy/inventory-permit'))
    require(image() == release_id(Path(record['candidate'])),
            'Running image differs from the recorded fallback. Review the last release receipt.')
    return record


def active_baseline():
    record = baseline()
    control, = full_controls()
    require(control['state'] == 'ACTIVE' and control['auditValid'] and control['sourceValid']
            and control['review']['permitSha256'] == sha(Path(record['permit'])),
            'The recorded release is not serving its approved active FULL inventory')
    return record


def retain_permit(attempt, live, expected_sha):
    live = retained(live, Path('deploy/inventory-permit'))
    require(live.is_file() and live.stat().st_mode & 0o222 == 0,
            'Live permit must be a regular nonwritable file')
    require(sha(live) == expected_sha, 'Live permit digest does not match expected SHA')
    target = retained(attempt / 'prior-permit.json')
    content = live.read_bytes()
    with target.open('xb') as stream:
        try:
            stream.write(content)
            stream.flush()
            os.fchmod(stream.fileno(), 0o400)
            os.fsync(stream.fileno())
        except BaseException:
            target.unlink(missing_ok=True)
            raise
    require(sha(target) == expected_sha, 'Retained permit digest does not match expected SHA')
    return target


def stage(attempt, commit):
    prior = active_baseline()
    permit_sha = sha(Path(prior['permit']))
    source = attempt / 'source'
    manifest, _, new_files = validate(ROOT / source)
    old_manifest, _, old_files = validate(ROOT / prior['candidate'])
    require(manifest['source_commit'] == commit, 'Uploaded source differs from the requested commit')
    require(old_manifest['source_commit'] != commit, 'This commit is already in production')
    require(not frontend_changes(old_files, new_files),
            'Changes outside the frontend, docs, and release launcher require the full reviewed release procedure')
    tested_tools(ROOT, {'directory': str(source)})
    tool(attempt, 'build-image', 'release_build', '--release', source, '--image', 'vzljot-operations:' + attempt.name)
    evidence = read(Path(prior['compatibility']))
    proof = attempt / 'compatibility' / 'compatibility.json'
    tool(attempt, 'rehearse-native-rollback', 'native_full_rollback',
         '--candidate-release', source, '--rollback-release', prior['candidate'],
         '--obsolete-release', prior['rollback'], '--report-directory', proof.parent,
         '--installation-id', evidence['installationId'], '--projection-fingerprint', evidence['projectionFingerprint'])

    upgrade = attempt / 'image-upgrade.json'
    require(active_baseline() == prior, 'Production changed during rehearsal')
    # The verifier follows the approval chain exclusively through retained evidence.
    archived = retain_permit(attempt, prior['permit'], permit_sha)
    previous = {'upgrade': prior['upgrade'], 'compatibility': prior['compatibility'], 'permit': str(archived)}
    proof_data = read(proof)
    write(upgrade, {'version': 'inventory-production-image-upgrade-v2',
                    'previous': previous, 'previousSha256': {key: sha(Path(path)) for key, path in previous.items()},
                    'candidateImageSha256': proof_data['candidateImageSha256'],
                    'rollbackImageSha256': proof_data['rollbackImageSha256'],
                    'compatibilityEvidenceSha256': sha(proof),
                    'operator': 'On-host release operator',
                    'recordedAtUtc': datetime.now(timezone.utc).isoformat(),
                    'reason': f'Carry forward the existing FULL inventory scope for commit {commit}',
                    'scopeChanged': False})
    prepared_permit = attempt / 'prepared-permit.json'
    tool(attempt, 'verify-permit', 'inventory_production_release', 'prepare-permit',
         '--upgrade', upgrade, '--compatibility', proof, '--candidate', source,
         '--rollback', prior['candidate'], '--output', prepared_permit)
    changes = {'applicationImageSha256', 'compatibleRollbackImageSha256', 'compatibilityEvidenceSha256'}
    current_permit = read(Path(prior['permit']))
    next_permit = read(prepared_permit)
    require({k for k in current_permit.keys() | next_permit.keys() if current_permit.get(k) != next_permit.get(k)}
            == changes and prepared_permit.stat().st_mode & 0o222 == 0,
            'Prepared permit changes more than image binding or is writable')
    target = Path('deploy/inventory-permit') / ('native-' + attempt.name + '.json')
    write(attempt / 'staged.json', {'prior': prior, 'candidate': str(source), 'rollback': prior['candidate'],
                                   'compatibility': str(proof), 'upgrade': str(upgrade), 'permit': str(target),
                                   'preparedPermitSha256': sha(prepared_permit)})


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, *args, **kwargs):
        return None


class InventorySession:
    def __init__(self, config, installation):
        self.installation = str(UUID(installation))
        self.path = '/api/v1/administration/inventory/' + self.installation
        self.origin = config['adminOrigin'].rstrip('/')
        parsed = urlsplit(self.origin)
        require(parsed.scheme == 'https' and parsed.hostname and not
                (parsed.username or parsed.password or parsed.path or parsed.query or parsed.fragment),
                'Administrator endpoint must be an HTTPS origin')
        self.credentials = json.load(sys.stdin)
        require(all(isinstance(self.credentials.get(key), str) and self.credentials[key]
                    for key in ('username', 'password')), 'Administrator credentials are required')
        self.tls = ssl.create_default_context(cafile=config['ca'])
        self.login()

    def login(self):
        self.cookies = CookieJar()
        self.client = build_opener(ProxyHandler({}), HTTPCookieProcessor(self.cookies), NoRedirect(),
                                   HTTPSHandler(context=self.tls))
        self.request('/api/v1/session')
        account = self.request('/api/v1/session/login', self.credentials)
        require(account['authenticated'] and 'integrations.manage' in account['permissions'],
                'Account lacks inventory release authority')

    def request(self, path, data=None):
        headers = {'Accept': 'application/json'}
        if data is not None:
            csrf = next((unquote(cookie.value) for cookie in self.cookies if cookie.name == 'XSRF-TOKEN'), None)
            require(csrf, 'Session has no CSRF token')
            headers.update({'X-XSRF-TOKEN': csrf, 'Content-Type': 'application/json'})
        request = Request(self.origin + path, data=json.dumps(data).encode() if data is not None else None,
                          headers=headers)
        try:
            with self.client.open(request, timeout=20) as response:
                return None if response.status == 204 else json.load(response)
        except HTTPError as error:
            raise RuntimeError(f'{path} returned HTTP {error.code}') from None

    def status(self):
        status = self.request(self.path)['status']
        control, = full_controls()
        require(control['installationId'] == self.installation and status['owner'] == 'FULL'
                and control['ownerEpoch'] == status['ownerEpoch'] == control['controlEpoch']
                and control['sourceValid'] is True and control['auditValid'] is True,
                'Inventory status differs from the audited FULL control')
        query = ("SELECT owner_epoch,policy_hash FROM inventory_activation_control "
                 "WHERE installation_id='" + self.installation + "'")
        epoch, policy = subprocess.check_output([*compose(ROOT), 'exec', '-T', 'postgres', 'psql', '-X', '-At',
            '-v', 'ON_ERROR_STOP=1', '-U', 'vzljot_app', '-d', 'vzljot_operations', '-c', query],
            text=True, timeout=20).strip().split('|')
        require(int(epoch) == control['ownerEpoch'], 'Audited FULL policy changed during release')
        return status | {'control': control, 'policy': policy}

    def transition(self, action, state, reason):
        grant = self.request('/api/v1/session/reauthenticate',
                             {'password': self.credentials['password'], 'action': 'inventory.' + action})
        result = self.request(self.path + '/' + action, {'expectedEpoch': state['ownerEpoch'],
            'expectedPolicyHash': state['policy'], 'reauthenticationProof': grant['proof'], 'reason': reason})
        require(result['ownerEpoch'] == state['ownerEpoch'] + 1, 'Inventory epoch did not advance')
        updated = self.status()
        require(updated['control']['state'] == {'pause': 'PAUSED', 'resume': 'ACTIVE'}[action],
                'Audited inventory state did not advance')
        return updated

    def wait_for_publication(self, previous, expected_epoch):
        deadline = time.monotonic() + 240
        while time.monotonic() < deadline:
            status = self.status()
            require(status['control']['state'] == 'ACTIVE' and status['ownerEpoch'] == expected_epoch,
                    'Inventory authority changed while awaiting publication')
            if status.get('generation') is not None and status['generation'] != previous:
                return status
            time.sleep(4)
        raise RuntimeError('No new FULL inventory publication observed')

    def close(self):
        try:
            self.request('/api/v1/session/logout', {})
        except (OSError, RuntimeError):
            pass


def recreate(attempt, expected):
    run(attempt, 'recreate-application', *compose(ROOT), 'up', '-d', '--no-deps', '--no-build', '--pull', 'never',
        '--force-recreate', '--wait', '--wait-timeout', '180', 'app')
    require(image() == expected, 'Application identity changed while configuring inventory')


def finish(attempt, staged, session):
    execution = read(attempt / 'application/execution.json')
    candidate = release_id(Path(staged['candidate']))
    require(execution['status'] == 'DEPLOYED_VERIFIED' and execution['candidateHttps']['result'] == 'PASS'
            and image() == candidate, 'Only a verified candidate can resume inventory')
    bound = (attempt / 'bound.env').read_bytes()
    scheduled = set_env(bound, {'VZLJOT_INVENTORY_SCHEDULE_ENABLED': 'true'})
    state = session.status()
    target_sha = staged['preparedPermitSha256']
    require(state['control']['review']['permitSha256'] == target_sha
            and sha(Path(staged['permit'])) == target_sha and ENV.read_bytes() in (bound, scheduled),
            'Inventory permit or production environment differs before resuming')
    publication = attempt / 'inventory-publication.json'
    if state['control']['state'] == 'PAUSED':
        write(publication, {'generation': state.get('generation'), 'epoch': state['ownerEpoch'] + 1})
        atomic(ENV, scheduled)
        recreate(attempt, candidate)
        session.transition('resume', session.status(), 'Resume FULL inventory after verified frontend release')
    pending = read(publication)
    final = session.wait_for_publication(pending['generation'], pending['epoch'])
    record = {key: staged[key] for key in ('candidate', 'rollback', 'compatibility', 'upgrade', 'permit')}
    write(CURRENT, record)
    write(attempt / 'receipt.json', {'status': 'DEPLOYED_VERIFIED', 'image': candidate,
          'inventoryState': 'ACTIVE', 'ownerEpoch': final['ownerEpoch'], 'generation': final['generation']})
    print('Production image verified and FULL inventory is publishing', flush=True)


def restore_inventory(attempt, session, old, original, previous, bound):
    state = session.status()
    current_env = ENV.read_bytes()
    require(current_env in (previous, bound), 'Production environment changed concurrently')
    if state['control']['state'] == 'ACTIVE':
        if current_env == previous and state['control']['review']['permitSha256'] == sha(original):
            return
        state = session.transition('pause', state, 'Pause before restoring the previous image permit')
    require(state['control']['state'] == 'PAUSED', 'Fallback inventory is not safely paused')
    atomic(ENV, previous)
    recreate(attempt, old)
    restored = session.transition('resume', session.status(), 'Restore FULL inventory on the fallback')
    session.wait_for_publication(state.get('generation'), restored['ownerEpoch'])
    print('Fallback inventory is publishing again', flush=True)


def deploy(attempt, config, resume):
    staged = read(attempt / 'staged.json')
    source = Path(staged['candidate'])
    old = release_id(Path(staged['rollback']))
    if not resume:
        require(staged['prior'] == baseline(), 'Production changed after staging')
    proof = read(Path(staged['compatibility']))
    session = InventorySession(config, proof['installationId'])
    try:
        if resume:
            finish(attempt, staged, session)
            return
        initial = session.status()
        previous = ENV.read_bytes()
        target = Path(staged['permit'])
        original = Path(staged['prior']['permit'])
        permit = attempt / 'prepared-permit.json'
        require(initial['control']['state'] == 'ACTIVE' and sha(original) == initial['control']['review']['permitSha256']
                and not target.exists() and sha(permit) == staged['preparedPermitSha256'],
                'Unexpected initial FULL state or staged permit changed')
        bound = set_env(previous, {'VZLJOT_INVENTORY_PERMIT_FILE': '/app/inventory-permit/' + target.name,
            'VZLJOT_INVENTORY_PERMIT_SHA256': sha(permit), 'VZLJOT_INVENTORY_SCHEDULE_ENABLED': 'false'})
        atomic(attempt / 'previous.env', previous)
        atomic(attempt / 'bound.env', bound)
        atomic(target, permit.read_bytes(), 0o444)
        touched = False
        try:
            print('Pausing FULL inventory and binding the verified image permit', flush=True)
            # The server may apply the pause even if the response or subsequent status read fails.
            touched = True
            session.transition('pause', initial, 'Pause FULL inventory for frontend image replacement')
            require(ENV.read_bytes() == previous and image() == old, 'Production changed before permit binding')
            atomic(ENV, bound)
            recreate(attempt, old)
            active = session.transition('resume', session.status(), 'Bind the verified replacement image permit')
            require(active['control']['review']['permitSha256'] == sha(target), 'Replacement permit was not bound')
            session.transition('pause', active, 'Fence FULL inventory during backup rehearsal and image switch')
            prepared = attempt / 'preparation'
            tool(attempt, 'prepare-release', 'release_prepare',
                 '--candidate', source, '--fallback', staged['rollback'], '--output', prepared,
                 '--age', config['age'], '--recipient', config['recipient'], '--identity', config['identity'],
                 '--compatibility', staged['compatibility'], '--upgrade', staged['upgrade'])
            plan = read(prepared / 'preparation.json')
            require(plan['status'] == 'PREPARED_NOT_DEPLOYED' and plan['productionSchema'] == plan['candidateSchema'],
                    'Preparation did not verify an unchanged schema')
            run(attempt, 'apply-release', 'flock', '-n', ROOT / 'backups/.backup.lock',
                sys.executable, ROOT / 'tools/operations/release_apply.py', '--prepared', prepared,
                '--output', attempt / 'application')
            # The backup and restore rehearsals can exceed the session's idle timeout.
            session.login()
            finish(attempt, staged, session)
        except Exception:
            journal_dir = attempt / 'application'
            journal_path = journal_dir / 'execution.json'
            journal = read(journal_path) if journal_path.is_file() else {}
            verified_fallback = (journal.get('status') == 'FAILED_ROLLED_BACK_VERIFIED'
                and journal.get('finalImageId') == old and journal.get('fallbackHttps', {}).get('result') == 'PASS'
                and journal.get('schemaAfterMigration') == journal.get('productionSchemaBefore'))
            unchanged_application = (not journal_dir.exists() or
                (journal.get('status') == 'FAILED_NOT_DEPLOYED' and journal.get('productionModified') is False))
            if touched and (unchanged_application or verified_fallback) and image() == old:
                try:
                    session.login()
                    restore_inventory(attempt, session, old, original, previous, bound)
                except (RuntimeError, ValueError, OSError, subprocess.SubprocessError) as recovery_error:
                    print(f'Fallback inventory recovery stopped: {recovery_error}', file=sys.stderr)
            elif journal.get('status') == 'DEPLOYED_VERIFIED':
                print(f'Application deployment passed. Resume inventory with --resume {attempt.name}.', file=sys.stderr)
            else:
                print(f'Check {journal_path} before any recovery action.', file=sys.stderr)
            raise
    finally:
        session.close()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('phase', choices=('reserve', 'stage', 'deploy', 'resume', 'manifest', 'status'))
    parser.add_argument('attempt', nargs='?')
    args = parser.parse_args()
    if args.phase != 'status':
        require(args.attempt and re.fullmatch(r'[0-9a-f]{40}-[0-9a-f]{12}', args.attempt), 'Invalid release attempt')
    os.chdir(ROOT)
    os.umask(0o077)
    QUEUE.mkdir(mode=0o700, parents=True, exist_ok=True)
    require(CONFIG.is_file() and not CONFIG.is_symlink() and CONFIG.stat().st_mode & 0o077 == 0,
            'A private host configuration is required')
    attempt = retained(str(QUEUE / args.attempt)) if args.attempt else None
    with (QUEUE / '.lock').open('a') as lock:
        fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        if args.phase == 'status':
            record = active_baseline()
            print(json.dumps({'commit': read(Path(record['candidate']) / 'release.json')['source_commit'],
                              'image': image(), 'inventoryState': 'ACTIVE'}))
        elif args.phase == 'manifest':
            staged = read(attempt / 'staged.json')
            print((retained(staged['candidate']) / 'expected-static.json').read_text())
        elif args.phase == 'reserve':
            baseline()
            attempt.mkdir(mode=0o700)
            (attempt / 'source').mkdir(mode=0o700)
        elif args.phase == 'stage':
            require(attempt.is_dir() and not (attempt / 'staged.json').exists(),
                    'Expected a fresh, reserved release attempt')
            stage(attempt, args.attempt[:40])
        else:
            deploy(attempt, read(CONFIG), resume=args.phase == 'resume')


if __name__ == '__main__':
    try:
        main()
    except (RuntimeError, ValueError, OSError, KeyError, subprocess.SubprocessError) as error:
        sys.exit(str(error))
