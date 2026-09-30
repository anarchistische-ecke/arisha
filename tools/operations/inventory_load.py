"""Disposable inventory load exercise for an isolated encrypted restore."""
from concurrent.futures import ThreadPoolExecutor
import hashlib
import json
import math
from pathlib import Path
import subprocess
import tempfile
import threading
import time
import uuid

TARGET_DEVICES = 4492  # Twice the 2,246 devices in the 29 September source capture.
SYNTHETIC_NODES = 772  # Twice the 386 nodes in the same capture.
CONCURRENT_USERS = 25
REQUESTS_PER_ROUTE_PER_USER = 10


def synthetic_id(kind, number):
    return str(uuid.UUID(hashlib.md5(f'load-{kind}-{number}'.encode()).hexdigest()))


def seed_inventory(sql):
    existing = int(sql('SELECT count(*) FROM vz_device_ref WHERE active'))
    if not 0 < existing < TARGET_DEVICES:
        raise RuntimeError('Restore device count cannot support the fixed load fixture')
    count = TARGET_DEVICES - existing
    installation = str(uuid.uuid4())
    code = 'RESTORE-LOAD-' + uuid.uuid4().hex[:12]
    sql(f"""
        INSERT INTO vzljot_installation(
            id, installation_code, product_version, database_product, database_version,
            schema_fingerprint, recognized_mapping_version, last_capability_discovery_at,
            last_successful_connection_at, read_enabled, write_enabled,
            write_disabled_reason, created_at, updated_at)
        VALUES ('{installation}', '{code}', 'synthetic', 'Microsoft SQL Server',
            'isolated-restore', repeat('a',64), 'load-fixture', now(), now(),
            false, false, 'Disposable performance fixture', now(), now());
        INSERT INTO vz_address_ref(id, installation_id, external_address_id,
            name, canonical_full_path, source_hash, source_updated_at,
            observed_at, active, last_seen_at)
        SELECT md5('load-address-' || i)::uuid, '{installation}', 2000000+i,
            'Load address ' || i, 'Load city / address ' || i, repeat('b',64),
            now(), now(), true, now()
        FROM generate_series(1,{SYNTHETIC_NODES}) AS i;
        INSERT INTO vz_node_ref(id, installation_id, external_node_id, address_id,
            name, node_type, source_hash, source_updated_at, observed_at, active, last_seen_at)
        SELECT md5('load-node-' || i)::uuid, '{installation}', 2100000+i,
            md5('load-address-' || i)::uuid, 'Load node ' || i, 'SYNTHETIC',
            repeat('c',64), now(), now(), true, now()
        FROM generate_series(1,{SYNTHETIC_NODES}) AS i;
        INSERT INTO vz_device_ref(id, installation_id, external_device_id,
            name, normalized_name, serial, normalized_serial, type_name,
            modification_name, source_hash, source_updated_at, observed_at,
            active, last_seen_at)
        SELECT md5('load-device-' || i)::uuid, '{installation}', 3000000+i,
            'Load meter ' || lpad(i::text,5,'0'),
            'LOAD METER ' || lpad(i::text,5,'0'),
            'PERF-' || i, 'PERF-' || i, 'Synthetic meter', 'Load fixture',
            repeat('d',64), now(), now(), true, now()
        FROM generate_series(1,{count}) AS i;
        INSERT INTO vz_node_equip_ref(id, installation_id, external_node_equip_id,
            node_id, device_id, source_hash, source_updated_at, observed_at,
            active, last_seen_at)
        SELECT md5('load-link-' || i)::uuid, '{installation}', 4000000+i,
            md5('load-node-' || (((i-1) % {SYNTHETIC_NODES})+1))::uuid,
            md5('load-device-' || i)::uuid, repeat('e',64),
            now(), now(), true, now()
        FROM generate_series(1,{count}) AS i;
        ANALYZE vz_address_ref;
        ANALYZE vz_node_ref;
        ANALYZE vz_device_ref;
        ANALYZE vz_node_equip_ref;
    """)
    actual = int(sql('SELECT count(*) FROM vz_device_ref WHERE active'))
    if actual != TARGET_DEVICES:
        raise RuntimeError('Synthetic inventory count differs from target')
    addresses = int(sql('SELECT count(*) FROM vz_address_ref WHERE active'))
    nodes = int(sql('SELECT count(*) FROM vz_node_ref WHERE active'))
    if addresses < SYNTHETIC_NODES or nodes < SYNTHETIC_NODES:
        raise RuntimeError('Synthetic address or node count differs from target')
    return {'sourceCaptureDevices': 2246, 'sourceCaptureNodes': 386,
            'restoredDevicesBeforeSeed': existing, 'activeDevices': actual,
            'activeAddresses': addresses, 'activeNodes': nodes,
            'syntheticDevices': count, 'syntheticNodes': SYNTHETIC_NODES,
            'deviceIds': [synthetic_id('device', i) for i in range(1, count + 1)],
            'addressIds': [synthetic_id('address', i) for i in range(1, SYNTHETIC_NODES + 1)],
            'nodeIds': [synthetic_id('node', i) for i in range(1, SYNTHETIC_NODES + 1)]}


def run_load(hostname, port, ca, usernames, password, dataset, directory):
    """Measure 25 separate trusted-HTTPS sessions against the disposable app."""
    if len(usernames) != CONCURRENT_USERS:
        raise RuntimeError('Inventory load requires 25 distinct accounts')
    endpoint = f'https://{hostname}:{port}'
    connect = f'{hostname}:{port}:127.0.0.1:{port}'

    def curl(path, cookies, body, method='GET', payload=None, csrf=None):
        command = ['curl', '--silent', '--show-error', '--noproxy', '*', '--max-time', '20',
                   '--cacert', str(ca), '--connect-to', connect,
                   '--cookie', str(cookies), '--cookie-jar', str(cookies),
                   '--output', str(body), '--write-out', '%{http_code} %{time_total}',
                   '--request', method]
        if csrf:
            command += ['--header', 'X-XSRF-TOKEN: ' + csrf]
        if payload is not None:
            command += ['--header', 'Content-Type: application/json', '--data-binary', '@-']
        command.append(endpoint + path)
        completed = subprocess.run(command, input=json.dumps(payload) if payload is not None else None,
                                   text=True, capture_output=True, timeout=25)
        if completed.returncode:
            raise RuntimeError('Inventory load HTTPS request failed: ' + completed.stderr.strip()[:200])
        status, elapsed = completed.stdout.split()
        if int(status) != 200:
            raise RuntimeError(f'Inventory load request returned HTTP {status}: {path}')
        return float(elapsed) * 1000

    with tempfile.TemporaryDirectory(prefix='vzljot-load-', dir=directory) as temporary:
        sessions = []
        for index, username in enumerate(usernames):
            cookies = Path(temporary) / f'cookies-{index}'
            body = Path(temporary) / f'body-{index}'
            curl('/api/v1/session', cookies, body)
            csrf = None
            for line in cookies.read_text().splitlines():
                fields = line.split('\t')
                if len(fields) == 7 and fields[5] == 'XSRF-TOKEN':
                    csrf = fields[6]
            if not csrf:
                raise RuntimeError('Inventory load session did not issue CSRF cookie')
            curl('/api/v1/session/login', cookies, body, 'POST',
                 {'username': username, 'password': password}, csrf)
            sessions.append((cookies, body))

        ids = dataset['deviceIds']
        address_ids = dataset['addressIds']
        node_ids = dataset['nodeIds']
        barrier = threading.Barrier(CONCURRENT_USERS)

        def user_requests(index):
            cookies, body = sessions[index]
            # Warm each session, route and database query before timing.
            curl('/api/v1/devices?limit=50', cookies, body)
            page = json.loads(body.read_text())
            if page.get('totalEstimate') != TARGET_DEVICES or not page.get('items'):
                raise RuntimeError('Inventory load warmup did not return the seeded snapshot')
            curl('/api/v1/devices/' + ids[index], cookies, body)
            if json.loads(body.read_text()).get('id') != ids[index]:
                raise RuntimeError('Inventory load detail did not match its requested device')
            curl('/api/v1/addresses?limit=50', cookies, body)
            if json.loads(body.read_text()).get('totalEstimate') != dataset['activeAddresses']:
                raise RuntimeError('Address load warmup did not return the seeded snapshot')
            curl('/api/v1/addresses/' + address_ids[index], cookies, body)
            if json.loads(body.read_text()).get('id') != address_ids[index]:
                raise RuntimeError('Address load detail did not match its requested address')
            curl('/api/v1/addresses/' + address_ids[index] + '/nodes?limit=50', cookies, body)
            node_page = json.loads(body.read_text())
            if node_page.get('totalEstimate') != 1 or node_page['items'][0]['id'] != node_ids[index]:
                raise RuntimeError('Node list warmup did not return its linked node')
            curl('/api/v1/nodes/' + node_ids[index], cookies, body)
            if json.loads(body.read_text()).get('id') != node_ids[index]:
                raise RuntimeError('Node load detail did not match its requested node')
            times = {key: [] for key in ('inventory', 'detail', 'addressInventory',
                                         'addressDetail', 'nodesForAddress', 'nodeDetail')}
            barrier.wait(timeout=30)
            for repeat in range(REQUESTS_PER_ROUTE_PER_USER):
                query = ('/api/v1/devices?limit=50&direction=desc' if repeat % 3 == 0 else
                         '/api/v1/devices?limit=50&attachmentState=SINGLE' if repeat % 3 == 1 else
                         '/api/v1/devices?limit=50&q=Load%20meter')
                times['inventory'].append(curl(query, cookies, body))
                times['detail'].append(curl('/api/v1/devices/' + ids[(index * 13 + repeat) % len(ids)], cookies, body))
                address = address_ids[(index * 7 + repeat) % len(address_ids)]
                node = node_ids[(index * 7 + repeat) % len(node_ids)]
                address_query = ('/api/v1/addresses?limit=50&q=Load' if repeat % 2 else
                                 '/api/v1/addresses?limit=50')
                times['addressInventory'].append(curl(address_query, cookies, body))
                times['addressDetail'].append(curl('/api/v1/addresses/' + address, cookies, body))
                times['nodesForAddress'].append(curl('/api/v1/addresses/' + address + '/nodes?limit=50', cookies, body))
                times['nodeDetail'].append(curl('/api/v1/nodes/' + node, cookies, body))
            return times

        started = time.monotonic()
        with ThreadPoolExecutor(max_workers=CONCURRENT_USERS) as pool:
            results = list(pool.map(user_requests, range(CONCURRENT_USERS)))
        elapsed = round(time.monotonic() - started, 2)

    def summarize(samples):
        ordered = sorted(samples)
        return {'requests': len(samples), 'p95Ms': round(ordered[math.ceil(.95 * len(ordered)) - 1], 2),
                'maxMs': round(ordered[-1], 2), 'meanMs': round(sum(ordered) / len(ordered), 2)}

    metrics = {key: summarize([value for user in results for value in user[key]])
               for key in results[0]}
    return {'result': 'PASS' if all(route['p95Ms'] <= 2000 for route in metrics.values()) else 'FAIL',
            'environment': 'isolated restored production image and database on homeserver-ts',
            'dataset': {key: value for key, value in dataset.items() if not key.endswith('Ids')},
            'concurrentAuthenticatedAccounts': CONCURRENT_USERS,
            **metrics, 'p95TargetMs': 2000,
            'loadElapsedSeconds': elapsed,
            'requestMix': '10 requests per route per account; TLS per request',
            'scope': 'device/address/node inventory and detail; synthetic relationships and data'}
