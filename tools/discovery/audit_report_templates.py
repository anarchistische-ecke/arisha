#!/usr/bin/env python3
"""Audit pinned pure Java template plans against retained restored-schema evidence."""
import argparse
import base64
import hashlib
import json
from pathlib import Path
import re
import subprocess
import tempfile

SOURCES = ('Scheme.java', 'ValueSpec.java', 'QueryPlan.java', 'EquipTemplate.java', 'ReportTemplates.java')
PREFIX = 'src/main/java/com/example/report/'
COLUMN = re.compile(r"COALESCE\(CONVERT\(nvarchar\(50\), \[([^\]]+)\]\), N'-'\) AS c(\d+)")
LITERAL = re.compile(r"N'((?:[^']|'')*)' AS c(\d+)")
DATE = 'CONVERT(nvarchar(10), SourceTime, 104) AS c1'
HOUR = ('CAST(CASE WHEN DATEPART(HOUR, SourceTime) = 0 THEN 1 '
        'WHEN DATEPART(HOUR, SourceTime) > 0 THEN DATEPART(HOUR, SourceTime) + 1 '
        'ELSE DATEPART(HOUR, SourceTime) END AS nvarchar(2)) AS c2')


def verify_sources(root, manifest):
    hashes = {f['path']: f['sha256'] for f in manifest['files']}
    for name in SOURCES:
        path = PREFIX + name
        if hashlib.sha256((root/path).read_bytes()).hexdigest() != hashes[path]:
            raise ValueError('Pinned source hash mismatch: ' + path)


def parse_plan(sql, count):
    tail = re.fullmatch(r'SELECT (.*) FROM (Table_\w+_Present_Hour) WHERE EquipId = \? AND SourceTime BETWEEN \? AND \? '
                        r'AND NOT \(CONVERT\(date, SourceTime\) = \? AND DATEPART\(HOUR, SourceTime\) = ([01])\) ORDER BY SourceTime', sql)
    if not tail:
        raise ValueError('Unrecognized template query shape')
    select, table, hour = tail.groups()
    slots = []
    # Split only at the reviewed expression aliases, not commas inside SQL functions.
    expressions = re.findall(r'.*? AS c\d+(?:, |$)', select)
    if ''.join(expressions) != select:
        raise ValueError('Unparsed select expression')
    for position, expression in enumerate(expressions, 1):
        expression = expression.removesuffix(', ')
        column, literal = COLUMN.fullmatch(expression), LITERAL.fullmatch(expression)
        if position == 1 and expression == DATE:
            slot = {'position': position, 'kind': 'SOURCE_DATE'}
        elif position == 2 and expression == HOUR:
            slot = {'position': position, 'kind': 'SOURCE_HOUR_PLUS_ONE'}
        elif column and int(column[2]) == position:
            slot = {'position': position, 'kind': 'COLUMN', 'column': column[1]}
        elif literal and int(literal[2]) == position:
            slot = {'position': position, 'kind': 'LITERAL', 'value': literal[1].replace("''", "'")}
        else:
            raise ValueError('Unknown or reordered output expression')
        slots.append(slot)
    if len(slots) != count:
        raise ValueError('Output width mismatch')
    return {'archive': table, 'columnCount': count, 'endDateExcludedHour': int(hour), 'slots': slots}


def audit(plans, catalog, occupancy):
    schema = {}
    for c in catalog:
        key = (c['tableName'], c['channel'])
        if key in schema:
            raise ValueError('Duplicate catalogue join')
        schema[key] = c
    counts = {(t['table'], c['column']): c for t in occupancy['tables'] for c in t['channels']}
    result = []
    for plan in plans:
        if not plan['supportedByReference']:
            result.append({**plan, 'approved': False})
            continue
        parsed = parse_plan(plan['sql'], plan['columnCount'])
        for slot in parsed['slots']:
            if slot['kind'] != 'COLUMN':
                continue
            key = (parsed['archive'], slot['column'])
            metadata, coverage = schema.get(key), counts.get(key)
            slot['existsInRestoredSchema'] = metadata is not None
            slot['sqlType'] = metadata['sqlType'] if metadata else None
            slot['unitLabel'] = metadata['unitLabel'] if metadata else None
            slot['nonNullRows'] = coverage['nonNullRows'] if coverage else None
            slot['zeroRows'] = coverage['zeroRows'] if coverage else None
            slot['evidence'] = ('MISSING_COLUMN' if metadata is None else 'NO_OCCUPANCY_EVIDENCE' if coverage is None
                                else 'ALL_NULL_IN_BACKUP' if coverage['nonNullRows'] == 0 else 'VALUES_PRESENT')
        result.append({'deviceType': plan['deviceType'], 'scheme': plan['scheme'], 'supportedByReference': True,
                       'approved': False, **parsed})
    return result


def collect(root, manifest_path, mapping, occupancy_path, java_home, output):
    manifest = json.loads(manifest_path.read_text())
    verify_sources(root, manifest)
    probe = Path(__file__).parent/'java/TemplateProbe.java'
    with tempfile.TemporaryDirectory(prefix='template-probe-') as temp:
        subprocess.run([str(java_home/'bin/javac'), '-encoding', 'UTF-8', '-d', temp,
                        *(str(root/(PREFIX+n)) for n in SOURCES), str(probe)], check=True, capture_output=True)
        raw = subprocess.run([str(java_home/'bin/java'), '-cp', temp, 'com.example.report.TemplateProbe'],
                             check=True, capture_output=True, text=True).stdout
    plans = []
    for line in raw.splitlines():
        device, scheme, width, sql = line.split('\t')
        plans.append({'deviceType': base64.b64decode(device).decode(), 'scheme': scheme, 'columnCount': int(width),
                      'supportedByReference': width != '0', 'sql': base64.b64decode(sql).decode() if width != '0' else None})
    occupancy = json.loads(occupancy_path.read_text())
    catalog_path = mapping/'channel-catalog.json'
    result = {'referenceCommit': manifest['commit'], 'sourceBackupSha256': occupancy['sourceBackupSha256'],
              'approved': False, 'scope': 'Offline template construction and schema/occupancy comparison only; no JDBC or report generation.',
              'numericalParityVerified': False,
              'plans': audit(plans, json.loads(catalog_path.read_text()), occupancy)}
    output.mkdir(parents=True, exist_ok=True, mode=0o700)
    (output/'template-plans.json').write_text(json.dumps(plans, ensure_ascii=False, indent=2)+'\n')
    (output/'template-audit.json').write_text(json.dumps(result, ensure_ascii=False, indent=2)+'\n')
    inputs = [manifest_path, catalog_path, occupancy_path, probe, Path(__file__),
              *(root/(PREFIX+n) for n in SOURCES), output/'template-plans.json', output/'template-audit.json']
    (output/'manifest.json').write_text(json.dumps({str(p): hashlib.sha256(p.read_bytes()).hexdigest() for p in inputs}, indent=2)+'\n')
    print(json.dumps({'supportedPlans': sum(p['supportedByReference'] for p in plans),
                      'unsupportedPlans': sum(not p['supportedByReference'] for p in plans),
                      'columnSlots': sum(s['kind']=='COLUMN' for p in result['plans'] for s in p.get('slots',[]))}))


if __name__ == '__main__':
    p = argparse.ArgumentParser(description=__doc__)
    for name in ('source', 'source_manifest', 'mapping', 'occupancy', 'java_home', 'output'):
        p.add_argument(name, type=Path)
    a = p.parse_args()
    collect(a.source, a.source_manifest, a.mapping, a.occupancy, a.java_home, a.output)
