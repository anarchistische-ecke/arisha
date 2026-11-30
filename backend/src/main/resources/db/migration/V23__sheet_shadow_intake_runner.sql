ALTER TABLE sheet_shadow_observation
    ALTER COLUMN ingested_by DROP NOT NULL,
    ADD COLUMN ingest_source varchar(14) NOT NULL DEFAULT 'ADMINISTRATOR',
    ADD CONSTRAINT ck_sheet_shadow_ingest_identity CHECK (
        (ingest_source = 'ADMINISTRATOR' AND ingested_by IS NOT NULL)
        OR (ingest_source = 'STAGING_RUNNER' AND ingested_by IS NULL)
    );
