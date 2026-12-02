CREATE TABLE device_reassignment_publication (
    command_id uuid PRIMARY KEY REFERENCES device_reassignment_command(id),
    change_event_id uuid NOT NULL UNIQUE REFERENCES change_event(id),
    installation_id uuid NOT NULL REFERENCES vzljot_installation(id),
    source_device_id integer NOT NULL CHECK (source_device_id > 0),
    source_link_id integer NOT NULL CHECK (source_link_id > 0),
    source_node_id integer NOT NULL CHECK (source_node_id > 0),
    verified_at timestamptz NOT NULL,
    state varchar(16) NOT NULL DEFAULT 'PENDING' CHECK (state IN ('PENDING', 'DIFFERENT', 'PUBLISHED')),
    snapshot_generation bigint,
    capture_started_at timestamptz,
    observed_at timestamptz,
    CONSTRAINT device_reassignment_publication_state_snapshot_check CHECK ((
        (
            state = 'PENDING'
            AND snapshot_generation IS NULL
            AND capture_started_at IS NULL
            AND observed_at IS NULL
        )
        OR (
            state IN ('DIFFERENT', 'PUBLISHED')
            AND snapshot_generation IS NOT NULL
            AND capture_started_at IS NOT NULL
            AND observed_at IS NOT NULL
            AND snapshot_generation > 0
            AND verified_at < capture_started_at
            AND capture_started_at <= observed_at
        )
    ) IS TRUE)
);

CREATE INDEX idx_device_reassignment_publication_active_priority
    ON device_reassignment_publication (
        installation_id,
        snapshot_generation ASC NULLS FIRST,
        verified_at,
        command_id
    )
    WHERE state IN ('PENDING', 'DIFFERENT');

CREATE OR REPLACE FUNCTION device_reassignment_publication_guard()
RETURNS trigger
LANGUAGE plpgsql
AS $$
BEGIN
    IF TG_OP = 'INSERT' THEN
        IF NEW.state IS DISTINCT FROM 'PENDING' THEN
            RAISE EXCEPTION 'device_reassignment_publication inserts must be PENDING';
        END IF;
        RETURN NEW;
    END IF;

    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'device_reassignment_publication rows cannot be deleted';
    END IF;

    IF NEW.command_id IS DISTINCT FROM OLD.command_id
        OR NEW.change_event_id IS DISTINCT FROM OLD.change_event_id
        OR NEW.installation_id IS DISTINCT FROM OLD.installation_id
        OR NEW.source_device_id IS DISTINCT FROM OLD.source_device_id
        OR NEW.source_link_id IS DISTINCT FROM OLD.source_link_id
        OR NEW.source_node_id IS DISTINCT FROM OLD.source_node_id
        OR NEW.verified_at IS DISTINCT FROM OLD.verified_at THEN
        RAISE EXCEPTION 'device_reassignment_publication immutable columns cannot be changed';
    END IF;

    IF OLD.state = 'PUBLISHED' THEN
        RAISE EXCEPTION 'device_reassignment_publication is terminal once PUBLISHED';
    END IF;

    IF OLD.state NOT IN ('PENDING', 'DIFFERENT')
        OR NEW.state NOT IN ('DIFFERENT', 'PUBLISHED') THEN
        RAISE EXCEPTION 'invalid device_reassignment_publication state transition from % to %', OLD.state, NEW.state;
    END IF;

    IF NEW.capture_started_at IS NOT NULL AND OLD.capture_started_at IS NOT NULL
        AND NEW.capture_started_at < OLD.capture_started_at THEN
        RAISE EXCEPTION 'capture_started_at must not decrease';
    END IF;

    IF NEW.snapshot_generation IS NOT NULL AND OLD.snapshot_generation IS NOT NULL
        AND NEW.snapshot_generation <= OLD.snapshot_generation THEN
        RAISE EXCEPTION 'snapshot_generation must strictly increase';
    END IF;

    IF NEW.observed_at IS NOT NULL AND OLD.observed_at IS NOT NULL
        AND NEW.observed_at < OLD.observed_at THEN
        RAISE EXCEPTION 'observed_at must not decrease';
    END IF;

    RETURN NEW;
END;
$$;

CREATE TRIGGER device_reassignment_publication_guard_trigger
    BEFORE INSERT OR UPDATE OR DELETE ON device_reassignment_publication
    FOR EACH ROW
    EXECUTE FUNCTION device_reassignment_publication_guard();

-- Existing verified results enter the pending ledger and wait for a fresh capture.
WITH verified AS (
    SELECT c.id command_id,e.id change_event_id,d.installation_id,d.external_device_id,e.observed_at,
        CASE WHEN jsonb_typeof(e.after_values)='array' THEN e.after_values ELSE e.after_values->'attachments' END links
    FROM device_reassignment_command c
    LEFT JOIN device_reassignment_command_review r ON r.command_id=c.id AND r.reviewed_at=c.reviewed_at
    JOIN change_event e ON e.id=COALESCE(c.change_event_id,r.change_event_id)
        AND e.entity_type='DEVICE' AND e.entity_id=c.device_id
        AND e.event_type='DEVICE_REASSIGNED' AND e.source='APPLICATION'
    JOIN vz_device_ref d ON d.id=c.device_id
), single_link AS (
    SELECT command_id,change_event_id,installation_id,external_device_id,observed_at,
        COALESCE(links->0->>'externalAttachmentId',links->0->>'sourceLinkId') link_id,
        COALESCE(links->0->>'externalNodeId',links->0->>'sourceNodeId') node_id
    FROM verified
    WHERE CASE WHEN jsonb_typeof(links)='array' THEN jsonb_array_length(links)=1 ELSE false END
), parsed AS (
    SELECT command_id,change_event_id,installation_id,external_device_id,observed_at,
        CASE WHEN link_id ~ '^[1-9][0-9]{0,9}$' THEN link_id::bigint END link_id,
        CASE WHEN node_id ~ '^[1-9][0-9]{0,9}$' THEN node_id::bigint END node_id
    FROM single_link
)
INSERT INTO device_reassignment_publication
    (command_id,change_event_id,installation_id,source_device_id,source_link_id,source_node_id,verified_at)
SELECT command_id,change_event_id,installation_id,external_device_id,link_id::integer,node_id::integer,observed_at
FROM parsed
WHERE external_device_id>0 AND link_id BETWEEN 1 AND 2147483647 AND node_id BETWEEN 1 AND 2147483647;
