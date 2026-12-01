CREATE TABLE report_schedule (
    id UUID PRIMARY KEY,
    owner_id UUID NOT NULL REFERENCES app_user (id),
    profile_id UUID NOT NULL REFERENCES report_profile (id),
    name VARCHAR(120) NOT NULL CHECK (length(btrim(name)) > 0),
    day_of_month INTEGER NOT NULL CHECK (day_of_month BETWEEN 1 AND 31),
    run_time TIME(0) WITHOUT TIME ZONE NOT NULL,
    time_zone VARCHAR(100) NOT NULL,
    selection_json TEXT NOT NULL CHECK (octet_length(selection_json) BETWEEN 1 AND 16384),
    settings_json TEXT NOT NULL CHECK (octet_length(settings_json) BETWEEN 1 AND 524288),
    enabled BOOLEAN NOT NULL,
    version INTEGER NOT NULL CHECK (version > 0),
    next_run_at TIMESTAMPTZ,
    next_period_start DATE,
    next_period_end_exclusive DATE,
    retry_at TIMESTAMPTZ,
    last_run_at TIMESTAMPTZ,
    error_code VARCHAR(80),
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT report_schedule_next_state_ck CHECK (
        (enabled AND next_run_at IS NOT NULL AND next_period_start IS NOT NULL AND next_period_end_exclusive IS NOT NULL)
        OR (NOT enabled AND next_run_at IS NULL AND next_period_start IS NULL AND next_period_end_exclusive IS NULL AND retry_at IS NULL)
    ),
    CONSTRAINT report_schedule_period_order_ck CHECK (
        next_period_start IS NULL OR next_period_end_exclusive IS NULL OR next_period_start < next_period_end_exclusive
    )
);

CREATE INDEX report_schedule_due_idx
    ON report_schedule (COALESCE(retry_at, next_run_at), id)
    WHERE enabled;

CREATE INDEX report_schedule_owner_idx
    ON report_schedule (owner_id, created_at DESC, id DESC);

ALTER TABLE report_run ADD COLUMN schedule_id UUID REFERENCES report_schedule (id);
ALTER TABLE report_run ADD COLUMN scheduled_for TIMESTAMPTZ;

ALTER TABLE report_run ADD CONSTRAINT report_run_schedule_pair_ck CHECK (
    (schedule_id IS NULL AND scheduled_for IS NULL)
    OR (schedule_id IS NOT NULL AND scheduled_for IS NOT NULL)
);

CREATE UNIQUE INDEX report_run_schedule_unique_idx
    ON report_run (schedule_id, scheduled_for)
    WHERE schedule_id IS NOT NULL;

CREATE FUNCTION report_run_reject_schedule_change() RETURNS TRIGGER
LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.schedule_id IS DISTINCT FROM OLD.schedule_id
        OR NEW.scheduled_for IS DISTINCT FROM OLD.scheduled_for THEN
        RAISE EXCEPTION 'report_run schedule_id and scheduled_for are immutable';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER report_run_reject_schedule_change_trg
    BEFORE UPDATE ON report_run
    FOR EACH ROW
    EXECUTE FUNCTION report_run_reject_schedule_change();

CREATE FUNCTION report_schedule_reject_immutable_change() RETURNS TRIGGER
LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.id IS DISTINCT FROM OLD.id
        OR NEW.owner_id IS DISTINCT FROM OLD.owner_id
        OR NEW.created_at IS DISTINCT FROM OLD.created_at THEN
        RAISE EXCEPTION 'report_schedule id, owner_id, and created_at are immutable';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER report_schedule_reject_immutable_change_trg
    BEFORE UPDATE ON report_schedule
    FOR EACH ROW
    EXECUTE FUNCTION report_schedule_reject_immutable_change();
