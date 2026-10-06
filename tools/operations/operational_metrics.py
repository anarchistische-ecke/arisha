"""Strict, identity-free V16 application aggregates for the independent host monitor."""
from datetime import datetime
import math

HTTP = frozenset('requests serverErrors meanDurationMs maxDurationMs'.split())
JVM = frozenset('heapUsedBytes heapMaxBytes liveThreads uptimeSeconds startedAtEpochSeconds cpuUsage'.split())
INVENTORY = frozenset('available fullOwners owner_conflict activation_conflict paused epoch_mismatch '
                      'never_refreshed clock_invalid failed snapshot_invalid stale fresh'.split())
QUEUE_COUNTS = frozenset('queued running failedLastDay succeededLastDay cancelledLastDay staleRunning'.split())
QUEUE_AGES = frozenset({'oldestQueuedAgeSeconds', 'oldestRunningAgeSeconds'})
REASONS = frozenset('INVENTORY_OWNER_CONFLICT INVENTORY_ACTIVATION_CONFLICT INVENTORY_EPOCH_MISMATCH '
                    'INVENTORY_NEVER_REFRESHED INVENTORY_CLOCK_INVALID INVENTORY_FAILED '
                    'INVENTORY_SNAPSHOT_INVALID INVENTORY_STALE INVENTORY_DIAGNOSTICS_UNAVAILABLE '
                    'EXPORT_WORKER_STALE EXPORT_QUEUE_STALE HTTP_SERVER_ERRORS'.split())
INCIDENT_CODES = frozenset('APP_' + code for code in REASONS)
OBSERVATION_CODES = frozenset({'APP_TELEMETRY_MISSING', 'APP_TELEMETRY_STALE',
                             'APP_TELEMETRY_CLOCK_INVALID', 'APP_TELEMETRY_UNAVAILABLE'})

SQL = """SELECT json_build_object(
  'sampledAt', (SELECT sampled_at FROM operational_telemetry ORDER BY sampled_at DESC LIMIT 1),
  'sampleAgeSeconds', (SELECT extract(epoch FROM CURRENT_TIMESTAMP-sampled_at)
                      FROM operational_telemetry ORDER BY sampled_at DESC LIMIT 1),
  'snapshot', (SELECT payload FROM operational_telemetry ORDER BY sampled_at DESC LIMIT 1),
  'delivery', (SELECT json_build_object(
    'pending',count(*), 'retrying',count(*) FILTER(WHERE attempt_count>0),
    'due',count(*) FILTER(WHERE next_attempt_at<=CURRENT_TIMESTAMP
                         AND (claim_until IS NULL OR claim_until<=CURRENT_TIMESTAMP)),
    'oldestPendingAgeSeconds',CASE WHEN min(created_at)<=CURRENT_TIMESTAMP
      THEN extract(epoch FROM CURRENT_TIMESTAMP-min(created_at)) ELSE NULL END)
    FROM operational_alert WHERE delivered_at IS NULL AND superseded_at IS NULL))"""


def number(value, signed=False):
    try:
        return type(value) in (int, float) and math.isfinite(value) and (signed or value >= 0)
    except OverflowError:
        return False


def counter(value):
    return type(value) is int and 0 <= value <= 2**63-1


def timestamp(value):
    if not isinstance(value, str) or len(value) > 40:
        raise ValueError('Invalid aggregate timestamp')
    parsed = datetime.fromisoformat(value.replace('Z', '+00:00'))
    if parsed.tzinfo is None:
        raise ValueError('Missing aggregate timestamp offset')
    return parsed


def metrics(value, keys):
    if not isinstance(value, dict) or set(value) != keys:
        raise ValueError('Invalid metric keys')
    for metric in value.values():
        if not isinstance(metric, dict) or type(metric.get('available')) is not bool:
            raise ValueError('Invalid metric availability')
        if metric['available']:
            if set(metric) != {'available', 'value'} or not number(metric['value']):
                raise ValueError('Invalid available metric')
        elif set(metric) not in ({'available'}, {'available', 'value'}) or metric.get('value') is not None:
            raise ValueError('Unavailable metric has a value')


def parse(value):
    if not isinstance(value, dict) or set(value) != {'sampledAt', 'sampleAgeSeconds', 'snapshot', 'delivery'}:
        raise ValueError('Invalid operational aggregate')
    delivery = value['delivery']
    if not isinstance(delivery, dict) or set(delivery) != {'pending', 'retrying', 'due', 'oldestPendingAgeSeconds'}:
        raise ValueError('Invalid delivery aggregate')
    if any(not counter(delivery[k]) for k in ('pending', 'retrying', 'due')) or any(
            delivery[k] > delivery['pending'] for k in ('retrying', 'due')):
        raise ValueError('Invalid delivery counters')
    if delivery['oldestPendingAgeSeconds'] is not None and not number(delivery['oldestPendingAgeSeconds']):
        raise ValueError('Invalid delivery age')
    snapshot = value['snapshot']
    if snapshot is None:
        if value['sampledAt'] is not None or value['sampleAgeSeconds'] is not None:
            raise ValueError('Missing sample has a timestamp')
        return value
    sampled = timestamp(value['sampledAt'])
    if not number(value['sampleAgeSeconds'], signed=True):
        raise ValueError('Invalid sample age')
    required = {'sampledAt', 'state', 'http', 'jvm', 'jobs', 'outboxPending', 'inventory', 'reasonCodes'}
    if not isinstance(snapshot, dict) or set(snapshot) not in (required, required | {'outboxOldestAgeSeconds'}):
        raise ValueError('Invalid snapshot keys')
    if timestamp(snapshot['sampledAt']) != sampled:
        raise ValueError('Snapshot timestamp differs from its database key')
    metrics(snapshot['http'], HTTP)
    metrics(snapshot['jvm'], JVM)
    metrics(snapshot['inventory'], INVENTORY)
    if not isinstance(snapshot['jobs'], dict) or set(snapshot['jobs']) != {'readings', 'inventory'}:
        raise ValueError('Invalid queue keys')
    for queue in snapshot['jobs'].values():
        if not isinstance(queue, dict) or not QUEUE_COUNTS <= set(queue) <= QUEUE_COUNTS | QUEUE_AGES:
            raise ValueError('Invalid queue fields')
        if any(not counter(queue[k]) for k in QUEUE_COUNTS) or queue['staleRunning'] > queue['running']:
            raise ValueError('Invalid queue counters')
        if any(queue.get(k) is not None and not number(queue[k]) for k in QUEUE_AGES):
            raise ValueError('Invalid queue age')
    if not counter(snapshot['outboxPending']) or (snapshot.get('outboxOldestAgeSeconds') is not None
                                                 and not number(snapshot['outboxOldestAgeSeconds'])):
        raise ValueError('Invalid outbox aggregate')
    reasons = snapshot['reasonCodes']
    if not isinstance(reasons, list) or any(not isinstance(code, str) or code not in REASONS for code in reasons) or len(reasons) != len(set(reasons)):
        raise ValueError('Invalid operational reason codes')
    expected = 'UNKNOWN' if 'INVENTORY_DIAGNOSTICS_UNAVAILABLE' in reasons else 'WARNING' if reasons else 'OK'
    if snapshot['state'] != expected:
        raise ValueError('State disagrees with reason codes')
    derived = set()
    available = snapshot['inventory']['available']
    if not available['available'] or available['value'] != 1:
        derived.add('INVENTORY_DIAGNOSTICS_UNAVAILABLE')
    else:
        for key in INVENTORY - {'available', 'fullOwners', 'paused', 'fresh'}:
            metric = snapshot['inventory'][key]
            if metric['available'] and metric['value'] > 0:
                derived.add('INVENTORY_' + key.upper())
    if any(q['staleRunning'] for q in snapshot['jobs'].values()):
        derived.add('EXPORT_WORKER_STALE')
    if any(q.get('oldestQueuedAgeSeconds') is not None and q['oldestQueuedAgeSeconds'] >= 300
           for q in snapshot['jobs'].values()):
        derived.add('EXPORT_QUEUE_STALE')
    if derived != set(reasons) - {'HTTP_SERVER_ERRORS'}:
        raise ValueError('Reasons disagree with observed aggregates')
    return value


def assess(value, elapsed):
    """Use database sample age plus host elapsed time; unknown is never recovery."""
    if value is None or elapsed >= 180:
        return ['APP_TELEMETRY_UNAVAILABLE'], True
    if elapsed < -30:
        return ['APP_TELEMETRY_CLOCK_INVALID'], True
    snapshot = value['snapshot']
    if snapshot is None:
        return ['APP_TELEMETRY_MISSING'], True
    if value['sampleAgeSeconds'] < -30:
        return ['APP_TELEMETRY_CLOCK_INVALID'], True
    if value['sampleAgeSeconds'] + max(0, elapsed) >= 180:
        return ['APP_TELEMETRY_STALE'], True
    reasons = snapshot['reasonCodes']
    # Keep earlier incidents when the current sample cannot observe their lane.
    unknown = 'INVENTORY_DIAGNOSTICS_UNAVAILABLE' in reasons or any(
        not metric['available'] for metric in (snapshot['http']['serverErrors'], snapshot['jvm']['startedAtEpochSeconds']))
    return sorted('APP_' + code for code in reasons), unknown
