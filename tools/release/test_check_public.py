from datetime import datetime, timezone
import hashlib
import json
import unittest

import check_public


GEN = '2024-01-01T00:00:00Z'
NOW = datetime(2024, 1, 1, 0, 1, 0, tzinfo=timezone.utc)


def _summary(**over):
    current = {f: 'up' for f in ('overall', 'application', 'database',
                                 'storage', 'refresh', 'exports')}
    summary = {'version': 1, 'generatedAt': GEN, 'staleAfterSeconds': 180,
               'current': current}
    summary.update(over)
    return summary


FILES = {'index.html': b'i', 'status/index.html': b's', 'asset.js': b'j'}


def _manifest():
    return {k: hashlib.sha256(v).hexdigest() for k, v in FILES.items()}


def _fetch(summary=None, readiness=None, session=None):
    store = {'/' + k: v for k, v in FILES.items()}
    store.update({'/': b'i', '/status/': b's',
                  '/actuator/health/readiness': json.dumps(readiness or {'status': 'UP'}).encode(),
                  '/api/v1/session': json.dumps(session or {'authenticated': False}).encode(),
                  '/status/summary.json': json.dumps(summary or _summary()).encode()})
    return store.__getitem__


class CheckTest(unittest.TestCase):
    def test_happy(self):
        m = _manifest()
        r = check_public.check(m, _fetch(), now=NOW)
        self.assertEqual(r['status'], 'PASS')
        self.assertEqual(r['verifiedStaticFiles'], len(m))

    def test_hashes_alias_and_index(self):
        m = _manifest()
        for path in ('/', '/index.html', '/status/', '/status/index.html', '/asset.js'):
            fetch = _fetch()
            with self.subTest(path=path), self.assertRaises(ValueError):
                check_public.check(m, lambda key: b'bad' if key == path else fetch(key), now=NOW)

    def test_unsafe_path_before_fetch(self):
        m = _manifest()
        m['../evil'] = '0' * 64
        calls = []

        def fetch(p):
            calls.append(p)
            raise AssertionError('should not fetch')

        with self.assertRaises(ValueError):
            check_public.check(m, fetch, now=NOW)
        self.assertEqual(calls, [])

    def test_bad_status_fields(self):
        m = _manifest()
        for summary in (
            _summary(version=2),
            _summary(staleAfterSeconds=179),
            _summary(generatedAt='2024-01-01T00:00:00'),
            _summary(current={'overall': 'up'}),
            _summary(current=_summary()['current'] | {'refresh': 'down'}),
            _summary(generatedAt='2024-01-01T00:02:01Z'),
            _summary(generatedAt='2023-12-31T23:57:59Z'),
        ):
            with self.subTest(summary=summary):
                with self.assertRaises(ValueError):
                    check_public.check(m, _fetch(summary=summary), now=NOW)

    def test_boundary_and_readiness_anon(self):
        m = _manifest()
        boundary = _summary(generatedAt='2023-12-31T23:58:00Z')
        self.assertEqual(check_public.check(m, _fetch(summary=boundary), now=NOW)['status'], 'PASS')
        with self.assertRaises(ValueError):
            check_public.check(m, _fetch(readiness={'status': 'DOWN'}), now=NOW)
        with self.assertRaises(ValueError):
            check_public.check(m, _fetch(session={'authenticated': True}), now=NOW)

    def test_make_fetch_rejects(self):
        for origin in ('http://example.com', 'https://u:p@example.com',
                       'https://u@example.com'):
            with self.subTest(origin=origin):
                with self.assertRaises(ValueError):
                    check_public.make_fetch(origin)


if __name__ == '__main__':
    unittest.main()
