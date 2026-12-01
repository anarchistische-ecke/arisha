ALTER TABLE bulk_verification_preview_job ADD UNIQUE (id, owner_id);

CREATE TABLE bulk_verification_execution_plan (
    id UUID PRIMARY KEY,
    preview_id UUID NOT NULL,
    owner_id UUID NOT NULL REFERENCES app_user(id),
    request_key varchar(120) NOT NULL,
    preview_sha256 char(64) NOT NULL CHECK (preview_sha256 ~ '^[0-9a-f]{64}$'),
    source_sha256 char(64) NOT NULL CHECK (source_sha256 ~ '^[0-9a-f]{64}$'),
    plan_sha256 char(64) NOT NULL CHECK (plan_sha256 ~ '^[0-9a-f]{64}$'),
    payload_sha256 char(64) NOT NULL CHECK (payload_sha256 ~ '^[0-9a-f]{64}$'),
    payload_json text NOT NULL CHECK (octet_length(payload_json) BETWEEN 1 AND 2097152),
    created_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    total_ready integer NOT NULL CHECK (total_ready BETWEEN 1 AND 500),
    FOREIGN KEY (preview_id, owner_id) REFERENCES bulk_verification_preview_job(id, owner_id),
    CONSTRAINT bulk_verification_execution_plan_expiry_check
        CHECK (expires_at = created_at + interval '10 minutes'),
    CONSTRAINT bulk_verification_execution_plan_owner_request_key_key
        UNIQUE (owner_id, request_key)
);

CREATE INDEX bulk_verification_execution_plan_preview_id_idx
    ON bulk_verification_execution_plan (preview_id);

CREATE TRIGGER bulk_verification_execution_plan_append_only
    BEFORE UPDATE OR DELETE ON bulk_verification_execution_plan
    FOR EACH ROW EXECUTE FUNCTION reject_change_event_mutation();
