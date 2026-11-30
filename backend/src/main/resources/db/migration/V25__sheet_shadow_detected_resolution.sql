CREATE TABLE sheet_shadow_detected_resolution (
    workbook_id       varchar(128) NOT NULL,
    event_tab_id      integer      NOT NULL,
    finding_sha256    varchar(64)  NOT NULL,
    choice            varchar(20)  NOT NULL,
    request_sha256    varchar(64)  NOT NULL,
    observed_raw      text         NOT NULL CHECK (char_length(observed_raw) <= 50000),
    version_before    integer      NOT NULL,
    version_after     integer      NOT NULL,
    resolved_by       uuid         NOT NULL REFERENCES app_user(id),
    resolved_at       timestamptz  NOT NULL,
    history_event_id  uuid         NOT NULL UNIQUE REFERENCES change_event(id),
    CONSTRAINT sheet_shadow_detected_resolution_pkey
        PRIMARY KEY (workbook_id, event_tab_id, finding_sha256),
    CONSTRAINT sheet_shadow_detected_resolution_checkpoint_fkey
        FOREIGN KEY (workbook_id, event_tab_id)
        REFERENCES sheet_shadow_checkpoint (workbook_id, event_tab_id),
    CONSTRAINT sheet_shadow_detected_resolution_finding_sha256_check
        CHECK (finding_sha256 ~ '^[0-9a-f]{64}$'),
    CONSTRAINT sheet_shadow_detected_resolution_request_sha256_check
        CHECK (request_sha256 ~ '^[0-9a-f]{64}$'),
    CONSTRAINT sheet_shadow_detected_resolution_event_tab_id_check
        CHECK (event_tab_id >= 0),
    CONSTRAINT sheet_shadow_detected_resolution_version_before_check
        CHECK (version_before >= 0),
    CONSTRAINT sheet_shadow_detected_resolution_version_after_check
        CHECK (version_after >= 0),
    CONSTRAINT sheet_shadow_detected_resolution_version_order_check
        CHECK (version_after >= version_before),
    CONSTRAINT sheet_shadow_detected_resolution_choice_check
        CHECK (choice IN ('KEEP_APPLICATION', 'USE_SHEET', 'USE_CORRECTED'))
);

CREATE TRIGGER sheet_shadow_detected_resolution_no_mutation
    BEFORE UPDATE OR DELETE ON sheet_shadow_detected_resolution
    FOR EACH ROW
    EXECUTE FUNCTION reject_change_event_mutation();
