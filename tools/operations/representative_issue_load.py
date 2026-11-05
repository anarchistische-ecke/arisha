"""Synthetic issue corpus and authenticated commands during inventory/export load.

Eight imported fixture issues per reviewed synthetic UUTE provide a deliberately
dense test distribution, not an estimate of the owner's real issue volume.
"""
import json

from representative_fixture import USERS, topology_id
from issue_retention_fixture import require

BASELINE = 366 * 8
REPEATS = 10


def seed(sql):
    # The enclosing drill verifies ownership of its generated DB before SQL.
    sql("""
      INSERT INTO user_role(user_id,role_code,granted_at)
      SELECT id,'OPERATOR',now() FROM app_user WHERE username LIKE 'load-user-%';
      INSERT INTO issue(id,uute_binding_id,state,field_values,detected_at,resolved_at,
                        origin,created_at,updated_at)
      SELECT md5('issue-load/'||n||'/'||j)::uuid,
        md5('representative/uute/'||n)::uuid,
        CASE WHEN j%4=0 THEN 'RESOLVED' ELSE 'OPEN' END,
        jsonb_build_object('description','Synthetic imported issue '||n||'/'||j,
          'priority',CASE WHEN j%3=0 THEN 'HIGH' ELSE 'NORMAL' END,
          'dueDate','2026-01-01') || CASE WHEN j%4=0 THEN
          jsonb_build_object('resolutionSummary','Synthetic retained resolution') ELSE '{}'::jsonb END,
        '2026-01-01T00:00:00Z',CASE WHEN j%4=0 THEN '2026-01-02T00:00:00Z'::timestamptz END,
        'IMPORT','2026-01-01T00:00:00Z','2026-01-02T00:00:00Z'
      FROM generate_series(1,366) n CROSS JOIN generate_series(1,8) j;
      ANALYZE issue;
    """)
    require(int(sql('SELECT count(*) FROM issue')) == BASELINE, 'Issue load corpus is incomplete')


def exercise(session, index, repeat):
    times = {}
    def request(route, path, method='GET', body=None, key=None):
        result, elapsed = session.request(path, method, body, key=key)
        times[route] = elapsed
        return result
    uute = topology_id('uute', index + 1)
    prefix = 'representative-issue-' + str(index) + '-' + str(repeat)
    body = {'uuteId': uute, 'fields': {'description': prefix, 'priority': 'HIGH'},
            'reason': 'Synthetic concurrent issue workload'}
    created = request('issueCreate', '/api/v1/issues', 'POST', body, prefix + '-create')
    require(created['uuteId'] == uute and created['state'] == 'OPEN' and created['version'] == 0,
            'Concurrent issue creation differs')
    base = '/api/v1/issues/' + created['id']
    edited = request('issueEdit', base, 'PATCH', {
        'expectedVersion': 0, 'changes': {'requiredAction': prefix + '-action'},
        'changeAssignee': False, 'reason': 'Synthetic action update'}, prefix + '-edit')
    require(edited['version'] == 1 and edited['fields']['requiredAction'] == prefix + '-action',
            'Concurrent issue edit differs')
    comment = request('issueComment', base + '/comments', 'POST', {
        'expectedVersion': 1, 'body': prefix + '-work', 'workLog': True}, prefix + '-comment')
    require(comment['issueVersion'] == 2 and comment['body'] == prefix + '-work',
            'Concurrent issue work log differs')
    transitioned = request('issueTransition', base + '/transitions', 'POST', {
        'expectedVersion': 2, 'state': 'IN_PROGRESS', 'reason': 'Synthetic work started'}, prefix + '-state')
    require(transitioned['version'] == 3 and transitioned['state'] == 'IN_PROGRESS',
            'Concurrent issue transition differs')
    replay = request('issueRetry', '/api/v1/issues', 'POST', body, prefix + '-create')
    require(replay == created, 'Concurrent issue retry changed its original response')
    require(request('issueDetail', base) == transitioned, 'Concurrent issue detail differs')
    listed = request('issueList', '/api/v1/issues?limit=50&uuteId=' + uute)
    require(listed['totalEstimate'] == 9 + repeat and len(listed['items']) == 9 + repeat,
            'Scoped issue load list lost/duplicated a command')
    rollup = request('issueRollup', '/api/v1/issues/rollups?entityType=UUTE&ids=' + uute)['items'][0]
    require(rollup['totalCount'] == 9 + repeat and rollup['openCount'] == 7 + repeat
            and rollup['resolvedCount'] == 2 and rollup['previewedActiveCount'] == 5
            and rollup['activeHasMore'] is True, 'Concurrent issue summary counts differ')
    history = request('issueHistory', base + '/history')['items']
    require(len(history) == 4, 'Concurrent issue History lost or duplicated a retry')
    comments = request('issueComments', base + '/comments')['items']
    require(len(comments) == 1 and comments[0]['comment']['id'] == comment['id'],
            'Concurrent issue comments differ')
    return times


def reconcile(sql):
    counts = json.loads(sql("""SELECT json_build_object(
      'issues',(SELECT count(*) FROM issue),
      'applicationIssues',(SELECT count(*) FROM issue WHERE origin='APPLICATION'),
      'versionThree',(SELECT count(*) FROM issue WHERE origin='APPLICATION' AND version=3 AND state='IN_PROGRESS'),
      'comments',(SELECT count(*) FROM issue_comment),
      'transitions',(SELECT count(*) FROM issue_transition),
      'commands',(SELECT count(*) FROM issue_command),
      'history',(SELECT count(*) FROM change_event WHERE entity_type='ISSUE'),
      'outbox',(SELECT count(*) FROM outbox_event WHERE aggregate_type='ISSUE'),
      'commandEventLinks',(SELECT count(*) FROM issue_command c JOIN change_event e
        ON e.id=c.event_id AND e.entity_type='ISSUE' AND e.entity_id=c.issue_id),
      'outboxEventLinks',(SELECT count(*) FROM outbox_event o JOIN change_event e
        ON e.id=(o.payload->>'changeEventId')::uuid WHERE o.aggregate_type='ISSUE' AND e.entity_type='ISSUE'))"""))
    total = USERS * REPEATS
    expected = dict(issues=BASELINE+total, applicationIssues=total, versionThree=total,
                    comments=total, transitions=total, commands=4*total, history=4*total,
                    outbox=4*total, commandEventLinks=4*total, outboxEventLinks=4*total)
    require(counts == expected, 'Concurrent issue commands/evidence did not reconcile')
    return {'validationData':'SYNTHETIC','baselineIssues':BASELINE,'counts':counts,
            'replayedCreates':total,'commandsPerNewIssue':4,'allCommandsReconciled':True}
