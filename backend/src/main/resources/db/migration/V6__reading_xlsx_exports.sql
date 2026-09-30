ALTER TABLE reading_export_job ADD COLUMN format varchar(10) NOT NULL DEFAULT 'CSV'
    CHECK (format IN ('CSV', 'XLSX'));
ALTER TABLE artifact DROP CONSTRAINT artifact_artifact_type_check;
ALTER TABLE artifact ADD CONSTRAINT artifact_artifact_type_check
    CHECK (artifact_type IN ('READING_CSV', 'READING_XLSX'));
