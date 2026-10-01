CREATE TABLE login_source_throttle (
    source_hash char(64) PRIMARY KEY,
    window_expires_at timestamptz NOT NULL,
    attempt_count integer NOT NULL CHECK (attempt_count > 0)
);
CREATE INDEX ix_login_source_throttle_expiry ON login_source_throttle(window_expires_at);
