CREATE TABLE bulk_verification_command (
    id               uuid           NOT NULL,
    confirmation_id  uuid           NOT NULL,
    row_number       int            NOT NULL,
    device_id        uuid           NOT NULL,
    installation_id  uuid           NOT NULL,
    external_device_id int          NOT NULL,
    source_sha256    char(64)       NOT NULL CHECK (source_sha256 ~ '^[0-9a-f]{64}$'),
    before_last      date,
    before_next      date,
    after_last       date,
    after_next       date           NOT NULL,
    queued_at        timestamptz    NOT NULL,
    state            varchar(16)    NOT NULL DEFAULT 'PENDING',
    attempt_id       uuid,
    started_at       timestamptz,
    lease_until      timestamptz,
    finished_at      timestamptz,
    outcome          varchar(28),
    evidence_sha256  char(64),
    change_event_id  uuid,
    CONSTRAINT bulk_verification_command_pkey PRIMARY KEY (id),
    CONSTRAINT bulk_verification_command_confirmation_fk
        FOREIGN KEY (confirmation_id) REFERENCES bulk_verification_confirmation (id),
    CONSTRAINT bulk_verification_command_change_event_fk
        FOREIGN KEY (change_event_id) REFERENCES change_event (id),
    CONSTRAINT bulk_verification_command_change_event_unique UNIQUE (change_event_id),
    CONSTRAINT bulk_verification_command_conf_row_unique UNIQUE (confirmation_id, row_number),
    CONSTRAINT bulk_verification_command_conf_device_unique UNIQUE (confirmation_id, device_id),
    CONSTRAINT bulk_verification_command_row_number_check CHECK (row_number > 0),
    CONSTRAINT bulk_verification_command_state_check
        CHECK (state IN ('PENDING', 'EXECUTING', 'SUCCEEDED', 'FAILED', 'NEEDS_REVIEW')),
    CONSTRAINT bulk_verification_command_state_shape_check CHECK ((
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
            AND (lease_until > started_at AND started_at >= queued_at) IS TRUE
            AND finished_at IS NULL
            AND outcome IS NULL
            AND evidence_sha256 IS NULL
            AND change_event_id IS NULL)
        OR (state = 'SUCCEEDED'
            AND attempt_id IS NOT NULL
            AND started_at IS NOT NULL
            AND lease_until IS NOT NULL
            AND finished_at IS NOT NULL
            AND (lease_until > started_at AND started_at >= queued_at) IS TRUE
            AND (finished_at >= started_at) IS TRUE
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
            AND (lease_until > started_at AND started_at >= queued_at) IS TRUE
            AND (finished_at >= started_at) IS TRUE
            AND outcome IN ('SOURCE_STALE', 'WRITE_CONTRACT_CHANGED', 'AUTHORIZATION_REVOKED')
            AND evidence_sha256 IS NULL
            AND change_event_id IS NULL)
        OR (state = 'NEEDS_REVIEW'
            AND attempt_id IS NOT NULL
            AND started_at IS NOT NULL
            AND lease_until IS NOT NULL
            AND finished_at IS NOT NULL
            AND (lease_until > started_at AND started_at >= queued_at) IS TRUE
            AND (finished_at >= started_at) IS TRUE
            AND outcome IN ('SOURCE_UNCERTAIN', 'LEASE_EXPIRED')
            AND evidence_sha256 IS NULL
            AND change_event_id IS NULL)
    ) IS TRUE)
);

CREATE INDEX bulk_verification_command_pending_idx
    ON bulk_verification_command (queued_at, id)
    WHERE state = 'PENDING';

CREATE INDEX bulk_verification_command_executing_lease_idx
    ON bulk_verification_command (lease_until)
    WHERE state = 'EXECUTING';

CREATE UNIQUE INDEX bulk_verification_command_active_device_idx
    ON bulk_verification_command (device_id)
    WHERE state IN ('PENDING', 'EXECUTING', 'NEEDS_REVIEW');

CREATE FUNCTION bulk_verification_command_guard() RETURNS trigger
    LANGUAGE plpgsql
AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'bulk_verification_command does not allow deletes (id=%)', OLD.id;
    END IF;

    IF TG_OP = 'INSERT' THEN
        IF NEW.state <> 'PENDING' THEN
            RAISE EXCEPTION 'bulk_verification_command must start pending';
        END IF;
        RETURN NEW;
    END IF;

    IF ROW(NEW.id, NEW.confirmation_id, NEW.row_number, NEW.device_id, NEW.installation_id,
           NEW.external_device_id, NEW.source_sha256, NEW.before_last, NEW.before_next,
           NEW.after_last, NEW.after_next, NEW.queued_at)
       IS DISTINCT FROM
       ROW(OLD.id, OLD.confirmation_id, OLD.row_number, OLD.device_id, OLD.installation_id,
           OLD.external_device_id, OLD.source_sha256, OLD.before_last, OLD.before_next,
           OLD.after_last, OLD.after_next, OLD.queued_at) THEN
        RAISE EXCEPTION 'bulk_verification_command immutable column change rejected (id=%)', OLD.id;
    END IF;

    IF OLD.state = 'PENDING' AND NEW.state = 'EXECUTING' THEN
        IF NEW.attempt_id IS NULL
            OR NEW.started_at IS NULL
            OR NEW.lease_until IS NULL
            OR NEW.finished_at IS NOT NULL
            OR NEW.outcome IS NOT NULL
            OR NEW.evidence_sha256 IS NOT NULL
            OR NEW.change_event_id IS NOT NULL THEN
            RAISE EXCEPTION 'invalid PENDING -> EXECUTING transition fields (id=%)', OLD.id;
        END IF;
    ELSIF OLD.state = 'EXECUTING'
        AND NEW.state IN ('SUCCEEDED', 'FAILED', 'NEEDS_REVIEW') THEN
        IF NEW.attempt_id IS DISTINCT FROM OLD.attempt_id
            OR NEW.started_at IS DISTINCT FROM OLD.started_at
            OR NEW.lease_until IS DISTINCT FROM OLD.lease_until THEN
            RAISE EXCEPTION 'terminal transition cannot alter attempt/start/lease (id=%)', OLD.id;
        END IF;
    ELSE
        RAISE EXCEPTION 'illegal bulk_verification_command state transition % -> % (id=%)',
            OLD.state, NEW.state, OLD.id;
    END IF;

    RETURN NEW;
END;
$$;

CREATE TRIGGER bulk_verification_command_guard_trigger
    BEFORE INSERT OR UPDATE OR DELETE ON bulk_verification_command
    FOR EACH ROW
    EXECUTE FUNCTION bulk_verification_command_guard();
