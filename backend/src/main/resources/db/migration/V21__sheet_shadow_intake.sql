CREATE TABLE sheet_shadow_checkpoint (
    workbook_id varchar(128) NOT NULL,
    event_tab_id integer NOT NULL CHECK (event_tab_id >= 0),
    last_log_row integer NOT NULL DEFAULT 1 CHECK (last_log_row BETWEEN 1 AND 100001),
    retained_bytes bigint NOT NULL DEFAULT 0 CHECK (retained_bytes BETWEEN 0 AND 67108864),
    PRIMARY KEY (workbook_id, event_tab_id)
);

CREATE TABLE sheet_shadow_observation (
    workbook_id varchar(128) NOT NULL,
    event_tab_id integer NOT NULL,
    log_row integer NOT NULL CHECK (log_row BETWEEN 2 AND 100001),
    event_id uuid NOT NULL,
    payload_sha256 char(64) NOT NULL,
    payload jsonb NOT NULL CHECK (jsonb_typeof(payload) = 'object'),
    target_kind varchar(5) NOT NULL CHECK (target_kind IN ('UUTE', 'ISSUE')),
    state varchar(24) NOT NULL CHECK (state IN (
        'VERSION_MATCH', 'STALE_BASE', 'BASE_AHEAD', 'TARGET_MISSING',
        'TARGET_NOT_EDITABLE', 'UNBOUND', 'FORMULA', 'DUPLICATE_EVENT'
    )),
    current_version integer CHECK (current_version >= 0),
    ingested_at timestamptz NOT NULL,
    ingested_by uuid NOT NULL REFERENCES app_user(id),
    PRIMARY KEY (workbook_id, event_tab_id, log_row),
    FOREIGN KEY (workbook_id, event_tab_id)
        REFERENCES sheet_shadow_checkpoint(workbook_id, event_tab_id)
);

CREATE INDEX ix_sheet_shadow_event
    ON sheet_shadow_observation(workbook_id, event_tab_id, event_id, log_row);
