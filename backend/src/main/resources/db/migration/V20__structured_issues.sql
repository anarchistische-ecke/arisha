-- Issue workflow is application-owned. Source references and operational state
-- remain independent; an issue transition never rewrites the UUTE profile.
CREATE FUNCTION issue_transition_allowed(varchar,varchar) RETURNS boolean LANGUAGE sql IMMUTABLE STRICT AS $$
    SELECT ($1,$2) IN (
      ('OPEN','PLANNED'),('OPEN','IN_PROGRESS'),('PLANNED','IN_PROGRESS'),
      ('OPEN','BLOCKED'),('PLANNED','BLOCKED'),('IN_PROGRESS','BLOCKED'),
      ('BLOCKED','PLANNED'),('BLOCKED','IN_PROGRESS'),
      ('OPEN','CANCELLED'),('PLANNED','CANCELLED'),('IN_PROGRESS','CANCELLED'),('BLOCKED','CANCELLED'),
      ('IN_PROGRESS','RESOLVED'),('RESOLVED','IN_PROGRESS'))
$$;

CREATE TABLE issue (
    id uuid PRIMARY KEY,
    sequence_number bigint GENERATED ALWAYS AS IDENTITY UNIQUE,
    uute_binding_id uuid NOT NULL REFERENCES uute_binding(id),
    device_id uuid REFERENCES vz_device_ref(id),
    state varchar(20) NOT NULL CHECK (state IN ('OPEN','PLANNED','IN_PROGRESS','BLOCKED','RESOLVED','CANCELLED')),
    assignee_user_id uuid REFERENCES app_user(id),
    field_values jsonb NOT NULL CHECK (jsonb_typeof(field_values)='object'),
    detected_at timestamptz NOT NULL,
    resolved_at timestamptz,
    origin varchar(30) NOT NULL CHECK (origin IN ('APPLICATION','SHEET_BASELINE','SHEET_LIVE','IMPORT')),
    version integer NOT NULL DEFAULT 0 CHECK (version>=0),
    created_by uuid REFERENCES app_user(id),
    updated_by uuid REFERENCES app_user(id),
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    CHECK (origin<>'APPLICATION' OR created_by IS NOT NULL),
    CHECK ((state='RESOLVED')=(resolved_at IS NOT NULL)),
    CHECK (state<>'RESOLVED' OR length(btrim(coalesce(field_values->>'resolutionSummary','')))>0)
);
CREATE INDEX ix_issue_created ON issue(created_at DESC,id DESC);
CREATE INDEX ix_issue_uute ON issue(uute_binding_id,created_at DESC,id DESC);
CREATE INDEX ix_issue_device ON issue(device_id,created_at DESC,id DESC) WHERE device_id IS NOT NULL;
CREATE INDEX ix_issue_state ON issue(state,created_at DESC,id DESC);
CREATE INDEX ix_issue_assignee ON issue(assignee_user_id,created_at DESC,id DESC);
CREATE INDEX ix_issue_priority ON issue((field_values->>'priority'));
CREATE INDEX ix_issue_category ON issue((field_values->>'categoryCode'));
CREATE INDEX ix_issue_due ON issue((field_values->>'dueDate'));
CREATE FUNCTION guard_issue_state_transition() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.state<>NEW.state AND NOT issue_transition_allowed(OLD.state,NEW.state) THEN
        RAISE EXCEPTION 'Invalid issue state transition';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER issue_state_guard BEFORE UPDATE ON issue
    FOR EACH ROW EXECUTE FUNCTION guard_issue_state_transition();

CREATE TABLE issue_comment (
    id uuid PRIMARY KEY,
    issue_id uuid NOT NULL REFERENCES issue(id),
    author_user_id uuid REFERENCES app_user(id),
    body varchar(10000) NOT NULL CHECK (length(btrim(body))>0),
    work_log boolean NOT NULL,
    source varchar(30) NOT NULL CHECK (source IN ('APPLICATION','SHEET_BASELINE','SHEET_LIVE','IMPORT')),
    event_id uuid NOT NULL UNIQUE REFERENCES change_event(id),
    created_at timestamptz NOT NULL,
    CHECK (source<>'APPLICATION' OR author_user_id IS NOT NULL)
);
CREATE INDEX ix_issue_comment_page ON issue_comment(issue_id,created_at DESC,id DESC);

CREATE TABLE issue_transition (
    id uuid PRIMARY KEY,
    issue_id uuid NOT NULL REFERENCES issue(id),
    from_state varchar(20) NOT NULL,
    to_state varchar(20) NOT NULL,
    actor_user_id uuid REFERENCES app_user(id),
    source varchar(30) NOT NULL DEFAULT 'APPLICATION' CHECK (source IN ('APPLICATION','SHEET_BASELINE','SHEET_LIVE','IMPORT')),
    reason varchar(2000) NOT NULL CHECK (length(btrim(reason))>0),
    resolution_summary varchar(4000),
    verification_result varchar(4000),
    event_id uuid NOT NULL UNIQUE REFERENCES change_event(id),
    created_at timestamptz NOT NULL,
    CHECK (source<>'APPLICATION' OR actor_user_id IS NOT NULL),
    CHECK (issue_transition_allowed(from_state,to_state)),
    CHECK (to_state<>'RESOLVED' OR length(btrim(coalesce(resolution_summary,'')))>0)
);
CREATE INDEX ix_issue_transition_page ON issue_transition(issue_id,created_at DESC,id DESC);

CREATE TABLE issue_command (
    id uuid PRIMARY KEY,
    actor_user_id uuid NOT NULL REFERENCES app_user(id),
    request_key varchar(100) NOT NULL,
    request_sha256 char(64) NOT NULL,
    issue_id uuid NOT NULL REFERENCES issue(id),
    response_snapshot jsonb NOT NULL,
    event_id uuid NOT NULL UNIQUE REFERENCES change_event(id),
    created_at timestamptz NOT NULL,
    UNIQUE(actor_user_id,request_key)
);

CREATE FUNCTION reject_issue_evidence_mutation() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Issue comments, transitions and command receipts are append-only';
END;
$$;
CREATE TRIGGER issue_comment_immutable BEFORE UPDATE OR DELETE ON issue_comment
    FOR EACH ROW EXECUTE FUNCTION reject_issue_evidence_mutation();
CREATE TRIGGER issue_transition_immutable BEFORE UPDATE OR DELETE ON issue_transition
    FOR EACH ROW EXECUTE FUNCTION reject_issue_evidence_mutation();
CREATE TRIGGER issue_command_immutable BEFORE UPDATE OR DELETE ON issue_command
    FOR EACH ROW EXECUTE FUNCTION reject_issue_evidence_mutation();
CREATE TRIGGER issue_no_delete BEFORE DELETE ON issue
    FOR EACH ROW EXECUTE FUNCTION reject_issue_evidence_mutation();
