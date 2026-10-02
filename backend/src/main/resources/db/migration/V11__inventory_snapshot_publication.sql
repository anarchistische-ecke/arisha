-- Retain disappeared attachments, including a later source ID for the same pair.
ALTER TABLE vz_node_equip_ref
    DROP CONSTRAINT vz_node_equip_ref_installation_id_node_id_device_id_key;
CREATE UNIQUE INDEX uq_current_source_attachment_pair
    ON vz_node_equip_ref(installation_id, node_id, device_id) WHERE active;

-- Exact mapped values retain source-local timestamps without inventing UTC semantics.
-- Existing pilot rows intentionally have no payload from the broader mapping.
ALTER TABLE vz_address_ref ADD COLUMN source_payload jsonb;
ALTER TABLE vz_node_ref ADD COLUMN source_payload jsonb;
ALTER TABLE vz_device_ref ADD COLUMN source_payload jsonb;
ALTER TABLE vz_node_equip_ref ADD COLUMN source_payload jsonb;
ALTER TABLE vz_measure_scheme_ref ADD COLUMN source_payload jsonb;

-- This pointer and health evidence are independent of pilot reading versions.
CREATE TABLE inventory_snapshot_state (
    installation_id uuid PRIMARY KEY REFERENCES vzljot_installation(id),
    attempt_id uuid NOT NULL,
    generation bigint NOT NULL DEFAULT 0 CHECK (generation >= 0),
    last_attempt_at timestamptz NOT NULL,
    last_success_at timestamptz,
    last_error varchar(80),
    content_hash char(64),
    schema_fingerprint char(64),
    capture_started_at timestamptz,
    capture_completed_at timestamptz
);
