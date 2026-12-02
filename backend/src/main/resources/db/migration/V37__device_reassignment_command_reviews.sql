ALTER TABLE device_reassignment_command
    ADD COLUMN reviewed_at timestamptz;

ALTER TABLE device_reassignment_command
    ADD CONSTRAINT device_reassignment_command_reviewed_at_check
    CHECK (reviewed_at IS NULL OR (state = 'NEEDS_REVIEW' AND reviewed_at >= finished_at) IS TRUE);

DROP INDEX device_reassignment_command_active_device_idx;

CREATE UNIQUE INDEX device_reassignment_command_active_device_idx
    ON device_reassignment_command (device_id)
    WHERE state IN ('PENDING', 'EXECUTING', 'NEEDS_REVIEW') AND reviewed_at IS NULL;

CREATE INDEX device_reassignment_command_pending_review_idx
    ON device_reassignment_command (finished_at, id)
    WHERE state = 'NEEDS_REVIEW' AND reviewed_at IS NULL;

CREATE INDEX device_reassignment_command_owner_recent_idx
    ON device_reassignment_command (owner_id, device_id, confirmed_at DESC, id DESC);

CREATE TABLE device_reassignment_command_review (
    command_id uuid PRIMARY KEY
        REFERENCES device_reassignment_command (id),
    reviewer_id uuid NOT NULL
        REFERENCES app_user (id),
    reason varchar(500) NOT NULL
        CHECK (length(btrim(reason)) > 0),
    disposition varchar(16) NOT NULL
        CHECK (disposition IN ('APPLIED', 'NOT_APPLIED')),
    evidence_sha256 char(64) NOT NULL
        CHECK (evidence_sha256 ~ '^[0-9a-f]{64}$'),
    reviewed_at timestamptz NOT NULL,
    change_event_id uuid UNIQUE
        REFERENCES change_event (id),
    CONSTRAINT device_reassignment_command_review_applied_event_check
        CHECK ((disposition = 'APPLIED') = (change_event_id IS NOT NULL))
);

CREATE TRIGGER device_reassignment_command_review_no_update_delete
    BEFORE UPDATE OR DELETE ON device_reassignment_command_review
    FOR EACH ROW
    EXECUTE FUNCTION reject_change_event_mutation();

DROP TRIGGER device_reassignment_command_lifecycle ON device_reassignment_command;

CREATE TRIGGER device_reassignment_command_insert_delete_guard
    BEFORE INSERT OR DELETE ON device_reassignment_command
    FOR EACH ROW EXECUTE FUNCTION device_reassignment_command_lifecycle_guard();

CREATE TRIGGER device_reassignment_command_lifecycle
    BEFORE UPDATE ON device_reassignment_command
    FOR EACH ROW
    WHEN (OLD.reviewed_at IS NOT DISTINCT FROM NEW.reviewed_at)
    EXECUTE FUNCTION device_reassignment_command_lifecycle_guard();

CREATE FUNCTION device_reassignment_command_review_guard() RETURNS trigger
    LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.state <> 'NEEDS_REVIEW' OR OLD.reviewed_at IS NOT NULL OR NEW.reviewed_at IS NULL
        OR (to_jsonb(NEW) - 'reviewed_at') IS DISTINCT FROM (to_jsonb(OLD) - 'reviewed_at')
        OR NOT EXISTS (SELECT 1 FROM device_reassignment_command_review
            WHERE command_id = OLD.id AND reviewed_at = NEW.reviewed_at) THEN
        RAISE EXCEPTION 'invalid device reassignment review transition';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER device_reassignment_command_review_guard
    BEFORE UPDATE ON device_reassignment_command
    FOR EACH ROW
    WHEN (OLD.reviewed_at IS DISTINCT FROM NEW.reviewed_at)
    EXECUTE FUNCTION device_reassignment_command_review_guard();

CREATE FUNCTION device_reassignment_command_require_review_close() RETURNS trigger
    LANGUAGE plpgsql AS $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM device_reassignment_command
        WHERE id = NEW.command_id AND reviewed_at = NEW.reviewed_at) THEN
        RAISE EXCEPTION 'device reassignment review must close its command';
    END IF;
    RETURN NEW;
END;
$$;

CREATE CONSTRAINT TRIGGER device_reassignment_command_require_review_close
    AFTER INSERT ON device_reassignment_command_review DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION device_reassignment_command_require_review_close();
