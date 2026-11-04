-- An import receipt is distinct from the source snapshot and the original owner decision.
CREATE TABLE uute_baseline_import (
    id uuid PRIMARY KEY,
    installation_id uuid NOT NULL REFERENCES vzljot_installation(id),
    actor_user_id uuid NOT NULL REFERENCES app_user(id),
    request_key varchar(100) NOT NULL,
    plan_sha256 char(64) NOT NULL,
    preview_sha256 char(64) NOT NULL,
    inventory_generation bigint NOT NULL CHECK (inventory_generation >= 1),
    owner_epoch bigint NOT NULL CHECK (owner_epoch >= 0),
    source_evidence jsonb NOT NULL,
    row_count integer NOT NULL CHECK (row_count BETWEEN 1 AND 5000),
    created_at timestamptz NOT NULL,
    UNIQUE (actor_user_id, request_key),
    UNIQUE (installation_id, plan_sha256)
);
CREATE TABLE uute_baseline_import_row (
    import_id uuid NOT NULL REFERENCES uute_baseline_import(id),
    uute_binding_id uuid NOT NULL REFERENCES uute_binding(id),
    source_row integer NOT NULL CHECK (source_row >= 2),
    row_evidence_sha256 char(64) NOT NULL,
    original_decision jsonb NOT NULL,
    source_cells jsonb NOT NULL,
    PRIMARY KEY (import_id, source_row),
    UNIQUE (import_id, uute_binding_id)
);

CREATE FUNCTION reject_uute_import_mutation()
RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'UUTE import evidence is append-only';
END;
$$;
CREATE TRIGGER uute_import_immutable BEFORE UPDATE OR DELETE ON uute_baseline_import
    FOR EACH ROW EXECUTE FUNCTION reject_uute_import_mutation();
CREATE TRIGGER uute_import_row_immutable BEFORE UPDATE OR DELETE ON uute_baseline_import_row
    FOR EACH ROW EXECUTE FUNCTION reject_uute_import_mutation();
