#!/usr/bin/env python3
"""Offline DBA bundle integrity, relationship and schema-drift checks. Never approves capabilities."""
import argparse
from collections import Counter
from datetime import datetime, timezone
import hashlib
import json
from pathlib import Path

VERSION = 1
QUERY_VERSION = 3
DATASETS = ('environment', 'schema', 'identity', 'channels', 'permissions', 'readings')
IDENTITIES = ('addresses', 'nodes', 'devices', 'attachments', 'schemes', 'schemeCatalog', 'types', 'tgk01')
IDENTITY_FIELDS = {
    'addresses': {'Id', 'Name', 'AddressId'}, 'nodes': {'Id', 'Name', 'AddressId'},
    'devices': {'Id', 'Name', 'SerialNumber', 'EquipTypeId'}, 'attachments': {'Id', 'NodeId', 'EquipId'},
    'schemes': {'Id', 'Name', 'NodeId', 'NodeEquipId', 'SchemeId', 'TimeStart', 'TimeEnd'},
    'schemeCatalog': {'Id', 'Name', 'Guid'}, 'types': {'Id', 'Name', 'Guid'},
    'tgk01': {'ID', 'EquipID', 'SchemeMeasure', 'EquipTypeActual', 'SchemeMeasureActual', 'SerialNumber'}}


def utcnow():
    return datetime.now(timezone.utc).isoformat()


def sha(path):
    return hashlib.sha256(Path(path).read_bytes()).hexdigest()


def digest(value):
    return hashlib.sha256(json.dumps(value, ensure_ascii=False, sort_keys=True,
                                    separators=(',', ':'), allow_nan=False).encode()).hexdigest()


def read(path):
    def unique(pairs):
        result = {}
        for key, value in pairs:
            if key in result:
                raise ValueError('Duplicate JSON key')
            result[key] = value
        return result
    return json.loads(Path(path).read_text(encoding='utf-8'), object_pairs_hook=unique,
                      parse_constant=lambda _: (_ for _ in ()).throw(ValueError('Non-finite JSON')))


def write_new(path, value):
    """Never overwrite evidence or follow an existing output symlink."""
    path = Path(path)
    path.parent.mkdir(parents=True, exist_ok=True, mode=0o700)
    with path.open('x', encoding='utf-8') as stream:
        path.chmod(0o600)
        json.dump(value, stream, ensure_ascii=False, indent=2, allow_nan=False)
        stream.write('\n')


def row_counts(data):
    if isinstance(data, list):
        if len(data) == 4 and all(isinstance(v, list) for v in data):
            return dict(zip(('columns', 'indexes', 'foreignKeys', 'modules'), map(len, data)))
        return {'rows': len(data)}
    if not isinstance(data, dict):
        raise ValueError('Dataset must be a JSON object or array')
    return {k: len(v) for k, v in data.items() if isinstance(v, list)}


def identity_errors(data, allow_legacy_tgk01=False):
    errors = []
    indexes = {}
    for name in IDENTITIES:
        rows = data.get(name)
        if not isinstance(rows, list) or any(not isinstance(r, dict) for r in rows):
            errors.append(f'IDENTITY_SECTION_INVALID:{name}')
            continue
        key = 'ID' if name == 'tgk01' else 'Id'
        legacy = name == 'tgk01' and allow_legacy_tgk01 and bool(rows) and all('ID' not in r for r in rows)
        required = IDENTITY_FIELDS[name] - ({'ID'} if legacy else set())
        if any(not required <= set(row) for row in rows):
            errors.append(f'IDENTITY_FIELDS_MISSING:{name}')
        if legacy:
            # Preserve every legacy row for relationship checks; never use EquipID as a row key.
            indexes[name] = dict(enumerate(rows))
            continue
        ids = [r.get(key) for r in rows]
        if any(type(i) is not int for i in ids):
            errors.append(f'IDENTITY_ID_INVALID:{name}')
        if len(set(ids)) != len(ids):
            errors.append(f'DUPLICATE_ID:{name}')
        indexes[name] = {r.get(key): r for r in rows if type(r.get(key)) is int}
    relations = [('addresses', 'AddressId', 'addresses', True),
                 ('nodes', 'AddressId', 'addresses', True), ('devices', 'EquipTypeId', 'types', False),
                 ('attachments', 'EquipId', 'devices', False), ('attachments', 'NodeId', 'nodes', False),
                 ('schemes', 'NodeId', 'nodes', False), ('schemes', 'NodeEquipId', 'attachments', True),
                 ('schemes', 'SchemeId', 'schemeCatalog', False), ('tgk01', 'EquipID', 'devices', True)]
    for source, field, target, nullable in relations:
        for row in indexes.get(source, {}).values():
            if field not in row or (row[field] is None and not nullable) or (
                    row[field] is not None and row[field] not in indexes.get(target, {})):
                errors.append(f'BROKEN_RELATION:{source}.{field}')
    for scheme in indexes.get('schemes', {}).values():
        link = indexes.get('attachments', {}).get(scheme.get('NodeEquipId'))
        if link and link.get('NodeId') != scheme.get('NodeId'):
            errors.append('SCHEME_ATTACHMENT_NODE_MISMATCH')
    pairs = [(r.get('NodeId'), r.get('EquipId')) for r in indexes.get('attachments', {}).values()]
    if len(pairs) != len(set(pairs)):
        errors.append('DUPLICATE_ATTACHMENT_PAIR')
    return sorted(set(errors))


def normalized(value):
    if isinstance(value, dict):
        return {k: normalized(v) for k, v in sorted(value.items()) if v is not None}
    if isinstance(value, list):
        return sorted((normalized(v) for v in value), key=lambda v: json.dumps(v, sort_keys=True))
    return value.replace('\r\n', '\n') if isinstance(value, str) else value


def schema_errors(schema):
    if not isinstance(schema, list) or len(schema) != 4 or any(not isinstance(s, list) for s in schema):
        return ['SCHEMA_SHAPE_INVALID']
    errors = []
    for section in schema:
        if any(not isinstance(r, dict) for r in section):
            return ['SCHEMA_ROW_INVALID']
        if len({digest(r) for r in section}) != len(section):
            errors.append('DUPLICATE_SCHEMA_ROW')
    if any(not isinstance(m.get('definition'), str) or not m['definition'].strip() for m in schema[3]):
        errors.append('MODULE_DEFINITION_UNKNOWN')
    tables = {c.get('tableName') for c in schema[0] if c.get('schemaName') == 'dbo'}
    if not {'Address', 'Node', 'Equip', 'NodeEquip', 'MeasureScheme', 'EquipType', 'Scheme', 'EquipTGK01'} <= tables:
        errors.append('CORE_SCHEMA_INCOMPLETE')
    return errors


def validate_bundle(directory):
    directory = Path(directory)
    errors, unknowns, data = [], [], {}
    manifest = read(directory / 'manifest.json')
    if manifest.get('bundleVersion') != VERSION or manifest.get('queryVersion') not in (1, 2, QUERY_VERSION):
        errors.append('UNSUPPORTED_BUNDLE_VERSION')
    for field in ('sourceId', 'database', 'capturedAtUtc', 'collector', 'scope'):
        if not isinstance(manifest.get(field), str) or not manifest[field].strip():
            errors.append('MISSING_MANIFEST_FIELD:' + field)
    try:
        captured = datetime.fromisoformat(manifest['capturedAtUtc'].replace('Z', '+00:00'))
        if captured.tzinfo is None or captured > datetime.now(captured.tzinfo):
            raise ValueError('Invalid capture time')
    except (ValueError, KeyError):
        errors.append('INVALID_CAPTURE_TIME')
    files = manifest.get('files', {})
    if set(files) != {n + '.json' for n in DATASETS}:
        errors.append('INCOMPLETE_FILE_SET')
    for name in DATASETS:
        filename = name + '.json'
        path = directory / filename
        entry = files.get(filename, {})
        if path.is_symlink() or not path.is_file():
            errors.append('MISSING_OR_UNSAFE_FILE:' + name)
            continue
        if sha(path) != entry.get('sha256'):
            errors.append('HASH_MISMATCH:' + name)
            continue
        value = read(path)
        if row_counts(value) != entry.get('rowCounts'):
            errors.append('ROW_COUNT_MISMATCH:' + name)
        data[name] = value
    for name, expected in [('environment', dict), ('identity', dict), ('schema', list),
                           ('channels', list), ('permissions', list), ('readings', list)]:
        if name in data and not isinstance(data[name], expected):
            errors.append('INVALID_DATASET_SHAPE:' + name)
            del data[name]
    if 'identity' in data:
        legacy = manifest.get('queryVersion') in (1, 2)
        errors += identity_errors(data['identity'], allow_legacy_tgk01=legacy)
        tgk_rows = data['identity'].get('tgk01')
        if legacy and isinstance(tgk_rows, list) and any('ID' not in r for r in tgk_rows if isinstance(r, dict)):
            unknowns.append('TGK01_ROW_IDENTITIES_UNAVAILABLE')
    if 'schema' in data:
        unknowns += schema_errors(data['schema'])
    if 'channels' in data:
        required = {'tableName', 'ordinal', 'channel', 'sqlType', 'nullable', 'unitCode', 'unitLabel', 'unitGroup'}
        if any(not isinstance(r, dict) or not required <= set(r) for r in data['channels']):
            errors.append('CHANNEL_FIELDS_MISSING')
        elif len({(r['tableName'], r['channel']) for r in data['channels']}) != len(data['channels']):
            errors.append('DUPLICATE_CHANNEL')
        if not data['channels']:
            unknowns.append('CHANNEL_CATALOGUE_EMPTY')
    if not data.get('permissions'):
        unknowns.append('PERMISSION_EVIDENCE_EMPTY')
    environment = data.get('environment', {})
    if environment.get('database') != manifest.get('database'):
        errors.append('SOURCE_DATABASE_MISMATCH')
    if environment.get('metadataVisibilityComplete') is not True:
        unknowns.append('METADATA_VISIBILITY_UNKNOWN')
    if not environment.get('vzljotProductVersion'):
        unknowns.append('VZLJOT_PRODUCT_VERSION_REQUIRED')
    if environment.get('readAccountPermissionsVerified') is not True:
        unknowns.append('APPLICATION_READ_PERMISSIONS_REVIEW_REQUIRED')
    if manifest.get('consistentSnapshot') is not True:
        unknowns.append('CROSS_QUERY_CONSISTENCY_NOT_ESTABLISHED')
    if 'readings' in data:
        from collect_mapping import TABLES
        samples = data['readings']
        if any(not isinstance(r, dict) or not isinstance(r.get('rows'), list)
               or any(not isinstance(row, dict) for row in r['rows']) for r in samples):
            errors.append('INVALID_SAMPLE_SHAPE')
            samples = []
        if Counter(r.get('archive') for r in samples) != Counter(TABLES):
            errors.append('INCOMPLETE_ARCHIVE_SET')
        owners = {r['Id'] for r in data.get('identity', {}).get('devices', [])}
        for sample in samples:
            if sample.get('status') != 'COLLECTED':
                unknowns.append('ARCHIVE_UNAVAILABLE:' + sample.get('archive', '?'))
            for row in sample.get('rows', []):
                if row.get('EquipId') not in owners:
                    errors.append('READING_OWNER_MISSING')
                if not {'EquipId', 'TimeStamp', 'SourceTime', 'Time'} <= set(row):
                    errors.append('READING_FIELDS_MISSING')
            expected = files.get('readings.json', {}).get('sampleRowCounts', {}).get(sample.get('archive'))
            if expected != len(sample.get('rows', [])):
                errors.append('SAMPLE_ROW_COUNT_MISMATCH')
    result = {'bundleVersion': VERSION, 'checkedAtUtc': utcnow(), 'manifestSha256': sha(directory / 'manifest.json'),
              'valid': not errors, 'errors': sorted(set(errors)), 'unknowns': sorted(set(unknowns)),
              'capabilityApproved': False, 'fingerprintVersion': 1,
              'schemaEvidenceFingerprint': digest(normalized(data['schema'])) if 'schema' in data and not schema_errors(data['schema']) else None,
              'schemaFingerprint': digest(normalized(data['schema'])) if 'schema' in data and not unknowns and not errors else None}
    return result, data


def compare_schema(before, after):
    """Return definition hashes rather than private SQL; never equate counts with parity."""
    keys = [('schemaName', 'tableName', 'columnName'),
            ('schemaName', 'tableName', 'name', 'index_column_id'),
            ('name', 'parentTable', 'parentColumn', 'referencedTable', 'referencedColumn'),
            ('schemaName', 'name', 'type_desc')]
    changes = []
    for label, fields, left, right in zip(('columns', 'indexes', 'foreignKeys', 'modules'), keys, before, after):
        def index(rows):
            result = {}
            for row in rows:
                key = tuple(row.get(k) for k in fields)
                if key in result:
                    raise ValueError('Duplicate schema identity')
                result[key] = normalized(row)
            return result
        lmap, rmap = index(left), index(right)
        for key in sorted(lmap.keys() | rmap.keys(), key=str):
            if lmap.get(key) == rmap.get(key):
                continue
            archive = any(str(v).startswith('Table_') for v in key)
            impact = ['READINGS', 'REPORTING'] if archive else ['INVENTORY', 'FUTURE_WRITES']
            if label in ('modules', 'foreignKeys'):
                impact = ['INVENTORY', 'READINGS', 'REPORTING', 'FUTURE_WRITES']
            if any('TGK01' in str(v) for v in key):
                impact = sorted(set(impact + ['REPORTING']))
            changes.append({'section': label, 'identity': list(key),
                            'change': 'ADDED' if key not in lmap else 'REMOVED' if key not in rmap else 'CHANGED',
                            'beforeSha256': digest(lmap[key]) if key in lmap else None,
                            'afterSha256': digest(rmap[key]) if key in rmap else None,
                            'reviewImpact': impact})
    return changes


def inventory_row(row, section):
    result = dict(row)
    if section == 'schemes':
        # ODBC emits zero seconds; JDBC omits them. Normalize only known SQL
        # datetime fields, without inferring a timezone or changing evidence.
        for field in ('TimeStart', 'TimeEnd'):
            value = result.get(field)
            if isinstance(value, str):
                try:
                    result[field] = datetime.fromisoformat(value).isoformat(timespec='microseconds')
                except ValueError:
                    pass  # Preserve unknown encodings as differences for review.
    return normalized(result)


def compare_inventory(before, after):
    result = {}
    for section in IDENTITIES:
        if section not in before or section not in after:
            result[section] = {'state': 'BASELINE_OR_CURRENT_MISSING'}
            continue
        key = 'ID' if section == 'tgk01' else 'Id'
        rows = before[section] + after[section]
        if any(type(r.get(key)) is not int for r in rows):
            result[section] = {'state': 'ROW_IDENTITIES_UNAVAILABLE'}
            continue
        if any(len({r[key] for r in side[section]}) != len(side[section]) for side in (before, after)):
            raise ValueError('Duplicate inventory identity')
        left = {r[key]: r for r in before[section]}
        right = {r[key]: r for r in after[section]}
        result[section] = {'addedIds': sorted(right.keys() - left.keys()),
                           'removedIds': sorted(left.keys() - right.keys()),
                           'changedIds': sorted(k for k in left.keys() & right.keys() if inventory_row(left[k], section) != inventory_row(right[k], section))}
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('bundle', type=Path)
    parser.add_argument('--baseline-schema', type=Path)
    parser.add_argument('--baseline-identity', type=Path)
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    result, data = validate_bundle(args.bundle)
    if result['valid'] and args.baseline_schema and not schema_errors(data['schema']):
        baseline = read(args.baseline_schema)
        result['baselineSchemaSha256'] = sha(args.baseline_schema)
        result['baselineUnknowns'] = schema_errors(baseline)
        result['schemaChanges'] = compare_schema(baseline, data['schema'])
    if result['valid'] and args.baseline_identity:
        baseline_identity = read(args.baseline_identity)
        baseline_errors = [e for e in identity_errors(baseline_identity, allow_legacy_tgk01=True) if e != 'IDENTITY_SECTION_INVALID:tgk01']
        result['baselineIdentitySha256'] = sha(args.baseline_identity)
        result['baselineIdentityErrors'] = baseline_errors
        if not baseline_errors:
            result['inventoryChanges'] = compare_inventory(baseline_identity, data['identity'])
    write_new(args.output, result)
    print(json.dumps({'valid': result['valid'], 'errors': result['errors'], 'unknowns': result['unknowns'], 'approved': False}))
    return 0 if result['valid'] and not result['unknowns'] else 1


if __name__ == '__main__':
    try:
        raise SystemExit(main())
    except (ValueError, OSError, KeyError, TypeError):
        raise SystemExit('Invalid or unreadable discovery bundle; no approval was made.')
