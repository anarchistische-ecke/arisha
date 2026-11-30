CREATE TABLE sheet_shadow_resolution (
    workbook_id VARCHAR(128) NOT NULL,
    event_tab_id INTEGER NOT NULL,
    log_row INTEGER NOT NULL,
    choice VARCHAR(20) NOT NULL,
    request_sha256 VARCHAR(64) NOT NULL,
    version_before INTEGER NOT NULL,
    version_after INTEGER NOT NULL,
    resolved_by UUID NOT NULL REFERENCES app_user (id),
    resolved_at TIMESTAMPTZ NOT NULL,
    history_event_id UUID NOT NULL UNIQUE REFERENCES change_event (id),
    CONSTRAINT sheet_shadow_resolution_pkey PRIMARY KEY (workbook_id, event_tab_id, log_row),
    CONSTRAINT sheet_shadow_resolution_observation_fkey
        FOREIGN KEY (workbook_id, event_tab_id, log_row)
        REFERENCES sheet_shadow_observation (workbook_id, event_tab_id, log_row),
    CONSTRAINT sheet_shadow_resolution_choice_check
        CHECK (choice IN ('KEEP_APPLICATION', 'USE_SHEET', 'USE_CORRECTED')),
    CONSTRAINT sheet_shadow_resolution_request_sha256_check
        CHECK (request_sha256 ~ '^[0-9a-f]{64}$'),
    CONSTRAINT sheet_shadow_resolution_version_check
        CHECK (version_before >= 0 AND version_after >= version_before)
);

CREATE TRIGGER sheet_shadow_resolution_reject_mutation
    BEFORE UPDATE OR DELETE ON sheet_shadow_resolution
    FOR EACH ROW
    EXECUTE FUNCTION reject_change_event_mutation();
