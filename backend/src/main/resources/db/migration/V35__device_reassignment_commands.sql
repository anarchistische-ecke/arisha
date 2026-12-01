CREATE TABLE device_reassignment_command (
    id uuid PRIMARY KEY,
    owner_id uuid NOT NULL,
    device_id uuid NOT NULL,
    request_key varchar(120) NOT NULL,
    request_sha256 char(64) NOT NULL,
    plan_sha256 char(64) NOT NULL,
    contract_sha256 char(64) NOT NULL,
    plan_json text NOT NULL,
    reauthenticated_at timestamptz NOT NULL,
    confirmed_at timestamptz NOT NULL,
    CONSTRAINT device_reassignment_command_owner_id_fkey
        FOREIGN KEY (owner_id) REFERENCES app_user (id),
    CONSTRAINT device_reassignment_command_device_id_fkey
        FOREIGN KEY (device_id) REFERENCES vz_device_ref (id),
    CONSTRAINT device_reassignment_command_request_key_check
        CHECK (request_key ~ '^[A-Za-z0-9._:-]{1,120}$'),
    CONSTRAINT device_reassignment_command_request_sha256_check
        CHECK (request_sha256 ~ '^[0-9a-f]{64}$'),
    CONSTRAINT device_reassignment_command_plan_sha256_check
        CHECK (plan_sha256 ~ '^[0-9a-f]{64}$'),
    CONSTRAINT device_reassignment_command_contract_sha256_check
        CHECK (contract_sha256 ~ '^[0-9a-f]{64}$'),
    CONSTRAINT device_reassignment_command_plan_json_check
        CHECK (octet_length(plan_json) BETWEEN 1 AND 262144),
    CONSTRAINT device_reassignment_command_confirmed_at_check
        CHECK (confirmed_at >= reauthenticated_at)
);

CREATE UNIQUE INDEX device_reassignment_command_owner_request_key_idx
    ON device_reassignment_command (owner_id, request_key);

CREATE UNIQUE INDEX device_reassignment_command_active_device_idx
    ON device_reassignment_command (device_id);

CREATE TRIGGER device_reassignment_command_no_mutation
    BEFORE UPDATE OR DELETE ON device_reassignment_command
    FOR EACH ROW EXECUTE FUNCTION reject_change_event_mutation();
