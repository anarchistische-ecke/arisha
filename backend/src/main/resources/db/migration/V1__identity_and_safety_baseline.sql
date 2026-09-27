CREATE TABLE app_user (
    id uuid PRIMARY KEY,
    username varchar(120) NOT NULL,
    display_name varchar(200) NOT NULL,
    password_hash varchar(255) NOT NULL,
    enabled boolean NOT NULL DEFAULT true,
    force_password_change boolean NOT NULL DEFAULT true,
    failed_login_count integer NOT NULL DEFAULT 0 CHECK (failed_login_count >= 0),
    locked_until timestamptz,
    password_changed_at timestamptz NOT NULL,
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    version integer NOT NULL DEFAULT 0 CHECK (version >= 0)
);

CREATE UNIQUE INDEX uq_app_user_username_ci ON app_user (lower(username));

CREATE TABLE role (
    code varchar(40) PRIMARY KEY,
    label_ru varchar(120) NOT NULL
);

INSERT INTO role(code, label_ru) VALUES
    ('VIEWER', 'Наблюдатель'),
    ('OPERATOR', 'Оператор'),
    ('DEVICE_MANAGER', 'Специалист по приборам'),
    ('REPORT_MANAGER', 'Менеджер отчетов'),
    ('ADMINISTRATOR', 'Администратор');

CREATE TABLE user_role (
    user_id uuid NOT NULL REFERENCES app_user(id),
    role_code varchar(40) NOT NULL REFERENCES role(code),
    granted_at timestamptz NOT NULL,
    granted_by uuid REFERENCES app_user(id),
    PRIMARY KEY (user_id, role_code)
);

CREATE TABLE user_google_identity (
    user_id uuid PRIMARY KEY REFERENCES app_user(id),
    normalized_email varchar(320) NOT NULL,
    created_at timestamptz NOT NULL
);

CREATE UNIQUE INDEX uq_google_identity_email_ci ON user_google_identity (lower(normalized_email));

CREATE TABLE application_session (
    id uuid PRIMARY KEY,
    token_hash char(64) NOT NULL UNIQUE,
    user_id uuid NOT NULL REFERENCES app_user(id),
    created_at timestamptz NOT NULL,
    last_seen_at timestamptz NOT NULL,
    idle_expires_at timestamptz NOT NULL,
    absolute_expires_at timestamptz NOT NULL,
    ip_address varchar(64),
    user_agent varchar(500),
    revoked_at timestamptz,
    revoke_reason varchar(120)
);

CREATE INDEX ix_application_session_user ON application_session(user_id);
CREATE INDEX ix_application_session_expiry ON application_session(idle_expires_at, absolute_expires_at)
    WHERE revoked_at IS NULL;

CREATE TABLE reauthentication_proof (
    id uuid PRIMARY KEY,
    proof_hash char(64) NOT NULL UNIQUE,
    session_id uuid NOT NULL REFERENCES application_session(id),
    action varchar(100) NOT NULL,
    created_at timestamptz NOT NULL,
    expires_at timestamptz NOT NULL,
    consumed_at timestamptz
);

CREATE TABLE login_audit (
    id uuid PRIMARY KEY,
    username_attempted varchar(120) NOT NULL,
    user_id uuid REFERENCES app_user(id),
    outcome varchar(40) NOT NULL,
    occurred_at timestamptz NOT NULL,
    ip_address varchar(64),
    user_agent varchar(500)
);

CREATE INDEX ix_login_audit_occurred ON login_audit(occurred_at DESC);

CREATE TABLE change_event (
    id uuid PRIMARY KEY,
    entity_type varchar(80) NOT NULL,
    entity_id uuid,
    event_type varchar(100) NOT NULL,
    source varchar(40) NOT NULL,
    actor_user_id uuid REFERENCES app_user(id),
    occurred_at timestamptz NOT NULL,
    precision varchar(40) NOT NULL,
    observed_after timestamptz,
    observed_at timestamptz NOT NULL,
    reason text,
    before_values jsonb,
    after_values jsonb,
    metadata jsonb NOT NULL DEFAULT '{}'::jsonb
);

CREATE INDEX ix_change_event_entity ON change_event(entity_type, entity_id, occurred_at DESC);

CREATE OR REPLACE FUNCTION reject_change_event_mutation()
RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'change_event is append-only';
END;
$$;

CREATE TRIGGER change_event_no_update
BEFORE UPDATE OR DELETE ON change_event
FOR EACH ROW EXECUTE FUNCTION reject_change_event_mutation();

CREATE TABLE outbox_event (
    id uuid PRIMARY KEY,
    event_type varchar(100) NOT NULL,
    aggregate_type varchar(80) NOT NULL,
    aggregate_id uuid,
    payload jsonb NOT NULL,
    created_at timestamptz NOT NULL,
    published_at timestamptz,
    attempt_count integer NOT NULL DEFAULT 0 CHECK (attempt_count >= 0),
    last_error varchar(1000)
);

CREATE INDEX ix_outbox_pending ON outbox_event(created_at) WHERE published_at IS NULL;

CREATE TABLE vzljot_installation (
    id uuid PRIMARY KEY,
    installation_code varchar(80) NOT NULL UNIQUE,
    product_version varchar(120),
    database_product varchar(120),
    database_version varchar(120),
    database_edition varchar(120),
    schema_fingerprint char(64),
    recognized_mapping_version varchar(80),
    last_capability_discovery_at timestamptz,
    last_successful_connection_at timestamptz,
    read_enabled boolean NOT NULL DEFAULT false,
    write_enabled boolean NOT NULL DEFAULT false,
    write_disabled_reason varchar(500),
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    version integer NOT NULL DEFAULT 0
);

CREATE TABLE integration_capability (
    id uuid PRIMARY KEY,
    installation_id uuid REFERENCES vzljot_installation(id),
    integration varchar(40) NOT NULL,
    capability_code varchar(100) NOT NULL,
    state varchar(40) NOT NULL,
    evidence jsonb NOT NULL DEFAULT '{}'::jsonb,
    checked_at timestamptz NOT NULL,
    UNIQUE NULLS NOT DISTINCT (installation_id, integration, capability_code)
);

INSERT INTO integration_capability(id, integration, capability_code, state, evidence, checked_at)
VALUES
    ('00000000-0000-0000-0000-000000000101', 'VZLJOT', 'READ_INVENTORY', 'DISABLED', '{"reason":"Live discovery is not complete"}', now()),
    ('00000000-0000-0000-0000-000000000102', 'VZLJOT', 'WRITE_ANY', 'DISABLED', '{"reason":"Writes require Phase 0 approval"}', now()),
    ('00000000-0000-0000-0000-000000000103', 'GOOGLE_SHEETS', 'SYNC', 'DISABLED', '{"reason":"Workbook credentials are not configured"}', now());

