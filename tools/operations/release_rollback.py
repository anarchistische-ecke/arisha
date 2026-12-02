"""Exercise a retained fallback against an upgraded, disposable Linux recovery.

No production resources are addressed. Raw rows and artifact contents never
leave the isolated database/volume; reports retain hashes and counts only.
"""
from collections import Counter
import hashlib
import json
from pathlib import Path, PurePosixPath
import re
import subprocess
import sys
import time

from isolated_upgrade import inspect, require_isolated
from release_preflight import canonical, digest, release
from release_source import sha
from restore_image import verify_image

EPHEMERAL = {'application_session', 'reauthentication_proof', 'login_audit', 'login_source_throttle'}
JOB_INPUTS = {
    'inventory_export_job': ['id', 'requested_by', 'idempotency_key', 'request_hash', 'parameters',
        'source_snapshot', 'source_metadata', 'snapshot_sha256', 'queued_at', 'progress_total',
        'input_retain_until', 'inputs_expired_at'],
    'reading_export_job': ['id', 'device_id', 'requested_by', 'idempotency_key', 'request_hash',
        'parameters', 'source_snapshot', 'queued_at', 'progress_total'],
    'operational_incident': ['code'],
    'operational_alert': ['id', 'code', 'generation', 'transition', 'created_at'],
    'reading_export_signal': ['scope_key'],
}
PROPERTY_FILE = 'restore-worker.properties'
MAX_ROWS = 2_000_000
MAX_METADATA = 160 * 1024 * 1024
# Match the bounded retention in OperationalTelemetry. These limits apply only
# after an active test has recorded a new telemetry sample in the restored DB.
TELEMETRY_LIMIT = 20_160
CLOSED_ALERT_LIMIT = 1_000
OPERATIONS_RETENTION_US = 14 * 86_400 * 1_000_000
ROW_HASH = r'[a-f0-9]{64}'
TIMESTAMP = r'-?[0-9]{1,19}'
ALERT_ID = r'[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}'
ACTIVE_FINGERPRINTS = {
    'operational_telemetry': re.compile(rf'{TIMESTAMP}:{ROW_HASH}'),
    'operational_alert': re.compile(rf'{TIMESTAMP}:(?:{TIMESTAMP}|pending):{ALERT_ID}:{ROW_HASH}'),
}
ARTIFACT_SCRIPT = ('set -eu; test -z "$(find /data ! -type f ! -type d -print -quit)"; '
                  'find /data -type f -exec sh -c \'for file do '
                  'printf "%s\\0" "${file#/data/}"; stat -c "%s" "$file"; sha256sum < "$file"; done\' sh {} +')


def require(condition, message):
    if not condition: raise ValueError(message)


def database(sql, accounts, retained=False):
    """One read-only transaction; hash rows inside PostgreSQL, including duplicates.

    Quiescent comparisons include all durable columns. Active comparisons project
    out documented mutable columns and annotate operations fingerprints for the
    retention check. Audit, outbox, users, topology and frozen inputs still survive.
"""
    require(len(accounts) == 2 and len(set(accounts)) == 2 and all(
        re.fullmatch(r'restore_(?:probe|metrics)_[a-f0-9]{16}', name) for name in accounts),
        'Only generated restore accounts may have login bookkeeping normalized')
    tables = sql("SELECT tablename FROM pg_tables WHERE schemaname='public' ORDER BY tablename").splitlines()
    require(0 < len(tables) <= 128 and len(set(tables)) == len(tables) and all(
        re.fullmatch(r'[a-z][a-z0-9_]{0,62}', name) for name in tables), 'Unexpected restore table set')
    queries = []
    for table in tables:
        if table in EPHEMERAL: continue
        value = 'to_jsonb(t)'
        if table == 'app_user':
            value = "CASE WHEN username IN ('" + "','".join(accounts) + "') THEN to_jsonb(t)" + \
                "-'failed_login_count'-'locked_until'-'updated_at'-'version' ELSE to_jsonb(t) END"
        elif retained and table in JOB_INPUTS:
            # Building explicit inputs also refuses a fallback missing a required column.
            value = 'jsonb_build_array(' + ','.join('t.' + name for name in JOB_INPUTS[table]) + ')'
        row = "encode(sha256(convert_to((" + value + ")::text,'UTF8')),'hex')"
        if retained and table == 'operational_telemetry':
            row = "(extract(epoch FROM t.sampled_at)*1000000)::bigint::text || ':' || " + row
        elif retained and table == 'operational_alert':
            row = ("(extract(epoch FROM t.created_at)*1000000)::bigint::text || ':' || "
                   "coalesce((extract(epoch FROM coalesce(t.delivered_at,t.superseded_at))*1000000)::bigint::text,'pending') "
                   "|| ':' || t.id::text || ':' || " + row)
        queries.append("SELECT jsonb_build_object('table','" + table + "','rows',coalesce(jsonb_agg(h ORDER BY h),'[]'::jsonb))::text "
                       "FROM (SELECT " + row + ' h FROM public."' + table + '" t) hashes;')
    counts = ' + '.join('(SELECT count(*) FROM public."' + table + '")' for table in tables if table not in EPHEMERAL)
    require(counts, 'Restore has no durable tables')
    # Refuse oversized input before aggregating metadata, in the same snapshot.
    bound = 'SELECT 1 / CASE WHEN (' + counts + ') <= ' + str(MAX_ROWS) + ' THEN 1 ELSE 0 END AS row_bound \\gset'
    raw = sql('\n'.join(['\\set QUIET 1', 'BEGIN ISOLATION LEVEL REPEATABLE READ READ ONLY;', bound, *queries, 'COMMIT;']))
    require(len(raw.encode()) <= MAX_METADATA, 'Restore state metadata exceeds bounds')
    result = {}
    total = 0
    for line in raw.splitlines():
        item = json.loads(line)
        require(set(item) == {'table', 'rows'} and item['table'] in set(tables) - EPHEMERAL
                and item['table'] not in result and isinstance(item['rows'], list),
                'Invalid database state fingerprint')
        pattern = ACTIVE_FINGERPRINTS.get(item['table'], ROW_HASH) if retained else ROW_HASH
        require(all(isinstance(value, str) and re.fullmatch(pattern, value) for value in item['rows']),
                'Invalid database row fingerprint')
        total += len(item['rows'])
        require(total <= MAX_ROWS, 'Restore row fingerprint count exceeds bounds')
        result[item['table']] = Counter(item['rows'])
    require(set(result) == set(tables) - EPHEMERAL, 'Incomplete database state fingerprint')
    return result


def metadata_summary(state):
    return {'sha256': digest({name: dict(sorted(rows.items())) for name, rows in sorted(state.items())}),
            'tables': len(state), 'rows': sum(sum(rows.values()) for rows in state.values())}


def operational_rows(fingerprints, table):
    rows = {}
    pattern = ACTIVE_FINGERPRINTS[table]
    for encoded, count in fingerprints.items():
        require(count == 1 and pattern.fullmatch(encoded), 'Invalid operations retention fingerprint')
        if table == 'operational_telemetry':
            timestamp, checksum = encoded.split(':')
            key = int(timestamp)
            value = checksum
        else:
            created, closed, key, checksum = encoded.split(':')
            value = (int(created), None if closed == 'pending' else int(closed), checksum)
        require(key not in rows, 'Duplicate operations retention identity')
        rows[key] = value
    return rows


def retained_operations(before, after, observed_until):
    telemetry_name, alert_name = 'operational_telemetry', 'operational_alert'
    samples = operational_rows(before.get(telemetry_name, {}), telemetry_name)
    current_samples = operational_rows(after.get(telemetry_name, {}), telemetry_name)
    alerts = operational_rows(before.get(alert_name, {}), alert_name)
    current_alerts = operational_rows(after.get(alert_name, {}), alert_name)
    require(all(samples[key] == current_samples[key] for key in samples.keys() & current_samples.keys()),
            'Retained operational telemetry changed')
    require(all(alerts[key][0] == current_alerts[key][0] and alerts[key][2] == current_alerts[key][2]
                for key in alerts.keys() & current_alerts.keys()),
            'Retained operational alert identity or inputs changed')
    lost_samples = samples.keys() - current_samples.keys()
    lost_alerts = alerts.keys() - current_alerts.keys()
    if lost_samples or lost_alerts:
        require(observed_until is not None and current_samples
                and max(samples, default=0) < max(current_samples) <= observed_until,
                'Operations rows disappeared without a new telemetry sample inside the exercise')
        cutoff = max(current_samples) - OPERATIONS_RETENTION_US
        ranked_samples = sorted(current_samples, reverse=True)
        require(all(timestamp < cutoff or (len(ranked_samples) >= TELEMETRY_LIMIT
                    and timestamp < ranked_samples[TELEMETRY_LIMIT - 1]) for timestamp in lost_samples),
                'Operational telemetry disappeared within its retention window')
        ranked_closed = sorted(((row[0], key) for key, row in current_alerts.items() if row[1] is not None), reverse=True)
        require(all(alerts[key][1] is not None and (alerts[key][1] < cutoff
                    or (len(ranked_closed) >= CLOSED_ALERT_LIMIT
                        and (alerts[key][0], key) < ranked_closed[CLOSED_ALERT_LIMIT - 1])) for key in lost_alerts),
                'Pending or retained closed operational alerts disappeared')
    return {'expiredTelemetryRows': len(lost_samples), 'expiredClosedAlerts': len(lost_alerts)}


def retained(before, after, observed_until=None):
    require(set(before) == set(after), 'Retained table set changed during active rollback work')
    for table, rows in before.items():
        if table not in ACTIVE_FINGERPRINTS:
            require(not rows - after[table], 'Retained database rows changed or disappeared: ' + table)
    return retained_operations(before, after, observed_until)


def artifact_metadata(raw):
    require(len(raw) <= MAX_METADATA, 'Artifact metadata exceeds bounds')
    files = {}
    while raw:
        name, separator, tail = raw.partition(b'\0')
        size, newline, tail = tail.partition(b'\n')
        checksum, end, raw = tail.partition(b'\n')
        require(separator and newline and end, 'Incomplete artifact fingerprint')
        path = name.decode('utf-8')
        relative = PurePosixPath(path)
        require(path == str(relative) and not relative.is_absolute() and '..' not in relative.parts
                and relative.parts and path not in files and len(name) <= 4096,
                'Invalid or duplicate artifact fingerprint path')
        require(re.fullmatch(rb'[0-9]{1,20}', size) and re.fullmatch(rb'[a-f0-9]{64}  -', checksum),
                'Invalid artifact size or checksum')
        if path != PROPERTY_FILE: files[path] = {'size': int(size), 'sha256': checksum[:64].decode()}
        require(len(files) <= 200_000, 'Artifact fingerprint count exceeds bounds')
    return files


def referenced_artifacts(sql, files):
    raw = sql("SELECT coalesce(jsonb_agg(jsonb_build_object('path',relative_path,'size',size_bytes,'sha256',sha256)),'[]'::jsonb)::text "
              "FROM (SELECT relative_path,size_bytes,sha256 FROM artifact WHERE expired_at IS NULL AND retain_until>now() "
              "UNION ALL SELECT relative_path,size_bytes,sha256 FROM inventory_export_artifact WHERE expired_at IS NULL AND retain_until>now()) retained")
    require(len(raw.encode()) <= MAX_METADATA, 'Referenced artifact metadata exceeds bounds')
    records = json.loads(raw)
    require(isinstance(records, list) and len(records) <= 200_000, 'Invalid referenced artifact list')
    for record in records:
        require(isinstance(record, dict) and set(record) == {'path', 'size', 'sha256'}
                and isinstance(record['path'], str) and type(record['size']) is int
                and record['size'] >= 0 and isinstance(record['sha256'], str)
                and re.fullmatch(r'[a-f0-9]{64}', record['sha256']), 'Invalid referenced artifact metadata')
        require(files.get(record['path']) == {'size': record['size'], 'sha256': record['sha256']},
                'Retained database artifact is missing or has different bytes')


def reader_identity(data, name, image):
    require(data.get('Name') == '/' + name + '-files' and data.get('Image') == image
            and data.get('Config', {}).get('Labels', {}).get('org.vzljot.restore') == name
            and data.get('HostConfig', {}).get('NetworkMode') == 'none'
            and not data.get('HostConfig', {}).get('Privileged')
            and len(data.get('Mounts', [])) == 1,
            'Artifact reader identity/isolation differs')
    mount = data['Mounts'][0]
    require(mount.get('Type') == 'volume' and mount.get('Name') == name + '-artifacts'
            and mount.get('Destination') == '/data' and mount.get('RW') is False,
            'Artifact reader does not have the exact read-only restore volume')


def artifacts(name, network, image, postgres_image, read=inspect, run=subprocess.run):
    require_isolated(name, network, read, True, True, image, postgres_image)
    require(read('container', name + '-app')['State'].get('Running') is False,
            'Artifact fingerprints require a stopped application')
    reader = name + '-files'
    exists = run(['docker', 'container', 'inspect', reader], capture_output=True, timeout=15)
    require(exists.returncode != 0 and b'No such container' in exists.stderr,
            'Artifact reader name is not confirmed unused')
    # Intent precedes creation, so a create timeout after daemon-side success is cleaned.
    try:
        run(['docker', 'create', '--pull=never', '--name', reader, '--network', 'none', '--user', '0',
             '--label', 'org.vzljot.restore=' + name,
             '--mount', 'type=volume,source=' + name + '-artifacts,target=/data,readonly',
             '--entrypoint', 'sh', image, '-c', ARTIFACT_SCRIPT], check=True, timeout=30, stdout=subprocess.DEVNULL)
        reader_identity(read('container', reader), name, image)
        output = run(['docker', 'start', '-a', reader], check=True, timeout=120, capture_output=True)
        data = read('container', reader);reader_identity(data, name, image)
        require(data['State'].get('Running') is False and data['State'].get('ExitCode') == 0,
                'Artifact reader failed even though Docker returned success')
        return artifact_metadata(output.stdout)
    finally:
        exists = run(['docker', 'container', 'inspect', reader], capture_output=True, timeout=15)
        if exists.returncode == 0:
            reader_identity(json.loads(exists.stdout)[0], name, image)
            run(['docker', 'rm', '-f', '-v', reader], check=True, timeout=30, stdout=subprocess.DEVNULL)
        else:
            require(b'No such container' in exists.stderr, 'Artifact reader cleanup could not be confirmed')


def property_bytes(active):
    return ('app.exports.worker-enabled=' + ('true' if active else 'false') +
            '\napp.operations.sampling-enabled=' + ('true' if active else 'false') +
            '\napp.operations.sample-delay-ms=1000\napp.operations.alert-poll-delay-ms=1000' +
            '\napp.operations.alert-destination=' + ('SIMULATED' if active else 'DISABLED') + '\n')


def application_environment(data, name):
    config = data['Config']
    require(config.get('User') == '10001' and config.get('Entrypoint') == ['java', '-jar', '/app/app.jar']
            and config.get('Cmd') in (None, []), 'Restore application user or command differs')
    env = {}
    for item in config.get('Env', []):
        key, separator, value = item.partition('=')
        require(separator and key not in env and re.fullmatch(r'[A-Za-z_][A-Za-z0-9_]*', key),
                'Invalid or duplicate restore environment')
        env[key] = value
    expected = {'SPRING_PROFILES_ACTIVE': 'production', 'POSTGRES_USER': 'vzljot_runtime',
        'POSTGRES_URL': 'jdbc:postgresql://' + name + ':5432/vzljot_operations',
        'POSTGRES_PASSWORD': 'isolated-trust-only', 'BOOTSTRAP_ADMIN_ENABLED': 'false',
        'VZLJOT_SQL_ENABLED': 'false', 'VZLJOT_INVENTORY_ENABLED': 'false',
        'ARTIFACT_DIRECTORY': '/app/artifacts',
        'SPRING_CONFIG_ADDITIONAL_LOCATION': 'file:/app/artifacts/' + PROPERTY_FILE}
    require(all(env.get(key) == value for key, value in expected.items()),
            'Application is not the guarded restore-only configuration')
    for key in ('VZLJOT_PILOT_AUTO_REFRESH_ENABLED', 'OUTBOX_DISPATCH_ENABLED', 'MIGRATION_ONLY',
                'VZLJOT_REASSIGN_WRITE_ENABLED', 'VZLJOT_REASSIGN_CONFIRMATION_ENABLED'):
        require(env.get(key, 'false') == 'false', 'Restore has an enabled external or migration worker')
        env[key] = 'false'
    env['SECURE_COOKIE'] = 'true'
    host = data.get('HostConfig', {})
    mounts = data.get('Mounts', [])
    require(not host.get('Privileged') and not host.get('PortBindings') and
            host.get('Binds') in (None, [], [name + '-artifacts:/app/artifacts']), 'Unexpected restore host bindings')
    require(len(mounts) == 1 and mounts[0].get('Type') == 'volume'
            and mounts[0].get('Name') == name + '-artifacts' and mounts[0].get('Destination') == '/app/artifacts',
            'Unexpected restore mounts')
    return env


def run_round_trip(root, directory, candidate_path, fallback_path, name, network, sql, accounts,
                   workflow, postgres_image, backup_identity, read=inspect, run=subprocess.run,
                   validate_release=release, capture=database, file_capture=artifacts,
                   validate_backup=verify_image):
    require(sys.platform.startswith('linux'), 'Application rollback exercises must remain on Linux')
    started = time.monotonic()
    candidate = validate_release(root, candidate_path, candidate=True)
    fallback = validate_release(root, fallback_path, candidate=False)
    fallback_binding = validate_backup(fallback['imageId'], backup_identity,
                                      root / fallback['directory'] / 'image.tar')
    require(candidate['imageId'] != fallback['imageId'] and candidate['architecture'] == fallback['architecture'],
            'Rollback needs distinct saved images of the same architecture')
    current = candidate['imageId']
    require_isolated(name, network, read, True, True, current, postgres_image)
    env = application_environment(read('container', name + '-app'), name)
    report = {'version': 'release-rollback-v1', 'result': 'FAIL', 'scope': 'ISOLATED_UPGRADED_DATABASE',
              'candidate': candidate, 'fallback': fallback, 'fallbackBackupBinding': fallback_binding, 'phases': [],
              'productionModified': False, 'vendorSourceAccessed': False}
    target = directory / 'release-rollback-verification.json'
    require(not target.exists() and not target.is_symlink(), 'Rollback evidence already exists')

    def save():
        temporary = target.with_suffix('.json.tmp')
        temporary.write_text(json.dumps(report, indent=2) + '\n');temporary.chmod(0o600);temporary.replace(target)
    def recheck(image):
        for evidence in (candidate, fallback):
            location = root / evidence['directory']
            require(all(sha(location / path) == value for path, value in evidence['files'].items()),
                    'Retained release inputs changed during rollback')
            loaded = read('image', evidence['image'])
            require(loaded.get('Id') == evidence['imageId'], 'Retained release tag changed during rollback')
        require_isolated(name, network, read, True, True, image, postgres_image)
    def stop(image):
        recheck(image)
        run(['docker', 'stop', '--time', '30', name + '-app'], check=True, timeout=45, stdout=subprocess.DEVNULL)
        require(read('container', name + '-app')['State'].get('Running') is False, 'Restore application did not stop')
    def properties(active):
        path = directory / PROPERTY_FILE
        path.write_text(property_bytes(active));path.chmod(0o644)
        run(['docker', 'cp', str(path), name + '-app:/app/artifacts/' + PROPERTY_FILE], check=True, timeout=30)
    def boot():
        run(['docker', 'start', name + '-app'], check=True, timeout=30, stdout=subprocess.DEVNULL)
        deadline = time.monotonic() + 180
        while True:
            result = run(['docker', 'exec', name + '-app', 'wget', '-qO-',
                          'http://127.0.0.1:8080/actuator/health/readiness'], capture_output=True, text=True, timeout=15)
            if result.returncode == 0 and json.loads(result.stdout).get('status') == 'UP': return
            require(time.monotonic() < deadline, 'Rollback image readiness timed out')
            time.sleep(1)
    def state(image, inputs=False):
        require_isolated(name, network, read, True, True, image, postgres_image)
        require(read('container', name + '-app')['State'].get('Running') is False,
                'Database fingerprint requires a stopped application')
        data = capture(sql, accounts, inputs)
        files = file_capture(name, network, image, postgres_image, read, run)
        referenced_artifacts(sql, files)
        return data, files

    try:
        save()
        stop(current);properties(False)
        for label, image in [('candidate-restart', current), ('fallback', fallback['imageId']),
                             ('candidate-return', candidate['imageId'])]:
            before, before_files = state(current)
            original, original_files = state(current, True)
            recheck(current)
            run(['docker', 'rm', '-f', name + '-app'], check=True, timeout=30, stdout=subprocess.DEVNULL)
            command = ['docker', 'create', '--pull=never', '--name', name + '-app', '--network', network,
                       '--network-alias', 'app', '-v', name + '-artifacts:/app/artifacts']
            for key, value in sorted(env.items()): command += ['-e', key + '=' + value]
            run([*command, image], check=True, timeout=30, stdout=subprocess.DEVNULL)
            current = image
            recheck(current);application_environment(read('container', name + '-app'), name)
            boot();workflow(current, False);stop(current)
            after, after_files = state(current)
            require(before == after and before_files == after_files,
                    'Rollback startup or read-only workflow changed retained data/artifacts')
            phase = {'phase': label, 'imageId': image, 'quiescentDatabase': metadata_summary(after),
                     'quiescentArtifacts': {'files': len(after_files), 'sha256': digest(after_files)},
                     'quiescentRetention': 'PASS'}
            report['phases'].append(phase);save()
            properties(True);boot()
            durable = workflow(current, True)
            require(isinstance(durable, dict) and durable.get('result') == 'PASS'
                    and durable.get('verifiedWorkbooks') == 2
                    and all(durable.get(key) is True for key in ('queuedRestart', 'immutableRetry',
                        'databaseArtifactRecovery', 'restoredPendingGeneration', 'operationalReceiptDeduplication',
                        'liveChangeExcludedFromFrozenWorkbook', 'sourceFixtureRestored')),
                    'Rollback active durable workflow did not provide complete evidence')
            stop(current);properties(False)
            final, final_files = state(current, True)
            expired_operations = retained(original, final, time.time_ns() // 1000)
            require(all(final_files.get(path) == value for path, value in original_files.items()),
                    'Retained artifacts changed or disappeared during active rollback work')
            phase.update(activeDurableWorkflow=durable, activeRetention='PASS',
                         retainedInputs=metadata_summary(final), expiredOperations=expired_operations);save()
        recheck(current)
        report.update(result='PASS', elapsedSeconds=round(time.monotonic() - started, 2),
                      finalImageId=current, applicationStopped=True)
        save();return report
    except BaseException:
        # No exception text: credentials and private source details must not enter evidence.
        report['result'] = 'FAIL';report['elapsedSeconds'] = round(time.monotonic() - started, 2)
        save();raise
