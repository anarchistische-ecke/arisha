CREATE TABLE vz_address_ref (
    id uuid PRIMARY KEY,
    installation_id uuid NOT NULL REFERENCES vzljot_installation(id),
    external_address_id integer NOT NULL,
    parent_id uuid REFERENCES vz_address_ref(id),
    parent_external_address_id integer,
    name varchar(500) NOT NULL,
    canonical_full_path varchar(2000) NOT NULL,
    source_hash char(64) NOT NULL,
    source_updated_at timestamptz,
    observed_at timestamptz NOT NULL,
    active boolean NOT NULL DEFAULT true,
    last_seen_at timestamptz NOT NULL,
    UNIQUE (installation_id, external_address_id)
);

CREATE INDEX ix_vz_address_name_ci ON vz_address_ref(lower(name));
CREATE INDEX ix_vz_address_path_ci ON vz_address_ref(lower(canonical_full_path));
CREATE INDEX ix_vz_address_parent ON vz_address_ref(parent_id);

CREATE TABLE vz_node_ref (
    id uuid PRIMARY KEY,
    installation_id uuid NOT NULL REFERENCES vzljot_installation(id),
    external_node_id integer NOT NULL,
    address_id uuid REFERENCES vz_address_ref(id),
    external_consumer_id integer,
    name varchar(500) NOT NULL,
    node_type varchar(120),
    note text,
    latitude numeric(10,7),
    longitude numeric(10,7),
    hidden boolean NOT NULL DEFAULT false,
    source_row_version integer,
    source_hash char(64) NOT NULL,
    source_updated_at timestamptz,
    observed_at timestamptz NOT NULL,
    active boolean NOT NULL DEFAULT true,
    last_seen_at timestamptz NOT NULL,
    UNIQUE (installation_id, external_node_id)
);

CREATE INDEX ix_vz_node_address ON vz_node_ref(address_id);
CREATE INDEX ix_vz_node_name_ci ON vz_node_ref(lower(name));

CREATE TABLE vz_measure_scheme_ref (
    id uuid PRIMARY KEY,
    installation_id uuid NOT NULL REFERENCES vzljot_installation(id),
    external_measure_scheme_id integer NOT NULL,
    node_id uuid NOT NULL REFERENCES vz_node_ref(id),
    external_scheme_definition_id integer NOT NULL,
    external_node_equip_id integer,
    name varchar(500) NOT NULL,
    active_from date,
    active_to date,
    seasonal boolean,
    excluded boolean NOT NULL DEFAULT false,
    display_metadata jsonb NOT NULL DEFAULT '{}'::jsonb,
    source_row_version integer,
    source_hash char(64) NOT NULL,
    source_updated_at timestamptz,
    observed_at timestamptz NOT NULL,
    active boolean NOT NULL DEFAULT true,
    last_seen_at timestamptz NOT NULL,
    UNIQUE (installation_id, external_measure_scheme_id)
);

CREATE INDEX ix_vz_measure_scheme_node ON vz_measure_scheme_ref(node_id);

CREATE TABLE vz_device_ref (
    id uuid PRIMARY KEY,
    installation_id uuid NOT NULL REFERENCES vzljot_installation(id),
    external_device_id integer NOT NULL,
    name varchar(500) NOT NULL,
    normalized_name varchar(500) NOT NULL,
    serial varchar(300),
    normalized_serial varchar(300),
    external_type_id integer,
    type_name varchar(300),
    external_modification_id integer,
    modification_name varchar(300),
    last_verification_date date,
    next_verification_date date,
    source_hash char(64) NOT NULL,
    source_updated_at timestamptz,
    observed_at timestamptz NOT NULL,
    active boolean NOT NULL DEFAULT true,
    last_seen_at timestamptz NOT NULL,
    UNIQUE (installation_id, external_device_id)
);

CREATE INDEX ix_vz_device_name_ci ON vz_device_ref(lower(name));
CREATE INDEX ix_vz_device_serial_ci ON vz_device_ref(lower(serial));
CREATE INDEX ix_vz_device_normalized_serial ON vz_device_ref(normalized_serial);
CREATE INDEX ix_vz_device_next_verification ON vz_device_ref(next_verification_date);

CREATE TABLE vz_node_equip_ref (
    id uuid PRIMARY KEY,
    installation_id uuid NOT NULL REFERENCES vzljot_installation(id),
    external_node_equip_id integer NOT NULL,
    node_id uuid NOT NULL REFERENCES vz_node_ref(id),
    device_id uuid NOT NULL REFERENCES vz_device_ref(id),
    source_hash char(64) NOT NULL,
    source_updated_at timestamptz,
    observed_at timestamptz NOT NULL,
    active boolean NOT NULL DEFAULT true,
    last_seen_at timestamptz NOT NULL,
    UNIQUE (installation_id, external_node_equip_id),
    UNIQUE (installation_id, node_id, device_id)
);

CREATE INDEX ix_vz_node_equip_node ON vz_node_equip_ref(node_id) WHERE active;
CREATE INDEX ix_vz_node_equip_device ON vz_node_equip_ref(device_id) WHERE active;

CREATE TABLE uute_binding (
    id uuid PRIMARY KEY,
    node_id uuid NOT NULL REFERENCES vz_node_ref(id),
    measure_scheme_id uuid REFERENCES vz_measure_scheme_ref(id),
    review_state varchar(30) NOT NULL CHECK (review_state IN ('REVIEWED', 'AMBIGUOUS')),
    mapping_source varchar(40) NOT NULL,
    reviewed_by uuid REFERENCES app_user(id),
    reviewed_at timestamptz,
    active boolean NOT NULL DEFAULT true,
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    version integer NOT NULL DEFAULT 0 CHECK (version >= 0),
    UNIQUE NULLS NOT DISTINCT (node_id, measure_scheme_id)
);

CREATE INDEX ix_uute_binding_node ON uute_binding(node_id) WHERE active;

CREATE TABLE uute_reference_profile (
    uute_binding_id uuid PRIMARY KEY REFERENCES uute_binding(id),
    legacy_display_ordinal integer,
    contract_number varchar(200),
    settlement_center varchar(300),
    zhes varchar(200),
    rso varchar(200),
    raw_sheet_address text,
    gup_tek_address text,
    two_k_address text,
    eirc_erp_address text,
    two_k_heat_center_type varchar(300),
    raw_calculator_number varchar(300),
    si_code varchar(100),
    calculator_type_text varchar(300),
    raw_import jsonb NOT NULL DEFAULT '{}'::jsonb,
    source_sheet_name varchar(300),
    source_row_number integer,
    projected_at timestamptz,
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    version integer NOT NULL DEFAULT 0 CHECK (version >= 0)
);

CREATE INDEX ix_uute_profile_zhes_ci ON uute_reference_profile(lower(zhes));
CREATE INDEX ix_uute_profile_rso_ci ON uute_reference_profile(lower(rso));

CREATE TABLE vz_tgk01_selection_ref (
    id uuid PRIMARY KEY,
    installation_id uuid NOT NULL REFERENCES vzljot_installation(id),
    external_selection_id integer NOT NULL,
    device_id uuid REFERENCES vz_device_ref(id),
    serial varchar(300),
    normalized_serial varchar(300),
    configured_scheme varchar(200),
    actual_scheme varchar(200),
    actual_type_text varchar(300),
    source_hash char(64) NOT NULL,
    observed_at timestamptz NOT NULL,
    active boolean NOT NULL DEFAULT true,
    UNIQUE (installation_id, external_selection_id)
);

CREATE INDEX ix_tgk01_selection_device ON vz_tgk01_selection_ref(device_id);

CREATE TABLE device_attachment_interval (
    id uuid PRIMARY KEY,
    device_id uuid NOT NULL REFERENCES vz_device_ref(id),
    node_id uuid NOT NULL REFERENCES vz_node_ref(id),
    source_node_equip_id integer,
    uute_binding_id uuid REFERENCES uute_binding(id),
    valid_from timestamptz,
    valid_to timestamptz,
    observed_after timestamptz,
    observed_at timestamptz NOT NULL,
    precision varchar(30) NOT NULL CHECK (precision IN ('EXACT', 'POLLING_DETECTED')),
    source varchar(40) NOT NULL,
    opening_event_id uuid REFERENCES change_event(id),
    closing_event_id uuid REFERENCES change_event(id),
    CHECK (valid_to IS NULL OR valid_from IS NULL OR valid_to >= valid_from)
);

CREATE UNIQUE INDEX uq_open_device_node_interval
    ON device_attachment_interval(device_id, node_id) WHERE valid_to IS NULL;

CREATE TABLE saved_view (
    id uuid PRIMARY KEY,
    user_id uuid NOT NULL REFERENCES app_user(id),
    resource_type varchar(50) NOT NULL,
    name varchar(200) NOT NULL,
    configuration jsonb NOT NULL,
    is_default boolean NOT NULL DEFAULT false,
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    version integer NOT NULL DEFAULT 0 CHECK (version >= 0),
    UNIQUE (user_id, resource_type, name)
);

CREATE UNIQUE INDEX uq_default_saved_view
    ON saved_view(user_id, resource_type) WHERE is_default;

