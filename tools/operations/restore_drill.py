#!/usr/bin/env python3
"""Verify a private backup directory in a disposable, network-isolated PostgreSQL."""
import argparse
import base64
from datetime import datetime, timezone
from decimal import Decimal
from urllib.parse import urlencode
import hashlib
import io
import os
from backup import file_sha256
from inventory_load import CONCURRENT_USERS, run_load, seed_inventory
from user_administration_restore import verify_users
from login_source_restore import verify_login_source
from inventory_diagnostics_restore import verify_inventory_metrics
from restore_image import verify_image
from owned_process import install_termination_handler
from isolated_upgrade import migrate as migrate_isolated, require_isolated
from durable_inventory_restore import verify as verify_durable_inventory
from recovery_preflight import verify_backup
from runtime_images import POSTGRES_IMAGE, PROXY_IMAGE, immutable_image
from release_schema import capture as schema_contract
from stage_uute_baseline import verify_imported as verify_imported_baselines
import json
from pathlib import Path
import secrets
import select
import socket
import subprocess
import sys
import tempfile
import time
import uuid
import xml.etree.ElementTree as ET
import zipfile



def test_password_hash(password):
    """Generate Spring-compatible Argon2id for a disposable restore-only account."""
    salt = secrets.token_hex(8).encode('ascii')
    result = subprocess.check_output(['openssl', 'kdf', '-keylen', '32',
        '-kdfopt', 'pass:' + password, '-kdfopt', 'salt:' + salt.decode('ascii'),
        '-kdfopt', 'iter:2', '-kdfopt', 'lanes:1', '-kdfopt', 'memcost:16384', 'ARGON2ID'], text=True)
    digest = bytes.fromhex(result.replace(':', '').strip())
    if len(digest) != 32:
        raise RuntimeError('Restore test password hashing failed')
    b64 = lambda value: base64.b64encode(value).decode('ascii').rstrip('=')
    return '$argon2id$v=19$m=16384,t=2,p=1$' + b64(salt) + '$' + b64(digest)


def backup_hostname(directory):
    for line in (directory / 'configuration/.env.production').read_text().splitlines():
        if line.startswith('APP_HOSTNAME='):
            hostname = line.partition('=')[2].strip().strip('"\'')
            if hostname and all(ch.isalnum() or ch in '.-' for ch in hostname):
                return hostname
    raise RuntimeError('Backup has no valid APP_HOSTNAME')


def local_port():
    with socket.socket() as sock:
        sock.bind(('127.0.0.1', 0))
        return sock.getsockname()[1]


def workbook_rows(raw):
    if not zipfile.is_zipfile(io.BytesIO(raw)):
        raise RuntimeError('Restored XLSX export is not a workbook')
    with zipfile.ZipFile(io.BytesIO(raw)) as workbook:
        if workbook.testzip() is not None:
            raise RuntimeError('Restored XLSX archive has a corrupt member')
        names = set(workbook.namelist())
        if not {'xl/workbook.xml', 'xl/worksheets/sheet1.xml'} <= names:
            raise RuntimeError('Restored XLSX workbook is incomplete')
        sheet = ET.fromstring(workbook.read('xl/worksheets/sheet1.xml'))
        rows = sheet.findall('.//{http://schemas.openxmlformats.org/spreadsheetml/2006/main}row')
        return sum(int(row.attrib.get('r', '0')) > 5 for row in rows)


def reading_workbook(raw):
    namespace = '{http://schemas.openxmlformats.org/spreadsheetml/2006/main}'
    with zipfile.ZipFile(io.BytesIO(raw)) as workbook:
        if workbook.testzip() is not None:
            raise RuntimeError('Reading XLSX has a corrupt ZIP member')
        sheet = ET.fromstring(workbook.read('xl/worksheets/sheet1.xml'))
        rows = []
        for row in sheet.findall('.//' + namespace + 'row'):
            cells = {}
            for cell in row.findall(namespace + 'c'):
                if cell.find(namespace + 'f') is not None:
                    raise RuntimeError('Reading XLSX contains a formula')
                column = ''.join(ch for ch in cell.attrib['r'] if ch.isalpha())
                value = (''.join(cell.itertext()) if cell.attrib.get('t') == 'inlineStr'
                         else cell.findtext(namespace + 'v', ''))
                cells[column] = value
            if int(row.attrib['r']) > 1:
                rows.append(cells)
        return rows


def read_event(process, expected_name, timeout=10, allow_queued_job_hints=False):
    """Read fragmented/multiple SSE frames without TextIO/select buffering races."""
    deadline = time.monotonic() + timeout
    while True:
        if time.monotonic() >= deadline:
            raise RuntimeError('Restored event stream timed out')
        buffered = getattr(process, 'sse_buffer', b'')
        if b'\n\n' in buffered:
            frame, process.sse_buffer = buffered.split(b'\n\n', 1)
            name = None
            payload = []
            for line in frame.decode('utf-8').splitlines():
                if line.startswith('event:'):
                    name = line[6:].strip()
                elif line.startswith('data:'):
                    payload.append(line[5:].lstrip())
            if not payload:
                continue
            parsed = json.loads('\n'.join(payload))
            if name != expected_name:
                if allow_queued_job_hints and expected_name == 'access-revoked' and name == 'jobs-changed':
                    if (not isinstance(parsed, dict) or set(parsed) - {'type', 'scope', 'revision', 'jobId', 'resync'}
                            or parsed.get('type') != 'READING_EXPORT' or parsed.get('scope') != 'mine'
                            or not isinstance(parsed.get('resync'), bool)
                            or not str(parsed.get('revision', '')).isdigit()):
                        raise RuntimeError('Invalid queued restored job hint')
                    if parsed.get('jobId') is not None:
                        uuid.UUID(parsed['jobId'])
                    continue
                raise RuntimeError('Unexpected restored event type')
            return parsed
        remaining = deadline - time.monotonic()
        if remaining <= 0 or not select.select([process.stdout], [], [], remaining)[0]:
            raise RuntimeError('Restored event stream timed out')
        chunk = os.read(process.stdout.fileno(), 4096)
        if not chunk:
            raise RuntimeError('Restored event stream closed early')
        process.sse_buffer = buffered + chunk


def selected_probe_device(request, first, fixture):
    if fixture is None: return first
    if not fixture:
        fixture['id'] = str(uuid.UUID(first['id']))
        return first
    identity = str(uuid.UUID(fixture['id']))
    status, raw = request('/api/v1/devices/' + identity)
    device = json.loads(raw)
    if status != 200 or device.get('id') != identity:
        raise RuntimeError('Pinned restore probe device is no longer available')
    return device


def https_workflow(directory, name, network, username, password, xlsx_export=False,
                   selected_xlsx_export=False, load_accounts=None, load_dataset=None, metrics_admin=None, reading_config=None, history=False, jobs=False, events=False, search=False, users=False, login_source=False, sql=None, password_policy=False, inventory_metrics=False, durable_inventory=False, pinned_image=None, proxy_image=PROXY_IMAGE, postgres_image=POSTGRES_IMAGE, selected_fixture=None, restore_probe_source=False):
    proxy = name + '-proxy'
    volume = name + '-caddy'
    loopback_network = name + '-https'
    hostname = backup_hostname(directory)
    ca = directory / 'caddy-data/caddy/pki/authorities/local/root.crt'
    if not ca.is_file():
        raise RuntimeError('Backup is missing its Caddy root CA')
    port = local_port()
    volume_created = proxy_created = loopback_network_created = False
    event_processes = []
    try:
        # Docker does not publish host ports from an --internal bridge. Keep the
        # restored app/DB on that bridge and attach only this proxy to a second
        # disposable bridge whose HTTPS port binds to host loopback.
        subprocess.run(['docker', 'network', 'create', loopback_network], check=True, stdout=subprocess.DEVNULL)
        loopback_network_created = True
        subprocess.run(['docker', 'volume', 'create', volume], check=True, stdout=subprocess.DEVNULL)
        volume_created = True
        subprocess.run(['docker', 'create', '--pull=never', '--name', proxy, '--network', loopback_network,
                        '-p', f'127.0.0.1:{port}:443', '-e', 'APP_HOSTNAME=' + hostname,
                        '-v', volume + ':/data',
                        '-v', str(directory / 'configuration/deploy/Caddyfile') + ':/etc/caddy/Caddyfile:ro',
                        proxy_image], check=True, stdout=subprocess.DEVNULL)
        proxy_created = True
        subprocess.run(['docker', 'cp', str(directory / 'caddy-data') + '/.', proxy + ':/data'], check=True)
        subprocess.run(['docker', 'network', 'connect', network, proxy], check=True)
        subprocess.run(['docker', 'start', proxy], check=True, stdout=subprocess.DEVNULL)
        with tempfile.TemporaryDirectory(prefix='vzljot-https-', dir=directory) as temp:
            cookies = Path(temp) / 'cookies.txt'
            body = Path(temp) / 'body'
            os.chmod(temp, 0o700)

            def request(path, method='GET', payload=None, csrf=None, idempotency_key=None, cookie_file=None, headers=()):
                args = ['curl', '--silent', '--show-error', '--noproxy', '*', '--max-time', '20',
                        '--cacert', str(ca), '--connect-to', f'{hostname}:{port}:127.0.0.1:{port}',
                        '--cookie', str(cookie_file or cookies), '--cookie-jar', str(cookie_file or cookies),
                        '--output', str(body), '--write-out', '%{http_code}',
                        '--request', method]
                if csrf:
                    args += ['--header', 'X-XSRF-TOKEN: ' + csrf]
                for header in headers:
                    args += ['--header', header]
                if idempotency_key:
                    args += ['--header', 'Idempotency-Key: ' + idempotency_key]
                if payload is not None:
                    args += ['--header', 'Content-Type: application/json', '--data-binary', '@-']
                args += [f'https://{hostname}:{port}{path}']
                result = subprocess.run(args, input=json.dumps(payload) if payload is not None else None,
                                        text=True, capture_output=True, timeout=25)
                if result.returncode:
                    raise RuntimeError('Trusted HTTPS restore request failed: ' + result.stderr.strip()[:200])
                return int(result.stdout), body.read_bytes()

            def event_stream():
                process = subprocess.Popen(['curl', '--silent', '--show-error', '--no-buffer',
                    '--noproxy', '*', '--max-time', '75', '--cacert', str(ca),
                    '--connect-to', f'{hostname}:{port}:127.0.0.1:{port}',
                    '--cookie', str(cookies), f'https://{hostname}:{port}/api/v1/events?scope=mine'],
                    stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)
                event_processes.append(process)
                hint = read_event(process, 'jobs-changed')
                if hint.get('type') != 'READING_EXPORT' or hint.get('scope') != 'mine' or hint.get('resync') is not True:
                    raise RuntimeError('Restored initial session event did not request authoritative resync')
                return process, hint

            last_failure = 'no response'
            for _ in range(30):
                try:
                    status, raw = request('/actuator/health/readiness')
                    if status == 200 and json.loads(raw)['status'] == 'UP':
                        break
                    last_failure = 'HTTP ' + str(status)
                except (RuntimeError, ValueError, KeyError) as error:
                    last_failure = str(error)[:240]
                time.sleep(1)
            else:
                raise RuntimeError('Restored trusted HTTPS readiness failed: ' + last_failure)
            status, _ = request('/api/v1/devices?limit=1')
            if status != 401:
                raise RuntimeError('Restored anonymous inventory was not denied')
            if users:
                status, _ = request('/api/v1/administration/users')
                if status != 401:
                    raise RuntimeError('Restored anonymous account administration was not denied')
            if search:
                status, _ = request('/api/v1/search?q=413')
                if status != 401:
                    raise RuntimeError('Restored anonymous search was not denied')
            if history:
                status, _ = request('/api/v1/history')
                if status != 401:
                    raise RuntimeError('Restored anonymous history was not denied')
            if jobs:
                status, _ = request('/api/v1/jobs')
                if status != 401:
                    raise RuntimeError('Restored anonymous jobs were not denied')
            if events:
                status, _ = request('/api/v1/events')
                if status != 401:
                    raise RuntimeError('Restored anonymous events were not denied')
            if metrics_admin:
                status, _ = request('/actuator/metrics')
                if status != 401:
                    raise RuntimeError('Restored anonymous metrics were not denied')
            if durable_inventory:
                for path in ('/api/v1/inventory-export-jobs', '/api/v1/administration/operations/current',
                             '/api/v1/administration/operations/history', '/api/v1/administration/operations/alerts'):
                    status, _ = request(path)
                    if status != 401:
                        raise RuntimeError('Restored anonymous durable operations were not denied')
            if xlsx_export:
                status, _ = request('/api/v1/devices/export.xlsx')
                if status != 401:
                    raise RuntimeError('Restored anonymous XLSX export was not denied')
            status, raw = request('/api/v1/session')
            if status != 200 or json.loads(raw)['authenticated'] is not False:
                raise RuntimeError('Restored anonymous session was invalid')
            csrf = None
            for line in cookies.read_text().splitlines():
                fields = line.split('\t')
                if len(fields) == 7 and fields[5] == 'XSRF-TOKEN':
                    csrf = fields[6]
            if not csrf:
                raise RuntimeError('Restored HTTPS session did not issue CSRF cookie')
            status, raw = request('/api/v1/session/login', 'POST',
                                  {'username': username, 'password': password}, csrf)
            if status != 200 or json.loads(raw).get('username') != username or not json.loads(raw).get('authenticated'):
                raise RuntimeError('Restored test-account login failed')
            status, raw = request('/api/v1/devices?limit=1')
            if status != 200 or not json.loads(raw).get('items'):
                raise RuntimeError('Restored authenticated inventory failed')
            selected_device = selected_probe_device(request, json.loads(raw)['items'][0], selected_fixture)
            selected_id = selected_device['id']
            if search:
                status, raw = request('/api/v1/search?' + urlencode({'q': selected_device['vzljotDeviceId'], 'limit': 1}))
                result = json.loads(raw)
                if status != 200 or [g['kind'] for g in result['groups']] != ['ADDRESS', 'UUTE', 'DEVICE'] or any(len(g['items']) > 1 for g in result['groups']):
                    raise RuntimeError('Restored bounded grouped search failed')
                devices = result['groups'][2]['items']
                if len(devices) != 1 or devices[0]['id'] != selected_id or devices[0]['title'] != selected_device['name'] or not devices[0]['observedAt']:
                    raise RuntimeError('Restored search did not match authoritative device identity')
                status, raw = request('/api/v1/devices/' + selected_id)
                detail = json.loads(raw)
                if status != 200 or detail['id'] != devices[0]['id']:
                    raise RuntimeError('Restored canonical search device could not be opened')
                attachments = detail['currentAttachments']
                if attachments:
                    address_id = attachments[0]['addressId']
                    status, raw = request('/api/v1/search?' + urlencode({'q': address_id, 'limit': 1}))
                    addresses = json.loads(raw)['groups'][0]['items']
                    if status != 200 or len(addresses) != 1 or addresses[0]['id'] != address_id:
                        raise RuntimeError('Restored search address identity failed')
                    status, raw = request('/api/v1/addresses/' + address_id)
                    if status != 200 or json.loads(raw)['fullPath'] != addresses[0]['title']:
                        raise RuntimeError('Restored canonical address did not match search')
                status, _ = request('/api/v1/search?q=')
                if status != 422:
                    raise RuntimeError('Restored search did not reject blank input')
            if events:
                viewer_events, viewer_initial = event_stream()
                if viewer_initial.get('jobId') is not None:
                    raise RuntimeError('Restored own events exposed another user job')
            if jobs:
                status, raw = request('/api/v1/jobs?scope=mine')
                own = json.loads(raw)
                if status != 200 or own['items'] or own['activeCount'] != 0:
                    raise RuntimeError('Restored viewer own job scope failed')
                path = '/api/v1/jobs?scope=all&limit=1'
                status, raw = request(path)
                first = json.loads(raw)
                if status != 200 or not first['items'] or not first['items'][0]['deviceName']:
                    raise RuntimeError('Restored shared job metadata unavailable to viewer')
                if first.get('nextCursor'):
                    status, raw = request(path + '&cursor=' + first['nextCursor'])
                    second = json.loads(raw)
                    if status != 200 or not second['items'] or second['items'][0]['job']['id'] == first['items'][0]['job']['id']:
                        raise RuntimeError('Restored job keyset pagination failed')
                    status, _ = request('/api/v1/jobs?scope=mine&cursor=' + first['nextCursor'])
                    if status != 422:
                        raise RuntimeError('Restored job cursor was not bound to scope')
            if history:
                status, raw = request('/api/v1/history?entityType=SAVED_VIEW')
                if status != 200 or json.loads(raw)['items']:
                    raise RuntimeError('Restored history exposed another user\'s personal views')
                status, raw = request('/api/v1/saved-views', 'POST',
                    {'name': 'Restore-only history view', 'resourceType': 'DEVICES', 'configuration': {}}, csrf)
                if status != 201:
                    raise RuntimeError('Restored history test view could not be created')
                view = json.loads(raw)
                status, _ = request('/api/v1/saved-views/' + view['id'] + '?version=' + str(view['version']), 'DELETE', csrf=csrf)
                if status != 204:
                    raise RuntimeError('Restored history test view could not be deleted')
                path = '/api/v1/history?' + urlencode({'entityType': 'SAVED_VIEW', 'entityId': view['id'], 'limit': 1})
                status, raw = request(path)
                page = json.loads(raw)
                if status != 200 or len(page['items']) != 1 or not page.get('nextCursor'):
                    raise RuntimeError('Restored history first page failed')
                deleted = page['items'][0]
                if deleted['eventType'] != 'SAVED_VIEW_DELETED' or deleted['afterValues'] is not None or deleted['beforeValues']['name'] != view['name'] or deleted['precision'] != 'EXACT' or not deleted['occurredAt']:
                    raise RuntimeError('Restored history lost deleted-view values or exact precision')
                status, raw = request(path + '&cursor=' + page['nextCursor'])
                page = json.loads(raw)
                if status != 200 or len(page['items']) != 1 or page.get('nextCursor') is not None or page['items'][0]['eventType'] != 'SAVED_VIEW_CREATED' or page['items'][0]['afterValues']['name'] != view['name']:
                    raise RuntimeError('Restored history second page failed')
            if users:
                status, _ = request('/api/v1/administration/users')
                if status != 403:
                    raise RuntimeError('Restored viewer account administration was not denied')
            if metrics_admin:
                status, _ = request('/actuator/metrics')
                if status != 403:
                    raise RuntimeError('Restored viewer metrics were not denied')
            if durable_inventory:
                for path in ('/api/v1/administration/operations/current', '/api/v1/administration/operations/history',
                             '/api/v1/administration/operations/alerts', '/api/v1/inventory-export-jobs?scope=all'):
                    status, _ = request(path)
                    if status != 403:
                        raise RuntimeError('Restored viewer privileged operations were not denied')
            if xlsx_export:
                status, raw = request('/api/v1/devices/export.xlsx')
                if status != 200 or workbook_rows(raw) < 1:
                    raise RuntimeError('Restored authenticated XLSX export failed')
            if selected_xlsx_export:
                status, raw = request('/api/v1/devices/export.xlsx', 'POST',
                                      {'deviceIds': [selected_id]}, csrf)
                if status != 200 or workbook_rows(raw) != 1:
                    raise RuntimeError('Restored selected-device XLSX export failed')
            load_report = (run_load(hostname, port, ca, load_accounts, password, load_dataset, directory)
                           if load_accounts is not None else None)
            status, _ = request('/api/v1/session/logout', 'POST', csrf=csrf)
            if status != 204:
                raise RuntimeError('Restored logout failed')
            status, _ = request('/api/v1/devices?limit=1')
            if status != 401:
                raise RuntimeError('Restored session remained authorized after logout')
            if search:
                status, _ = request('/api/v1/search?q=413')
                if status != 401:
                    raise RuntimeError('Restored search remained authorized after logout')
            if history:
                status, _ = request('/api/v1/history')
                if status != 401:
                    raise RuntimeError('Restored history remained authorized after logout')
            if jobs:
                status, _ = request('/api/v1/jobs')
                if status != 401:
                    raise RuntimeError('Restored jobs remained authorized after logout')
            if events:
                if read_event(viewer_events, 'access-revoked', allow_queued_job_hints=True).get('code') != 'AUTHENTICATION_REQUIRED':
                    raise RuntimeError('Restored viewer event stream was not revoked after logout')
                viewer_events.wait(timeout=5)
                status, _ = request('/api/v1/events')
                if status != 401:
                    raise RuntimeError('Restored event reconnect remained authorized after logout')
            if xlsx_export:
                status, _ = request('/api/v1/devices/export.xlsx')
                if status != 401:
                    raise RuntimeError('Restored XLSX remained authorized after logout')
            if selected_xlsx_export:
                status, _ = request('/api/v1/devices/export.xlsx', 'POST',
                                    {'deviceIds': [selected_id]}, csrf)
                if status != 401:
                    raise RuntimeError('Restored selected XLSX remained authorized after logout')
            if metrics_admin:
                status, _ = request('/api/v1/session/login', 'POST',
                                      {'username': metrics_admin, 'password': password}, csrf)
                if status != 200:
                    raise RuntimeError('Restored metrics administrator login failed')
                status, raw = request('/actuator/metrics')
                if status != 200 or 'vzljot.pilot.refresh.snapshot.age' not in json.loads(raw).get('names', []):
                    raise RuntimeError('Restored pilot metric discovery failed')
                status, raw = request('/actuator/metrics/vzljot.pilot.refresh.snapshot.age')
                if status != 200 or json.loads(raw).get('name') != 'vzljot.pilot.refresh.snapshot.age':
                    raise RuntimeError('Restored pilot metric read failed')
                if inventory_metrics:
                    def restart_inventory():
                        subprocess.run(['docker', 'restart', name + '-app'], check=True, stdout=subprocess.DEVNULL)
                        for _ in range(60):
                            try:
                                status, raw = request('/actuator/health/readiness')
                                if status == 200 and json.loads(raw).get('status') == 'UP':
                                    return
                            except (OSError, subprocess.SubprocessError):
                                pass
                            time.sleep(1)
                        raise RuntimeError('Restored inventory diagnostics restart failed readiness')
                    verify_inventory_metrics(request, sql, restart_inventory)
                if durable_inventory:
                    def restart_worker(enabled):
                        require_isolated(name, network, app=True, volume=True, image_id=pinned_image, postgres_image=postgres_image)
                        properties = directory / 'restore-worker.properties'
                        properties.write_text('app.exports.worker-enabled=' + ('true' if enabled else 'false') +
                            '\napp.operations.sample-delay-ms=1000\napp.operations.alert-poll-delay-ms=1000\napp.operations.alert-destination=SIMULATED\n')
                        # docker cp replaces ownership; this secret-free fixture must remain
                        # readable by UID 10001 under the wrapper's restrictive 0077 umask.
                        properties.chmod(0o644)
                        subprocess.run(['docker', 'cp', str(properties), name + '-app:/app/artifacts/restore-worker.properties'], check=True, timeout=30)
                        subprocess.run(['docker', 'restart', name + '-app'], check=True, timeout=60, stdout=subprocess.DEVNULL)
                        for _ in range(90):
                            try:
                                status, raw = request('/actuator/health/readiness')
                                if status == 200 and json.loads(raw).get('status') == 'UP': return
                            except (RuntimeError, ValueError):
                                pass
                            time.sleep(1)
                        raise RuntimeError('Restored durable worker restart failed readiness')

                    def restore_pair():
                        require_isolated(name, network, app=True, volume=True, image_id=pinned_image, postgres_image=postgres_image)
                        subprocess.run(['docker', 'stop', '--time', '30', name + '-app'], check=True, timeout=45, stdout=subprocess.DEVNULL)
                        tables = {'inventory_export_job': 'id', 'inventory_export_artifact': 'id',
                                  'operational_telemetry': 'sampled_at', 'operational_incident': 'code',
                                  'operational_alert': 'id', 'operational_alert_simulated_receipt': 'alert_id'}
                        def state_hashes():
                            return {table: hashlib.sha256(sql("SELECT coalesce(jsonb_agg(to_jsonb(t) ORDER BY " + key + "),'[]'::jsonb)::text FROM " + table + " t").encode()).hexdigest() for table, key in tables.items()}
                        before = state_hashes()
                        # Each image phase needs its own pair; never overwrite an earlier dump.
                        pair = Path(tempfile.mkdtemp(prefix='v16-recovery-pair-', dir=directory))
                        with (pair / 'postgres.dump').open('wb') as output:
                            subprocess.run(['docker', 'exec', name, 'pg_dump', '-U', 'postgres', '-d', 'vzljot_operations', '-Fc'],
                                           check=True, timeout=120, stdout=output)
                        subprocess.run(['docker', 'cp', name + '-app:/app/artifacts', str(pair / 'artifacts')], check=True, timeout=120)
                        require_isolated(name, network, app=True, volume=True, image_id=pinned_image, postgres_image=postgres_image)
                        # Erase only this guarded exercise's private artifact volume before restoring the pair.
                        subprocess.run(['docker', 'run', '--pull=never', '--rm', '--network', 'none', '--user', '0',
                            '-v', name + '-artifacts:/data', '--entrypoint', 'sh', pinned_image,
                            '-c', 'find /data -mindepth 1 -delete'], check=True, timeout=60, stdout=subprocess.DEVNULL)
                        with (pair / 'postgres.dump').open('rb') as dump:
                            subprocess.run(['docker', 'exec', '-i', name, 'pg_restore', '-U', 'postgres', '-d',
                                'vzljot_operations', '--clean', '--if-exists', '--no-owner', '--no-acl', '--exit-on-error'],
                                check=True, timeout=120, stdin=dump, stdout=subprocess.DEVNULL)
                        sql((Path(__file__).resolve().parents[2] / 'deploy/sql/postgres-roles.sql').read_text())
                        subprocess.run(['docker', 'cp', str(pair / 'artifacts') + '/.', name + '-app:/app/artifacts'], check=True, timeout=120)
                        subprocess.run(['docker', 'run', '--pull=never', '--rm', '--network', 'none', '--user', '0',
                            '-v', name + '-artifacts:/data', '--entrypoint', 'sh', pinned_image,
                            '-c', 'chown -R 10001 /data'], check=True, timeout=60, stdout=subprocess.DEVNULL)
                        if state_hashes() != before:
                            raise RuntimeError('Restored V16 durable database state differs from recovery pair')
                        sql('UPDATE change_event SET event_type=event_type WHERE false', 'vzljot_runtime', success=False)
                        sql('CREATE TABLE public.forbidden_v16_restore(id integer)', 'vzljot_runtime', success=False)
                        restart_worker(False)
                    durable_result = verify_durable_inventory(request, sql, csrf, selected_id, restart_worker, restore_pair,
                                                             restore_live_change=restore_probe_source)
                    (directory / 'durable-inventory-verification.json').write_text(json.dumps(durable_result, indent=2) + '\n')
                if events:
                    admin_events, admin_initial = event_stream()
                if reading_config:
                    device_id = reading_config['deviceId']
                    status, raw = request('/api/v1/devices/' + device_id + '/reading-channels')
                    if status != 200:
                        raise RuntimeError('Restored reading channels unavailable')
                    metadata = json.loads(raw)
                    parameters = {'start': metadata['availableStart'], 'end': metadata['availableEnd'],
                                  'channels': ['t1', 't2'], 'resolution': 'RAW_HOURLY', 'format': 'XLSX'}
                    export_path = '/api/v1/devices/' + device_id + '/reading-exports'
                    status, raw = request(export_path, 'POST', parameters, csrf, 'restore-reading-xlsx')
                    if status != 202:
                        raise RuntimeError('Restored reading XLSX job creation failed')
                    job = json.loads(raw)
                    for _ in range(60):
                        status, raw = request('/api/v1/jobs/' + job['id'])
                        if status != 200:
                            raise RuntimeError('Restored reading XLSX job lookup failed')
                        job = json.loads(raw)
                        if job['state'] == 'SUCCEEDED':
                            break
                        if job['state'] in ('FAILED', 'CANCELLED'):
                            raise RuntimeError('Restored reading XLSX job did not succeed')
                        time.sleep(1)
                    else:
                        raise RuntimeError('Restored reading XLSX job timed out')
                    if jobs:
                        status, raw = request('/api/v1/jobs?scope=mine&state=SUCCEEDED')
                        own = json.loads(raw)
                        if status != 200 or len(own['items']) != 1 or own['items'][0]['job']['id'] != job['id'] or own['items'][0]['job']['artifact']['sha256'] != job['artifact']['sha256'] or own['activeCount'] != 0:
                            raise RuntimeError('Restored completed reading job list did not match authoritative state')
                    if events:
                        hint = read_event(admin_events, 'jobs-changed')
                        if hint.get('jobId') != job['id'] or hint.get('resync') is not False or int(hint['revision']) <= int(admin_initial['revision']):
                            raise RuntimeError('Restored committed job event did not match authoritative exported job')
                        if set(hint) - {'type', 'scope', 'revision', 'jobId', 'resync'}:
                            raise RuntimeError('Restored event included unreviewed resource payloads')
                    status, raw = request('/api/v1/artifacts/' + job['artifact']['id'] + '/download')
                    if status != 200 or hashlib.sha256(raw).hexdigest() != job['artifact']['sha256']:
                        raise RuntimeError('Restored reading XLSX download hash failed')
                    actual = reading_workbook(raw)
                    query = {key: parameters[key] for key in ('start', 'end', 'resolution')}
                    query.update(channels='t1,t2', limit=500)
                    status, raw = request('/api/v1/devices/' + device_id + '/readings?' + urlencode(query))
                    expected = json.loads(raw, parse_float=Decimal)
                    if status != 200 or expected.get('nextCursor') or len(actual) != len(expected['items']):
                        raise RuntimeError('Restored reading XLSX row reconciliation failed')
                    for row, source in zip(actual, expected['items']):
                        if row['A'] != source['timestamp'] or row['E'] != 'VZLJOT':
                            raise RuntimeError('Restored reading XLSX provenance mismatch')
                        for channel, column, quality in [('t1', 'I', 'J'), ('t2', 'K', 'L')]:
                            value = source['values'][channel]
                            if row[quality] != value['quality'] or (row.get(column, '') != '' if value.get('value') is None
                                    else Decimal(row[column]) != Decimal(str(value['value']))):
                                raise RuntimeError('Restored reading XLSX value/quality mismatch')
                if users:
                    verify_users(request, csrf, password, temp, password_policy)
                status, _ = request('/api/v1/session/logout', 'POST', csrf=csrf)
                if status != 204:
                    raise RuntimeError('Restored metrics administrator logout failed')
                if users:
                    status, _ = request('/api/v1/administration/users')
                    if status != 401:
                        raise RuntimeError('Restored account administration remained authorized after logout')
                status, _ = request('/actuator/metrics')
                if status != 401:
                    raise RuntimeError('Restored metrics remained authorized after logout')
                if inventory_metrics:
                    status, _ = request('/actuator/metrics/vzljot.inventory.attempts')
                    if status != 401:
                        raise RuntimeError('Restored inventory metrics remained authorized after logout')
                if durable_inventory:
                    status, _ = request('/api/v1/administration/operations/current')
                    if status != 401:
                        raise RuntimeError('Restored durable operations remained authorized after logout')
                if events:
                    if read_event(admin_events, 'access-revoked', allow_queued_job_hints=True).get('code') != 'AUTHENTICATION_REQUIRED':
                        raise RuntimeError('Restored administrator event stream was not revoked')
                    admin_events.wait(timeout=5)
                if reading_config:
                    status, _ = request('/api/v1/artifacts/' + job['artifact']['id'] + '/download')
                    if status != 401:
                        raise RuntimeError('Restored reading XLSX download remained authorized after logout')
            if login_source:
                def restart():
                    subprocess.run(['docker', 'restart', name + '-app'], check=True, stdout=subprocess.DEVNULL)
                    for _ in range(60):
                        try:
                            status, raw = request('/actuator/health/readiness')
                            if status == 200 and json.loads(raw).get('status') == 'UP':
                                return
                        except (RuntimeError, ValueError):
                            pass
                        time.sleep(1)
                    raise RuntimeError('Restored authentication restart failed readiness')
                verify_login_source(request, sql, restart, csrf, username, password)
        workflow = 'PASS; CA-validated HTTPS, login, protected inventory'
        if login_source:
            workflow += ', source throttling with spoofed-header denial, restart persistence and expiry'
        if search:
            workflow += ', grouped inventory search with canonical device/address identity'
        if history:
            workflow += ', owner-scoped history with before/after and keyset pages'
        if jobs:
            workflow += ', own/shared export jobs with keyset pages and logout denial'
        if events:
            workflow += ', session-scoped SSE with committed job hints, refetch and logout closure'
        if users:
            workflow += ', account creation/rotation/roles/reset/revocation/disable and bounded administrator audit'
        if password_policy:
            workflow += ', offline compromised-password denial in creation/reset/rotation with preserved proof/account/session state'
        if metrics_admin:
            workflow += ', administrator metrics with viewer denial'
        if inventory_metrics:
            workflow += ', durable inventory aggregates, restart persistence, paused/altered/missing audit control, epoch/fingerprint fencing and monitor/collector parity'
        if durable_inventory:
            workflow += ', V16 frozen inventory queue/retry/workbook, operational history/simulated delivery, restart and database/artifact recovery'
        if reading_config:
            workflow += ', durable reading XLSX with API value/quality reconciliation'
        if xlsx_export:
            workflow += ', XLSX'
        if selected_xlsx_export:
            workflow += ', selected XLSX'
        return workflow + ' and logout', load_report
    finally:
        for process in event_processes:
            if process.poll() is None:
                process.terminate()
                try:
                    process.wait(timeout=5)
                except subprocess.TimeoutExpired:
                    process.kill(); process.wait(timeout=5)
            if process.stdout:
                process.stdout.close()
        if proxy_created:
            subprocess.run(['docker', 'rm', '-f', proxy], check=True, stdout=subprocess.DEVNULL)
        if volume_created:
            subprocess.run(['docker', 'volume', 'rm', volume], check=True, stdout=subprocess.DEVNULL)
        if loopback_network_created:
            subprocess.run(['docker', 'network', 'rm', loopback_network], check=True, stdout=subprocess.DEVNULL)


def main():
    install_termination_handler()
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('backup', type=Path, help='Extracted directory containing manifest.json')
    parser.add_argument('--app-image', help='Also boot this saved release image on an internal Docker network')
    parser.add_argument('--postgres-image', default=POSTGRES_IMAGE, help='Pinned digest or verified bundle-loaded image ID')
    parser.add_argument('--proxy-image', default=PROXY_IMAGE, help='Pinned digest or verified bundle-loaded image ID')
    parser.add_argument('--image-archive', type=Path, help='Saved image for config-digest verification across Docker storage backends')
    parser.add_argument('--candidate-release', type=Path,
                        help='Explicitly validate an upgrade using a retained source/evidence/image release; not exact-image recovery')
    parser.add_argument('--rollback-release', type=Path,
                        help='Exercise the saved backup image as fallback against the upgraded isolated database')
    parser.add_argument('--https-workflow', action='store_true',
                        help='Exercise restored Caddy CA, login and protected inventory over isolated HTTPS')
    parser.add_argument('--xlsx-export', action='store_true',
                        help='Also verify authenticated device XLSX export in the HTTPS workflow')
    parser.add_argument('--selected-xlsx-export', action='store_true',
                        help='Also verify a one-device selected XLSX through authenticated HTTPS')
    parser.add_argument('--reading-xlsx', action='store_true', help='Create and reconcile a durable pilot reading workbook in the isolated restore')
    parser.add_argument('--history', action='store_true', help='Verify owner-scoped timeline and before/after pagination through trusted HTTPS')
    parser.add_argument('--jobs', action='store_true', help='Verify own/shared reading export jobs, keyset pages and authoritative completed state')
    parser.add_argument('--users', action='store_true', help='Verify administrator account lifecycle and session revocation in the disposable HTTPS restore')
    parser.add_argument('--login-source', action='store_true', help='Verify source login limits, proxy header sanitization and persistence across an isolated app restart')
    parser.add_argument('--password-policy', action='store_true', help='Verify offline password rejection in the isolated account lifecycle')
    parser.add_argument('--search', action='store_true', help='Verify bounded grouped search and canonical local inventory details through trusted HTTPS')
    parser.add_argument('--events', action='store_true', help='Verify session-scoped SSE, committed job hints and logout closure through trusted HTTPS')
    parser.add_argument('--metrics', action='store_true', help='Verify administrator metric access and viewer denial')
    parser.add_argument('--inventory-metrics', action='store_true', help='Verify inventory aggregates, audited activation and durable counters across isolated restarts')
    parser.add_argument('--durable-inventory', action='store_true', help='Verify V16 inventory exports, monitoring, restart and a second database/artifact restore')
    parser.add_argument('--inventory-load', action='store_true',
                        help='Seed 4,492 devices in the disposable restore and measure 25 users')
    args = parser.parse_args()
    if not sys.platform.startswith('linux'):
        raise ValueError('Real recovery material and runtime images must remain on Linux')
    immutable_image(args.postgres_image)
    immutable_image(args.proxy_image)
    if args.candidate_release and not args.app_image:
        parser.error('--candidate-release requires --app-image')
    if args.rollback_release and (not args.candidate_release or not args.https_workflow
                                 or not args.metrics or not args.durable_inventory or args.inventory_load):
        parser.error('--rollback-release requires candidate, HTTPS, metrics and durable inventory; load must be separate')
    if args.durable_inventory and not args.metrics:
        parser.error('--durable-inventory requires --metrics')
    if args.https_workflow and not args.app_image:
        parser.error('--https-workflow requires --app-image')
    if args.xlsx_export and not args.https_workflow:
        parser.error('--xlsx-export requires --https-workflow')
    if args.selected_xlsx_export and not args.xlsx_export:
        parser.error('--selected-xlsx-export requires --xlsx-export')
    if args.reading_xlsx and not args.metrics:
        parser.error('--reading-xlsx requires --metrics')
    if args.users and not args.metrics:
        parser.error('--users requires --metrics')
    if args.login_source and not args.https_workflow:
        parser.error('--login-source requires --https-workflow')
    if args.password_policy and not args.users:
        parser.error('--password-policy requires --users')
    if args.metrics and not args.https_workflow:
        parser.error('--metrics requires --https-workflow')
    if args.inventory_metrics and not args.metrics:
        parser.error('--inventory-metrics requires --metrics')
    if args.history and not args.https_workflow:
        parser.error('--history requires --https-workflow')
    if args.jobs and not args.reading_xlsx:
        parser.error('--jobs requires --reading-xlsx')
    if args.search and not args.https_workflow:
        parser.error('--search requires --https-workflow')
    if args.events and not args.jobs:
        parser.error('--events requires --jobs')
    if args.inventory_load and not args.https_workflow:
        parser.error('--inventory-load requires --https-workflow')
    started = time.monotonic()
    started_at = datetime.now(timezone.utc)
    directory = args.backup.absolute()
    recovery_preflight = verify_backup(directory, require_https=args.https_workflow)
    manifest = json.loads((directory / 'manifest.json').read_text())
    image_validation = verify_image(args.app_image, manifest['image'], args.image_archive,
                                   args.candidate_release) if args.app_image else None
    name = 'vzljot-restore-' + secrets.token_hex(6)
    app_name = name + '-app'
    network = name + '-net'
    volume = name + '-artifacts'
    app_created = network_created = volume_created = False
    migration_validation = None
    rollback_validation = None
    schema_before = schema_after = None
    rollback_selection = {} if args.rollback_release else None
    def sql(statement, user='postgres', success=True):
        result = subprocess.run(['docker', 'exec', '-i', name, 'psql', '-X', '-v', 'ON_ERROR_STOP=1',
                                 '-U', user, '-d', 'vzljot_operations', '-At'], input=statement, text=True,
                                stdout=subprocess.PIPE, stderr=subprocess.PIPE, timeout=15)
        if (result.returncode == 0) != success:
            raise RuntimeError('Restore/permission SQL check failed: ' + result.stderr)
        return result.stdout.strip()
    try:
        if args.app_image:
            subprocess.run(['docker', 'network', 'create', '--internal', network], check=True, stdout=subprocess.DEVNULL)
            network_created = True
        subprocess.run(['docker', 'run', '--pull=never', '-d', '--name', name, '--network', network if args.app_image else 'none',
                        '-e', 'POSTGRES_HOST_AUTH_METHOD=trust', '-e', 'POSTGRES_DB=vzljot_operations',
                        args.postgres_image], check=True, stdout=subprocess.DEVNULL)
        for _ in range(120):
            if subprocess.run(['docker', 'exec', name, 'pg_isready', '-h', '127.0.0.1', '-U', 'postgres'],
                              stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL).returncode == 0:
                break
            time.sleep(.5)
        else:
            raise RuntimeError('Restore database did not become ready')
        with (directory / 'postgres.dump').open('rb') as dump:
            subprocess.run(['docker', 'exec', '-i', name, 'pg_restore', '-U', 'postgres', '-d',
                            'vzljot_operations', '--no-owner', '--no-acl', '--exit-on-error'], stdin=dump, check=True)
        root = Path(__file__).resolve().parents[2]
        sql((root / 'deploy/sql/postgres-roles.sql').read_text())
        counts = {}
        for table in sql("SELECT tablename FROM pg_tables WHERE schemaname='public' ORDER BY tablename").splitlines():
            quoted = '"' + table.replace('"', '""') + '"'
            counts[table] = int(sql('SELECT count(*) FROM public.' + quoted))
        baseline_preservation=verify_imported_baselines(directory/'configuration',sql)
        # Check all non-expired artifacts against the database, not just the archive manifest.
        artifacts = sql("SELECT relative_path || '|' || sha256 || '|' || size_bytes FROM artifact WHERE expired_at IS NULL")
        verified = 0
        for row in artifacts.splitlines():
            relative, expected, size = row.split('|')
            path = (directory / 'artifacts' / relative).resolve()
            if not path.is_relative_to(directory / 'artifacts'):
                raise RuntimeError('Artifact escapes backup')
            actual = file_sha256(path)
            if actual != expected or path.stat().st_size != int(size):
                raise RuntimeError('Restored artifact differs from database metadata')
            verified += 1
        # Prove effective privileges, including default grants for future migrations.
        sql('CREATE TABLE public.permission_probe (id integer);', 'vzljot_migrator')
        sql('INSERT INTO public.permission_probe VALUES (1); UPDATE public.permission_probe SET id=2; '
            'SELECT * FROM public.permission_probe; DELETE FROM public.permission_probe;', 'vzljot_runtime')
        for forbidden in ('CREATE TABLE public.forbidden(id integer)', 'DROP TABLE public.permission_probe',
                          'TRUNCATE public.permission_probe', 'DELETE FROM public.flyway_schema_history',
                          'UPDATE public.change_event SET event_type=event_type WHERE false',
                          'DELETE FROM public.change_event WHERE false', 'TRUNCATE public.change_event',
                          'ALTER TABLE public.change_event DISABLE TRIGGER ALL',
                          'CREATE ROLE forbidden', 'SET ROLE vzljot_migrator',
                          'CREATE TEMP TABLE forbidden(id integer)'):
            sql(forbidden, 'vzljot_runtime', success=False)
        sql('DROP TABLE public.permission_probe', 'vzljot_migrator')
        schema_before = schema_contract(sql)
        if args.candidate_release:
            migration_validation = migrate_isolated(name, network, image_validation['loadedImageId'], sql,
                (root / 'deploy/sql/postgres-roles.sql').read_text(), postgres_image=args.postgres_image)
        if args.durable_inventory:
            version = migration_validation['afterVersion'] if migration_validation else int(sql("SELECT max(version::integer) FROM flyway_schema_history WHERE version~'^[0-9]+$'"))
            if version < 16:
                raise RuntimeError('Durable inventory exercise requires V16 schema')
        app_health = 'NOT_REQUESTED'
        https_health = 'NOT_REQUESTED'
        load_report = None
        test_username = test_password = metrics_admin = None
        load_accounts = load_dataset = reading_config = None
        if args.https_workflow:
            test_username = 'restore_probe_' + secrets.token_hex(8)
            test_password = secrets.token_urlsafe(24)
            user_id = str(uuid.uuid4())
            password_hash = test_password_hash(test_password)
            sql("INSERT INTO app_user(id,username,display_name,password_hash,enabled,force_password_change,"
                "password_changed_at,created_at,updated_at) VALUES ('" + user_id + "','" + test_username +
                "','Restore test account','" + password_hash + "',true,false,now(),now(),now()); "
                "INSERT INTO user_role(user_id,role_code,granted_at) VALUES ('" + user_id + "','VIEWER',now());")
            if args.metrics:
                metrics_admin = 'restore_metrics_' + secrets.token_hex(8)
                admin_id = str(uuid.uuid4())
                sql("INSERT INTO app_user(id,username,display_name,password_hash,enabled,force_password_change,"
                    "password_changed_at,created_at,updated_at) VALUES ('" + admin_id + "','" + metrics_admin +
                    "','Restore metrics account','" + password_hash + "',true,false,now(),now(),now()); "
                    "INSERT INTO user_role(user_id,role_code,granted_at) VALUES ('" + admin_id + "','ADMINISTRATOR',now());")
            if args.inventory_load:
                load_dataset = seed_inventory(sql)
                load_accounts = ['restore_load_' + secrets.token_hex(6) + '_' + str(i)
                                 for i in range(CONCURRENT_USERS)]
                values = ','.join("('" + str(uuid.uuid4()) + "','" + username +
                                  "','Restore load account','" + password_hash +
                                  "',true,false,now(),now(),now())" for username in load_accounts)
                sql("WITH users AS (INSERT INTO app_user(id,username,display_name,password_hash,enabled,"
                    "force_password_change,password_changed_at,created_at,updated_at) VALUES " + values +
                    " RETURNING id) INSERT INTO user_role(user_id,role_code,granted_at) "
                    "SELECT id,'VIEWER',now() FROM users")
        if args.reading_xlsx:
            reading_config = json.loads(sql("""
                SELECT json_build_object('deviceId', d.id, 'externalId', d.external_device_id,
                    'start', s.period_start, 'end', s.period_end)
                FROM vz_device_ref d JOIN vzljot_installation i ON i.id=d.installation_id
                JOIN pilot_snapshot s ON s.version=i.recognized_mapping_version
                WHERE d.active AND d.installation_id='25dddb59-781d-48c4-9c2d-8f090b5b5df1'
                ORDER BY d.external_device_id LIMIT 1
                """))
        pilot_arguments = (['-e', 'VZLJOT_PILOT_ENABLED=true', '-e', 'VZLJOT_PILOT_AUTO_REFRESH_ENABLED=false',
                            '-e', 'VZLJOT_PILOT_DEVICE_IDS=' + str(reading_config['externalId']),
                            '-e', 'VZLJOT_PILOT_START=' + reading_config['start'],
                            '-e', 'VZLJOT_PILOT_END=' + reading_config['end']]
                           if reading_config else ['-e', 'VZLJOT_PILOT_ENABLED=false'])
        if args.app_image:
            # Revalidate immediately before boot: mutable tags/evidence cannot replace the checked image.
            if verify_image(args.app_image, manifest['image'], args.image_archive, args.candidate_release) != image_validation:
                raise RuntimeError('Release image changed during restore')
            subprocess.run(['docker', 'volume', 'create', volume], check=True, stdout=subprocess.DEVNULL)
            volume_created = True
            worker_arguments = []
            if args.durable_inventory:
                worker_arguments = ['-e', 'SPRING_CONFIG_ADDITIONAL_LOCATION=file:/app/artifacts/restore-worker.properties']
                (directory / 'restore-worker.properties').write_text('app.exports.worker-enabled=true\napp.operations.sample-delay-ms=1000\napp.operations.alert-poll-delay-ms=1000\napp.operations.alert-destination=SIMULATED\n')
            pinned_image = image_validation['loadedImageId']
            subprocess.run(['docker', 'create', '--pull=never', '--name', app_name, '--network', network,
                            '--network-alias', 'app',
                            '-v', volume + ':/app/artifacts',
                            '-e', 'SPRING_PROFILES_ACTIVE=production',
                            '-e', 'POSTGRES_URL=jdbc:postgresql://' + name + ':5432/vzljot_operations',
                            '-e', 'POSTGRES_USER=vzljot_runtime', '-e', 'POSTGRES_PASSWORD=isolated-trust-only',
                            '-e', 'BOOTSTRAP_ADMIN_ENABLED=false', '-e', 'VZLJOT_SQL_ENABLED=false',
                            '-e', 'VZLJOT_INVENTORY_ENABLED=false',
                            '-e', 'ARTIFACT_DIRECTORY=/app/artifacts',
                            *worker_arguments, *pilot_arguments, pinned_image], check=True, stdout=subprocess.DEVNULL)
            app_created = True
            subprocess.run(['docker', 'cp', str(directory / 'artifacts') + '/.', app_name + ':/app/artifacts'], check=True)
            if args.durable_inventory:
                subprocess.run(['docker', 'cp', str(directory / 'restore-worker.properties'), app_name + ':/app/artifacts/restore-worker.properties'], check=True)
            subprocess.run(['docker', 'run', '--pull=never', '--rm', '--network', 'none', '--user', '0',
                            '-v', volume + ':/data', '--entrypoint', 'sh', pinned_image,
                            '-c', 'chown -R 10001 /data'], check=True)
            subprocess.run(['docker', 'start', app_name], check=True, stdout=subprocess.DEVNULL)
            for _ in range(180):
                ready = subprocess.run(['docker', 'exec', app_name, 'wget', '-qO-',
                                        'http://127.0.0.1:8080/actuator/health/readiness'], capture_output=True, text=True)
                if ready.returncode == 0 and json.loads(ready.stdout).get('status') == 'UP':
                    break
                time.sleep(1)
            else:
                raise RuntimeError('Restored application failed readiness check')
            session = subprocess.check_output(['docker', 'exec', app_name, 'wget', '-qO-',
                                               'http://127.0.0.1:8080/api/v1/session'], text=True)
            if json.loads(session).get('authenticated') is not False:
                raise RuntimeError('Unexpected restored session response')
            app_health = 'UP; anonymous session endpoint passed; external connections disabled'
            if args.https_workflow:
                https_health, load_report = https_workflow(directory, name, network, test_username,
                    test_password, args.xlsx_export, args.selected_xlsx_export, load_accounts, load_dataset, metrics_admin, reading_config, args.history, args.jobs, args.events, args.search, args.users, args.login_source, sql, args.password_policy, args.inventory_metrics, args.durable_inventory, pinned_image, args.proxy_image, args.postgres_image, selected_fixture=rollback_selection, restore_probe_source=bool(args.rollback_release))
            if args.rollback_release:
                from release_rollback import run_round_trip
                def rollback_workflow(image, active):
                    https_workflow(directory, name, network, test_username, test_password,
                        xlsx_export=active, selected_xlsx_export=active, metrics_admin=metrics_admin,
                        sql=sql, durable_inventory=active, pinned_image=image,
                        proxy_image=args.proxy_image, postgres_image=args.postgres_image,
                        selected_fixture=rollback_selection, restore_probe_source=True)
                    return json.loads((directory / 'durable-inventory-verification.json').read_text()) if active else None
                rollback_validation = run_round_trip(root, directory, args.candidate_release,
                    args.rollback_release, name, network, sql, (test_username, metrics_admin),
                    rollback_workflow, args.postgres_image, manifest['image'])
        report = {'result': 'FAIL' if load_report and load_report['result'] != 'PASS' else 'PASS',
                  'tables': counts, 'verified_artifacts': verified,
                  'role_boundary_checks': 'PASS', 'application': app_health,
                  'trusted_https_workflow': https_health,
                  'inventory_load': load_report,
                  'restore_elapsed_seconds': round(time.monotonic() - started, 2),
                  'backup_age_at_start_seconds': round(started_at.timestamp() -
                      (directory / 'postgres.dump').stat().st_mtime, 2),
                  'production_modified': False}
        report['image_validation'] = image_validation
        report['recovery_preflight'] = recovery_preflight
        report['baseline_preservation'] = baseline_preservation
        report['migration_validation'] = migration_validation
        schema_after = schema_contract(sql)
        report['migration_history_before'] = schema_before
        report['migration_history_after'] = schema_after
        report['release_rollback'] = rollback_validation
        report['restore_checks'] = {'trustedHttps': args.https_workflow, 'administratorMetrics': args.metrics,
            'durableInventory': args.durable_inventory, 'candidateUpgrade': bool(args.candidate_release),
            'applicationRollback': bool(args.rollback_release)}
        if args.durable_inventory:
            report['durable_inventory'] = json.loads((directory / 'durable-inventory-verification.json').read_text())
    finally:
        cleanup = []
        if app_created:
            cleanup.append(['docker', 'rm', '-f', app_name])
        cleanup.append(['docker', 'rm', '-f', '-v', name])
        if volume_created:
            cleanup.append(['docker', 'volume', 'rm', volume])
        if network_created:
            cleanup.append(['docker', 'network', 'rm', network])
        failures = [command[-1] for command in cleanup
                    if subprocess.run(command, stdout=subprocess.DEVNULL, timeout=30).returncode]
        if failures:
            raise RuntimeError('Could not clean disposable resources: ' + ', '.join(failures))
    # Success evidence is published only after every disposable resource is removed.
    report['resources_removed'] = True
    (directory / 'restore-verification.json').write_text(json.dumps(report, indent=2) + '\n')
    print(json.dumps(report, indent=2))



if __name__ == '__main__':
    main()
