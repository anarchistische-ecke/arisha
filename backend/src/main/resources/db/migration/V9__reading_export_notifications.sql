-- Transactional collection revisions coalesce job changes into refetch hints.
-- Updating the shared row serializes revision allocation with transaction commit;
-- no notification becomes visible for an uncommitted or rolled-back mutation.
CREATE TABLE reading_export_signal (
    scope_key varchar(40) PRIMARY KEY,
    revision bigint NOT NULL CHECK (revision >= 0),
    job_id uuid
);
INSERT INTO reading_export_signal VALUES ('ALL', 0, NULL);
INSERT INTO reading_export_signal(scope_key, revision)
SELECT DISTINCT requested_by::text, 0 FROM reading_export_job;

CREATE FUNCTION signal_reading_export_change() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    affected_job uuid;
    affected_owner uuid;
    previous_owner uuid;
BEGIN
    IF TG_TABLE_NAME = 'artifact' THEN
        affected_job := CASE WHEN TG_OP = 'DELETE' THEN OLD.job_id ELSE NEW.job_id END;
        SELECT requested_by INTO affected_owner FROM reading_export_job WHERE id = affected_job;
    ELSE
        affected_job := CASE WHEN TG_OP = 'DELETE' THEN OLD.id ELSE NEW.id END;
        affected_owner := CASE WHEN TG_OP = 'DELETE' THEN OLD.requested_by ELSE NEW.requested_by END;
        IF TG_OP = 'UPDATE' AND OLD.requested_by <> NEW.requested_by THEN
            previous_owner := OLD.requested_by;
        END IF;
    END IF;
    INSERT INTO reading_export_signal VALUES ('ALL', 1, affected_job)
    ON CONFLICT(scope_key) DO UPDATE SET revision = reading_export_signal.revision + 1, job_id = excluded.job_id;
    IF affected_owner IS NOT NULL THEN
        INSERT INTO reading_export_signal VALUES (affected_owner::text, 1, affected_job)
        ON CONFLICT(scope_key) DO UPDATE SET revision = reading_export_signal.revision + 1, job_id = excluded.job_id;
    END IF;
    IF previous_owner IS NOT NULL THEN
        INSERT INTO reading_export_signal VALUES (previous_owner::text, 1, affected_job)
        ON CONFLICT(scope_key) DO UPDATE SET revision = reading_export_signal.revision + 1, job_id = excluded.job_id;
    END IF;
    RETURN NULL;
END;
$$;
CREATE TRIGGER reading_export_change_signal AFTER INSERT OR UPDATE OR DELETE ON reading_export_job
FOR EACH ROW EXECUTE FUNCTION signal_reading_export_change();
CREATE TRIGGER reading_artifact_change_signal AFTER INSERT OR UPDATE OR DELETE ON artifact
FOR EACH ROW EXECUTE FUNCTION signal_reading_export_change();
