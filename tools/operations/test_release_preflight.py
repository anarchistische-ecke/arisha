import copy
import hashlib
import io
import json
from pathlib import Path
import shutil
import subprocess
import unittest
from unittest.mock import patch
import tarfile

import release_preflight as preflight
import test_release_build as build_fixtures
from release_build import inspect_jar
from release_source import sha
from runtime_images import POSTGRES_IMAGE, PROXY_IMAGE


class ReleasePreflightTest(unittest.TestCase):
    def setUp(self):
        self.fixture = build_fixtures.ReleaseBuildTest();self.fixture.setUp()
        self.addCleanup(self.fixture.doCleanups);self.addCleanup(patch.stopall)
        self.root = self.fixture.root;self.candidate = self.fixture.release
        self.fallback = self.root / 'artifacts/releases/fallback'
        shutil.copytree(self.candidate, self.fallback)
        self.output = self.root / 'artifacts/releases/preflight'
        self.images = {};self.jar_calls = []
        self.make_release(self.candidate, 'candidate', legacy=False)
        self.make_release(self.fallback, 'fallback', legacy=True)
        self.candidate_id = json.loads((self.candidate / 'release.json').read_text())['image_id']
        self.fallback_id = json.loads((self.fallback / 'release.json').read_text())['image_id']
        self.private = 'SYNTHETIC_PRIVATE_RELEASE_INPUT_SENTINEL'
        (self.root / '.env.production').write_text('POSTGRES_PASSWORD=' + self.private + '\n')
        (self.root / '.env.production').chmod(0o600)
        (self.root / 'compose.prod.yml').write_text('# SYNTHETIC CONFIGURATION, NEVER STARTED\n')
        (self.root / 'deploy').mkdir();(self.root / 'deploy/Caddyfile').write_text('SYNTHETIC ONLY\n')
        env = {'SPRING_PROFILES_ACTIVE': 'production', 'POSTGRES_USER': 'vzljot_runtime',
            'POSTGRES_URL': 'jdbc:postgresql://postgres:5432/vzljot_operations', 'POSTGRES_PASSWORD': self.private,
            'SECURE_COOKIE': 'true', 'BOOTSTRAP_ADMIN_ENABLED': 'false', 'OUTBOX_DISPATCH_ENABLED': 'false',
            'VZLJOT_INVENTORY_ENABLED': 'false', 'VZLJOT_SQL_ENABLED': 'true',
            'VZLJOT_INVENTORY_SCHEDULE_ENABLED': 'false', 'VZLJOT_PILOT_ENABLED': 'true',
            'VZLJOT_PILOT_AUTO_REFRESH_ENABLED': 'true'}
        self.graph = {'name': preflight.PROJECT, 'services': {
            name: {'image': 'vzljot-operations:fallback' if name in ('app', 'migrate') else
                   POSTGRES_IMAGE if name == 'postgres' else PROXY_IMAGE,
                   'environment': copy.deepcopy(env) if name == 'app' else {}}
            for name in ('app', 'migrate', 'postgres', 'proxy')}}
        self.runtime = {name: {'containerId': character * 64, 'imageId': identity}
            for name, character, identity in [('app', 'a', self.fallback_id), ('postgres', 'b', 'sha256:' + 'b' * 64),
                                              ('proxy', 'c', 'sha256:' + 'c' * 64)]}
        for reference, character in ((POSTGRES_IMAGE, 'b'), (PROXY_IMAGE, 'c')):
            self.images[reference] = {'Id': 'sha256:' + character * 64, 'Os': 'linux', 'Architecture': 'amd64'}
        patch.object(preflight, 'local_engine').start()
        patch.object(preflight, 'inspect_image', side_effect=lambda reference: copy.deepcopy(self.images[reference])).start()
        patch.object(preflight, 'inspect_application', side_effect=self.inspect_jar).start()
        patch.object(preflight, 'render', side_effect=self.render).start()
        patch.object(preflight, 'running', side_effect=lambda root, expected_environment=None: copy.deepcopy(self.runtime)).start()
        patch.object(preflight, 'full_controls', return_value=[]).start()
        patch.object(preflight.sys, 'platform', 'linux').start()

    def make_release(self, directory, name, legacy):
        manifest = json.loads((directory / 'source-manifest.json').read_text())
        if legacy:
            for field in ('version', 'verifiedSourceFiles', 'verifiedStaticFiles'): manifest.pop(field)
            (directory / 'source-manifest.json').write_text(json.dumps(manifest))
        config = {'User': '10001', 'Entrypoint': ['java', '-jar', '/app/app.jar'],
                  'Env': ['SYNTHETIC_IMAGE=' + name], 'Labels': {} if legacy else {'org.opencontainers.image.revision': self.fixture.commit}}
        body = {'config': config, 'rootfs': {'diff_ids': ['sha256:' + 'd' * 64]}, 'architecture': 'amd64', 'os': 'linux'}
        raw = json.dumps(body).encode();identity = 'sha256:' + hashlib.sha256(raw).hexdigest()
        filename = identity[7:] + '.json'
        entries = {'manifest.json': json.dumps([{'Config': filename, 'RepoTags': ['vzljot-operations:' + name], 'Layers': ['layer.tar']}]).encode(),
                   filename: raw, 'layer.tar': b'SYNTHETIC LAYER ONLY'}
        with tarfile.open(directory / 'image.tar', 'w') as archive:
            for path, data in entries.items():
                member = tarfile.TarInfo(path);member.size = len(data);archive.addfile(member, io.BytesIO(data))
        value = manifest | {'status': 'BUILT_VERIFIED_NOT_DEPLOYED', 'image': 'vzljot-operations:' + name,
            'image_id': identity, 'image_archive_sha256': sha(directory / 'image.tar')}
        if not legacy: value.update(buildVersion='release-build-v1', applicationJarSha256=sha(self.fixture.jar))
        (directory / 'release.json').write_text(json.dumps(value))
        record = {'Id': identity, 'Os': 'linux', 'Architecture': 'amd64', 'Config': config, 'RootFS': {'Layers': body['rootfs']['diff_ids']}}
        self.images[identity] = record;self.images[value['image']] = record

    def inspect_jar(self, image, path, static, source):
        self.jar_calls.append(image)
        return inspect_jar(self.fixture.jar, static, source)

    def render(self, root, override=None):
        graph = copy.deepcopy(self.graph)
        if override is not None:
            value = json.loads(override.read_text())
            for name, fields in value['services'].items():
                for key, item in fields.items():
                    if key == 'environment': graph['services'][name][key].update(item)
                    else: graph['services'][name][key] = item
        return graph

    def prepare(self, **kwargs):
        return preflight.prepare(self.root, self.candidate, self.fallback, self.output, **kwargs)

    def test_rendered_reassignment_flags_refuse_preflight_before_runtime_inspection(self):
        environment = self.graph['services']['app']['environment']
        for key in ('VZLJOT_REASSIGN_WRITE_ENABLED', 'VZLJOT_REASSIGN_CONFIRMATION_ENABLED'):
            for index, value in enumerate(('true', '0', 'FALSE', '', None)):
                with self.subTest(key=key, value=value):
                    self.output = self.output.with_name(f'{key}-{index}')
                    environment[key] = value
                    with self.assertRaisesRegex(ValueError, 'Production release lane'):
                        self.prepare()
                    preflight.running.assert_not_called()
                    self.assertFalse(self.output.exists())
            del environment[key]

    def test_verified_current_fallback_and_candidate_create_private_non_deployment_record(self):
        self.graph['services']['app']['environment'].update(
            VZLJOT_REASSIGN_WRITE_ENABLED='false',
            VZLJOT_REASSIGN_CONFIRMATION_ENABLED='false',
            VZLJOT_REASSIGN_SOURCE_REVIEW_ENABLED='true')
        result = self.prepare();plan = json.loads((self.output / 'preflight.json').read_text())
        self.assertEqual('INPUTS_VERIFIED_NOT_DEPLOYED', result['status'])
        self.assertFalse(result['deploymentPerformed']);self.assertFalse(result['sourceAccessChanged'])
        self.assertEqual(self.candidate_id, result['candidateImageId']);self.assertEqual(self.fallback_id, result['fallbackImageId'])
        self.assertEqual(0o700, self.output.stat().st_mode & 0o777)
        self.assertEqual(0o600, (self.output / 'preflight.json').stat().st_mode & 0o777)
        self.assertNotIn(self.private, json.dumps(result) + json.dumps(plan))
        self.assertEqual(3, len(plan['remainingEvidence']))
        self.assertEqual([self.candidate_id, self.fallback_id], self.jar_calls)
        self.assertEqual('true', self.graph['services']['app']['environment']['VZLJOT_PILOT_AUTO_REFRESH_ENABLED'])
        self.assertFalse(list(self.root.rglob('.preflight-jar-*')));self.assertFalse(list(self.root.rglob('.legacy-release-proof-*')))

    def test_changed_archive_or_tag_or_jar_hash_refuses_before_output(self):
        metadata_path = self.candidate / 'release.json';original = metadata_path.read_bytes()
        for field, value in [('image_archive_sha256', 'f' * 64), ('image_id', self.fallback_id), ('applicationJarSha256', 'f' * 64)]:
            metadata = json.loads(original);metadata[field] = value;metadata_path.write_text(json.dumps(metadata))
            with self.assertRaises(ValueError): self.prepare()
            self.assertFalse(self.output.exists())
        metadata_path.write_bytes(original)

    def test_unverified_candidate_or_wrong_revision_or_root_user_is_refused(self):
        metadata = self.candidate / 'release.json';original = metadata.read_bytes();value = json.loads(original)
        value.pop('buildVersion');metadata.write_text(json.dumps(value))
        with self.assertRaisesRegex(ValueError, 'build/status'): self.prepare()
        metadata.write_bytes(original)
        for field, item in [('User', '0'), ('Labels', {})]:
            record = copy.deepcopy(self.images['vzljot-operations:candidate'])
            record['Config'][field] = item;self.images['vzljot-operations:candidate'] = record
            with self.assertRaises(ValueError): self.prepare()
            self.images['vzljot-operations:candidate'] = copy.deepcopy(self.images[self.candidate_id])

    def test_legacy_source_is_independently_reconciled_and_missing_or_forged_gate_refused(self):
        manifest, static, files = preflight.source(self.fallback, legacy=True)
        self.assertEqual(self.fixture.commit, manifest['source_commit']);self.assertEqual(self.fixture.static, static)
        self.assertEqual(self.fixture.files, files)
        path = self.fallback / 'source-manifest.json';value = json.loads(path.read_text())
        value['source_commit'] = 'f' * 40;path.write_text(json.dumps(value))
        with self.assertRaises((ValueError, subprocess.CalledProcessError)): self.prepare()
        self.assertFalse(self.output.exists())

    def test_wrong_running_fallback_dependency_or_architecture_is_refused(self):
        original = copy.deepcopy(self.runtime)
        self.runtime['app']['imageId'] = self.candidate_id
        with self.assertRaisesRegex(ValueError, 'current running'): self.prepare()
        self.runtime = copy.deepcopy(original);self.runtime['postgres']['imageId'] = self.candidate_id
        with self.assertRaisesRegex(ValueError, 'Dependency runtime'): self.prepare()
        self.runtime = original;self.images[PROXY_IMAGE]['Architecture'] = 'arm64'
        with self.assertRaisesRegex(ValueError, 'architecture'): self.prepare()

    def test_candidate_and_fallback_runtime_resource_drift_cannot_publish_preflight(self):
        self.fixture.write_jar(missing='db/migration/V17__thirty_one_day_reading_snapshots.sql')
        for directory,candidate in ((self.candidate,True),(self.fallback,False)):
            with self.subTest(candidate=candidate),self.assertRaisesRegex(ValueError,'runtime resources differ'):
                preflight.release(self.root,directory.relative_to(self.root),candidate=candidate)
        with self.assertRaisesRegex(ValueError,'runtime resources differ'):self.prepare()
        self.assertFalse(self.output.exists())

    def test_configuration_change_during_inspection_does_not_publish_plan(self):
        original = self.inspect_jar
        def mutate(*args):
            result = original(*args)
            with (self.root / '.env.production').open('a') as stream: stream.write('CHANGED=true\n')
            return result
        with patch.object(preflight, 'inspect_application', side_effect=mutate):
            with self.assertRaisesRegex(ValueError, 'Deployment changed'): self.prepare()
        self.assertFalse(self.output.exists())

    def test_retained_input_change_during_inspection_is_refused(self):
        original = self.inspect_jar
        def mutate(*args):
            result = original(*args)
            path = self.candidate / 'release.json';path.write_text(path.read_text() + ' ')
            return result
        with patch.object(preflight, 'inspect_application', side_effect=mutate):
            with self.assertRaisesRegex(ValueError, 'changed during inspection'): self.prepare()
        self.assertFalse(self.output.exists())

    def test_changed_image_alias_after_inspection_is_refused_before_plan(self):
        original = self.render
        def changed(root, override=None):
            result = original(root, override)
            if override is not None: self.images['vzljot-operations:candidate'] = self.images[self.fallback_id]
            return result
        with patch.object(preflight, 'render', side_effect=changed):
            with self.assertRaisesRegex(ValueError, 'Retained release changed'): self.prepare()
        self.assertFalse(self.output.exists())

    def test_changed_decision_input_is_refused_before_plan(self):
        path = self.root / 'artifacts/releases/decision.json';path.write_text(self.private)
        def changed():
            path.write_text(self.private + ' CHANGED');return []
        with patch.object(preflight, 'full_controls', side_effect=changed):
            with self.assertRaisesRegex(ValueError, 'Native decisions changed'): self.prepare(decisions={'decision': path})
        self.assertFalse(self.output.exists())

    def test_target_render_cannot_change_feature_flags_ports_or_mounts(self):
        original = self.render
        def changed(root, override=None):
            graph = original(root, override)
            if override is not None: graph['services']['app']['environment']['OUTBOX_DISPATCH_ENABLED'] = 'true'
            return graph
        with patch.object(preflight, 'render', side_effect=changed):
            with self.assertRaisesRegex(ValueError, 'unreviewed deployment'): self.prepare()
        self.assertFalse(self.output.exists())

    def test_full_owner_running_or_unaudited_state_is_refused_by_existing_native_guard(self):
        for control in ({'auditValid': False}, {'installationId': 'fixture', 'auditValid': True, 'sourceValid': True,
                                              'state': 'RUNNING', 'ownerEpoch': 1, 'controlEpoch': 1}):
            with patch.object(preflight, 'full_controls', return_value=[{'installationId': 'fixture'} | control]):
                with self.assertRaises(ValueError): self.prepare()
            self.assertFalse(self.output.exists())

    def test_enabled_native_requires_decisions_and_preserves_both_image_guards(self):
        self.graph['services']['app']['environment']['VZLJOT_INVENTORY_ENABLED'] = 'true'
        with self.assertRaisesRegex(ValueError, 'reviewed decision'): self.prepare()
        decisions = {}
        for name in ('packet', 'decision', 'retirement', 'compatibility'):
            path = self.root / 'artifacts/releases' / (name + '.json');path.write_text(self.private);decisions[name] = path
        with patch.object(preflight, 'native_permit', return_value={'SYNTHETIC': True}) as permit, \
                patch.object(preflight, 'native_configuration') as guard:
            self.prepare(decisions=decisions)
            self.assertEqual(2, guard.call_count)
            self.assertEqual([self.candidate_id[7:], self.fallback_id[7:]], [call.args[2] for call in guard.call_args_list])
            self.assertTrue(all(call.args[1]['services']['app']['environment']['VZLJOT_INVENTORY_RUNNING_IMAGE_SHA256'] == call.args[2]
                                for call in guard.call_args_list))
            permit.assert_called_once()

    def test_native_upgrade_pins_transitive_original_evidence_and_both_runtime_guards(self):
        self.graph['services']['app']['environment']['VZLJOT_INVENTORY_ENABLED']='true'
        decisions={}
        for name in ('upgrade','compatibility'):
            path=self.root/'artifacts/releases'/(name+'.json');path.write_text('SYNTHETIC');decisions[name]=path
        old=self.root/'artifacts/releases/original-approved.json';old.write_text('SYNTHETIC ORIGINAL')
        with patch.object(preflight,'upgrade_dependencies',return_value={str(old.relative_to(self.root)):sha(old)}), \
                patch.object(preflight,'authorized_permit',return_value={'SYNTHETIC':True}) as permit, \
                patch.object(preflight,'native_configuration') as guard:
            self.prepare(decisions=decisions)
            plan=json.loads((self.output/'preflight.json').read_bytes())
            self.assertEqual(plan['nativeDecisionFiles'][str(old.relative_to(self.root))],sha(old))
            self.assertEqual(guard.call_count,2);permit.assert_called_once()

    def test_original_upgrade_dependency_cannot_change_during_preflight(self):
        self.graph['services']['app']['environment']['VZLJOT_INVENTORY_ENABLED']='true'
        decisions={}
        for name in ('upgrade','compatibility'):
            path=self.root/'artifacts/releases'/(name+'.json');path.write_text('SYNTHETIC');decisions[name]=path
        old=self.root/'artifacts/releases/original-approved.json';old.write_text('SYNTHETIC ORIGINAL')
        def changed(*args):old.write_text('CHANGED');return {'SYNTHETIC':True}
        with patch.object(preflight,'upgrade_dependencies',return_value={str(old.relative_to(self.root)):sha(old)}), \
                patch.object(preflight,'authorized_permit',side_effect=changed),patch.object(preflight,'native_configuration'):
            with self.assertRaisesRegex(ValueError,'Native decisions changed'):self.prepare(decisions=decisions)
        self.assertFalse(self.output.exists())

    def test_private_environment_and_safe_runtime_roles_delivery_are_required(self):
        (self.root / '.env.production').chmod(0o644)
        with self.assertRaisesRegex(ValueError, 'private'): self.prepare()
        (self.root / '.env.production').chmod(0o600)
        for key, value in [('POSTGRES_USER', 'vzljot_app'), ('SECURE_COOKIE', 'false'), ('OUTBOX_DISPATCH_ENABLED', 'true'),
                           ('VZLJOT_SQL_ENABLED', 'unknown')]:
            previous = self.graph['services']['app']['environment'][key]
            self.graph['services']['app']['environment'][key] = value
            with self.assertRaises(ValueError): self.prepare()
            self.graph['services']['app']['environment'][key] = previous

    def test_existing_output_and_linked_deployment_inputs_are_refused(self):
        self.output.mkdir();(self.output / 'keep').write_text('preserved')
        with self.assertRaisesRegex(ValueError, 'fresh'): self.prepare()
        self.assertEqual('preserved', (self.output / 'keep').read_text())
        shutil.rmtree(self.output);(self.root / 'deploy/link').symlink_to(self.root / '.env.production')
        with self.assertRaisesRegex(ValueError, 'link'): self.prepare()

    def test_macos_preflight_refuses_before_configuration_or_docker_inspection(self):
        with patch.object(preflight.sys, 'platform', 'darwin'), patch.object(preflight, 'configuration_files') as files:
            with self.assertRaisesRegex(ValueError, 'remain on Linux'): self.prepare()
            files.assert_not_called()


class ReleaseRuntimeTest(unittest.TestCase):
    def test_render_explicitly_includes_maintenance_profile_without_starting_it(self):
        with patch.object(preflight.subprocess, 'check_output', return_value='{"services":{}}') as query:
            preflight.render(Path('/synthetic/root'))
            command = query.call_args.args[0]
            self.assertEqual('maintenance', command[command.index('--profile') + 1])
            self.assertIn('config', command);self.assertNotIn('up', command)

    def rows(self):
        return [{'Service': name, 'ID': code * 64, 'State': 'running', 'Health': 'healthy' if name != 'proxy' else ''}
                for name, code in (('app', 'a'), ('postgres', 'b'), ('proxy', 'c'))]

    def read(self, command, **kwargs):
        if command[:2] == ['docker', 'compose']: return json.dumps(self.rows())
        name = {'a': 'app', 'b': 'postgres', 'c': 'proxy'}[command[-1][0]]
        return json.dumps([{'Id': command[-1][0] * 64, 'Image': 'sha256:' + 'd' * 64,
            'Config': {'Labels': {'com.docker.compose.project': preflight.PROJECT, 'com.docker.compose.service': name}}}])

    def test_healthy_runtime_is_bound_to_explicit_project_and_service_container_ids(self):
        with patch.object(preflight.subprocess, 'check_output', side_effect=self.read) as query:
            value = preflight.running(Path('/synthetic/root'))
            self.assertEqual({'app', 'postgres', 'proxy'}, set(value))
            self.assertIn('--project-name', query.call_args_list[0].args[0])
            self.assertTrue(all(item['imageId'] == 'sha256:' + 'd' * 64 for item in value.values()))

    def test_short_compose_ids_are_retained_as_full_inspected_ids(self):
        rows=self.rows()
        for row in rows:row['ID']=row['ID'][:12]
        with patch.object(self,'rows',return_value=rows),patch.object(preflight.subprocess,'check_output',side_effect=self.read):
            result=preflight.running(Path('/synthetic/root'))
        self.assertEqual({name:code*64 for name,code in [('app','a'),('postgres','b'),('proxy','c')]},
                         {name:value['containerId'] for name,value in result.items()})

    def test_inspected_identity_must_be_full_and_match_compose_prefix(self):
        for identity in (None,'a'*12,'f'*64):
            def changed(command,**kwargs):
                raw=self.read(command,**kwargs)
                if command[:2]!=['docker','compose']:
                    values=json.loads(raw);values[0]['Id']=identity;return json.dumps(values)
                return raw
            with patch.object(preflight.subprocess,'check_output',side_effect=changed):
                with self.assertRaisesRegex(ValueError,'identity'):preflight.running(Path('/synthetic/root'))

    def test_unhealthy_or_extra_service_and_foreign_container_project_are_refused(self):
        for change in ('unhealthy', 'extra', 'invalid-id'):
            rows = self.rows()
            if change == 'unhealthy': rows[0]['Health'] = 'unhealthy'
            if change == 'extra': rows.append({'Service': 'foreign'})
            if change == 'invalid-id': rows[0]['ID'] = '--malformed'
            with patch.object(preflight.subprocess, 'check_output', return_value=json.dumps(rows)):
                with self.assertRaises(ValueError): preflight.running(Path('/synthetic/root'))
        def foreign(command, **kwargs):
            value = self.read(command, **kwargs)
            if command[:2] != ['docker', 'compose']:
                data = json.loads(value);data[0]['Config']['Labels']['com.docker.compose.project'] = 'foreign';return json.dumps(data)
            return value
        with patch.object(preflight.subprocess, 'check_output', side_effect=foreign):
            with self.assertRaisesRegex(ValueError, 'different project'): preflight.running(Path('/synthetic/root'))

    def test_actual_application_environment_and_runtime_arguments_must_match_the_rendered_contract(self):
        expected = {'VZLJOT_SQL_ENABLED': 'false', 'POSTGRES_PASSWORD': 'SYNTHETIC PRIVATE VALUE'}
        def application(command, **kwargs):
            raw = self.read(command, **kwargs)
            if command[:2] != ['docker', 'compose'] and command[-1].startswith('a'):
                value = json.loads(raw);value[0]['Config'].update(User='10001', Entrypoint=['java', '-jar', '/app/app.jar'],
                    Env=[key + '=' + item for key, item in expected.items()], Cmd=None)
                return json.dumps(value)
            return raw
        with patch.object(preflight.subprocess, 'check_output', side_effect=application):
            result = preflight.running(Path('/synthetic/root'), expected)
            self.assertNotIn('SYNTHETIC PRIVATE VALUE', json.dumps(result))
            self.assertIn('configuredEnvironmentSha256', result['app'])
        for mutation in ('source', 'user', 'arguments', 'reassignment'):
            def changed(command, **kwargs):
                raw = application(command, **kwargs)
                if command[:2] != ['docker', 'compose'] and command[-1].startswith('a'):
                    value = json.loads(raw);config = value[0]['Config']
                    if mutation == 'source': config['Env'][0] = 'VZLJOT_SQL_ENABLED=true'
                    if mutation == 'user': config['User'] = '0'
                    if mutation == 'reassignment':
                        config['Env'].append('VZLJOT_REASSIGN_WRITE_ENABLED=true')
                    if mutation == 'arguments': config['Cmd'] = ['--app.vzljot-sql.enabled=true']
                    return json.dumps(value)
                return raw
            with patch.object(preflight.subprocess, 'check_output', side_effect=changed):
                with self.assertRaises(ValueError): preflight.running(Path('/synthetic/root'), expected)


if __name__ == '__main__': unittest.main()
