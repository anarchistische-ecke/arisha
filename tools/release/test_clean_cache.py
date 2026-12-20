"""Tests for clean_cache."""

import unittest
from unittest import mock

import clean_cache as cc


def row(**kwargs):
    base = {'Mutable': 'false', 'Reclaimable': 'true', 'Shared': 'false',
            'Type': 'regular', 'Description': ''}
    base.update(kwargs)
    return base


GOOD_HASH = 'a' * 64
GOOD_ID = 'sha256:' + GOOD_HASH


def image_data(**kwargs):
    data = {'image_id': GOOD_ID,
            'status': 'BUILT',
            'image': 'vzljot-operations:v1.2',
            'image_archive_sha256': GOOD_HASH}
    data.update(kwargs)
    return data


class EligibleTest(unittest.TestCase):

    def test_accepts_good(self):
        for status in ('BUILT', 'BUILT_VERIFIED_NOT_DEPLOYED', 'DEPLOYED_VERIFIED'):
            self.assertTrue(cc.eligible(image_data(status=status), {GOOD_ID}))

    def test_rejects_bad_fields(self):
        cases = [
            {'image_id': 'sha256:' + 'b' * 64},  # unavailable
            {'image_id': 'unavailable'},
            {'status': 'OTHER'},
            {'image': 'vzljot-operations:'},
            {'image': 'vzljot-operations:X'},
            {'image': 'other:v1'},
            {'image_archive_sha256': 'abc'},
        ]
        for change in cases:
            with self.subTest(change=change):
                self.assertFalse(cc.eligible(image_data(**change), {GOOD_ID}))


def layers(shared='true'):
    return {
        'p': row(Description='[stage-2 3/5] WORKDIR /app'),
        'c': row(Description=cc.COPY, Parent='p', Shared=shared),
        'ch': row(Description=cc.CHOWN, Parent='c', Shared=shared),
    }


class ReleasedLayersTest(unittest.TestCase):
    def test_returns_child_then_key(self):
        self.assertEqual(cc.released_layers(layers(), layers('false')),
                         ['ch', 'c'])

    def test_rejects_unrelated_shared_mutable(self):
        for mutate in (
            lambda b, a: (a['c'].update(Shared='true'), a['ch'].update(Shared='true')),
            lambda b, a: (a['ch'].update(Mutable='true')),
            lambda b, a: (a['ch'].update(Reclaimable='false')),
            lambda b, a: (a['ch'].update(Type='symlink')),
        ):
            with self.subTest(mutate=mutate):
                before = layers()
                after = layers('false')
                mutate(before, after)
                self.assertEqual(cc.released_layers(before, after), [])

    def test_rejects_old_private(self):
        before = layers()
        after = layers('false')
        before['ch'].update(Shared='false')
        self.assertEqual(cc.released_layers(before, after), [])

    def test_rejects_wrong_ancestor(self):
        before = layers()
        after = layers('false')
        after['p']['Description'] = 'WORKDIR'
        self.assertEqual(cc.released_layers(before, after), [])

    def test_rejects_extra_descendants(self):
        before = layers()
        after = layers('false')
        before['extra'] = after['extra'] = row(Description='extra', Parent='ch')
        self.assertEqual(cc.released_layers(before, after), [])

    def test_keys_change_raises(self):
        before = layers()
        after = layers('false')
        after['extra'] = row(Parent='')
        with self.assertRaises(RuntimeError):
            cc.released_layers(before, after)


class MaintainTest(unittest.TestCase):

    def setUp(self):
        def stub(name, value):
            patch = mock.patch.object(cc, name, return_value=value)
            self.addCleanup(patch.stop)
            return patch.start()

        baseline = {'candidate': 'live'}
        active = mock.patch.object(cc.host, 'active_baseline', return_value=baseline)
        active.start()
        self.addCleanup(active.stop)
        stub('read', baseline)
        stub('runtime', {'container': ('live', [])})
        stub('protected_images', {'rollback'})
        stub('image_ids', None).side_effect = lambda: set(self.loaded)
        self.loaded = {'live', 'rollback', GOOD_ID}
        self.plan = stub('plan', {GOOD_ID: ('release.json', image_data())})
        self.check = stub('check_image', True)
        self.cache = stub('cache', layers())
        self.docker = stub('docker', '')
        self.report = {'removedImages': [], 'removedLayers': []}

    def test_dry_run_no_delete(self):
        cc.maintain(False, self.report, self.fail)
        self.assertEqual(self.plan.call_args.args[0], {GOOD_ID})
        self.docker.assert_called_once_with('volume', 'ls', '-q')
        self.check.assert_not_called()

    def test_recheck_fails_aborts(self):
        self.check.return_value = False
        with self.assertRaisesRegex(RuntimeError, 'tag set'):
            cc.maintain(True, self.report, lambda: None)
        self.assertTrue(all(call.args[0] == 'volume' for call in self.docker.call_args_list))

    def test_selects_only_allowed_layer_deletes(self):
        entries = layers()
        def inspect(*args):
            if args:
                return {key: row for key, row in entries.items() if args == ('--filter', 'id=' + key)}
            return entries.copy()

        def command(*args):
            if args == ('image', 'rm', '--no-prune', GOOD_ID):
                self.loaded.remove(GOOD_ID)
                entries.update(layers('false'))
            elif args[:4] == ('buildx', 'prune', '--force', '--filter'):
                self.assertEqual(len(args), 5)
                del entries[args[4].removeprefix('id=')]
            else:
                self.assertEqual(args, ('volume', 'ls', '-q'))
            return ''

        self.docker.side_effect = command
        self.cache.side_effect = inspect
        cc.maintain(True, self.report, lambda: None)
        self.assertEqual(self.report['removedImages'], [GOOD_ID])
        self.assertEqual(self.report['removedLayers'], ['ch', 'c'])
        self.assertEqual(set(entries), {'p'})
        self.assertEqual(self.loaded, {'live', 'rollback'})
