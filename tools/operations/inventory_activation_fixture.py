"""Synthetic audit/control rows for disposable drills; never live review or activation."""
import hashlib
import json
import re
import uuid


def control_sql(installation, epoch, state, fingerprint='b' * 64):
    installation = str(uuid.UUID(installation))
    if type(epoch) is not int or epoch < 1 or state not in ('ACTIVE', 'PAUSED') or not re.fullmatch('[a-f0-9]{64}', fingerprint):
        raise ValueError('Invalid activation fixture')
    review = dict(version='inventory-fixture-handoff-v1', mapping='inventory-topology-v1',
                  scope='COMPLETE_TOPOLOGY_INCLUDING_HIDDEN_EXCLUDED_AND_MULTIPLE_ATTACHMENTS',
                  dates='PRESERVE_LOCAL_TIMESTAMP_AND_PROJECT_LOCAL_DATE_WITHOUT_ZONE_CONVERSION',
                  rollback='PAUSE_REFRESH_RETAIN_FULL_OWNER_REQUIRE_COMPATIBLE_IMAGE', maxRowsPerGroup=10000,
                  evidenceSha256='a' * 64, applicationImageSha256='c' * 64,
                  compatibleRollbackImageSha256='d' * 64, compatibilityEvidenceSha256='e' * 64)
    policy = hashlib.sha256('|'.join([review['version'], installation, review['mapping'], review['scope'],
        review['dates'], review['rollback'], str(review['maxRowsPerGroup']), fingerprint,
        review['evidenceSha256'], review['applicationImageSha256'], review['compatibleRollbackImageSha256'],
        review['compatibilityEvidenceSha256']]).encode()).hexdigest()
    event, outbox = str(uuid.uuid4()), str(uuid.uuid4())
    event_type = ('INVENTORY_OWNERSHIP_HANDED_OFF' if epoch == 1 and state == 'ACTIVE' else
                  'INVENTORY_REFRESH_PAUSED' if state == 'PAUSED' else 'INVENTORY_REFRESH_RESUMED')
    after = dict(owner='FULL', epoch=epoch, state=state, policyHash=policy)
    metadata = review | dict(fixtureOnly=True, actorKind='FIXTURE_PRINCIPAL', projectionFingerprint=fingerprint)
    # Only internally constructed fixed strings/JSON and validated identities enter this SQL.
    return f"""BEGIN;
UPDATE inventory_publication_owner SET epoch={epoch},owner='FULL' WHERE installation_id='{installation}';
INSERT INTO change_event(id,entity_type,entity_id,event_type,source,occurred_at,precision,observed_at,after_values,metadata)
VALUES ('{event}','INVENTORY_OWNERSHIP','{installation}','{event_type}','APPLICATION',now(),'EXACT',now(),
        '{json.dumps(after)}'::jsonb,'{json.dumps(metadata)}'::jsonb);
INSERT INTO outbox_event(id,event_type,aggregate_type,aggregate_id,payload,created_at)
VALUES ('{outbox}','{event_type}','INVENTORY_OWNERSHIP','{installation}',
        '{json.dumps(dict(changeEventId=event, ownerEpoch=epoch, policyHash=policy))}'::jsonb,now());
INSERT INTO inventory_activation_control(installation_id,owner_epoch,state,policy_hash,reviewed_fingerprint,review,last_event_id,updated_at)
VALUES ('{installation}',{epoch},'{state}','{policy}','{fingerprint}','{json.dumps(review)}'::jsonb,'{event}',now())
ON CONFLICT(installation_id) DO UPDATE SET owner_epoch=excluded.owner_epoch,state=excluded.state,
policy_hash=excluded.policy_hash,reviewed_fingerprint=excluded.reviewed_fingerprint,review=excluded.review,
last_event_id=excluded.last_event_id,updated_at=excluded.updated_at;
COMMIT;"""
