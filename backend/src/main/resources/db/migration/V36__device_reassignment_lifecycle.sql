-- Device reassignment command lifecycle: state machine, leases, and terminal outcomes.

ALTER TABLE device_reassignment_command
    ADD COLUMN state varchar(16) NOT NULL DEFAULT 'PENDING',
    ADD COLUMN attempt_id uuid,
    ADD COLUMN started_at timestamptz,
    ADD COLUMN lease_until timestamptz,
    ADD COLUMN finished_at timestamptz,
    ADD COLUMN outcome varchar(32),
    ADD COLUMN evidence_sha256 char(64),
    ADD COLUMN change_event_id uuid;

ALTER TABLE device_reassignment_command
    ADD CONSTRAINT device_reassignment_command_change_event_fk
        FOREIGN KEY (change_event_id) REFERENCES change_event (id),
    ADD CONSTRAINT device_reassignment_command_change_event_key
        UNIQUE (change_event_id),
    ADD CONSTRAINT device_reassignment_command_state_check
        CHECK (state IN ('PENDING', 'EXECUTING', 'SUCCEEDED', 'FAILED', 'NEEDS_REVIEW')),
    ADD CONSTRAINT device_reassignment_command_lifecycle_check
        CHECK ((
            (state = 'PENDING'
                AND attempt_id IS NULL
                AND started_at IS NULL
                AND lease_until IS NULL
                AND finished_at IS NULL
                AND outcome IS NULL
                AND evidence_sha256 IS NULL
                AND change_event_id IS NULL)
            OR (state = 'EXECUTING'
                AND attempt_id IS NOT NULL
                AND started_at IS NOT NULL
                AND lease_until IS NOT NULL
                AND finished_at IS NULL
                AND outcome IS NULL
                AND evidence_sha256 IS NULL
                AND change_event_id IS NULL
                AND confirmed_at IS NOT NULL
                AND confirmed_at <= started_at
                AND started_at < lease_until)
            OR (state = 'SUCCEEDED'
                AND attempt_id IS NOT NULL
                AND started_at IS NOT NULL
                AND lease_until IS NOT NULL
                AND finished_at IS NOT NULL
                AND started_at <= finished_at
                AND finished_at < lease_until
                AND outcome = 'APPLIED'
                AND evidence_sha256 IS NOT NULL
                AND evidence_sha256 ~ '^[0-9a-f]{64}$'
                AND change_event_id IS NOT NULL)
            OR (state = 'FAILED'
                AND attempt_id IS NOT NULL
                AND started_at IS NOT NULL
                AND lease_until IS NOT NULL
                AND finished_at IS NOT NULL
                AND started_at <= finished_at
                AND finished_at < lease_until
                AND outcome IN (
                    'PLAN_INVALID',
                    'AUTHORIZATION_REVOKED',
                    'WRITE_CONTRACT_CHANGED',
                    'LOCAL_STALE',
                    'SOURCE_STALE')
                AND evidence_sha256 IS NULL
                AND change_event_id IS NULL)
            OR (state = 'NEEDS_REVIEW'
                AND attempt_id IS NOT NULL
                AND started_at IS NOT NULL
                AND lease_until IS NOT NULL
                AND finished_at IS NOT NULL
                AND finished_at >= started_at
                AND (
                    (outcome = 'SOURCE_UNCERTAIN' AND finished_at < lease_until)
                    OR (outcome = 'LEASE_EXPIRED' AND finished_at >= lease_until))
                AND evidence_sha256 IS NULL
                AND change_event_id IS NULL)
        ) IS TRUE);

DROP INDEX device_reassignment_command_active_device_idx;

CREATE UNIQUE INDEX device_reassignment_command_active_device_idx
    ON device_reassignment_command (device_id)
    WHERE state IN ('PENDING', 'EXECUTING', 'NEEDS_REVIEW');

CREATE INDEX device_reassignment_command_queue_idx
    ON device_reassignment_command (confirmed_at, id)
    WHERE state = 'PENDING';

CREATE INDEX device_reassignment_command_lease_idx
    ON device_reassignment_command (lease_until)
    WHERE state = 'EXECUTING';

DROP TRIGGER device_reassignment_command_no_mutation ON device_reassignment_command;

CREATE OR REPLACE FUNCTION device_reassignment_command_lifecycle_guard()
RETURNS trigger
LANGUAGE plpgsql
AS $$
BEGIN
    IF TG_OP = 'INSERT' THEN
        IF NEW.state IS DISTINCT FROM 'PENDING' THEN
            RAISE EXCEPTION 'device_reassignment_command inserts must be PENDING';
        END IF;
        RETURN NEW;
    END IF;

    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'device_reassignment_command rows are immutable';
    END IF;

    IF NEW.id IS DISTINCT FROM OLD.id
        OR NEW.owner_id IS DISTINCT FROM OLD.owner_id
        OR NEW.device_id IS DISTINCT FROM OLD.device_id
        OR NEW.request_key IS DISTINCT FROM OLD.request_key
        OR NEW.request_sha256 IS DISTINCT FROM OLD.request_sha256
        OR NEW.plan_sha256 IS DISTINCT FROM OLD.plan_sha256
        OR NEW.contract_sha256 IS DISTINCT FROM OLD.contract_sha256
        OR NEW.plan_json IS DISTINCT FROM OLD.plan_json
        OR NEW.reauthenticated_at IS DISTINCT FROM OLD.reauthenticated_at
        OR NEW.confirmed_at IS DISTINCT FROM OLD.confirmed_at THEN
        RAISE EXCEPTION 'device_reassignment_command original columns are immutable';
    END IF;

    IF OLD.state = 'PENDING' AND NEW.state = 'EXECUTING' THEN
        IF NEW.attempt_id IS NULL
            OR NEW.started_at IS NULL
            OR NEW.lease_until IS NULL
            OR NEW.finished_at IS NOT NULL
            OR NEW.outcome IS NOT NULL
            OR NEW.evidence_sha256 IS NOT NULL
            OR NEW.change_event_id IS NOT NULL THEN
            RAISE EXCEPTION 'invalid PENDING to EXECUTING transition';
        END IF;
        RETURN NEW;
    END IF;

    IF OLD.state = 'EXECUTING'
        AND NEW.state IN ('SUCCEEDED', 'FAILED', 'NEEDS_REVIEW') THEN
        IF NEW.attempt_id IS DISTINCT FROM OLD.attempt_id
            OR NEW.started_at IS DISTINCT FROM OLD.started_at
            OR NEW.lease_until IS DISTINCT FROM OLD.lease_until
            OR NEW.finished_at IS NULL
            OR NEW.outcome IS NULL THEN
            RAISE EXCEPTION 'invalid EXECUTING terminal transition';
        END IF;
        RETURN NEW;
    END IF;

    RAISE EXCEPTION 'invalid device_reassignment_command state transition from % to %',
        OLD.state, NEW.state;
END;
$$;

CREATE TRIGGER device_reassignment_command_lifecycle
    BEFORE INSERT OR UPDATE OR DELETE ON device_reassignment_command
    FOR EACH ROW
    EXECUTE FUNCTION device_reassignment_command_lifecycle_guard();
