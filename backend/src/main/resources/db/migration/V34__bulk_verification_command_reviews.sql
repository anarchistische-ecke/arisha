ALTER TABLE bulk_verification_command
    ADD COLUMN reviewed_at timestamptz;

ALTER TABLE bulk_verification_command
    ADD CONSTRAINT bulk_verification_command_reviewed_at_check
    CHECK (reviewed_at IS NULL OR (state = 'NEEDS_REVIEW' AND reviewed_at >= finished_at) IS TRUE);

DROP INDEX bulk_verification_command_active_device_idx;

CREATE UNIQUE INDEX bulk_verification_command_active_device_idx
    ON bulk_verification_command (device_id)
    WHERE state IN ('PENDING', 'EXECUTING', 'NEEDS_REVIEW') AND reviewed_at IS NULL;

CREATE INDEX bulk_verification_command_pending_review_idx
    ON bulk_verification_command (finished_at, id)
    WHERE state = 'NEEDS_REVIEW' AND reviewed_at IS NULL;

CREATE TABLE bulk_verification_command_review (
    command_id uuid PRIMARY KEY
        REFERENCES bulk_verification_command (id),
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
    CONSTRAINT bulk_verification_command_review_applied_event_check
        CHECK ((disposition = 'APPLIED') = (change_event_id IS NOT NULL))
);

CREATE TRIGGER bulk_verification_command_review_no_update_delete
    BEFORE UPDATE OR DELETE ON bulk_verification_command_review
    FOR EACH ROW
    EXECUTE FUNCTION reject_change_event_mutation();

DROP TRIGGER bulk_verification_command_guard_trigger ON bulk_verification_command;

CREATE TRIGGER bulk_verification_command_insert_delete_guard
    BEFORE INSERT OR DELETE ON bulk_verification_command
    FOR EACH ROW EXECUTE FUNCTION bulk_verification_command_guard();

CREATE TRIGGER bulk_verification_command_lifecycle_guard
    BEFORE UPDATE ON bulk_verification_command
    FOR EACH ROW
    WHEN (OLD.reviewed_at IS NOT DISTINCT FROM NEW.reviewed_at)
    EXECUTE FUNCTION bulk_verification_command_guard();

CREATE FUNCTION bulk_verification_command_review_guard() RETURNS trigger
    LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.state <> 'NEEDS_REVIEW' OR OLD.reviewed_at IS NOT NULL OR NEW.reviewed_at IS NULL
        OR (to_jsonb(NEW) - 'reviewed_at') IS DISTINCT FROM (to_jsonb(OLD) - 'reviewed_at')
        OR NOT EXISTS (SELECT 1 FROM bulk_verification_command_review
            WHERE command_id = OLD.id AND reviewed_at = NEW.reviewed_at) THEN
        RAISE EXCEPTION 'invalid bulk verification review transition';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER bulk_verification_command_review_guard
    BEFORE UPDATE ON bulk_verification_command
    FOR EACH ROW
    WHEN (OLD.reviewed_at IS DISTINCT FROM NEW.reviewed_at)
    EXECUTE FUNCTION bulk_verification_command_review_guard();

CREATE FUNCTION bulk_verification_command_require_review_close() RETURNS trigger
    LANGUAGE plpgsql AS $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM bulk_verification_command
        WHERE id = NEW.command_id AND reviewed_at = NEW.reviewed_at) THEN
        RAISE EXCEPTION 'bulk verification review must close its command';
    END IF;
    RETURN NEW;
END;
$$;

CREATE CONSTRAINT TRIGGER bulk_verification_command_require_review_close
    AFTER INSERT ON bulk_verification_command_review DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION bulk_verification_command_require_review_close();
