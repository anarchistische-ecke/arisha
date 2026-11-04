-- Application-owned operational values are distinct from source references and raw baseline evidence.
CREATE TABLE uute_operational_profile (
    uute_binding_id uuid PRIMARY KEY REFERENCES uute_binding(id),
    field_values jsonb NOT NULL CHECK (jsonb_typeof(field_values) = 'object'),
    updated_by uuid NOT NULL REFERENCES app_user(id),
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL
);
CREATE INDEX ix_uute_operational_state ON uute_operational_profile ((field_values->>'operationalState'));
CREATE INDEX ix_uute_operational_readiness ON uute_operational_profile ((field_values->>'readiness'));

CREATE TABLE operational_dictionary (
    dictionary_key varchar(80) NOT NULL,
    entry_code varchar(64) NOT NULL,
    label varchar(300) NOT NULL,
    normalized_label varchar(300) NOT NULL,
    active boolean NOT NULL DEFAULT true,
    version integer NOT NULL DEFAULT 0 CHECK (version >= 0),
    updated_by uuid REFERENCES app_user(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (dictionary_key, entry_code),
    UNIQUE (dictionary_key, normalized_label)
);
INSERT INTO operational_dictionary(dictionary_key,entry_code,label,normalized_label) VALUES
 ('workPrinciple','GENERAL','Общий','общий'),
 ('workPrinciple','HEATING','ЦО','цо'),
 ('workPrinciple','HOT_WATER','ГВС','гвс'),
 ('workPrinciple','HEATING_AND_HOT_WATER','ЦО+ГВС','цо+гвс'),
 ('operationalState','OPERATIONAL','Исправен','исправен'),
 ('operationalState','IN_VERIFICATION','В поверке','в поверке'),
 ('operationalState','RECONSTRUCTION','В реконструкцию','в реконструкцию'),
 ('operationalState','FAULTY','Не исправен','не исправен'),
 ('operationalState','WORK_IN_PROGRESS','В работе','в работе'),
 ('operationalState','OUT_OF_MANAGEMENT','Вышел из управления','вышел из управления'),
 ('operationalState','TECH_ACCOUNTING','Технологический учет','технологический учет'),
 ('readiness','COMMISSIONED','Введен','введен'),
 ('readiness','READY','Готов','готов'),
 ('readiness','NOT_READY','Не готов','не готов'),
 ('portalLoaded','YES','Да','да'),
 ('portalLoaded','NO','Нет','нет'),
 ('portalLoaded','UNKNOWN','Неизвестно','неизвестно');

CREATE TABLE uute_operational_command (
    id uuid PRIMARY KEY,
    actor_user_id uuid NOT NULL REFERENCES app_user(id),
    request_key varchar(100) NOT NULL,
    request_sha256 char(64) NOT NULL,
    uute_binding_id uuid NOT NULL REFERENCES uute_binding(id),
    applied_version integer NOT NULL CHECK (applied_version > 0),
    profile_snapshot jsonb NOT NULL,
    event_id uuid NOT NULL REFERENCES change_event(id),
    created_at timestamptz NOT NULL,
    UNIQUE (actor_user_id, request_key)
);
CREATE FUNCTION reject_operational_command_mutation()
RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Operational command receipts are append-only';
END;
$$;
CREATE TRIGGER operational_command_immutable BEFORE UPDATE OR DELETE ON uute_operational_command
    FOR EACH ROW EXECUTE FUNCTION reject_operational_command_mutation();
