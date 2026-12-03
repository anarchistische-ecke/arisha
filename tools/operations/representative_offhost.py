#!/usr/bin/env python3
"""Move synthetic drill HTTPS clients across a private SSH loopback tunnel."""

import argparse
import base64
from copy import copy
import hmac
from http.client import HTTPConnection
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import os
from pathlib import Path
import re
import ssl
import tempfile
from types import SimpleNamespace
from urllib.parse import unquote

from representative_fixture import USERS
from representative_requests import Oracle, Session, exercise
from owned_process import install_termination_handler


RUN_PATH = '/run'
TOKEN_HEADER = 'X-Arisha-Load-Token'
MAX_REQUEST = 2 * 1024 * 1024
MAX_RESPONSE = 16 * 1024 * 1024


def read_token(path):
    if path.is_symlink() or not path.is_file() or path.stat().st_mode & 0o077:
        raise ValueError('Load bridge requires a private token file')
    with path.open() as stream:
        token = stream.read(80).strip()
    if not re.fullmatch('[a-f0-9]{64}', token):
        raise ValueError('Invalid load bridge token')
    return token


def serve(port, token, execute):
    class LoadBridgeServer(ThreadingHTTPServer):
        request_queue_size = USERS * 4

    class Handler(BaseHTTPRequestHandler):
        def log_message(self, *_):
            pass

        def setup(self):
            self.request.settimeout(10)
            super().setup()

        def reply(self, status, value):
            payload = json.dumps(value, allow_nan=False).encode()
            if len(payload) > MAX_RESPONSE:
                status, payload = 502, b'{"error":"load client response exceeds limit"}'
            self.send_response(status)
            self.send_header('Content-Type', 'application/json')
            self.send_header('Content-Length', str(len(payload)))
            self.end_headers()
            self.wfile.write(payload)

        def do_POST(self):
            if self.path != RUN_PATH:
                self.reply(404, {'error': 'unknown load bridge operation'})
                return
            supplied = self.headers.get(TOKEN_HEADER, '').encode()
            if not hmac.compare_digest(supplied, token.encode()):
                self.reply(403, {'error': 'load bridge authentication failed'})
                return
            try:
                length = int(self.headers.get('Content-Length', '0'))
                if not 0 < length <= MAX_REQUEST:
                    raise ValueError
                message = json.loads(self.rfile.read(length))
                if not isinstance(message, dict) or not message:
                    raise ValueError
            except (ValueError, RecursionError):
                self.reply(400, {'error': 'invalid load bridge request'})
                return
            try:
                result = execute(message)
                if not isinstance(result, dict):
                    raise ValueError
            except Exception:
                self.reply(502, {'error': 'load client operation failed'})
                return
            self.reply(200, result)

    return LoadBridgeServer(('127.0.0.1', port), Handler)


def exchange(port, token, message, *, timeout=75):
    connection = HTTPConnection('127.0.0.1', port, timeout=timeout)
    try:
        connection.request('POST', RUN_PATH, json.dumps(message), {TOKEN_HEADER: token})
        with connection.getresponse() as response:
            if response.status != 200:
                raise RuntimeError(f'Off-host load client refused operation ({response.status})')
            payload = response.read(MAX_RESPONSE + 1)
            if len(payload) > MAX_RESPONSE:
                raise RuntimeError('Off-host load client response exceeds limit')
        value = json.loads(payload)
        if not isinstance(value, dict):
            raise RuntimeError('Invalid off-host load client response')
        return value
    finally:
        connection.close()


def validate_request(message):
    if (not isinstance(message, dict)
            or set(message) != {'action', 'number', 'path', 'method', 'payload', 'status', 'key', 'binary'}
            or message['action'] != 'request'):
        raise ValueError('Invalid load request fields')
    path, key = message['path'], message['key']
    if (type(message['number']) is not int or not 1 <= message['number'] <= USERS
            or not isinstance(path, str) or not re.fullmatch(r'/(?!/)[!-~]{0,2047}', path)
            or '\\' in path or '#' in path
            or any(part in ('.', '..') for part in unquote(path.partition('?')[0]).split('/'))
            or message['method'] not in ('GET', 'POST', 'PATCH')
            or (message['payload'] is not None and not isinstance(message['payload'], dict))
            or type(message['status']) is not int or not 100 <= message['status'] <= 599
            or (key is not None and (not isinstance(key, str) or not re.fullmatch(r'[!-~]{1,200}', key)))
            or type(message['binary']) is not bool):
        raise ValueError('Invalid load request values')


class FixtureClients:
    def __init__(self, directory, fixture_port):
        self.directory = directory
        self.drill = SimpleNamespace(port=fixture_port, ca=directory / 'fixture-ca.crt')
        self.sessions = {}
        self.oracles = {}

    def execute(self, message):
        action = message.get('action')
        if action == 'initialize':
            return self.initialize(message)
        if action == 'login':
            return self.login(message)
        if action == 'exercise':
            return self.run_exercise(message)
        validate_request(message)
        value, elapsed = self.sessions[message['number']].request(
            message['path'], message['method'], message['payload'], message['status'],
            message['key'], message['binary'])
        if message['binary']:
            value = base64.b64encode(value).decode('ascii')
        return {'value': value, 'elapsedMs': elapsed}

    def initialize(self, message):
        ca = message.get('ca')
        fixture = message.get('fixture')
        if (set(message) != {'action', 'ca', 'fixture'} or not isinstance(ca, str) or not 0 < len(ca) < 16384
                or not isinstance(fixture, dict) or fixture.get('validationData') != 'SYNTHETIC'
                or fixture.get('fixtureCanApproveSource') is not False):
            raise ValueError('Invalid synthetic fixture or CA')
        ssl.PEM_cert_to_DER_cert(ca)
        reads = Oracle(fixture)
        issues = copy(reads)
        issues.issues_enabled = True
        with self.drill.ca.open('x') as stream:
            stream.write(ca)
        self.oracles = {False: reads, True: issues}
        return {'initialized': True}

    def login(self, message):
        number, password = message.get('number'), message.get('password')
        if (set(message) != {'action', 'number', 'password'}
                or type(number) is not int or not 1 <= number <= USERS or number in self.sessions
                or not isinstance(password, str) or not re.fullmatch('Synthetic-Load-[a-f0-9]{32}', password)
                or not self.drill.ca.is_file()):
            raise ValueError('Invalid synthetic fixture account')
        self.sessions[number] = Session(self.drill, self.directory, number, password)
        return {'authenticated': True}

    def run_exercise(self, message):
        number, repeat, issues = (message.get(key) for key in ('number', 'repeat', 'issues'))
        if (set(message) != {'action', 'number', 'repeat', 'issues'} or message['action'] != 'exercise'
                or type(number) is not int or number not in self.sessions
                or type(repeat) is not int or not 0 <= repeat < 10
                or type(issues) is not bool or issues not in self.oracles):
            raise ValueError('Invalid off-host workload round')
        return {'timings': exercise(self.sessions[number], number - 1, repeat, self.oracles[issues])}


class OffHostSession:
    def __init__(self, port, token, number, password):
        self.port, self.token, self.number = port, token, number
        result = exchange(port, token, {'action': 'login', 'number': number, 'password': password})
        if result != {'authenticated': True}:
            raise RuntimeError('Off-host fixture account did not authenticate')

    def request(self, path, method='GET', payload=None, status=200, key=None, binary=False):
        result = exchange(self.port, self.token, {'action': 'request', 'number': self.number, 'path': path,
            'method': method, 'payload': payload, 'status': status, 'key': key, 'binary': binary})
        value = base64.b64decode(result['value'], validate=True) if binary else result['value']
        return value, result['elapsedMs']

    def exercise(self, repeat, issues):
        # A workload round contains up to twenty HTTPS requests.
        result = exchange(self.port, self.token, {'action': 'exercise', 'number': self.number,
            'repeat': repeat, 'issues': issues}, timeout=20 * 65 + 5)
        return result['timings']


def offhost_exercise(session, index, repeat, oracle):
    if session.number != index + 1:
        raise ValueError('Off-host account does not match workload index')
    return session.exercise(repeat, oracle.issues_enabled)


def start_sessions(drill, port, token, password, data):
    message = {'action': 'initialize', 'ca': drill.ca.read_text(), 'fixture': data}
    if exchange(port, token, message) != {'initialized': True}:
        raise RuntimeError('Off-host client did not initialize')
    return [OffHostSession(port, token, i, password) for i in range(1, USERS + 1)]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--port', type=int, default=0)
    parser.add_argument('--fixture-forward-port', type=int, required=True)
    parser.add_argument('--token-file', type=Path, required=True)
    args = parser.parse_args()
    if not 0 <= args.port <= 65535 or not 1024 <= args.fixture_forward_port <= 65535:
        parser.error('Invalid load bridge or fixture forwarding port')
    os.umask(0o077)
    install_termination_handler()
    token = read_token(args.token_file)
    with tempfile.TemporaryDirectory(prefix='arisha-load-client-') as name:
        clients = FixtureClients(Path(name), args.fixture_forward_port)
        with serve(args.port, token, clients.execute) as server:
            print(json.dumps({'status': 'LISTENING', 'loopbackPort': server.server_port}), flush=True)
            try:
                server.serve_forever()
            except KeyboardInterrupt:
                pass


if __name__ == '__main__':
    main()
