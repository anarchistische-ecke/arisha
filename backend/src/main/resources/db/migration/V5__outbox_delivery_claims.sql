ALTER TABLE outbox_event
    ADD COLUMN next_attempt_at timestamptz NOT NULL DEFAULT now(),
    ADD COLUMN claim_token uuid,
    ADD COLUMN claimed_until timestamptz;

CREATE INDEX ix_outbox_ready ON outbox_event(next_attempt_at, created_at, id)
    WHERE published_at IS NULL;
