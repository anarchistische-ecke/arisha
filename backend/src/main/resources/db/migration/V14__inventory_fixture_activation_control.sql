-- No approvals/activation are inferred or backfilled from existing ownership.
CREATE TABLE inventory_activation_control (
    installation_id uuid PRIMARY KEY REFERENCES vzljot_installation(id),
    owner_epoch bigint NOT NULL CHECK (owner_epoch>=0),
    state varchar(10) NOT NULL CHECK (state IN ('ACTIVE','PAUSED')),
    policy_hash varchar(64) NOT NULL CHECK (policy_hash ~ '^[a-f0-9]{64}$'),
    reviewed_fingerprint varchar(64) NOT NULL CHECK (reviewed_fingerprint ~ '^[a-f0-9]{64}$'),
    review jsonb NOT NULL CHECK (jsonb_typeof(review)='object'),
    last_event_id uuid NOT NULL REFERENCES change_event(id),
    updated_at timestamptz NOT NULL
);
