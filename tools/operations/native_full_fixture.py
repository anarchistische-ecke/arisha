"""Synthetic retained FULL data; never a source mapping or owner decision.

The native ownership/audit/control rows are created by authenticated application
requests, not by this fixture. These INSERTs run only in the generated drill DB.
"""
import re
import uuid

INSTALLATION = '25dddb59-781d-48c4-9c2d-8f090b5b5df1'
DEVICE = '41000000-0000-0000-0000-000000000001'
NODE = '42000000-0000-0000-0000-000000000001'
HIDDEN_NODE = '42000000-0000-0000-0000-000000000002'
ADDRESS = '43000000-0000-0000-0000-000000000001'
EVENT = '44000000-0000-0000-0000-000000000001'
CHANGED = '44000000-0000-0000-0000-000000000002'
POINTER = 'full-fixture-readings-v1'
FINGERPRINT = 'b' * 64
EXPECTED_DEVICE = {'id': DEVICE, 'vzljotDeviceId': 9401, 'name': '=FULL FIXTURE',
    'serial': 'FULL-1', 'type': 'Синтетический прибор', 'modification': 'Тест',
    'lastVerificationDate': '2026-09-01', 'nextVerificationDate': None,
    'attachmentCount': 2, 'primaryAddress': 'Fixture / address', 'sourceUpdatedAt': None}


def fixture_binding(installation, fingerprint):
    if (not isinstance(installation,str) or str(uuid.UUID(installation))!=installation
            or not isinstance(fingerprint,str) or re.fullmatch('[a-f0-9]{64}',fingerprint) is None):
        raise ValueError('Invalid fixture installation/fingerprint binding')
    return installation,fingerprint


def identity_sql(user, password_hash, installation=INSTALLATION, fingerprint=FINGERPRINT):
    installation,fingerprint=fixture_binding(installation,fingerprint)
    user = str(uuid.UUID(user))
    if not password_hash.startswith('$argon2id$') or "'" in password_hash:
        raise ValueError('Invalid synthetic password hash')
    return f"""
    INSERT INTO app_user(id,username,display_name,password_hash,force_password_change,
        password_changed_at,created_at,updated_at)
    VALUES ('{user}','full-drill','Synthetic FULL drill','{password_hash}',false,now(),now(),now());
    INSERT INTO user_role(user_id,role_code,granted_at) VALUES ('{user}','ADMINISTRATOR',now());
    INSERT INTO vzljot_installation(id,installation_code,database_product,schema_fingerprint,
        recognized_mapping_version,read_enabled,write_enabled,created_at,updated_at)
    VALUES ('{installation}','SYNTHETIC-FULL-DRILL','Microsoft SQL Server','{fingerprint}',
        'inventory-topology-v1',true,false,now(),now());
    INSERT INTO inventory_publication_owner(installation_id,owner,epoch,updated_at)
    VALUES ('{installation}','PILOT',0,now());
    """


def retained_sql(installation=INSTALLATION, fingerprint=FINGERPRINT):
    installation,fingerprint=fixture_binding(installation,fingerprint)
    # Fixed source values are independent of responses under verification.
    return f"""
    INSERT INTO vz_address_ref(id,installation_id,external_address_id,name,canonical_full_path,
        source_hash,observed_at,last_seen_at,source_payload)
    VALUES ('{ADDRESS}','{installation}',20,'address','Fixture / address','{'a'*64}',
        '2026-10-01T00:00:00Z','2026-10-01T00:00:00Z','{{"fixture":true,"localTimestamp":"2026-09-01T00:00:00"}}');
    INSERT INTO vz_node_ref(id,installation_id,external_node_id,address_id,name,hidden,
        source_hash,observed_at,last_seen_at,source_payload) VALUES
    ('{NODE}','{installation}',11,'{ADDRESS}','visible',false,'{'a'*64}','2026-10-01T00:00:00Z','2026-10-01T00:00:00Z','{{"fixture":true}}'),
    ('{HIDDEN_NODE}','{installation}',12,null,'hidden',true,'{'a'*64}','2026-10-01T00:00:00Z','2026-10-01T00:00:00Z','{{"fixture":true}}');
    INSERT INTO vz_device_ref(id,installation_id,external_device_id,name,normalized_name,serial,
        normalized_serial,type_name,modification_name,last_verification_date,source_hash,
        observed_at,last_seen_at,source_payload) VALUES
    ('{DEVICE}','{installation}',9401,'=FULL FIXTURE','=full fixture','FULL-1','full-1',
        'Синтетический прибор','Тест','2026-09-01','{'a'*64}','2026-10-01T00:00:00Z','2026-10-01T00:00:00Z','{{"fixture":true}}'),
    ('41000000-0000-0000-0000-000000000002','{installation}',9402,'unattached','unattached',null,null,
        null,null,null,'{'a'*64}','2026-10-01T00:00:00Z','2026-10-01T00:00:00Z','{{"fixture":true}}');
    INSERT INTO vz_node_equip_ref(id,installation_id,external_node_equip_id,node_id,device_id,
        source_hash,observed_at,last_seen_at,source_payload,active) VALUES
    ('45000000-0000-0000-0000-000000000001','{installation}',31,'{NODE}','{DEVICE}',
        '{'a'*64}','2026-10-01T00:00:00Z','2026-10-01T00:00:00Z','{{"fixture":true}}',true),
    ('45000000-0000-0000-0000-000000000002','{installation}',32,'{HIDDEN_NODE}','{DEVICE}',
        '{'a'*64}','2026-10-01T00:00:00Z','2026-10-01T00:00:00Z','{{"fixture":true}}',true),
    ('45000000-0000-0000-0000-000000000003','{installation}',29,'{HIDDEN_NODE}','{DEVICE}',
        '{'a'*64}','2026-09-01T00:00:00Z','2026-09-01T00:00:00Z','{{"fixture":true}}',false);
    INSERT INTO vz_measure_scheme_ref(id,installation_id,external_measure_scheme_id,node_id,
        external_scheme_definition_id,external_node_equip_id,name,excluded,source_hash,
        observed_at,last_seen_at,source_payload)
    VALUES ('46000000-0000-0000-0000-000000000001','{installation}',41,'{NODE}',51,31,
        'excluded scheme',true,'{'a'*64}','2026-10-01T00:00:00Z','2026-10-01T00:00:00Z','{{"fixture":true}}');
    INSERT INTO change_event(id,entity_type,entity_id,event_type,source,occurred_at,precision,observed_at,after_values,metadata) VALUES
    ('{EVENT}','DEVICE','{DEVICE}','SOURCE_FIRST_OBSERVED','VZLJOT_EXTERNAL','2026-09-01T00:00:00Z',
        'OBSERVATION_ONLY','2026-09-01T00:00:00Z','{{"externalDeviceId":9401,"name":"=FULL FIXTURE","attachments":[]}}','{{"fixture":true}}'),
    ('{CHANGED}','DEVICE','{DEVICE}','SOURCE_CHANGED','VZLJOT_EXTERNAL','2026-10-01T00:00:00Z',
        'OBSERVATION_ONLY','2026-10-01T00:00:00Z','{{"externalDeviceId":9401,"name":"=FULL FIXTURE","attachments":[{{"externalNodeId":11}},{{"externalNodeId":12}}]}}','{{"fixture":true}}');
    INSERT INTO outbox_event(id,event_type,aggregate_type,aggregate_id,payload,created_at)
    VALUES ('47000000-0000-0000-0000-000000000001','SOURCE_CHANGED','DEVICE','{DEVICE}',
        '{{"changeEventId":"{CHANGED}","fixture":true}}','2026-10-01T00:00:00Z');
    INSERT INTO device_attachment_interval(id,device_id,node_id,source_node_equip_id,valid_from,
        valid_to,observed_at,precision,source,opening_event_id,closing_event_id) VALUES
    ('48000000-0000-0000-0000-000000000001','{DEVICE}','{NODE}',31,'2026-10-01T00:00:00Z',null,
        '2026-10-01T00:00:00Z','POLLING_DETECTED','VZLJOT_EXTERNAL','{CHANGED}',null),
    ('48000000-0000-0000-0000-000000000002','{DEVICE}','{HIDDEN_NODE}',32,'2026-10-01T00:00:00Z',null,
        '2026-10-01T00:00:00Z','POLLING_DETECTED','VZLJOT_EXTERNAL','{CHANGED}',null),
    ('48000000-0000-0000-0000-000000000003','{DEVICE}','{HIDDEN_NODE}',29,'2026-09-01T00:00:00Z','2026-10-01T00:00:00Z',
        '2026-10-01T00:00:00Z','POLLING_DETECTED','VZLJOT_EXTERNAL','{EVENT}','{CHANGED}');
    INSERT INTO inventory_snapshot_state(installation_id,attempt_id,generation,last_attempt_at,
        last_success_at,content_hash,schema_fingerprint,capture_started_at,capture_completed_at,owner_epoch)
    VALUES ('{installation}','49000000-0000-0000-0000-000000000001',2,'2026-10-01T00:00:00Z','2026-10-01T00:00:00Z',
        '{'a'*64}','{fingerprint}','2026-10-01T00:00:00Z','2026-10-01T00:00:00Z',1);
    INSERT INTO inventory_refresh_runtime(installation_id,owner_epoch,attempt_id,started_at,
        next_attempt_at,completed_at,last_duration_ms,started_count,success_count,failure_count,expired_count)
    VALUES ('{installation}',1,'49000000-0000-0000-0000-000000000001','2026-10-01T00:00:00Z',
        '2026-10-01T00:02:00Z','2026-10-01T00:00:00Z',200,3,2,1,1);
    INSERT INTO pilot_snapshot(version,installation_id,schema_fingerprint,period_start,period_end,captured_at)
    VALUES ('{POINTER}','{installation}','{fingerprint}','2026-09-01T00:00:00Z','2026-09-02T00:00:00Z','2026-10-01T00:00:00Z');
    INSERT INTO pilot_reading(snapshot_version,device_id,source_key,source_time,t1)
    VALUES ('{POINTER}','{DEVICE}',1,'2026-09-01T00:00:00Z',12.34);
    INSERT INTO pilot_refresh_status(id,last_attempt_at,last_success_at,current_snapshot_version)
    VALUES (1,'2026-10-01T00:00:00Z','2026-10-01T00:00:00Z','{POINTER}');
    """
