-- Application-owned PostgreSQL only. No migration is applied to vendor SQL Server.
CREATE TABLE pilot_snapshot (
    version varchar(80) PRIMARY KEY,
    installation_id uuid NOT NULL REFERENCES vzljot_installation(id),
    schema_fingerprint char(64) NOT NULL,
    period_start timestamptz NOT NULL,
    period_end timestamptz NOT NULL,
    captured_at timestamptz NOT NULL,
    CHECK (period_end > period_start AND period_end - period_start <= interval '7 days')
);
CREATE TABLE pilot_reading (
    snapshot_version varchar(80) NOT NULL REFERENCES pilot_snapshot(version),
    device_id uuid NOT NULL REFERENCES vz_device_ref(id),
    source_key integer NOT NULL,
    source_time timestamptz NOT NULL,
    t1 numeric,
    t2 numeric,
    PRIMARY KEY (snapshot_version, device_id, source_time),
    UNIQUE (snapshot_version, device_id, source_key)
);
CREATE TABLE pilot_refresh_status (
    id integer PRIMARY KEY CHECK (id=1),
    last_attempt_at timestamptz NOT NULL,
    last_success_at timestamptz,
    last_error varchar(80)
);
