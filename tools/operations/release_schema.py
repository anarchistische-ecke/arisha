"""Compare versioned migration contracts without execution times or business rows."""
import hashlib
import json
import re

SQL = """SELECT coalesce(jsonb_agg(jsonb_build_object(
    'version',version,'description',description,'type',type,'script',script,
    'checksum',checksum,'success',success) ORDER BY installed_rank),'[]'::jsonb)::text
    FROM (SELECT installed_rank,version,description,type,script,checksum,success
          FROM public.flyway_schema_history ORDER BY installed_rank LIMIT 513) history"""


def contract(rows):
    if not isinstance(rows, list) or not 0 < len(rows) <= 512:
        raise ValueError('Missing or oversized migration history')
    versions = set();scripts = set()
    for row in rows:
        if (not isinstance(row, dict) or set(row) != {'version', 'description', 'type', 'script', 'checksum', 'success'}
                or not isinstance(row['version'], str) or not re.fullmatch(r'[0-9]+(?:\.[0-9]+)*', row['version'])
                or len(row['version']) > 64 or row['version'] in versions
                or not isinstance(row['description'], str) or len(row['description']) > 256
                or row['type'] != 'SQL' or not isinstance(row['script'], str)
                or not re.fullmatch(r'V[0-9][A-Za-z0-9_.-]{0,250}\.sql', row['script']) or row['script'] in scripts
                or type(row['checksum']) is not int or not -(2**31) <= row['checksum'] < 2**31
                or row['success'] is not True):
            raise ValueError('Unrecognized, repeated or failed versioned migration')
        versions.add(row['version']);scripts.add(row['script'])
    encoded = json.dumps(rows, sort_keys=True, separators=(',', ':'), ensure_ascii=False).encode()
    return {'version': 'release-schema-v1', 'sha256': hashlib.sha256(encoded).hexdigest(), 'migrations': rows}


def capture(sql):
    raw = sql(SQL)
    if len(raw.encode()) > 512 * 1024: raise ValueError('Migration metadata exceeds bounds')
    return contract(json.loads(raw))


def validate(value):
    if not isinstance(value, dict) or set(value) != {'version', 'sha256', 'migrations'} or contract(value['migrations']) != value:
        raise ValueError('Migration contract content/hash differs')
    return value
