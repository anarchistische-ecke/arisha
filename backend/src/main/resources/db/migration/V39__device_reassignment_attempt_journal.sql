CREATE TABLE device_reassignment_attempt_journal (
    command_id uuid NOT NULL REFERENCES device_reassignment_command (id),
    attempt_id uuid NOT NULL,
    phase varchar(12) NOT NULL,
    contract_sha256 char(64) NOT NULL CHECK (contract_sha256 ~ '^[0-9a-f]{64}$'),
    source_transaction_id bigint NOT NULL CHECK (source_transaction_id > 0),
    source_link_id integer,
    source_node_id integer,
    recorded_at timestamptz NOT NULL,
    PRIMARY KEY (command_id, phase),
    CONSTRAINT device_reassignment_attempt_journal_phase_check CHECK ((
        (phase = 'BOUND' AND source_link_id IS NULL AND source_node_id IS NULL)
        OR (phase = 'PRECOMMIT' AND source_link_id > 0 AND source_node_id > 0)
    ) IS TRUE)
);

CREATE FUNCTION device_reassignment_attempt_journal_validate() RETURNS trigger
    LANGUAGE plpgsql AS $$
DECLARE
    command device_reassignment_command%ROWTYPE;
BEGIN
    SELECT * INTO command FROM device_reassignment_command
    WHERE id = NEW.command_id FOR UPDATE;
    NEW.recorded_at := clock_timestamp();

    IF NOT FOUND OR (
        command.state = 'EXECUTING'
        AND command.attempt_id = NEW.attempt_id
        AND command.contract_sha256 = NEW.contract_sha256
        AND NEW.recorded_at >= command.started_at
        AND NEW.recorded_at < command.lease_until
    ) IS NOT TRUE THEN
        RAISE EXCEPTION 'reassignment journal requires the active command attempt and contract'
            USING ERRCODE = 'check_violation';
    END IF;

    IF NEW.phase = 'PRECOMMIT' AND (
        (command.plan_json::jsonb ->> 'sourceDestinationNodeId') IS DISTINCT FROM NEW.source_node_id::text
        OR NOT EXISTS (
            SELECT 1 FROM device_reassignment_attempt_journal bound
            WHERE bound.command_id = NEW.command_id AND bound.phase = 'BOUND'
              AND bound.attempt_id = NEW.attempt_id AND bound.contract_sha256 = NEW.contract_sha256
              AND bound.source_transaction_id = NEW.source_transaction_id
        )
    ) THEN
        RAISE EXCEPTION 'reassignment precommit requires the bound transaction and approved destination'
            USING ERRCODE = 'check_violation';
    END IF;

    RETURN NEW;
END;
$$;

CREATE TRIGGER device_reassignment_attempt_journal_validate
    BEFORE INSERT ON device_reassignment_attempt_journal
    FOR EACH ROW EXECUTE FUNCTION device_reassignment_attempt_journal_validate();

CREATE TRIGGER device_reassignment_attempt_journal_append_only
    BEFORE UPDATE OR DELETE ON device_reassignment_attempt_journal
    FOR EACH ROW EXECUTE FUNCTION reject_change_event_mutation();
