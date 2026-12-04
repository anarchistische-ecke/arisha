import copy
import hashlib
import io
import json
from pathlib import Path
import subprocess
import tarfile
import unittest
from unittest.mock import patch

import release_apply as apply
import test_release_prepare as fixtures


class ReleaseApplyTest(unittest.TestCase):
    def setUp(self):
        self.fixture = fixtures.ReleasePreparationTest();self.fixture.setUp()
        self.addCleanup(self.fixture.doCleanups);self.addCleanup(patch.stopall)
        self.root = self.fixture.root;self.prepared = self.fixture.output
        self.output = self.root / 'artifacts/releases/execution'
        graph = self.fixture.graph
        graph['name'] = apply.PROJECT
        graph['services'].update(migrate={'environment': {'MIGRATION_ONLY': 'true', 'POSTGRES_USER': 'vzljot_migrator',
            'POSTGRES_URL': 'jdbc:postgresql://postgres:5432/vzljot_operations', 'POSTGRES_PASSWORD': 'SYNTHETIC PASSWORD'}},
            postgres={}, proxy={'environment': {'APP_HOSTNAME': 'synthetic.test'},
                'ports': [{'target': 443, 'published': '443', 'host_ip': '127.0.0.1'}]})
        for name, character in (('app', 'b'), ('migrate', 'b'), ('postgres', 'd'), ('proxy', 'e')):
            graph['services'][name]['image'] = 'sha256:' + character*64
        self.initial_graph = copy.deepcopy(graph);self.current_schema = self.fixture.baseline
        self.initial = self.fixture.preflight
        images = {name: self.fixture.runtime[name]['imageId'] for name in ('postgres', 'proxy')}
        self.initial.update(configurationFiles={str(path.relative_to(self.root)): apply.sha(path) for path in
            (self.root / '.env.production', self.root / 'deploy/sql/postgres-roles.sql')},
            currentGraphSha256=apply.preflight.digest(graph),
            candidateGraphSha256=apply.preflight.digest(apply.preflight.target_graph(graph, images | {'app': 'sha256:'+'a'*64}, False)),
            fallbackGraphSha256=apply.preflight.digest(apply.preflight.target_graph(graph, images | {'app': 'sha256:'+'b'*64}, False)))
        for record in self.fixture.records.values():
            path = self.root / record['directory'] / 'expected-static.json';path.write_text(json.dumps({'index.html': 'f'*64}))
        self.fixture.exercise()
        self.containers = {};self.commands = [];self.web_checks = [];self.controls = []
        self.fail_stage = None;self.bad_exit = False;self.partial_schema = False;self.timeout_migration = False
        self.keep_migration = False;self.bad_ca = False;self.changed_mount = False;self.dependency_change = False
        self.failure_injection = lambda stage: None
        for name, value in self.fixture.runtime.items():
            record = {'Id': value['containerId'], 'Image': value['imageId'], 'State': {'Running': True, 'Health': {'Status':'healthy'}},
                'Config': {'Labels': {'com.docker.compose.project': apply.PROJECT, 'com.docker.compose.service': name}},
                'Mounts': [{'Type': 'volume', 'Name': apply.PROJECT+'_'+name, 'Source': '/SYNTHETIC/'+name,
                            'Destination': '/SYNTHETIC/'+name, 'RW': True}]}
            self.containers[value['containerId']] = record
        self.initial_mounts = copy.deepcopy(self.containers['b'*64]['Mounts'])
        patch.object(apply, 'linux').start();patch.object(apply, 'local_engine').start()
        patch.object(apply.preflight, 'render', side_effect=self.render).start()
        patch.object(apply.preflight, 'configuration_files', side_effect=self.configuration_files).start()
        patch.object(apply.preflight, 'full_controls', side_effect=lambda:copy.deepcopy(self.controls)).start()
        patch.object(apply, 'inspect_container', side_effect=self.inspect).start()
        patch.object(apply, 'role_boundary').start()
        patch.object(apply.subprocess, 'check_output', side_effect=self.check_output).start()

    def configuration_files(self, root):
        return {str(path.relative_to(root)):apply.sha(path) for path in (root / '.env.production', *list((root/'deploy').rglob('*')))
                if path.is_file()}

    def render(self, root, override=None):
        value = copy.deepcopy(self.initial_graph)
        for path in (root / apply.RELEASE_OVERLAY, override):
            if path is not None and path.exists():
                for name, fields in json.loads(path.read_text())['services'].items():
                    for key, content in fields.items():
                        if key == 'environment': value['services'][name].setdefault(key, {}).update(content)
                        else: value['services'][name][key] = content
        return value

    def inspect(self, name, absent=False):
        record = self.containers.get(name)
        if record is None and not absent: raise ValueError('SYNTHETIC CONTAINER MISSING')
        return copy.deepcopy(record)

    def check_output(self, arguments, **kwargs):
        if arguments[:2] == ['docker', 'compose'] and 'ps' in arguments:
            return self.fixture.runtime[arguments[-1]]['containerId']
        raise AssertionError('Unexpected synthetic subprocess '+str(arguments))

    def command(self, arguments, **kwargs):
        stage = Path(kwargs['stdout'].name).stem.upper();self.commands.append((stage, arguments))
        self.failure_injection(stage)
        if self.fail_stage == stage: raise RuntimeError('SYNTHETIC '+stage+' FAILURE')
        if stage.endswith('_CA'):
            Path(arguments[-1]).write_text('SYNTHETIC PUBLIC CA' if not self.bad_ca or stage == 'INITIAL_CA' else 'CHANGED CA')
        elif stage.endswith('_STOP') or stage == 'STOP_FOR_MIGRATION':
            for name in ('app', 'proxy'):
                self.containers[self.fixture.runtime[name]['containerId']]['State']['Running'] = False
        elif stage == 'MIGRATION_CREATE':
            name = arguments[arguments.index('--name')+1]
            record = {'Name': '/'+name, 'Id': 'f'*64, 'Image': 'sha256:'+'a'*64, 'State': {'Running': True, 'ExitCode': 0},
                'Config': {'Labels': {'com.docker.compose.project': apply.PROJECT, 'com.docker.compose.service': 'migrate'},
                           'User': '10001', 'Entrypoint': ['java', '-jar', '/app/app.jar'], 'Cmd': [],
                           'Env': [key+'='+value for key,value in self.initial_graph['services']['migrate']['environment'].items()]},
                'HostConfig': {'Privileged': False}}
            self.containers[name] = record;self.containers['f'*64] = record
        elif stage == 'MIGRATION_WAIT':
            if self.timeout_migration: raise subprocess.TimeoutExpired(arguments, 300)
            self.containers['f'*64]['State'].update(Running=False, ExitCode=1 if self.bad_exit else 0)
            self.current_schema = self.fixture.upgraded
            if self.partial_schema:
                rows = copy.deepcopy(self.fixture.upgraded['migrations']);rows[-1]['checksum'] += 1
                self.current_schema = apply.preparation.schema.contract(rows)
        elif stage == 'MIGRATION_CLEANUP':
            if not self.keep_migration:
                self.containers = {name:record for name,record in self.containers.items() if record['Id'] != 'f'*64}
        elif stage == 'MIGRATION_LOGS':
            kwargs['stdout'].write(b'SYNTHETIC_PRIVATE_MIGRATION_LOG_SENTINEL')
        elif stage in ('CANDIDATE_START', 'FALLBACK_START'):
            label = stage.split('_')[0].lower();identity = ('8' if label == 'candidate' else '9')*64
            image = self.fixture.records[label]['imageId']
            self.fixture.runtime['app'].update(containerId=identity, imageId=image)
            self.containers[identity] = {'Id': identity, 'Image': image, 'State': {'Running': True},
                'Config': {'Labels': {'com.docker.compose.project': apply.PROJECT, 'com.docker.compose.service': 'app'}},
                'Mounts': copy.deepcopy(self.initial_mounts)}
            if self.changed_mount and label == 'candidate': self.containers[identity]['Mounts'][0]['Name'] = 'UNREVIEWED_VOLUME'
            if self.dependency_change and label == 'candidate': self.fixture.runtime['postgres']['containerId'] = '1'*64
        elif stage.endswith('_PROXY_START'):
            self.containers['e'*64]['State']['Running'] = True

    def web(self, root, graph, release, ca):
        label = Path(release['directory']).name;self.web_checks.append(label)
        if self.fail_stage == label.upper()+'_HTTPS': raise ValueError('SYNTHETIC HTTPS FAILURE')
        return {'result': 'PASS', 'trustedCaSha256':apply.sha(ca), 'verifiedStaticFiles':1}

    def exercise(self):
        return apply.apply(self.root, self.prepared, self.output, execute=self.command,
            collect_schema=lambda _:copy.deepcopy(self.current_schema), check_web=self.web, now=self.fixture.now_fn)

    def result(self): return apply.preparation.read(self.output/'execution.json')

    def test_pinned_candidate_migration_and_complete_verified_switch_preserve_dependencies_and_volumes(self):
        result = self.exercise()
        self.assertEqual('DEPLOYED_VERIFIED', result['status']);self.assertEqual('sha256:'+'a'*64, result['finalImageId'])
        self.assertEqual(['fallback','candidate'], self.web_checks);self.assertTrue(result['migrationContainerRemoved'])
        self.assertFalse(result['databaseRestorePerformed']);self.assertFalse(result['sourceAccessChanged'])
        self.assertTrue(result['migrationLogsRetained'])
        self.assertEqual(0o600,(self.output/'migration_logs.log').stat().st_mode & 0o777)
        self.assertNotIn('SYNTHETIC_PRIVATE_MIGRATION_LOG_SENTINEL',(self.output/'execution.json').read_text())
        stages = [stage for stage,_ in self.commands]
        migration_args = dict(self.commands)['MIGRATION_CREATE']
        self.assertNotIn('--pull', migration_args)
        migration_service = json.loads((self.output/'migration-compose.json').read_text())['services']['migrate']
        self.assertEqual({'image': 'sha256:'+'a'*64, 'pull_policy': 'never'}, migration_service)
        self.assertLess(stages.index('MIGRATION_CLEANUP'), stages.index('CANDIDATE_START'))
        self.assertEqual([], [r for r in self.containers.values() if r['Id']=='f'*64])
        self.assertEqual(0o600, (self.root/apply.RELEASE_OVERLAY).stat().st_mode & 0o777)
        self.assertEqual(0o600, (self.output/'execution.json').stat().st_mode & 0o777)
        self.assertNotIn('SYNTHETIC PASSWORD', (self.output/'execution.json').read_text())
        self.assertTrue(all('--no-deps' in args and '--no-build' in args and 'never' in args for stage,args in self.commands if stage.endswith('_START') and not stage.endswith('_PROXY_START')))
        with self.assertRaises(ValueError):
            apply.apply(self.root,self.prepared,self.root/'artifacts/releases/reused',execute=self.command,collect_schema=lambda _:self.current_schema)

    def configure_status_assets(self):
        versions = {}
        for label, release in self.fixture.records.items():
            directory = self.root / release['directory']
            assets = {name: f'synthetic {label} {name}'.encode() for name in ('index.html', 'status.js', 'status.css')}
            versions[label] = assets
            manifest = {'index.html': 'f'*64} | {
                f'status/{name}': hashlib.sha256(data).hexdigest() for name, data in assets.items()}
            (directory / 'expected-static.json').write_text(json.dumps(manifest))
            with tarfile.open(directory / 'source.tar.gz', 'w:gz') as archive:
                for name, data in assets.items():
                    entry = tarfile.TarInfo(f'frontend/public/status/{name}')
                    entry.size = len(data)
                    archive.addfile(entry, io.BytesIO(data))

        self.served_status_assets = versions['fallback']
        checked_web = self.web

        def web(root, graph, release, ca):
            self.assertEqual(versions[Path(release['directory']).name], self.served_status_assets)
            return checked_web(root, graph, release, ca)

        self.web = web
        return versions

    def serve_status_assets(self, root, assets):
        self.assertEqual(root, self.root)
        self.served_status_assets = assets

    def test_updated_status_assets_are_served_before_candidate_https_check(self):
        versions = self.configure_status_assets()
        with patch.object(apply, 'sync_status_assets', side_effect=self.serve_status_assets, create=True) as sync:
            result = self.exercise()
        self.assertEqual('DEPLOYED_VERIFIED', result['status'])
        self.assertEqual(['fallback', 'candidate'], self.web_checks)
        sync.assert_called_once_with(self.root, versions['candidate'])

    def test_failed_candidate_https_restores_saved_status_assets_before_fallback_check(self):
        versions = self.configure_status_assets()
        self.fail_stage = 'CANDIDATE_HTTPS'
        with patch.object(apply, 'sync_status_assets', side_effect=self.serve_status_assets, create=True) as sync:
            with self.assertRaisesRegex(ValueError, 'HTTPS FAILURE'):
                self.exercise()
        self.assertEqual('FAILED_ROLLED_BACK_VERIFIED', self.result()['status'])
        self.assertEqual(['fallback', 'candidate', 'fallback'], self.web_checks)
        self.assertEqual([((self.root, versions[label]), {}) for label in ('candidate', 'fallback')],
                         sync.call_args_list)

    def test_failed_https_switch_restores_verified_saved_fallback_against_upgraded_database(self):
        self.fail_stage = 'CANDIDATE_HTTPS'
        with self.assertRaisesRegex(ValueError,'HTTPS FAILURE'): self.exercise()
        result = self.result();self.assertEqual('FAILED_ROLLED_BACK_VERIFIED', result['status'])
        self.assertEqual('CANDIDATE_HTTPS', result['failedStage']);self.assertEqual('sha256:'+'b'*64,result['finalImageId'])
        self.assertEqual(self.fixture.upgraded,self.current_schema);self.assertFalse(result['databaseRestorePerformed'])
        self.assertEqual('sha256:'+'b'*64,self.render(self.root)['services']['app']['image'])

    def test_failed_migration_exit_is_not_hidden_by_successful_wait_transport(self):
        self.bad_exit = True
        with self.assertRaisesRegex(ValueError,'migration process failed'): self.exercise()
        self.assertEqual('FAILED_RECOVERY_REQUIRED',self.result()['status'])
        self.assertTrue(self.result()['applicationAndProxyStopped']);self.assertFalse(self.result()['migrationContractVerified'])
        self.assertEqual(self.fixture.upgraded,self.current_schema)
        self.assertNotIn('FALLBACK_START',[stage for stage,_ in self.commands])
        self.assertEqual('MIGRATION_WAIT',self.result()['failedStage'])

    def test_partial_or_changed_migration_contract_keeps_services_stopped_without_fallback(self):
        self.partial_schema = True
        with self.assertRaisesRegex(ValueError,'contract differs'): self.exercise()
        result = self.result();self.assertEqual('FAILED_RECOVERY_REQUIRED',result['status'])
        self.assertTrue(result['applicationAndProxyStopped']);self.assertNotIn('FALLBACK_START',[stage for stage,_ in self.commands])

    def test_migration_timeout_is_removed_but_baseline_history_alone_cannot_authorize_fallback(self):
        self.timeout_migration = True
        with self.assertRaises(subprocess.TimeoutExpired): self.exercise()
        self.assertEqual('FAILED_RECOVERY_REQUIRED',self.result()['status']);self.assertTrue(self.result()['migrationContainerRemoved'])
        self.assertTrue(self.result()['applicationAndProxyStopped'])
        self.assertNotIn('FALLBACK_START',[stage for stage,_ in self.commands])
        self.assertEqual(self.fixture.baseline,self.current_schema)

    def test_failed_migration_cleanup_refuses_application_restart(self):
        self.keep_migration = True
        with self.assertRaisesRegex(ValueError,'remains'): self.exercise()
        result = self.result();self.assertEqual('FAILED_RECOVERY_REQUIRED',result['status'])
        self.assertFalse(result['migrationContainerRemoved']);self.assertTrue(result['applicationAndProxyStopped'])
        self.assertNotIn('FALLBACK_START',[stage for stage,_ in self.commands])

    def test_failed_migration_log_capture_cannot_prevent_owned_container_cleanup(self):
        self.fail_stage = 'MIGRATION_LOGS'
        result = self.exercise()
        self.assertEqual('DEPLOYED_VERIFIED',result['status']);self.assertFalse(result['migrationLogsRetained'])
        self.assertTrue(result['migrationContainerRemoved']);self.assertNotIn('f'*64,self.containers)

    def test_failed_fallback_stays_stopped_and_retains_both_failed_stages(self):
        def fail(stage):
            if stage=='CANDIDATE_START': raise ValueError('SYNTHETIC CANDIDATE START FAILURE')
        self.failure_injection=fail;self.fail_stage = 'FALLBACK_START'
        with self.assertRaises(ValueError): self.exercise()
        result = self.result();self.assertEqual('FAILED_RECOVERY_REQUIRED',result['status'])
        self.assertEqual('CANDIDATE_START',result['failedStage']);self.assertEqual('FALLBACK_START',result['fallbackFailedStage'])
        self.assertTrue(result['applicationAndProxyStopped'])

    def test_changed_source_configuration_refuses_candidate_and_fallback(self):
        self.failure_injection = lambda stage:(self.root/'.env.production').write_text('CHANGED SOURCE FLAGS') if stage=='MIGRATION_WAIT' else None
        with self.assertRaisesRegex(ValueError,'configuration changed'): self.exercise()
        self.assertEqual('FAILED_RECOVERY_REQUIRED',self.result()['status'])
        self.assertNotIn('FALLBACK_START',[stage for stage,_ in self.commands])

    def test_changed_native_ownership_refuses_any_application_restart(self):
        self.failure_injection = lambda stage:self.controls.append({'installationId':1,'owner':'changed'}) if stage=='MIGRATION_WAIT' else None
        with self.assertRaisesRegex(ValueError,'ownership/control'): self.exercise()
        self.assertEqual('FAILED_RECOVERY_REQUIRED',self.result()['status'])

    def test_changed_ca_refuses_candidate_and_fallback_https_success(self):
        self.bad_ca = True
        with self.assertRaisesRegex(ValueError,'root changed'): self.exercise()
        self.assertEqual('FAILED_RECOVERY_REQUIRED',self.result()['status']);self.assertTrue(self.result()['applicationAndProxyStopped'])

    def test_changed_persistent_override_refuses_overwriting_operator_configuration_during_fallback(self):
        def change(stage):
            if stage=='CANDIDATE_PROXY_START':
                (self.root/apply.RELEASE_OVERLAY).write_text('{"services":{}}')
        self.failure_injection = change
        with self.assertRaisesRegex(ValueError,'override changed outside'): self.exercise()
        self.assertEqual('FAILED_RECOVERY_REQUIRED',self.result()['status'])
        self.assertNotIn('FALLBACK_START',[stage for stage,_ in self.commands])

    def test_changed_artifact_mount_is_refused_then_original_mount_fallback_passes(self):
        self.changed_mount = True
        with self.assertRaisesRegex(ValueError,'identities changed'): self.exercise()
        self.assertEqual('FAILED_ROLLED_BACK_VERIFIED',self.result()['status'])

    def test_replaced_database_container_refuses_both_candidate_and_fallback_verification(self):
        self.dependency_change = True
        with self.assertRaises(ValueError): self.exercise()
        self.assertEqual('FAILED_RECOVERY_REQUIRED',self.result()['status']);self.assertTrue(self.result()['applicationAndProxyStopped'])

    def test_expiry_during_pre_switch_https_refuses_before_stopping_services(self):
        from datetime import timedelta
        def web(root,graph,release,ca):
            self.fixture.now += timedelta(days=2)
            return {'result':'PASS'}
        self.web = web
        with self.assertRaisesRegex(ValueError,'expired'): self.exercise()
        self.assertEqual('FAILED_NOT_DEPLOYED',self.result()['status'])
        self.assertFalse(self.result()['productionModified'])
        self.assertNotIn('STOP_FOR_MIGRATION',[stage for stage,_ in self.commands])

    def test_current_ca_must_match_both_verified_recovery_points_before_stopping(self):
        self.failure_injection = lambda stage:None
        original = self.command
        def command(arguments,**kwargs):
            original(arguments,**kwargs)
            if Path(kwargs['stdout'].name).stem.upper()=='INITIAL_CA': Path(arguments[-1]).write_text('UNREVIEWED CURRENT ROOT')
        self.command = command
        with self.assertRaisesRegex(ValueError,'differs from verified recovery'): self.exercise()
        self.assertEqual('FAILED_NOT_DEPLOYED',self.result()['status']);self.assertFalse(self.result()['productionModified'])

    def test_stop_command_success_without_stopped_container_never_runs_migration(self):
        original = self.command
        def command(arguments,**kwargs):
            if Path(kwargs['stdout'].name).stem.upper()=='STOP_FOR_MIGRATION': return
            original(arguments,**kwargs)
        self.command = command
        with self.assertRaisesRegex(ValueError,'did not stop'): self.exercise()
        self.assertNotIn('MIGRATION_CREATE',[stage for stage,_ in self.commands])
        self.assertEqual('FAILED_ROLLED_BACK_VERIFIED',self.result()['status'])

    def test_interruption_after_migration_retains_verified_fallback_then_reraises(self):
        def interrupt(stage):
            if stage=='CANDIDATE_START': raise SystemExit(143)
        self.failure_injection = interrupt
        with self.assertRaises(SystemExit): self.exercise()
        self.assertEqual('FAILED_ROLLED_BACK_VERIFIED',self.result()['status'])

    def test_existing_output_lock_and_tampered_preparation_refuse_before_service_mutation(self):
        self.output.mkdir()
        with self.assertRaisesRegex(ValueError,'fresh'): self.exercise()
        self.output.rmdir()
        with (self.root/'artifacts/releases/.release.lock').open('a') as lock:
            apply.fcntl.flock(lock,apply.fcntl.LOCK_EX|apply.fcntl.LOCK_NB)
            with self.assertRaises(BlockingIOError): self.exercise()
        self.current_schema = self.fixture.upgraded
        with self.assertRaisesRegex(ValueError,'Production schema'): self.exercise()
        self.assertFalse(self.commands)


class WebAndMigrationGuardTest(unittest.TestCase):
    def test_all_static_members_entrypoint_readiness_and_anonymous_session_are_required(self):
        fixture = fixtures.ReleasePreparationTest();fixture.setUp()
        self.addCleanup(fixture.doCleanups)
        directory = fixture.root/fixture.records['candidate']['directory']
        contents = {'index.html':b'SYNTHETIC HTML','assets/test.js':b'SYNTHETIC JS','assets/test.css':b'SYNTHETIC CSS'}
        (directory/'expected-static.json').write_text(json.dumps({name:hashlib.sha256(value).hexdigest() for name,value in contents.items()}))
        ca = fixture.root/'root.crt';ca.write_text('SYNTHETIC PUBLIC CA')
        graph = {'services':{'proxy':{'environment':{'APP_HOSTNAME':'synthetic.test'},'ports':[{'target':443,'published':'443','host_ip':'127.0.0.1'}]}}}
        calls = []
        def request(name,address,cert,path,target):
            calls.append(path)
            if path=='/': return contents['index.html']
            if path=='/actuator/health/readiness': return b'{"status":"UP"}'
            if path=='/api/v1/session': return b'{"authenticated":false}'
            return contents[path[1:]]
        result = apply.verify_web(fixture.root,graph,fixture.records['candidate'],ca,request_fn=request)
        self.assertEqual(3,result['verifiedStaticFiles']);self.assertEqual(6,len(calls))
        contents['assets/test.css'] = b'CHANGED CSS'
        with self.assertRaisesRegex(ValueError,'asset differs'):
            apply.verify_web(fixture.root,graph,fixture.records['candidate'],ca,request_fn=request)
        graph['services']['proxy']['ports'][0]['host_ip'] = '0.0.0.0'
        with self.assertRaisesRegex(ValueError,'explicit LAN'): apply.web_target(graph)

    def test_migration_guard_refuses_foreign_owner_image_role_user_or_arguments(self):
        environment = {'POSTGRES_USER':'vzljot_migrator'};name = 'vzljot-release-migrate-test';image = 'sha256:'+'a'*64
        record = {'Name':'/'+name,'Id':'b'*64,'Image':image,'Config':{'Labels':{'com.docker.compose.project':apply.PROJECT,
            'com.docker.compose.service':'migrate'},'User':'10001','Entrypoint':['java','-jar','/app/app.jar'],
            'Cmd':[],'Env':['POSTGRES_USER=vzljot_migrator']},'HostConfig':{'Privileged':False}}
        self.assertEqual('b'*64,apply.migration_guard(record,name,image,environment))
        mutations = [lambda r:r.update(Image='sha256:'+'f'*64),lambda r:r['Config']['Labels'].update({'com.docker.compose.project':'foreign'}),
            lambda r:r['Config'].update(User='0'),lambda r:r['Config'].update(Env=['POSTGRES_USER=vzljot_app']),
            lambda r:r['Config'].update(Cmd=['--different-mode']),lambda r:r['HostConfig'].update(Privileged=True)]
        for mutation in mutations:
            value = copy.deepcopy(record);mutation(value)
            with self.subTest(value=value),self.assertRaises(ValueError): apply.migration_guard(value,name,image,environment)


if __name__ == '__main__': unittest.main()
