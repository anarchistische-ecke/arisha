-- Fixed aggregate payload only; no source, actor, job, path or exception details.
CREATE TABLE operational_telemetry (
    sampled_at timestamptz PRIMARY KEY,
    payload jsonb NOT NULL CHECK (octet_length(payload::text)<=16384)
);
CREATE TABLE operational_incident (
    code varchar(64) PRIMARY KEY,
    active boolean NOT NULL,
    generation bigint NOT NULL CHECK(generation>0),
    changed_at timestamptz NOT NULL
);
CREATE TABLE operational_alert (
    id uuid PRIMARY KEY,
    code varchar(64) NOT NULL REFERENCES operational_incident(code),
    generation bigint NOT NULL,
    transition varchar(16) NOT NULL CHECK(transition IN ('OPENED','RECOVERED')),
    created_at timestamptz NOT NULL,
    delivered_at timestamptz,
    superseded_at timestamptz,
    next_attempt_at timestamptz NOT NULL,
    attempt_count integer NOT NULL DEFAULT 0 CHECK(attempt_count>=0),
    claim_token uuid,
    claim_until timestamptz,
    last_error varchar(32),
    UNIQUE(code,generation,transition),
    CHECK((claim_token IS NULL)=(claim_until IS NULL))
);
CREATE INDEX ix_operational_alert_pending ON operational_alert(next_attempt_at,created_at,id)
WHERE delivered_at IS NULL AND superseded_at IS NULL;
-- An isolated simulated destination. It is not an employee notification channel.
CREATE TABLE operational_alert_simulated_receipt (
    alert_id uuid PRIMARY KEY REFERENCES operational_alert(id) ON DELETE CASCADE,
    received_at timestamptz NOT NULL
);

CREATE INDEX ix_reading_export_operational_active ON reading_export_job(state,queued_at) WHERE state IN ('QUEUED','RUNNING');
CREATE INDEX ix_reading_export_operational_finished ON reading_export_job(finished_at) WHERE finished_at IS NOT NULL;
CREATE INDEX ix_inventory_export_operational_active ON inventory_export_job(state,queued_at) WHERE state IN ('QUEUED','RUNNING');
CREATE INDEX ix_inventory_export_operational_finished ON inventory_export_job(finished_at) WHERE finished_at IS NOT NULL;
