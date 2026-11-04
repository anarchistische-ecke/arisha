"""Exercise local inventory aggregates only in the disposable restored database/app."""
import json
import math
import time
import uuid
from inventory_activation_fixture import control_sql
from inventory_activation import audited_sql
from pathlib import Path
from monitor import SOURCE_HEALTH_SQL, assess_source_health
from datetime import datetime, timezone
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
    installation = str(uuid.uuid4())
    token = str(uuid.uuid4())
    # Existing FULL data stays untouched. Compare global metrics to their complete
    # read-only SQL oracle, and isolate fault expectations to our fresh UUID.
    from metrics_collector import query_sql, parse_payload
    def collected():
        return parse_payload(sql('\\set QUIET 1\n'+query_sql()))['inventory']
    baseline=collected()
    baseline_state=retained_state(sql,installation)
    for key,name in [('monitored','monitored'),('full_owners','full.owners')]:
        if metric_value(request,prefix+name)!=baseline[key]:
            raise RuntimeError('Restored baseline inventory aggregate differs')
    def fixture_values():
        statement=Path(__file__).with_name('inventory_metrics.sql').read_text()
        marker="\n  WHERE o.owner='FULL' OR"
        if statement.count(marker)!=1 or statement.count('\n)\nSELECT count')!=1:
            raise RuntimeError('Inventory fixture scope contract changed')
        statement=statement.replace(marker,"\n  WHERE i.id='"+installation+"' AND (o.owner='FULL' OR",1)
        statement=statement.replace('\n)\nSELECT count','\n  )\n)\nSELECT count',1)
        return json.loads(sql('SELECT row_to_json(m) FROM ('+audited_sql(statement)+') m'))
    def aggregates():
        values=collected()
        for state in ('owner_conflict','activation_conflict','paused','epoch_mismatch','never_refreshed','clock_invalid','failed','snapshot_invalid','stale','fresh'):
            if metric_value(request,prefix+'health','state:'+state)!=values[state]:
                raise RuntimeError('Restored inventory metric/collector parity failed')
        return values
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
                if metric_value(request, prefix + 'attempts', 'outcome:' + outcome) != baseline['attempts_'+outcome]+expected:
                    raise RuntimeError('Restored durable inventory attempt counter failed')
            if metric_value(request, prefix + 'full.owners') != baseline['full_owners']+1:
                raise RuntimeError('Restored FULL ownership count failed')

        counters()
        if fixture_values()['stale'] != 1:
            raise RuntimeError('Restored retry timestamp concealed stale publication')
        if metric_value(request, prefix + 'snapshot.age') < 200:
            raise RuntimeError('Restored inventory success age failed')
        aggregates()
        restart()
        counters()
        sql("UPDATE inventory_snapshot_state SET last_error='PRIVATE_DIAGNOSTIC_FIXTURE' WHERE installation_id='" + installation + "'")
        time.sleep(5.1)
        if fixture_values()['failed'] != 1:
            raise RuntimeError('Restored failed inventory observation failed')
        status, raw = request('/actuator/metrics/' + prefix + 'health')
        text = raw.decode() if isinstance(raw, bytes) else raw
        if status != 200 or installation in text or token in text or 'PRIVATE_DIAGNOSTIC_FIXTURE' in text:
            raise RuntimeError('Restored inventory diagnostics leaked private evidence')
        def governed(expected_state, expected_reason):
            time.sleep(5.1)
            fixture=fixture_values()
            for state in ('fresh','paused','activation_conflict','epoch_mismatch'):
                if fixture[state] != int(state==expected_state):
                    raise RuntimeError('Restored fixture activation classification failed')
            values=aggregates()
            raw=sql("\\set QUIET 1\nBEGIN READ ONLY; SET LOCAL ROLE vzljot_runtime; SET LOCAL jit=off; SET LOCAL statement_timeout='5s'; "+SOURCE_HEALTH_SQL+'; ROLLBACK;')
            reasons={'owner_conflict':'INVENTORY_PUBLICATION_OWNER_CONFLICT','activation_conflict':'INVENTORY_ACTIVATION_CONFLICT',
                'paused':'INVENTORY_REFRESH_PAUSED','epoch_mismatch':'INVENTORY_OWNER_EPOCH_MISMATCH','never_refreshed':'INVENTORY_NEVER_REFRESHED',
                'clock_invalid':'INVENTORY_CLOCK_INVALID','failed':'INVENTORY_REFRESH_FAILED','snapshot_invalid':'INVENTORY_SNAPSHOT_INVALID','stale':'INVENTORY_REFRESH_STALE'}
            expected=sorted(code for state,code in reasons.items() if values[state])
            if assess_source_health(raw,datetime.now(timezone.utc),False) != expected:
                raise RuntimeError('Restored monitor activation classification failed')
            if expected_reason and fixture[expected_state]!=1:
                raise RuntimeError('Restored fixture reason missing')
            if values['attempts_started'] != baseline['attempts_started']+3 or values['attempts_failed'] != baseline['attempts_failed']+2:
                raise RuntimeError('Restored activation changed durable counters')

        # Fixed synthetic review hashes below are fixture evidence, never real approval.
        sql(control_sql(installation,1,'ACTIVE'))
        sql("UPDATE inventory_snapshot_state SET owner_epoch=1,last_error=null,last_success_at=now(),capture_started_at=now(),capture_completed_at=now() WHERE installation_id='"+installation+"'")
        governed('fresh',None)
        sql(control_sql(installation,2,'PAUSED'))
        governed('paused','INVENTORY_REFRESH_PAUSED')
        restart()
        governed('paused','INVENTORY_REFRESH_PAUSED')
        sql("UPDATE inventory_activation_control SET state='ACTIVE' WHERE installation_id='"+installation+"'")
        governed('activation_conflict','INVENTORY_ACTIVATION_CONFLICT')
        sql("DELETE FROM inventory_activation_control WHERE installation_id='"+installation+"'")
        governed('activation_conflict','INVENTORY_ACTIVATION_CONFLICT')
        sql(control_sql(installation,3,'ACTIVE'))
        governed('epoch_mismatch','INVENTORY_OWNER_EPOCH_MISMATCH')
        sql("UPDATE inventory_snapshot_state SET owner_epoch=3,last_success_at=now(),capture_started_at=now(),capture_completed_at=now() WHERE installation_id='"+installation+"'")
        governed('fresh',None)
        sql("UPDATE inventory_snapshot_state SET schema_fingerprint=repeat('f',64) WHERE installation_id='"+installation+"'")
        governed('activation_conflict','INVENTORY_ACTIVATION_CONFLICT')
    finally:
        sql("BEGIN; DELETE FROM inventory_activation_control WHERE installation_id='" + installation + "'; "
            "DELETE FROM outbox_event WHERE aggregate_id='" + installation + "'; "
            "DELETE FROM inventory_refresh_runtime WHERE installation_id='" + installation + "'; "
            "DELETE FROM inventory_snapshot_state WHERE installation_id='" + installation + "'; "
            "DELETE FROM inventory_publication_owner WHERE installation_id='" + installation + "'; "
            "DELETE FROM vzljot_installation WHERE id='" + installation + "'; COMMIT;")

    if retained_state(sql,installation)!=baseline_state:
        raise RuntimeError('Inventory diagnostic exercise changed retained FULL control state')


def retained_state(sql,excluded):
    tables=('inventory_publication_owner','inventory_activation_control','inventory_snapshot_state','inventory_refresh_runtime')
    parts=["SELECT '"+table+"' name,to_jsonb(t)::text payload FROM "+table+" t WHERE installation_id<>'"+excluded+"'" for table in tables]
    return sql("SELECT md5(coalesce(string_agg(name||':'||payload,'|' ORDER BY name,payload),'')) FROM ("+' UNION ALL '.join(parts)+") retained")
