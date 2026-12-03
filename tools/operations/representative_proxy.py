"""Verify encoding and the authentication boundary on isolated УУТЭ detail reads."""

import gzip
import json
import subprocess

from native_full_rollback import HOSTNAME, require
from representative_fixture import topology_id


def check_detail_encoding(request, detail_path):
    result = {}
    for label, path in (('detail', detail_path), ('devices', detail_path + '/devices')):
        plain_status, plain_headers, plain = request(path, False, True)
        gzip_status, gzip_headers, encoded = request(path, True, True)
        anonymous_status, anonymous_headers, _ = request(path, True, False)
        require(plain_status == gzip_status == 200 and plain_headers.get('content-encoding', 'identity') == 'identity',
                'Unexpected identity response for isolated УУТЭ detail')
        variants = {entry.strip().lower() for entry in gzip_headers.get('vary', '').split(',')}
        require(gzip_headers.get('content-encoding') == 'gzip' and 'accept-encoding' in variants,
                'Isolated УУТЭ proxy did not negotiate gzip')
        require(anonymous_status in (401, 403) and 'content-encoding' not in anonymous_headers,
                'Unexpected anonymous УУТЭ response')
        require(len(encoded) < len(plain) and json.loads(gzip.decompress(encoded)) == json.loads(plain),
                'Compressed УУТЭ response changed or did not reduce the payload')
        result[label] = {'identityBytes': len(plain), 'gzipBytes': len(encoded)}
    return result


def verify_detail_encoding(drill):
    head, body = (drill.root / name for name in ('encoding-headers', 'encoding-body'))

    def request(path, accepts_gzip, authenticated):
        args = ['curl', '--silent', '--show-error', '--noproxy', '*', '--max-time', '20',
                '--cacert', str(drill.ca), '--connect-to', f'{HOSTNAME}:{drill.port}:127.0.0.1:{drill.port}',
                '--dump-header', str(head), '--output', str(body), '--write-out', '%{http_code}',
                '--header', 'Accept-Encoding: ' + ('gzip' if accepts_gzip else 'identity')]
        if authenticated:
            args.extend(('--cookie', str(drill.cookies)))
        status = subprocess.check_output([*args, f'https://{HOSTNAME}:{drill.port}{path}'], timeout=25, text=True)
        headers = {}
        for line in head.read_text().splitlines():
            name, sep, value = line.partition(':')
            if sep:
                key = name.lower()
                headers[key] = headers[key] + ', ' + value.strip() if key in headers else value.strip()
        return int(status), headers, body.read_bytes()

    return check_detail_encoding(request, '/api/v1/uutes/' + topology_id('uute', 1))
