CREATE TABLE report_run_manifest (
    run_id uuid PRIMARY KEY REFERENCES report_run_artifact(run_id),
    content bytea NOT NULL CHECK (octet_length(content) BETWEEN 1 AND 1048576),
    sha256 char(64) NOT NULL CHECK (sha256 ~ '^[0-9a-f]{64}$')
);

CREATE TRIGGER report_run_manifest_immutable BEFORE UPDATE OR DELETE ON report_run_manifest
    FOR EACH ROW EXECUTE FUNCTION reject_change_event_mutation();
