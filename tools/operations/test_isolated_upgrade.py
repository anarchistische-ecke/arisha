import copy
import subprocess
import unittest

from isolated_upgrade import migrate, require_isolated
from runtime_images import POSTGRES_IMAGE


class IsolatedUpgradeTest(unittest.TestCase):
    def setUp(self):
        self.name = 'vzljot-restore-0123456789ab'; self.network = self.name + '-net'
        self.image = 'sha256:' + 'a' * 64
        self.resources = {
            ('network', self.network): {'Name': self.network, 'Internal': True, 'Containers': {'db': {'Name': self.name}}},
            ('container', self.name): {'Name': '/' + self.name, 'Config': {'Image': POSTGRES_IMAGE}, 'NetworkSettings': {'Networks': {self.network: {}}}},
            ('container', self.name + '-app'): {'Name': '/' + self.name + '-app', 'Image': self.image,
                'NetworkSettings': {'Networks': {self.network: {}}}, 'Mounts': [{'Type': 'volume', 'Name': self.name+'-artifacts', 'Destination': '/app/artifacts'}]},
            ('container', self.name + '-migrate'): {'State': {'Running': False, 'ExitCode': 0}}}
        self.calls = []
    def read(self, kind, name): return copy.deepcopy(self.resources[(kind, name)])
    def fake_run(self, command, **kwargs):
        self.calls.append(command); return subprocess.CompletedProcess(command, 0)

    def test_production_names_are_refused_before_inspection_or_mutation(self):
        with self.assertRaises(ValueError):
            require_isolated('vzljot-operations-postgres-1', self.network, lambda *args: self.fail('Unexpected inspection'))
        self.assertFalse(self.calls)

    def test_external_or_shared_network_and_wrong_database_are_refused(self):
        for mutation in ('external', 'foreign', 'database'):
            with self.subTest(mutation=mutation):
                original = copy.deepcopy(self.resources)
                if mutation == 'external': self.resources[('network', self.network)]['Internal'] = False
                if mutation == 'foreign': self.resources[('network', self.network)]['Containers']['other'] = {'Name': 'production-app'}
                if mutation == 'database': self.resources[('container', self.name)]['Config']['Image'] = 'unknown:latest'
                with self.assertRaises(ValueError): require_isolated(self.name, self.network, self.read)
                self.resources = original

    def test_artifact_reset_requires_exact_app_image_mount_and_network(self):
        for mutation in ('image', 'mount', 'network'):
            with self.subTest(mutation=mutation):
                original = copy.deepcopy(self.resources); app = self.resources[('container', self.name+'-app')]
                if mutation == 'image': app['Image'] = 'sha256:' + 'b' * 64
                if mutation == 'mount': app['Mounts'][0]['Name'] = 'production-artifacts'
                if mutation == 'network': app['NetworkSettings']['Networks']['other'] = {}
                with self.assertRaises(ValueError): require_isolated(self.name, self.network, self.read, True, True, self.image)
                self.resources = original

    def test_pinned_candidate_migrates_and_reapplies_roles_with_recorded_versions(self):
        def sql(statement):
            if statement == 'ROLES': return ''
            if 'NOT success' in statement: return '0'
            return '16' if any(c[1:3] == ['start', '-a'] for c in self.calls) else '14'
        result = migrate(self.name, self.network, self.image, sql, 'ROLES', self.read, self.fake_run)
        self.assertEqual((14, 16, 'PASS'), (result['beforeVersion'], result['afterVersion'], result['result']))
        self.assertEqual(self.image, self.calls[0][-1]); self.assertEqual(['docker', 'rm', '-f', self.name+'-migrate'], self.calls[-1])
        self.assertIn('--pull=never', self.calls[0])

    def test_verified_bundle_database_id_is_accepted_and_wrong_body_is_refused(self):
        database = self.resources[('container', self.name)]
        loaded = 'sha256:' + 'b' * 64
        database['Config']['Image'] = loaded;database['Image'] = loaded
        require_isolated(self.name, self.network, self.read, postgres_image=loaded)
        result = migrate(self.name, self.network, self.image,
                         lambda statement: '0' if 'NOT success' in statement else '16', '',
                         self.read, self.fake_run, postgres_image=loaded)
        self.assertEqual('PASS', result['result'])
        database['Image'] = 'sha256:' + 'c' * 64
        with self.assertRaisesRegex(ValueError, 'database identity'):
            require_isolated(self.name, self.network, self.read, postgres_image=loaded)

    def test_floating_database_alias_is_refused_before_inspection(self):
        with self.assertRaisesRegex(ValueError, 'immutable'):
            require_isolated(self.name, self.network, lambda *args: self.fail('Unexpected inspection'),
                             postgres_image='postgres:18.6-alpine3.23')

    def test_container_failure_is_refused_even_if_docker_start_returns_zero(self):
        self.resources[('container', self.name+'-migrate')]['State']['ExitCode'] = 1
        with self.assertRaisesRegex(RuntimeError, 'migrations failed'):
            migrate(self.name, self.network, self.image, lambda sql: '14', 'ROLES', self.read, self.fake_run)
        self.assertEqual('rm', self.calls[-1][1])

    def test_failed_start_and_timeout_still_remove_owned_migration_container(self):
        for error in (subprocess.CalledProcessError(1, 'fixture'), subprocess.TimeoutExpired('fixture', 180)):
            self.calls = []
            def run(command, **kwargs):
                self.calls.append(command)
                if command[1] == 'start': raise error
            with self.assertRaises(type(error)):
                migrate(self.name, self.network, self.image, lambda sql: '14', 'ROLES', self.read, run)
            self.assertEqual('rm', self.calls[-1][1])

    def test_migration_tag_and_failed_history_are_refused(self):
        with self.assertRaises(ValueError):
            migrate(self.name, self.network, 'candidate:latest', lambda sql: '14', 'ROLES', self.read, self.fake_run)
        self.assertFalse(self.calls)
        def sql(statement):
            if statement == 'ROLES': return ''
            return '1' if 'NOT success' in statement else '14'
        with self.assertRaisesRegex(RuntimeError, 'history is invalid'):
            migrate(self.name, self.network, self.image, sql, 'ROLES', self.read, self.fake_run)


if __name__ == '__main__': unittest.main()
