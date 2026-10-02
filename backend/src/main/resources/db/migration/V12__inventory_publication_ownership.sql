-- One authoritative topology writer per installation. Reading snapshots are separate.
CREATE TABLE inventory_publication_owner (
    installation_id uuid PRIMARY KEY REFERENCES vzljot_installation(id),
    owner varchar(10) NOT NULL CHECK (owner IN ('PILOT','FULL')),
    epoch bigint NOT NULL DEFAULT 0 CHECK (epoch >= 0),
    updated_at timestamptz NOT NULL
);
-- These two pipelines could not previously share an installation.
-- Refuse to label an unexpected mixed legacy installation as pilot-owned.
DO $$ BEGIN
    IF EXISTS(SELECT 1 FROM inventory_snapshot_state WHERE installation_id='25dddb59-781d-48c4-9c2d-8f090b5b5df1')
       OR EXISTS(SELECT 1 FROM vz_address_ref WHERE installation_id='25dddb59-781d-48c4-9c2d-8f090b5b5df1' AND source_payload IS NOT NULL)
       OR EXISTS(SELECT 1 FROM vz_node_ref WHERE installation_id='25dddb59-781d-48c4-9c2d-8f090b5b5df1' AND source_payload IS NOT NULL)
       OR EXISTS(SELECT 1 FROM vz_device_ref WHERE installation_id='25dddb59-781d-48c4-9c2d-8f090b5b5df1' AND source_payload IS NOT NULL)
       OR EXISTS(SELECT 1 FROM vz_node_equip_ref WHERE installation_id='25dddb59-781d-48c4-9c2d-8f090b5b5df1' AND source_payload IS NOT NULL)
       OR EXISTS(SELECT 1 FROM vz_measure_scheme_ref WHERE installation_id='25dddb59-781d-48c4-9c2d-8f090b5b5df1' AND source_payload IS NOT NULL)
    THEN RAISE EXCEPTION 'INVENTORY_LEGACY_OWNER_CONFLICT'; END IF;
END $$;
INSERT INTO inventory_publication_owner(installation_id,owner,updated_at)
SELECT id,'PILOT',now() FROM vzljot_installation
WHERE id='25dddb59-781d-48c4-9c2d-8f090b5b5df1';
INSERT INTO inventory_publication_owner(installation_id,owner,updated_at)
SELECT installation_id,'FULL',now() FROM inventory_snapshot_state
WHERE installation_id<>'25dddb59-781d-48c4-9c2d-8f090b5b5df1';

ALTER TABLE inventory_snapshot_state ADD COLUMN owner_epoch bigint NOT NULL DEFAULT 0 CHECK (owner_epoch >= 0);
ALTER TABLE pilot_refresh_status ADD COLUMN current_snapshot_version varchar(80) REFERENCES pilot_snapshot(version);
-- Preserve the current reading version; never pick an arbitrary latest capture.
UPDATE pilot_refresh_status status SET current_snapshot_version=source.version
FROM vzljot_installation installation JOIN pilot_snapshot source
    ON source.installation_id=installation.id AND source.version=installation.recognized_mapping_version
WHERE status.id=1 AND installation.id='25dddb59-781d-48c4-9c2d-8f090b5b5df1';
