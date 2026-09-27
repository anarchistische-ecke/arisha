CREATE TABLE reading_export_job (
    id uuid PRIMARY KEY,
    device_id uuid NOT NULL REFERENCES vz_device_ref(id),
    requested_by uuid NOT NULL REFERENCES app_user(id),
    idempotency_key varchar(120) NOT NULL,
    request_hash char(64) NOT NULL,
    parameters jsonb NOT NULL,
    source_snapshot jsonb NOT NULL,
    state varchar(20) NOT NULL CHECK (state IN ('QUEUED', 'RUNNING', 'SUCCEEDED', 'FAILED', 'CANCELLED')),
    progress_current bigint NOT NULL DEFAULT 0 CHECK (progress_current >= 0),
    progress_total bigint NOT NULL CHECK (progress_total >= 0),
    queued_at timestamptz NOT NULL,
    started_at timestamptz,
    finished_at timestamptz,
    heartbeat_at timestamptz,
    run_token uuid,
    error_code varchar(100),
    result_summary varchar(1000),
    UNIQUE (requested_by, idempotency_key),
    CHECK (progress_current <= progress_total)
);
CREATE INDEX ix_reading_export_queue ON reading_export_job(queued_at, id) WHERE state = 'QUEUED';
CREATE INDEX ix_reading_export_device ON reading_export_job(device_id, queued_at DESC, id DESC);

CREATE TABLE artifact (
    id uuid PRIMARY KEY,
    job_id uuid NOT NULL UNIQUE REFERENCES reading_export_job(id),
    artifact_type varchar(40) NOT NULL CHECK (artifact_type = 'READING_CSV'),
    relative_path varchar(200) NOT NULL UNIQUE,
    filename varchar(160) NOT NULL,
    size_bytes bigint NOT NULL CHECK (size_bytes >= 0),
    sha256 char(64) NOT NULL,
    media_type varchar(120) NOT NULL,
    created_at timestamptz NOT NULL,
    retain_until timestamptz NOT NULL,
    expired_at timestamptz
);
