"""Check immutable inventory workbooks and operational state in a disposable V16 restore."""
import hashlib
import io
import json
import math
import time
import uuid
import xml.etree.ElementTree as ET
import zipfile

HEADERS = ['device_id', 'vzljot_device_id', 'name', 'serial', 'type', 'modification',
           'last_verification_date', 'next_verification_date', 'attachment_count', 'primary_address', 'source_updated_at']
NS = '{http://schemas.openxmlformats.org/spreadsheetml/2006/main}'


def require(condition, message):
    if not condition:
        raise RuntimeError(message)


def workbook(raw, snapshot, snapshot_hash):
    """Reconcile every selected value; durable exports also require provenance.

    Pass None only for the immediate device-list format, which has no frozen
    snapshot provenance sheet. The same archive/formula/value checks still apply.
    """
    with zipfile.ZipFile(io.BytesIO(raw)) as archive:
        infos = archive.infolist()
        require(len(infos) <= 200 and sum(i.file_size for i in infos) <= 64 * 1024 * 1024,
                'Restored inventory workbook exceeds bounds')
        require(len({i.filename for i in infos}) == len(infos) and archive.testzip() is None,
                'Restored inventory workbook archive is invalid')
        strings = []
        if 'xl/sharedStrings.xml' in archive.namelist():
            strings = [''.join(item.itertext()) for item in ET.fromstring(archive.read('xl/sharedStrings.xml')).findall(NS + 'si')]
        def sheet(name):
            result = {}
            for row in ET.fromstring(archive.read(name)).findall('.//' + NS + 'row'):
                number = int(row.attrib['r'])
                require(number not in result, 'Restored inventory workbook repeats rows')
                cells = {}
                for cell in row.findall(NS + 'c'):
                    require(cell.find(NS + 'f') is None, 'Restored inventory workbook contains a formula')
                    column = ''.join(c for c in cell.attrib['r'] if c.isalpha())
                    require(column not in cells, 'Restored inventory workbook repeats cells')
                    value = ''.join(cell.find(NS + 'is').itertext()) if cell.attrib.get('t') == 'inlineStr' else cell.findtext(NS + 'v', '')
                    if cell.attrib.get('t') == 's': value = strings[int(value)]
                    cells[column] = value
                result[number] = cells
            return result
        inventory = sheet('xl/worksheets/sheet1.xml')
        require([inventory[5].get(chr(65+i)) for i in range(11)] == HEADERS,
                'Restored inventory workbook headers differ')
        rows = [inventory[n] for n in sorted(inventory) if n > 5]
        require(len(rows) == len(snapshot['devices']), 'Restored inventory workbook row count differs')
        for row, device in zip(rows, snapshot['devices']):
            expected = [device['id'], device['vzljotDeviceId'], device['name'], device.get('serial'), device.get('type'),
                        device.get('modification'), device.get('lastVerificationDate'), device.get('nextVerificationDate'),
                        device['attachmentCount'], device.get('primaryAddress'), device.get('sourceUpdatedAt')]
            for i, value in enumerate(expected):
                actual = row.get(chr(65+i), '')
                require(float(actual) == value if i in (1, 8) else actual == ('' if value is None else str(value)),
                        'Restored inventory workbook frozen value differs')
        if snapshot_hash is not None:
            provenance = {row.get('A'): row.get('B') for row in sheet('xl/worksheets/sheet2.xml').values()}
            require(provenance.get('snapshot_sha256') == snapshot_hash and provenance.get('captured_at_utc') == snapshot['capturedAt'],
                    'Restored inventory workbook provenance differs')


def verify(request, sql, csrf, selected_id, restart, restore_pair, restore_live_change=False):
    selected_id = str(uuid.UUID(selected_id))
    def checked(path, expected=200, method='GET', payload=None, key=None, binary=False):
        status, raw = request(path, method, payload, csrf, key)
        require(status == expected, 'Restored durable inventory request failed')
        return raw if binary else json.loads(raw)
    def wait(check, seconds=90):
        deadline = time.monotonic() + seconds
        while True:
            value = check()
            if value: return value
            require(time.monotonic() < deadline, 'Restored durable inventory observation timed out')
            time.sleep(.5)
    def get(job): return checked('/api/v1/inventory-export-jobs/' + job['id'])
    def snapshot(job): return json.loads(sql("SELECT source_snapshot::text FROM inventory_export_job WHERE id='" + str(uuid.UUID(job['id'])) + "'"))
    def same(left, right):
        require(all(left[k] == right[k] for k in ('snapshotSha256', 'source', 'inputRetainUntil')),
                'Restored inventory request lost frozen snapshot binding')
    def create(key): return checked('/api/v1/inventory-export-jobs', 202, 'POST', {'mode': 'SELECTED', 'deviceIds': [selected_id]}, key)
    def completed(job):
        current = get(job)
        require(current['state'] not in ('FAILED', 'CANCELLED'), 'Restored inventory generation failed')
        return current if current['state'] == 'SUCCEEDED' else None
    def download(job, frozen):
        raw = checked('/api/v1/inventory-export-artifacts/' + job['artifact']['id'] + '/download', binary=True)
        require(hashlib.sha256(raw).hexdigest() == job['artifact']['sha256'], 'Restored inventory download hash differs')
        workbook(raw, frozen, job['snapshotSha256'])
        return hashlib.sha256(raw).hexdigest()

    restart(False)
    baseline_queued = checked('/api/v1/administration/operations/current')['jobs']['inventory']['queued']
    previous_alerts = set(json.loads(sql("SELECT coalesce(jsonb_agg(id::text),'[]'::jsonb)::text FROM operational_alert WHERE code='EXPORT_QUEUE_STALE'")))
    require(sql("SELECT count(*) FROM operational_incident WHERE code='EXPORT_QUEUE_STALE' AND active") == '0',
            'Restored queue already has a stale incident; cannot attribute the probe transition')
    first = create('restore-inventory-' + str(uuid.uuid4()))
    require(first['state'] == 'QUEUED' and first['progressTotal'] == 1, 'Restored inventory request was not durably queued')
    frozen = snapshot(first)
    restart(False)
    current = get(first); same(first, current)
    require(current['state'] == 'QUEUED' and snapshot(current) == frozen, 'Restored inventory queue did not survive restart')

    # A valid cloned fixture ages the queue without rewriting the immutable admitted request timestamp.
    aged = str(uuid.uuid4())
    sql("INSERT INTO inventory_export_job(id,requested_by,idempotency_key,request_hash,parameters,source_snapshot,source_metadata,snapshot_sha256,state,progress_total,queued_at,input_retain_until) "
        "SELECT '"+aged+"',requested_by,'restore-aged-"+aged+"',request_hash,parameters,source_snapshot,source_metadata,snapshot_sha256,'QUEUED',progress_total,now()-interval '6 minutes',input_retain_until FROM inventory_export_job WHERE id='"+first['id']+"'")
    def transition(kind):
        result = checked('/api/v1/administration/operations/alerts')
        require(result['destination'] == 'SIMULATED', 'Restored operational delivery is not isolated simulation')
        found = [x for x in result['items'] if x['id'] not in previous_alerts and
                 x['code'] == 'EXPORT_QUEUE_STALE' and x['transition'] == kind and x.get('deliveredAt')]
        return found[0] if len(found) == 1 else None
    opened = wait(lambda: transition('OPENED'))
    observation = checked('/api/v1/administration/operations/current')
    require(observation['jobs']['inventory']['queued'] == baseline_queued + 2 and observation['jvm']['heapUsedBytes']['available'],
            'Restored operational aggregates do not match queue or JVM')
    require(selected_id not in json.dumps(observation), 'Restored operational aggregate leaks a device identity')
    checked('/api/v1/inventory-export-jobs/' + aged + '/cancel', method='POST')
    recovered = wait(lambda: transition('RECOVERED'))
    require(opened['id'] != recovered['id'], 'Restored operational transition identities differ incorrectly')
    history = checked('/api/v1/administration/operations/history?limit=100')
    require(any('EXPORT_QUEUE_STALE' in x['reasonCodes'] for x in history['items']), 'Restored operational history lost incident observation')
    for item in history['items']:
        require(item['state'] in ('OK', 'WARNING', 'UNKNOWN') and selected_id not in json.dumps(item), 'Restored operational history is invalid or private')
        for metric in list(item['http'].values()) + list(item['jvm'].values()):
            value = metric.get('value')
            require((type(value) in (int, float) and math.isfinite(value) and value >= 0) if metric['available'] else value is None,
                    'Restored operational history contains an invalid metric')
    receipt_ids = [opened['id'], recovered['id']]
    def receipts():
        return int(sql("SELECT count(*) FROM operational_alert_simulated_receipt WHERE alert_id IN ('" + "','".join(receipt_ids) + "')"))
    require(receipts() == 2, 'Restored operational destination receipts are missing')
    restart(False)
    require(receipts() == 2 and transition('OPENED') and transition('RECOVERED'), 'Restored operational delivery did not survive restart')

    checked('/api/v1/inventory-export-jobs/' + first['id'] + '/cancel', method='POST')
    retry = checked('/api/v1/inventory-export-jobs/' + first['id'] + '/retry', 202, 'POST', key='restore-retry-' + str(uuid.uuid4()))
    same(first, retry)
    require(retry['id'] != first['id'] and snapshot(retry) == frozen, 'Restored inventory retry recaptured the source')
    original_source = None
    live_name = 'RESTORE-ONLY LIVE CHANGE'
    if restore_live_change:
        original_source = json.loads(sql("SELECT jsonb_build_object('name',name,'normalized_name',normalized_name)::text FROM vz_device_ref WHERE id='" + selected_id + "'"))
        live_name += ' ' + str(uuid.uuid4())
    sql("UPDATE vz_device_ref SET name='" + live_name + "',normalized_name='" + live_name.lower() + "' WHERE id='" + selected_id + "'")
    restart(True)
    succeeded = wait(lambda: completed(retry)); same(retry, succeeded)
    artifact_hash = download(succeeded, frozen)
    restart(False)
    pending = create('restore-pair-' + str(uuid.uuid4()))
    pending_snapshot = snapshot(pending)
    require(pending_snapshot['devices'][0]['name'] == live_name, 'Restored test registry change was not observable')
    restore_pair()
    persisted = get(pending); same(pending, persisted)
    require(persisted['state'] == 'QUEUED' and snapshot(persisted) == pending_snapshot, 'Restored inventory input did not survive database/artifact recovery')
    require(download(get(succeeded), frozen) == artifact_hash and receipts() == 2,
            'Restored retained workbook or receipt differs after recovery')
    restart(True)
    final = wait(lambda: completed(pending)); same(pending, final); download(final, pending_snapshot)
    require(snapshot(get(first)) == frozen and receipts() == 2, 'Restored frozen request or deduplication changed')
    if original_source is not None:
        def literal(value):
            return 'NULL' if value is None else "convert_from(decode('" + value.encode('utf-8').hex() + "','hex'),'UTF8')"
        sql('UPDATE vz_device_ref SET name=' + literal(original_source['name']) + ',normalized_name=' +
            literal(original_source['normalized_name']) + " WHERE id='" + selected_id + "'")
    return {'result': 'PASS', 'queuedRestart': True, 'immutableRetry': True, 'liveChangeExcludedFromFrozenWorkbook': True,
            'databaseArtifactRecovery': True, 'restoredPendingGeneration': True, 'verifiedWorkbooks': 2,
            'operationalHistoryRecovery': True, 'operationalReceiptDeduplication': True, 'simulatedReceipts': 2,
            'sourceFixtureRestored': restore_live_change,
            'productionModified': False, 'vendorSourceAccessed': False}
