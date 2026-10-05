-- Separate from reading exports: older compatible images cannot claim or delete these jobs/files.
CREATE TABLE inventory_export_job (
    id uuid PRIMARY KEY,
    requested_by uuid NOT NULL REFERENCES app_user(id),
    idempotency_key varchar(120) NOT NULL,
    request_hash char(64) NOT NULL,
    parameters jsonb NOT NULL,
    source_snapshot jsonb,
    source_metadata jsonb NOT NULL,
    snapshot_sha256 char(64) NOT NULL,
    state varchar(20) NOT NULL CHECK (state IN ('QUEUED','RUNNING','SUCCEEDED','FAILED','CANCELLED')),
    progress_current integer NOT NULL DEFAULT 0 CHECK (progress_current>=0),
    progress_total integer NOT NULL CHECK (progress_total BETWEEN 0 AND 10000),
    queued_at timestamptz NOT NULL,
    input_retain_until timestamptz NOT NULL,
    inputs_expired_at timestamptz,
    started_at timestamptz,
    finished_at timestamptz,
    heartbeat_at timestamptz,
    run_token uuid,
    error_code varchar(100),
    result_summary varchar(1000),
    UNIQUE(requested_by,idempotency_key),
    CHECK(progress_current<=progress_total),
    CHECK((source_snapshot IS NULL)=(inputs_expired_at IS NOT NULL)),
    CHECK(input_retain_until>queued_at),
    CHECK(octet_length(parameters::text)<=65536),
    CHECK(octet_length(source_metadata::text)<=1048576),
    CHECK(octet_length(source_snapshot::text)<=16777216)
);
CREATE INDEX ix_inventory_export_queue ON inventory_export_job(queued_at,id) WHERE state='QUEUED';
CREATE INDEX ix_inventory_export_owner ON inventory_export_job(requested_by,queued_at DESC,id DESC);

CREATE TABLE inventory_export_artifact (
    id uuid PRIMARY KEY,
    job_id uuid NOT NULL UNIQUE REFERENCES inventory_export_job(id),
    relative_path varchar(200) NOT NULL UNIQUE,
    filename varchar(160) NOT NULL,
    size_bytes bigint NOT NULL CHECK(size_bytes>=0),
    sha256 char(64) NOT NULL,
    media_type varchar(120) NOT NULL,
    created_at timestamptz NOT NULL,
    retain_until timestamptz NOT NULL,
    expired_at timestamptz
);

CREATE FUNCTION inventory_export_frozen_inputs() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF ROW(NEW.id,NEW.requested_by,NEW.idempotency_key,NEW.request_hash,NEW.parameters,
           NEW.source_metadata,NEW.snapshot_sha256,NEW.queued_at,NEW.progress_total,NEW.input_retain_until)
       IS DISTINCT FROM
       ROW(OLD.id,OLD.requested_by,OLD.idempotency_key,OLD.request_hash,OLD.parameters,
           OLD.source_metadata,OLD.snapshot_sha256,OLD.queued_at,OLD.progress_total,OLD.input_retain_until)
    THEN RAISE EXCEPTION 'INVENTORY_EXPORT_INPUTS_IMMUTABLE'; END IF;
    IF ROW(NEW.source_snapshot,NEW.inputs_expired_at) IS DISTINCT FROM ROW(OLD.source_snapshot,OLD.inputs_expired_at) THEN
        IF NOT (OLD.source_snapshot IS NOT NULL AND NEW.source_snapshot IS NULL
                AND OLD.inputs_expired_at IS NULL AND NEW.inputs_expired_at IS NOT NULL
                AND OLD.input_retain_until<=clock_timestamp()
                AND OLD.state IN ('SUCCEEDED','FAILED','CANCELLED'))
        THEN RAISE EXCEPTION 'INVENTORY_EXPORT_INPUTS_IMMUTABLE'; END IF;
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER inventory_export_frozen_inputs BEFORE UPDATE ON inventory_export_job
FOR EACH ROW EXECUTE FUNCTION inventory_export_frozen_inputs();
