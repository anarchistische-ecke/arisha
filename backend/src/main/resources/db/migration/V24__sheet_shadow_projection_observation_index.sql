CREATE INDEX ix_sheet_shadow_projection_observation
    ON sheet_shadow_observation (workbook_id, event_tab_id, target_kind,
        (payload->>'tabId'), (payload->>'recordId'), (payload->>'fieldCode'), (payload->>'baseVersion'), log_row DESC)
    WHERE state <> 'DUPLICATE_EVENT';
