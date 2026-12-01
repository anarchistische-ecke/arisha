CREATE TABLE report_profile (
    id uuid PRIMARY KEY,
    code text NOT NULL CHECK (code ~ '^[A-Z][A-Z0-9_]{0,39}$'),
    display_name text NOT NULL CHECK (char_length(btrim(display_name)) BETWEEN 1 AND 120),
    version integer NOT NULL CHECK (version >= 1),
    supersedes_id uuid,
    previous_version integer GENERATED ALWAYS AS (version - 1) STORED,
    reference_commit text NOT NULL CHECK (reference_commit ~ '^[0-9a-f]{40}$'),
    definition jsonb NOT NULL CHECK (jsonb_typeof(definition) = 'object'),
    UNIQUE (code, version),
    UNIQUE (code, version, id),
    CHECK ((version = 1) = (supersedes_id IS NULL)),
    FOREIGN KEY (code, previous_version, supersedes_id) REFERENCES report_profile (code, version, id)
);

CREATE UNIQUE INDEX ix_report_profile_successor ON report_profile (supersedes_id) WHERE supersedes_id IS NOT NULL;

CREATE TRIGGER report_profile_immutable
    BEFORE UPDATE OR DELETE ON report_profile
    FOR EACH ROW EXECUTE FUNCTION reject_change_event_mutation();

-- Source facts from the reviewed reference matrix. Effective production values are pending.
INSERT INTO report_profile (id, code, display_name, version, reference_commit, definition)
VALUES ('3bb0ef01-d49b-4692-90c5-1c17784c07db', 'TGK01', 'TGK01', 1,
    '22e9b4c80c78a8ccfb68062248d5013ed7f25823', $definition$
{
    "compatibility": "SOURCE_REFERENCE",
    "encoding": "UTF-8",
    "bom": false,
    "lineEnding": "CRLF",
    "delimiter": "TAB",
    "filenameRule": "EQUIPMENT_NAME_TXT",
    "sourcePeriod": "INCLUSIVE_JDBC_DATE_WITH_TERMINAL_HOUR_EXCLUSION",
    "configurationKeys": [
        "report.contract",
        "report.param11",
        "report.param12",
        "report.param13",
        "report.param14",
        "report.param15",
        "report.param16",
        "report.param17",
        "header.contract.label",
        "header.scheme.label",
        "header.type.label",
        "header.serial.label",
        "header.param11.label",
        "header.param12.label",
        "header.param13.label",
        "header.param14.label",
        "header.param15.label",
        "header.param16.label",
        "header.param17.label",
        "scheme.SI-1.header",
        "scheme.SI-1.units",
        "scheme.SI-4.header",
        "scheme.SI-4.units",
        "scheme.SI-5.header",
        "scheme.SI-5.units"
    ],
    "combinations": [
        {"deviceType": "ВКТ-7", "scheme": "SI-1", "supportedByReference": true, "columnCount": 20, "endDateExcludedHour": 1},
        {"deviceType": "ВКТ-7", "scheme": "SI-4", "supportedByReference": true, "columnCount": 26, "endDateExcludedHour": 1},
        {"deviceType": "ВКТ-7", "scheme": "SI-5", "supportedByReference": true, "columnCount": 33, "endDateExcludedHour": 1},
        {"deviceType": "СПТ941.11", "scheme": "SI-1", "supportedByReference": true, "columnCount": 20, "endDateExcludedHour": 1},
        {"deviceType": "СПТ941.11", "scheme": "SI-4", "supportedByReference": true, "columnCount": 26, "endDateExcludedHour": 1},
        {"deviceType": "СПТ941.11", "scheme": "SI-5", "supportedByReference": true, "columnCount": 33, "endDateExcludedHour": 1},
        {"deviceType": "СПТ943 ТВ1+ТВ2", "scheme": "SI-1", "supportedByReference": true, "columnCount": 20, "endDateExcludedHour": 1},
        {"deviceType": "СПТ943 ТВ1+ТВ2", "scheme": "SI-4", "supportedByReference": true, "columnCount": 26, "endDateExcludedHour": 1},
        {"deviceType": "СПТ943 ТВ1+ТВ2", "scheme": "SI-5", "supportedByReference": true, "columnCount": 33, "endDateExcludedHour": 1},
        {"deviceType": "СПТ944", "scheme": "SI-1", "supportedByReference": true, "columnCount": 20, "endDateExcludedHour": 0},
        {"deviceType": "СПТ944", "scheme": "SI-4", "supportedByReference": true, "columnCount": 26, "endDateExcludedHour": 0},
        {"deviceType": "СПТ944", "scheme": "SI-5", "supportedByReference": true, "columnCount": 33, "endDateExcludedHour": 0},
        {"deviceType": "ТВ7", "scheme": "SI-1", "supportedByReference": true, "columnCount": 20, "endDateExcludedHour": 1},
        {"deviceType": "ТВ7", "scheme": "SI-4", "supportedByReference": true, "columnCount": 26, "endDateExcludedHour": 1},
        {"deviceType": "ТВ7", "scheme": "SI-5", "supportedByReference": true, "columnCount": 33, "endDateExcludedHour": 1},
        {"deviceType": "ТСРВ-024М", "scheme": "SI-1", "supportedByReference": true, "columnCount": 20, "endDateExcludedHour": 1},
        {"deviceType": "ТСРВ-024М", "scheme": "SI-4", "supportedByReference": false, "columnCount": 0, "endDateExcludedHour": null},
        {"deviceType": "ТСРВ-024М", "scheme": "SI-5", "supportedByReference": false, "columnCount": 0, "endDateExcludedHour": null}
    ]
}
$definition$::jsonb);
