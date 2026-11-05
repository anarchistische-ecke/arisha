"""Authenticated issue commands and full-row evidence for isolated image drills.

The caller owns an unreachable-source synthetic database. This module never
connects to production and never represents approval of a real UUTE mapping.
"""
import hashlib
import json

UUTE = '4a000000-0000-0000-0000-000000000001'


def require(value, message):
    if not value:
        raise RuntimeError(message)


def frozen_issues(sql):
    """Include immutable response snapshots, event links and all audit payloads."""
    result = {}
    for table, condition in (
        ('issue', 'true'), ('issue_comment', 'true'),
        ('issue_transition', 'true'), ('issue_command', 'true'),
        ('change_event', "entity_type='ISSUE'"),
        ('outbox_event', "aggregate_type='ISSUE'"),
    ):
        result[table] = json.loads(sql(
            "SELECT coalesce(json_agg(t ORDER BY t.id),'[]'::json) FROM "
            + table + ' t WHERE ' + condition))
    counts = {key: len(value) for key, value in result.items()}
    require(list(counts.values()) == [1, 1, 3, 6, 6, 6],
            'Retained issue command/audit cardinalities differ')
    issue = result['issue'][0]
    require(issue['state'] == 'IN_PROGRESS' and issue['version'] == 5
            and issue['resolved_at'] is None, 'Retained reopened issue differs')
    require(result['issue_comment'][0]['work_log'] is True,
            'Retained issue work log is missing')
    events = {row['id'] for row in result['change_event']}
    require({row['event_id'] for row in result['issue_command']} == events,
            'Issue command/event links differ')
    require({row['event_id'] for row in result['issue_comment'] + result['issue_transition']} <= events,
            'Issue timeline/event links differ')
    require({row['payload']['changeEventId'] for row in result['outbox_event']} == events,
            'Issue outbox/event links differ')
    raw = json.dumps(result, sort_keys=True, separators=(',', ':'), ensure_ascii=False).encode()
    return {'counts': counts, 'sha256': hashlib.sha256(raw).hexdigest()}


def seed_issues(drill, node, device):
    # node/device are fixed synthetic UUIDs supplied by the existing FULL fixture.
    import uuid
    node, device = str(uuid.UUID(node)), str(uuid.UUID(device))
    drill.sql("INSERT INTO uute_binding(id,node_id,review_state,mapping_source,created_at,updated_at) "
              "VALUES ('" + UUTE + "','" + node + "','REVIEWED','SYNTHETIC_DRILL',now(),now());")
    create = {'uuteId': UUTE, 'deviceId': device,
              'fields': {'description': 'Synthetic rollback issue', 'priority': 'HIGH'},
              'reason': 'Isolated image retention exercise'}
    original = drill.checked('/api/v1/issues', 'POST', create, key='isolated-retention-create')
    issue_id = original['id']
    base = '/api/v1/issues/' + issue_id
    edit = {'expectedVersion': 0, 'changeAssignee': False,
            'changes': {'requiredAction': 'Synthetic retained action'},
            'reason': 'Exercise editable issue fields'}
    edited = drill.checked(base, 'PATCH', edit, key='isolated-retention-edit')
    drill.checked(base + '/comments', 'POST', {
        'expectedVersion': 1, 'body': 'Synthetic immutable work log', 'workLog': True},
        key='isolated-retention-comment')
    for version, state in ((2, 'IN_PROGRESS'), (3, 'RESOLVED'), (4, 'IN_PROGRESS')):
        body = {'expectedVersion': version, 'state': state, 'reason': 'Synthetic workflow exercise'}
        if state == 'RESOLVED':
            body.update(resolutionSummary='Synthetic completed work', verificationResult='Synthetic checked')
        current = drill.checked(base + '/transitions', 'POST', body, key='isolated-retention-state-' + str(version))
    expected = {'id': issue_id, 'current': current,
                'replays': [('/api/v1/issues', 'POST', create, 'isolated-retention-create', original),
                            (base, 'PATCH', edit, 'isolated-retention-edit', edited)]}
    verify_issues(drill, expected)
    return expected


def verify_issues(drill, expected):
    base = '/api/v1/issues/' + expected['id']
    require(drill.checked(base) == expected['current'], 'Issue detail changed through image lifecycle')
    for path, method, body, key, response in expected['replays']:
        require(drill.checked(path, method, body, key=key) == response,
                'Issue retry did not return its original immutable response')
    comments = drill.checked(base + '/comments')['items']
    require(len(comments) == 1 and comments[0]['comment']['body'] == 'Synthetic immutable work log',
            'Issue comment API lost retained work log')
    transitions = drill.checked(base + '/transitions')['items']
    require(len(transitions) == 3 and sum(row['toState'] == 'RESOLVED' for row in transitions) == 1,
            'Issue transition API lost resolved/reopened history')
    require(len(drill.checked(base + '/history')['items']) == 6, 'Issue History API lost commands')
    listed = drill.checked('/api/v1/issues?uuteId=' + UUTE)
    require(len(listed['items']) == 1 and listed['items'][0]['id'] == expected['id'],
            'Issue scoped list lost retained relation')
    # Deliberately stale *new* command must not overwrite the retained state.
    conflict = drill.checked(base, 'PATCH', {'expectedVersion': 0, 'changeAssignee': False,
        'changes': {'description': 'Must never be committed'}, 'reason': 'Stale synthetic probe'},
        key='isolated-retention-stale', status=409)
    require(conflict['code'] == 'ISSUE_VERSION_CONFLICT', 'Issue stale-write protection differs')

