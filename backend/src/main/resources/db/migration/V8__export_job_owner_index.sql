CREATE INDEX ix_reading_export_owner ON reading_export_job(requested_by, queued_at DESC, id DESC);
