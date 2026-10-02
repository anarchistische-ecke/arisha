"""Exercise local inventory aggregates only in the disposable restored database/app."""
import json
import math
import time
import uuid
from urllib.parse import urlencode


def metric_value(request, name, tag=None):
    path = '/actuator/metrics/' + name
    if tag:
        path += '?' + urlencode({'tag': tag})
    status, raw = request(path)
    if status != 200:
        raise RuntimeError('Restored inventory metric request failed')
    result = json.loads(raw)
    measurements = result.get('measurements', [])
    if result.get('name') != name or len(measurements) != 1 or measurements[0].get('statistic') != 'VALUE':
        raise RuntimeError('Restored inventory metric shape failed')
    value = measurements[0].get('value')
    if isinstance(value, bool) or not isinstance(value, (int, float)) or not math.isfinite(value):
        raise RuntimeError('Restored inventory metric value was unavailable')
    return value


def verify_inventory_metrics(request, sql, restart):
    prefix = 'vzljot.inventory.'
    if metric_value(request, prefix + 'diagnostics.available') != 1:
        raise RuntimeError('Restored inventory diagnostics unavailable')
    # This drill applies to the still-PILOT production deployment. Refuse rather
    # than assuming existing FULL installations are safe to mutate or ignore.
    if metric_value(request, prefix + 'monitored') != 0:
        raise RuntimeError('Restored inventory drill requires the PILOT-only baseline')
    installation = str(uuid.uuid4())
    token = str(uuid.uuid4())
    try:
        sql("BEGIN; INSERT INTO vzljot_installation(id,installation_code,database_product,created_at,updated_at) "
            "VALUES ('" + installation + "','RESTORE-DIAGNOSTICS-" + installation + "','SYNTHETIC_FIXTURE',now(),now()); "
            "INSERT INTO inventory_publication_owner(installation_id,owner,updated_at) "
            "VALUES ('" + installation + "','FULL',now()); "
            "INSERT INTO inventory_snapshot_state(installation_id,attempt_id,last_attempt_at,last_success_at,generation,owner_epoch,"
            "content_hash,schema_fingerprint,capture_started_at,capture_completed_at) VALUES ('" + installation + "','" + token +
            "',now(),now()-interval '200 seconds',1,0,repeat('a',64),repeat('b',64),now()-interval '201 seconds',now()-interval '200 seconds'); "
            "INSERT INTO inventory_refresh_runtime(installation_id,owner_epoch,attempt_id,started_at,completed_at,next_attempt_at,"
            "last_duration_ms,consecutive_failures,started_count,success_count,failure_count) "
            "VALUES ('" + installation + "',0,'" + token + "',now()-interval '1 second',now(),now()+interval '30 seconds',1000,2,3,1,2); COMMIT;")
        time.sleep(5.1)  # Expire the shared aggregate cache.

        def counters():
            for outcome, expected in [('started', 3), ('succeeded', 1), ('failed', 2)]:
                if metric_value(request, prefix + 'attempts', 'outcome:' + outcome) != expected:
                    raise RuntimeError('Restored durable inventory attempt counter failed')
            if metric_value(request, prefix + 'full.owners') != 1:
                raise RuntimeError('Restored FULL ownership count failed')

        counters()
        if metric_value(request, prefix + 'health', 'state:stale') != 1:
            raise RuntimeError('Restored retry timestamp concealed stale publication')
        if metric_value(request, prefix + 'snapshot.age') < 200:
            raise RuntimeError('Restored inventory success age failed')
        restart()
        counters()
        sql("UPDATE inventory_snapshot_state SET last_error='PRIVATE_DIAGNOSTIC_FIXTURE' WHERE installation_id='" + installation + "'")
        time.sleep(5.1)
        if metric_value(request, prefix + 'health', 'state:failed') != 1:
            raise RuntimeError('Restored failed inventory observation failed')
        status, raw = request('/actuator/metrics/' + prefix + 'health')
        text = raw.decode() if isinstance(raw, bytes) else raw
        if status != 200 or installation in text or token in text or 'PRIVATE_DIAGNOSTIC_FIXTURE' in text:
            raise RuntimeError('Restored inventory diagnostics leaked private evidence')
    finally:
        sql("BEGIN; DELETE FROM inventory_refresh_runtime WHERE installation_id='" + installation + "'; "
            "DELETE FROM inventory_snapshot_state WHERE installation_id='" + installation + "'; "
            "DELETE FROM inventory_publication_owner WHERE installation_id='" + installation + "'; "
            "DELETE FROM vzljot_installation WHERE id='" + installation + "'; COMMIT;")
