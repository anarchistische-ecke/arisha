-- Bounded durable coordination; no source activation or inferred legacy attempts.
CREATE TABLE inventory_refresh_runtime (
    installation_id uuid PRIMARY KEY REFERENCES vzljot_installation(id),
    owner_epoch bigint NOT NULL CHECK (owner_epoch >= 0),
    attempt_id uuid NOT NULL,
    started_at timestamptz NOT NULL,
    lease_until timestamptz,
    next_attempt_at timestamptz,
    completed_at timestamptz,
    last_duration_ms bigint CHECK (last_duration_ms >= 0),
    consecutive_failures bigint NOT NULL DEFAULT 0 CHECK (consecutive_failures >= 0),
    started_count bigint NOT NULL DEFAULT 1 CHECK (started_count > 0),
    success_count bigint NOT NULL DEFAULT 0 CHECK (success_count >= 0),
    failure_count bigint NOT NULL DEFAULT 0 CHECK (failure_count >= 0),
    expired_count bigint NOT NULL DEFAULT 0 CHECK (expired_count >= 0),
    superseded_count bigint NOT NULL DEFAULT 0 CHECK (superseded_count >= 0),
    CHECK (lease_until IS NULL OR lease_until > started_at),
    CHECK (completed_at IS NULL OR completed_at >= started_at),
    CHECK (lease_until IS NULL OR completed_at IS NULL),
    CHECK (success_count + failure_count + superseded_count <= started_count),
    CHECK (expired_count <= failure_count)
);
