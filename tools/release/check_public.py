"""Check public HTTPS against the verified release without a user session."""
from datetime import datetime, timezone
import argparse
import hashlib
from http.client import HTTPException
import json
from pathlib import Path
import re
from urllib.parse import urlsplit
from urllib.request import build_opener, HTTPRedirectHandler


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, *args):
        return None


def make_fetch(origin):
    parsed = urlsplit(origin)
    if (parsed.scheme != 'https' or not parsed.hostname or parsed.username is not None
            or parsed.path not in ('', '/') or parsed.query or parsed.fragment
            or not re.fullmatch(r'[a-zA-Z0-9.-]+(:[0-9]+)?', parsed.netloc)
            or parsed.port == 0 or origin != 'https://' + parsed.netloc + parsed.path):
        raise ValueError('Expected an HTTPS origin without credentials')
    opener = build_opener(NoRedirect())

    def fetch(path):
        with opener.open(origin.rstrip('/') + path, timeout=15) as response:
            data = response.read(16 * 1024 * 1024 + 1)
            if response.status != 200 or len(data) > 16 * 1024 * 1024:
                raise ValueError('Unexpected HTTP response at ' + path)
            return data

    return fetch


def check(manifest, fetch, now=None):
    aliases = {'/': 'index.html', '/status/': 'status/index.html'}
    if (not isinstance(manifest, dict) or len(manifest) > 512
            or not set(aliases.values()).issubset(manifest)):
        raise ValueError('Missing entrypoint or invalid release manifest')
    for name, digest in manifest.items():
        if (not re.fullmatch(r'[a-zA-Z0-9_./-]+', name)
                or any(part in ('', '.', '..') for part in name.split('/'))
                or not isinstance(digest, str) or not re.fullmatch(r'[0-9a-f]{64}', digest)):
            raise ValueError('Invalid release manifest entry')
    for path, name in ({'/' + name: name for name in manifest} | aliases).items():
        if hashlib.sha256(fetch(path)).hexdigest() != manifest[name]:
            raise ValueError('Static content differs at ' + path)

    def document(path):
        value = json.loads(fetch(path))
        if not isinstance(value, dict):
            raise ValueError('Expected a JSON object at ' + path)
        return value

    if document('/actuator/health/readiness').get('status') != 'UP':
        raise ValueError('Application readiness failed')
    if document('/api/v1/session').get('authenticated') is not False:
        raise ValueError('Anonymous session check failed')
    summary = document('/status/summary.json')
    generated = summary.get('generatedAt')
    if (type(summary.get('version')) is not int or summary['version'] != 1
            or summary.get('staleAfterSeconds') != 180 or not isinstance(generated, str)
            or not generated.endswith('Z')):
        raise ValueError('Invalid status summary')
    age = ((now or datetime.now(timezone.utc)) -
           datetime.fromisoformat(generated[:-1] + '+00:00')).total_seconds()
    if not 0 <= age <= 180:
        raise ValueError('Public status is stale or ahead of the clock')
    current = summary.get('current')
    for field in ('overall', 'application', 'database', 'storage', 'refresh', 'exports'):
        if not isinstance(current, dict) or current.get(field) != 'up':
            raise ValueError('Public status check failed for ' + field)
    return {'status': 'PASS', 'verifiedStaticFiles': len(manifest), 'generatedAt': generated}


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('origin')
    parser.add_argument('manifest', type=Path)
    args = parser.parse_args()
    try:
        print(json.dumps(check(json.loads(args.manifest.read_bytes()), make_fetch(args.origin))))
    except (OSError, ValueError, HTTPException) as error:
        parser.exit(1, f'Public check failed: {error}\n')
