CREATE TABLE bulk_verification_preview_job (
    id uuid PRIMARY KEY,
    owner_id uuid NOT NULL REFERENCES app_user(id),
    request_key varchar(120) NOT NULL,
    request_sha256 char(64) NOT NULL CHECK (request_sha256 ~ '^[0-9a-f]{64}$'),
    source_sha256 char(64) NOT NULL CHECK (source_sha256 ~ '^[0-9a-f]{64}$'),
    preview_sha256 char(64) NOT NULL CHECK (preview_sha256 ~ '^[0-9a-f]{64}$'),
    payload_sha256 char(64) NOT NULL CHECK (payload_sha256 ~ '^[0-9a-f]{64}$'),
    format varchar(4) NOT NULL,
    has_header boolean NOT NULL,
    separator varchar(9) NOT NULL,
    total_rows integer NOT NULL CHECK (total_rows BETWEEN 1 AND 500),
    created_at timestamptz NOT NULL,
    retain_until timestamptz NOT NULL CHECK (retain_until > created_at),
    UNIQUE (owner_id, request_key),
    CHECK ((format = 'CSV' AND separator IN ('comma', 'semicolon')) OR (format = 'XLSX' AND separator = ''))
);

CREATE INDEX ix_bulk_verification_preview_owner
    ON bulk_verification_preview_job (owner_id, created_at DESC, id DESC);
CREATE INDEX ix_bulk_verification_preview_retention
    ON bulk_verification_preview_job (retain_until, id);

CREATE TABLE bulk_verification_preview_payload (
    job_id uuid PRIMARY KEY REFERENCES bulk_verification_preview_job(id),
    source_bytes bytea NOT NULL CHECK (octet_length(source_bytes) BETWEEN 1 AND 1048576),
    preview_json text NOT NULL CHECK (octet_length(preview_json) BETWEEN 1 AND 2097152)
);

CREATE TRIGGER bulk_verification_preview_job_immutable
    BEFORE UPDATE OR DELETE ON bulk_verification_preview_job
    FOR EACH ROW EXECUTE FUNCTION reject_change_event_mutation();
CREATE TRIGGER bulk_verification_preview_payload_immutable
    BEFORE UPDATE ON bulk_verification_preview_payload
    FOR EACH ROW EXECUTE FUNCTION reject_change_event_mutation();

CREATE FUNCTION enforce_bulk_verification_preview_retention()
RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM bulk_verification_preview_job WHERE id = OLD.job_id AND retain_until <= CURRENT_TIMESTAMP
    ) THEN
        RAISE EXCEPTION 'Bulk verification preview is still retained';
    END IF;
    RETURN OLD;
END;
$$;

CREATE TRIGGER bulk_verification_preview_payload_retained
    BEFORE DELETE ON bulk_verification_preview_payload
    FOR EACH ROW EXECUTE FUNCTION enforce_bulk_verification_preview_retention();

-- DELETE takes the needed row locks under the runtime role's existing grants.
CREATE FUNCTION purge_expired_bulk_verification_previews()
RETURNS void LANGUAGE sql AS $$
    DELETE FROM bulk_verification_preview_payload
    WHERE job_id IN (
        SELECT p.job_id
        FROM bulk_verification_preview_payload p JOIN bulk_verification_preview_job j ON j.id = p.job_id
        WHERE j.retain_until <= CURRENT_TIMESTAMP
        ORDER BY j.retain_until, j.id
        LIMIT 100
    );
$$;
