-- V32: Bulk verification confirmation receipts (append-only).

ALTER TABLE bulk_verification_execution_plan
    ADD CONSTRAINT uq_bulk_verification_execution_plan_identity
    UNIQUE (id, preview_id, owner_id);

CREATE TABLE bulk_verification_confirmation (
    id                        uuid PRIMARY KEY,
    plan_id                   uuid NOT NULL,
    preview_id                uuid NOT NULL,
    owner_id                  uuid NOT NULL,
    request_key               varchar(120) NOT NULL,
    request_sha256            char(64) NOT NULL,
    write_contract_sha256     char(64) NOT NULL,
    reason                    varchar(500) NOT NULL,
    reauthenticated_at        timestamptz NOT NULL,
    confirmed_at              timestamptz NOT NULL,
    CONSTRAINT fk_bulk_verification_confirmation_plan
        FOREIGN KEY (plan_id, preview_id, owner_id)
        REFERENCES bulk_verification_execution_plan (id, preview_id, owner_id),
    CONSTRAINT uq_bulk_verification_confirmation_plan
        UNIQUE (plan_id),
    CONSTRAINT uq_bulk_verification_confirmation_request
        UNIQUE (owner_id, request_key),
    CONSTRAINT ck_bulk_verification_confirmation_request_key_shape
        CHECK (request_key ~ '^[A-Za-z0-9._:-]{1,120}$'),
    CONSTRAINT ck_bulk_verification_confirmation_request_sha256_lowerhex
        CHECK (request_sha256 ~ '^[0-9a-f]{64}$'),
    CONSTRAINT ck_bulk_verification_confirmation_write_contract_hash
        CHECK (write_contract_sha256 ~ '^[0-9a-f]{64}$'),
    CONSTRAINT ck_bulk_verification_confirmation_reason_nonblank
        CHECK (btrim(reason) <> ''),
    CONSTRAINT ck_bulk_verification_confirmation_time_order
        CHECK (confirmed_at >= reauthenticated_at)
);

CREATE TRIGGER reject_bulk_verification_confirmation_mutation
    BEFORE UPDATE OR DELETE ON bulk_verification_confirmation
    FOR EACH ROW
    EXECUTE FUNCTION reject_change_event_mutation();
