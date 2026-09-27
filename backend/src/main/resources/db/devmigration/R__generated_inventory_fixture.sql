-- Keep this repeatable development fixture safe to re-run after edits. Only the
-- reserved synthetic UUID range is touched; application and imported data stay intact.
DELETE FROM device_attachment_interval
WHERE device_id IN (
    '50000000-0000-0000-0000-000000000001',
    '50000000-0000-0000-0000-000000000002',
    '50000000-0000-0000-0000-000000000003',
    '50000000-0000-0000-0000-000000000004'
);
DELETE FROM uute_reference_profile
WHERE uute_binding_id::text LIKE '70000000-0000-0000-0000-00000000000%';
DELETE FROM uute_binding
WHERE id::text LIKE '70000000-0000-0000-0000-00000000000%';
DELETE FROM vz_measure_scheme_ref
WHERE installation_id = '10000000-0000-0000-0000-000000000001';
DELETE FROM vz_node_equip_ref
WHERE installation_id = '10000000-0000-0000-0000-000000000001';
DELETE FROM vz_device_ref
WHERE installation_id = '10000000-0000-0000-0000-000000000001';
DELETE FROM vz_node_ref
WHERE installation_id = '10000000-0000-0000-0000-000000000001';
DELETE FROM vz_address_ref
WHERE installation_id = '10000000-0000-0000-0000-000000000001';
DELETE FROM vzljot_installation
WHERE id = '10000000-0000-0000-0000-000000000001';

INSERT INTO vzljot_installation(
    id, installation_code, product_version, database_product, database_version,
    schema_fingerprint, recognized_mapping_version, last_capability_discovery_at,
    last_successful_connection_at, read_enabled, write_enabled, write_disabled_reason,
    created_at, updated_at)
VALUES (
    '10000000-0000-0000-0000-000000000001', 'DEV-FIXTURE', 'synthetic', 'Microsoft SQL Server', 'fixture',
    repeat('1', 64), 'fixture-v1', now(), now(), false, false,
    'Синтетический набор данных; внешние записи запрещены', now(), now());

INSERT INTO vz_address_ref(
    id, installation_id, external_address_id, parent_id, parent_external_address_id,
    name, canonical_full_path, source_hash, source_updated_at, observed_at, active, last_seen_at)
VALUES
    ('20000000-0000-0000-0000-000000000001', '10000000-0000-0000-0000-000000000001', 10, NULL, NULL,
     'Санкт-Петербург', 'Санкт-Петербург', repeat('2',64), now() - interval '2 minutes', now() - interval '2 minutes', true, now()),
    ('20000000-0000-0000-0000-000000000002', '10000000-0000-0000-0000-000000000001', 101, '20000000-0000-0000-0000-000000000001', 10,
     'ул. Маршала Казакова, 18', 'Санкт-Петербург / ул. Маршала Казакова, 18', repeat('3',64), now() - interval '2 minutes', now() - interval '2 minutes', true, now()),
    ('20000000-0000-0000-0000-000000000003', '10000000-0000-0000-0000-000000000001', 102, '20000000-0000-0000-0000-000000000001', 10,
     'пр. Ветеранов, 122', 'Санкт-Петербург / пр. Ветеранов, 122', repeat('4',64), now() - interval '2 minutes', now() - interval '2 minutes', true, now()),
    ('20000000-0000-0000-0000-000000000004', '10000000-0000-0000-0000-000000000001', 103, '20000000-0000-0000-0000-000000000001', 10,
     'Ленинский пр., 95', 'Санкт-Петербург / Ленинский пр., 95', repeat('5',64), now() - interval '2 minutes', now() - interval '2 minutes', true, now());

INSERT INTO vz_node_ref(
    id, installation_id, external_node_id, address_id, external_consumer_id, name, node_type, note,
    source_row_version, source_hash, source_updated_at, observed_at, active, last_seen_at)
VALUES
    ('30000000-0000-0000-0000-000000000001', '10000000-0000-0000-0000-000000000001', 501, '20000000-0000-0000-0000-000000000002', 7001,
     'УУТЭ-1', 'HEAT_METERING', 'ИТП, первый ввод', 12, repeat('6',64), now() - interval '2 minutes', now() - interval '2 minutes', true, now()),
    ('30000000-0000-0000-0000-000000000002', '10000000-0000-0000-0000-000000000001', 502, '20000000-0000-0000-0000-000000000003', 7002,
     'Узел теплоснабжения', 'HEAT_METERING', NULL, 4, repeat('7',64), now() - interval '2 minutes', now() - interval '2 minutes', true, now()),
    ('30000000-0000-0000-0000-000000000003', '10000000-0000-0000-0000-000000000001', 503, '20000000-0000-0000-0000-000000000004', 7003,
     'ИТП', 'HEAT_METERING', 'Требует проверки сопоставления', 2, repeat('8',64), now() - interval '2 minutes', now() - interval '2 minutes', true, now());

INSERT INTO vz_measure_scheme_ref(
    id, installation_id, external_measure_scheme_id, node_id, external_scheme_definition_id,
    external_node_equip_id, name, active_from, excluded, source_row_version, source_hash,
    source_updated_at, observed_at, active, last_seen_at)
VALUES
    ('40000000-0000-0000-0000-000000000001', '10000000-0000-0000-0000-000000000001', 801, '30000000-0000-0000-0000-000000000001', 41,
     901, 'СИ-1', DATE '2022-01-01', false, 7, repeat('9',64), now() - interval '2 minutes', now() - interval '2 minutes', true, now()),
    ('40000000-0000-0000-0000-000000000002', '10000000-0000-0000-0000-000000000001', 802, '30000000-0000-0000-0000-000000000002', 44,
     903, 'СИ-4', DATE '2021-09-01', false, 8, repeat('a',64), now() - interval '2 minutes', now() - interval '2 minutes', true, now()),
    ('40000000-0000-0000-0000-000000000003', '10000000-0000-0000-0000-000000000001', 803, '30000000-0000-0000-0000-000000000003', 45,
     NULL, 'СИ-5', NULL, false, 2, repeat('b',64), now() - interval '2 minutes', now() - interval '2 minutes', true, now());

INSERT INTO vz_device_ref(
    id, installation_id, external_device_id, name, normalized_name, serial, normalized_serial,
    external_type_id, type_name, external_modification_id, modification_name,
    last_verification_date, next_verification_date, source_hash, source_updated_at,
    observed_at, active, last_seen_at)
VALUES
    ('50000000-0000-0000-0000-000000000001', '10000000-0000-0000-0000-000000000001', 1101, 'Тепловычислитель СПТ943', 'ТЕПЛОВЫЧИСЛИТЕЛЬ СПТ943', '941 00A123', '94100A123', 31, 'Тепловычислитель', 311, 'СПТ943.1', DATE '2024-10-14', DATE '2028-10-14', repeat('c',64), now() - interval '2 minutes', now() - interval '2 minutes', true, now()),
    ('50000000-0000-0000-0000-000000000002', '10000000-0000-0000-0000-000000000001', 1102, 'Модем Взлет АС', 'МОДЕМ ВЗЛЕТ АС', 'MD-77201', 'MD-77201', 52, 'Модем', 521, 'АС', NULL, NULL, repeat('d',64), now() - interval '2 minutes', now() - interval '2 minutes', true, now()),
    ('50000000-0000-0000-0000-000000000003', '10000000-0000-0000-0000-000000000001', 1103, 'Тепловычислитель ВКТ-7', 'ТЕПЛОВЫЧИСЛИТЕЛЬ ВКТ-7', 'VKT7-00982', 'VKT7-00982', 31, 'Тепловычислитель', 317, 'ВКТ-7', DATE '2023-05-20', DATE '2027-05-20', repeat('e',64), now() - interval '2 minutes', now() - interval '2 minutes', true, now()),
    ('50000000-0000-0000-0000-000000000004', '10000000-0000-0000-0000-000000000001', 1104, 'Расходомер ЭРСВ', 'РАСХОДОМЕР ЭРСВ', 'ER-4011', 'ER-4011', 12, 'Расходомер', 125, 'ЭРСВ-440Л', DATE '2022-11-01', DATE '2026-11-01', repeat('f',64), now() - interval '2 minutes', now() - interval '2 minutes', true, now());

INSERT INTO vz_node_equip_ref(
    id, installation_id, external_node_equip_id, node_id, device_id, source_hash,
    source_updated_at, observed_at, active, last_seen_at)
VALUES
    ('60000000-0000-0000-0000-000000000001', '10000000-0000-0000-0000-000000000001', 901, '30000000-0000-0000-0000-000000000001', '50000000-0000-0000-0000-000000000001', repeat('1',64), now() - interval '2 minutes', now() - interval '2 minutes', true, now()),
    ('60000000-0000-0000-0000-000000000002', '10000000-0000-0000-0000-000000000001', 902, '30000000-0000-0000-0000-000000000001', '50000000-0000-0000-0000-000000000002', repeat('2',64), now() - interval '2 minutes', now() - interval '2 minutes', true, now()),
    ('60000000-0000-0000-0000-000000000003', '10000000-0000-0000-0000-000000000001', 903, '30000000-0000-0000-0000-000000000002', '50000000-0000-0000-0000-000000000003', repeat('3',64), now() - interval '2 minutes', now() - interval '2 minutes', true, now()),
    ('60000000-0000-0000-0000-000000000004', '10000000-0000-0000-0000-000000000001', 904, '30000000-0000-0000-0000-000000000002', '50000000-0000-0000-0000-000000000002', repeat('4',64), now() - interval '2 minutes', now() - interval '2 minutes', true, now());

INSERT INTO uute_binding(
    id, node_id, measure_scheme_id, review_state, mapping_source, reviewed_at,
    active, created_at, updated_at, version)
VALUES
    ('70000000-0000-0000-0000-000000000001', '30000000-0000-0000-0000-000000000001', '40000000-0000-0000-0000-000000000001', 'REVIEWED', 'GENERATED_FIXTURE', now(), true, now(), now(), 0),
    ('70000000-0000-0000-0000-000000000002', '30000000-0000-0000-0000-000000000002', '40000000-0000-0000-0000-000000000002', 'REVIEWED', 'GENERATED_FIXTURE', now(), true, now(), now(), 0),
    ('70000000-0000-0000-0000-000000000003', '30000000-0000-0000-0000-000000000003', '40000000-0000-0000-0000-000000000003', 'AMBIGUOUS', 'GENERATED_FIXTURE', NULL, true, now(), now(), 0);

INSERT INTO uute_reference_profile(
    uute_binding_id, legacy_display_ordinal, contract_number, settlement_center,
    zhes, rso, raw_sheet_address, raw_calculator_number, si_code,
    calculator_type_text, raw_import, source_sheet_name, source_row_number,
    created_at, updated_at, version)
VALUES
    ('70000000-0000-0000-0000-000000000001', 17, 'Т-2024/117', 'Красносельский', 'ЖЭС №2', 'ГУП ТЭК СПб', 'Маршала Казакова д. 18', '941 00A123', 'СИ-1', 'СПТ-943', '{"synthetic":true}', 'Текущее состояние УУТЭ', 18, now(), now(), 0),
    ('70000000-0000-0000-0000-000000000002', 29, 'Т-2021/506', 'Юго-Западный', 'ЖЭС №4', 'ГУП ТЭК СПб', 'Ветеранов 122', 'VKT7-00982', 'СИ-4', 'ВКТ 7', '{"synthetic":true}', 'Текущее состояние УУТЭ', 30, now(), now(), 0),
    ('70000000-0000-0000-0000-000000000003', 44, NULL, 'Кировский', 'ЖЭС №1', 'Теплосеть СПб', 'Ленинский 95', NULL, 'СИ-5', 'не определен', '{"synthetic":true}', 'Текущее состояние УУТЭ', 45, now(), now(), 0);

INSERT INTO device_attachment_interval(
    id, device_id, node_id, source_node_equip_id, uute_binding_id, valid_from,
    observed_at, precision, source)
SELECT gen_random_uuid(), ne.device_id, ne.node_id, ne.external_node_equip_id, ub.id,
       now() - interval '1 year', ne.observed_at, 'POLLING_DETECTED', 'GENERATED_FIXTURE'
FROM vz_node_equip_ref ne
LEFT JOIN uute_binding ub ON ub.node_id = ne.node_id AND ub.active
WHERE ne.active;
