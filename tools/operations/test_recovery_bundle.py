import hashlib
import io
import json
import os
from pathlib import Path
import shutil
import struct
import subprocess
import sys
import tarfile
import unittest
from unittest.mock import patch

import recovery_bootstrap as bootstrap
import recovery_bundle as bundle
from release_source import prepare
from restore_image import verify_image as real_verify_image
from runtime_images import POSTGRES_IMAGE, PROXY_IMAGE, immutable_image
import test_recovery_preflight as backup_fixtures
import test_release_build as source_fixtures

LOCAL_ENGINE = bundle.local_engine
HOST_TOOLS = bundle.host_tools


class RecoveryBundleTest(unittest.TestCase):
    def setUp(self):
        source = source_fixtures.ReleaseBuildTest();source.setUp();self.addCleanup(source.doCleanups)
        self.root = source.root;self.fixture = source
        for name in bundle.TOOLS:
            path = self.root / name;path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes((bundle.ROOT / name).read_bytes())
            source.files[name] = bundle.sha(path)
        source.git('add', *sorted(bundle.TOOLS))
        source.git('-c', 'user.name=Recovery Fixture', '-c', 'user.email=fixture@invalid', 'commit', '-qm', 'Synthetic recovery source')
        self.commit = source.git('rev-parse', 'HEAD').strip()
        source.write_gate('tested-source-hashes.json', source.files)
        self.source = self.root / 'artifacts/releases/recovery-source'
        prepare(self.root, self.commit, source.gate, self.source)
        self.images = {};self.inspected = {}
        for index, name in enumerate(('application', 'postgres', 'proxy')):
            config = {'config': {'User': '10001' if name == 'application' else '', 'Env': ['SYNTHETIC=' + name]},
                      'rootfs': {'type': 'layers', 'diff_ids': ['sha256:' + str(index) * 64]}, 'architecture': 'amd64', 'os': 'linux'}
            raw = json.dumps(config).encode();identity = 'sha256:' + hashlib.sha256(raw).hexdigest()
            archive = self.root / ('synthetic-' + name + '.tar')
            self.write_image(archive, raw)
            reference = 'synthetic:application' if name == 'application' else bundle.DEPENDENCIES[name]
            repository_digest = reference.split(':')[0] + '@' + reference.split('@')[1] if '@' in reference else 'synthetic@sha256:' + 'a' * 64
            inspected = {'Id': identity, 'Os': 'linux', 'Architecture': 'amd64', 'Config': config['config'],
                         'RootFS': {'Layers': config['rootfs']['diff_ids']}, 'RepoDigests': [repository_digest]}
            self.inspected[reference] = inspected;self.inspected[identity] = inspected
            self.images[name] = (archive, identity, reference)
        backup = backup_fixtures.RecoveryPreflightTest();backup.setUp();self.addCleanup(backup.doCleanups)
        backup.create_certificates();backup.manifest['image'] = self.images['application'][1];backup.write_manifest()
        self.plaintext = backup.archive()
        encrypted = self.root / 'backups/encrypted';encrypted.mkdir(parents=True, mode=0o700)
        self.encrypted = encrypted / 'synthetic.tar.gz.age';self.encrypted.write_bytes(b'SYNTHETIC CIPHERTEXT STUB')
        (encrypted / 'latest.json').write_text(json.dumps({'status': 'VERIFIED_LOCAL', 'archive': self.encrypted.name}))
        (encrypted / (self.encrypted.name + '.sha256')).write_text(bundle.sha(self.encrypted) + '  ' + self.encrypted.name)
        self.identity = self.root / 'identity.agekey';self.identity.write_text('SYNTHETIC_PRIVATE_IDENTITY_SENTINEL');self.identity.chmod(0o600)
        self.age = self.root / 'synthetic-age'
        header = bytearray(20);header[:6] = b'\x7fELF\x02\x01';header[18:20] = struct.pack('<H', 62)
        self.age.write_bytes(header)
        self.output = self.root / 'backups/recovery-bundles/synthetic'
        self.owned_calls = [];self.load_calls = []
        self.original_check_output = subprocess.check_output;self.original_run = subprocess.run
        self.addCleanup(patch.stopall)
        patch.object(bundle, 'ROOT', self.root).start()
        patch.object(bundle.sys, 'platform', 'linux').start()
        patch.object(bundle, 'local_engine').start()
        patch.object(bundle, 'host_tools').start()
        patch.object(bundle.platform, 'machine', return_value='x86_64').start()
        patch.object(bundle, 'inspect_image', side_effect=lambda reference: self.inspected[reference]).start()
        patch.object(bundle, 'verify_image', side_effect=self.verify_image).start()
        patch.object(bundle, 'run_owned', side_effect=self.run_owned).start()
        patch.object(bundle.subprocess, 'check_output', side_effect=self.check_output).start()
        patch.object(bundle.subprocess, 'run', side_effect=self.subprocess_run).start()

    @staticmethod
    def write_image(path, config, tags=None):
        with tarfile.open(path, 'w') as archive:
            for name, raw in [('manifest.json', json.dumps([{'Config': 'config.json', 'RepoTags': tags}]).encode()),
                              ('config.json', config)]:
                member = tarfile.TarInfo(name);member.size = len(raw);archive.addfile(member, io.BytesIO(raw))

    def verify_image(self, reference, expected, archive):
        return real_verify_image(reference, expected, archive, inspect=lambda image: self.inspected[image])

    def check_output(self, command, **kwargs):
        if command[-1:] == ['--version']: return 'synthetic-age-v1\n'
        return self.original_check_output(command, **kwargs)

    def subprocess_run(self, command, **kwargs):
        if command[:2] == ['docker', 'load']:
            self.load_calls.append(command)
            name = Path(command[-1]).stem
            return subprocess.CompletedProcess(command, 0, stdout='Loaded image ID: ' + self.images[name][1] + '\n', stderr='')
        return self.original_run(command, **kwargs)

    def run_owned(self, command, **kwargs):
        self.owned_calls.append(command)
        if '--decrypt' in command:
            shutil.copy2(self.plaintext, command[command.index('--output') + 1]);return
        if command[:2] == ['docker', 'save']:
            archive = next(value[0] for value in self.images.values() if value[1] == command[-1])
            shutil.copyfile(archive, command[command.index('-o') + 1]);return
        self.assertTrue(command[1].endswith('/tools/operations/restore_drill.py'))
        restored = Path(command[2])
        (restored / 'restore-verification.json').write_text(json.dumps({'result': 'PASS',
            'application': 'SYNTHETIC COMMAND STUB; NO ACTUAL DATABASE RESTORE', 'production_modified': False}))

    def pack(self):
        archive, _, image = self.images['application']
        return bundle.pack(self.source, image, archive, self.age, self.identity, self.output)

    def reseal(self):
        path = self.output / 'bundle.json';manifest = json.loads(path.read_text())
        manifest['files'] = {p.relative_to(self.output).as_posix(): {'sha256': bundle.sha(p), 'bytes': p.stat().st_size,
                             'executable': bool(p.stat().st_mode & 0o100)} for p in self.output.rglob('*') if p.is_file() and p != path}
        path.write_text(json.dumps(manifest));return manifest

    def test_package_binds_real_git_synthetic_backup_and_tag_free_images(self):
        result = self.pack();manifest = bundle.validate(self.output)
        self.assertEqual('PACKAGED_VERIFIED_NOT_EXERCISED', result['status'])
        self.assertEqual(self.commit, manifest['toolsSourceCommit'])
        self.assertEqual({'application', 'postgres', 'proxy'}, set(manifest['images']))
        self.assertEqual(2, manifest['preflightAtPackaging']['certificateKeyPairsChecked'])
        self.assertFalse(manifest['nativeActivationAllowed'])
        self.assertFalse(any('identity' in p.name or p.suffix in ('.key', '.dump') for p in self.output.rglob('*')))
        self.assertNotIn('SYNTHETIC_PRIVATE_IDENTITY_SENTINEL', (self.output / 'bundle.json').read_text())
        self.assertEqual(3, len([command for command in self.owned_calls if command[:2] == ['docker', 'save']]))
        self.assertFalse(list(self.output.parent.glob('.recovery-package-*')))

    def test_all_members_are_private_and_only_age_is_executable(self):
        self.pack()
        for path in [self.output, *self.output.rglob('*')]:
            self.assertEqual(0, path.stat().st_mode & 0o077)
        self.assertEqual(0o700, (self.output / 'bin/age').stat().st_mode & 0o777)
        self.assertEqual(0o600, (self.output / 'bootstrap.py').stat().st_mode & 0o777)

    def test_each_payload_mutation_is_refused(self):
        self.pack()
        for name in ('images/application.tar', 'images/postgres.tar', 'images/proxy.tar', 'bin/age',
                     'source/source.bundle', 'source/source.tar.gz', 'bootstrap.py', 'backup/synthetic.tar.gz.age'):
            with self.subTest(name=name):
                path = self.output / name;original = path.read_bytes();path.write_bytes(original + b'changed')
                with self.assertRaises(ValueError): bundle.validate(self.output)
                path.write_bytes(original)

    def test_extra_missing_symlink_and_public_member_refused(self):
        self.pack();path = self.output / 'extra';path.write_text('SYNTHETIC');path.chmod(0o600)
        with self.assertRaises(ValueError): bundle.validate(self.output)
        path.unlink();path.symlink_to(self.identity)
        with self.assertRaises(ValueError): bundle.validate(self.output)
        path.unlink();path = self.output / 'bin/age';path.chmod(0o744)
        with self.assertRaisesRegex(ValueError, 'private'): bundle.validate(self.output)
        path.chmod(0o700);path.unlink()
        with self.assertRaises(ValueError): bundle.validate(self.output)

    def test_rewritten_launcher_hash_cannot_replace_tested_launcher(self):
        self.pack();(self.output / 'bootstrap.py').write_bytes(b'forged launcher');self.reseal()
        with self.assertRaisesRegex(ValueError, 'launcher differs'): bundle.validate(self.output)

    def test_source_gate_and_backup_identity_metadata_drift_refused(self):
        self.pack();path = self.output / 'bundle.json';original = path.read_bytes()
        for key, value in [('toolsSourceCommit', 'a' * 40), ('verification', 'other-gate'), ('backupImageId', 'sha256:' + 'a' * 64),
                           ('recoveryPoint', 'other.tar.gz.age'), ('status', 'PASS'), ('nativeActivationAllowed', True)]:
            with self.subTest(key=key):
                manifest = json.loads(original);manifest[key] = value;path.write_text(json.dumps(manifest))
                with self.assertRaises(ValueError): bundle.validate(self.output)
        path.write_bytes(original)

    def test_dependency_pin_rewrite_is_refused(self):
        self.pack();path = self.output / 'bundle.json';manifest = json.loads(path.read_bytes())
        manifest['images']['postgres']['reference'] = 'postgres:latest';path.write_text(json.dumps(manifest))
        with self.assertRaisesRegex(ValueError, 'pin differs'): bundle.validate(self.output)

    def test_age_architecture_mismatch_and_non_elf_are_refused(self):
        for raw in (b'SYNTHETIC NOT ELF', self.age.read_bytes()[:18] + struct.pack('<H', 183)):
            self.age.write_bytes(raw)
            with self.assertRaisesRegex(ValueError, 'architecture'): self.pack()
            self.assertFalse(self.output.exists());self.assertFalse(list(self.output.parent.glob('.recovery-package-*')))

    def test_package_refuses_overwrite_and_outside_destination(self):
        self.pack();original = (self.output / 'bundle.json').read_bytes()
        with self.assertRaisesRegex(ValueError, 'fresh'): self.pack()
        self.assertEqual(original, (self.output / 'bundle.json').read_bytes())
        self.output = self.root / 'outside'
        with self.assertRaisesRegex(ValueError, 'fresh'): self.pack()

    def test_private_identity_is_required_but_not_copied(self):
        self.identity.chmod(0o644)
        with self.assertRaisesRegex(ValueError, 'owner-only'): self.pack()
        self.assertEqual([], self.owned_calls)

    def test_bad_encrypted_checksum_refuses_before_decryption(self):
        self.encrypted.write_bytes(b'changed')
        with self.assertRaisesRegex(ValueError, 'checksum'): self.pack()
        self.assertEqual([], self.owned_calls)

    def test_failed_decrypt_does_not_publish_or_leave_plaintext(self):
        with patch.object(bundle, 'run_owned', side_effect=RuntimeError('synthetic decrypt failure')):
            with self.assertRaises(RuntimeError): self.pack()
        self.assertFalse(self.output.exists());self.assertFalse(list(self.output.parent.glob('.recovery-package-*')))

    def test_dependency_repository_digest_and_disk_reserve_refusals(self):
        self.inspected[POSTGRES_IMAGE]['RepoDigests'] = []
        with self.assertRaisesRegex(ValueError, 'repository digest'): self.pack()
        with patch.object(bundle.shutil, 'disk_usage', return_value=type('Space', (), {'free': 0})()):
            with self.assertRaisesRegex(ValueError, 'disk reserve'): self.pack()

    def test_repository_tags_in_archive_are_refused_before_load(self):
        path, identity, _ = self.images['application']
        with tarfile.open(path) as archive: raw = archive.extractfile('config.json').read()
        self.write_image(path, raw, ['synthetic:do-not-overwrite'])
        with self.assertRaisesRegex(ValueError, 'without repository tags'):
            bundle.load_image(path, {'configImageId': identity})
        self.assertEqual([], self.load_calls)

    def test_isolated_exercise_runs_archived_tools_with_loaded_ids_and_cleans_plaintext(self):
        self.pack();run = self.root / 'runs/first'
        result = bundle.exercise(self.output, self.identity, run)
        self.assertEqual('PASS', result['result']);self.assertEqual('ISOLATED_BUNDLE_BOOTSTRAP', result['scope'])
        self.assertFalse(result['productionModified']);self.assertEqual(3, len(self.load_calls))
        command = self.owned_calls[-1]
        self.assertIn('/.recovery-exercise-', command[1]);self.assertNotEqual(str(bundle.ROOT / 'tools/operations/restore_drill.py'), command[1])
        self.assertEqual(self.images['postgres'][1], command[command.index('--postgres-image') + 1])
        self.assertEqual(self.images['proxy'][1], command[command.index('--proxy-image') + 1])
        self.assertIn('--durable-inventory', command);self.assertIn('--https-workflow', command)
        self.assertFalse(list(run.glob('.recovery-exercise-*')))
        self.assertEqual('PACKAGED_VERIFIED_NOT_EXERCISED', bundle.validate(self.output)['status'])

    def test_failed_exercise_retains_failure_report_without_plaintext(self):
        self.pack();run = self.root / 'runs/failed'
        with patch.object(bundle, 'run_owned', side_effect=RuntimeError('synthetic failure')):
            with self.assertRaises(RuntimeError): bundle.exercise(self.output, self.identity, run)
        report = json.loads((run / 'exercise.json').read_text())
        self.assertEqual('FAIL', report['result']);self.assertEqual('RuntimeError', report['failureType'])
        self.assertFalse(list(run.glob('.recovery-exercise-*')))

    def test_restore_failure_after_image_loading_waits_for_runner_and_erases_plaintext(self):
        self.pack();run = self.root / 'runs/restore-failed'
        def fail_restore(command, **kwargs):
            if command[0] == sys.executable:
                raise RuntimeError('SYNTHETIC RESTORE FAILED')
            return self.run_owned(command, **kwargs)
        with patch.object(bundle, 'run_owned', side_effect=fail_restore):
            with self.assertRaises(RuntimeError): bundle.exercise(self.output, self.identity, run)
        self.assertEqual(3, len(self.load_calls))
        report = json.loads((run / 'exercise.json').read_text())
        self.assertEqual('FAIL', report['result']);self.assertEqual('DEPENDENCIES_LOADED', report['stage'])
        self.assertFalse(list(run.glob('.recovery-exercise-*')))

    def test_exercise_refuses_existing_output_and_wrong_host_architecture(self):
        self.pack()
        with self.assertRaisesRegex(ValueError, 'fresh report'): bundle.exercise(self.output, self.identity, self.output / 'run')
        with patch.object(bundle.platform, 'machine', return_value='aarch64'):
            with self.assertRaisesRegex(ValueError, 'differs from this host'):
                bundle.exercise(self.output, self.identity, self.root / 'runs/wrong-host')
        self.assertEqual([], self.load_calls)

    def test_macos_public_entrypoints_refuse_before_material_or_docker(self):
        with patch.object(bundle.sys, 'platform', 'darwin'), patch.object(bundle, 'local_engine') as engine:
            with self.assertRaisesRegex(ValueError, 'remain on Linux'): self.pack()
            with self.assertRaisesRegex(ValueError, 'remain on Linux'):
                bundle.exercise(self.output, self.identity, self.root / 'runs/never')
            with self.assertRaisesRegex(ValueError, 'remain on Linux'): bootstrap.main()
            engine.assert_not_called()

    def test_dependencies_are_immutable_and_match_compose(self):
        compose = (bundle.Path(__file__).resolve().parents[2] / 'compose.prod.yml').read_text()
        self.assertIn(POSTGRES_IMAGE, compose);self.assertIn(PROXY_IMAGE, compose)
        for image in ('postgres:latest', 'caddy:2-alpine', 'sha256:bad'):
            with self.assertRaises(ValueError): immutable_image(image)
        self.assertEqual(POSTGRES_IMAGE, immutable_image(POSTGRES_IMAGE))

    def test_remote_docker_socket_refused_before_engine_call(self):
        with patch.dict(os.environ, {'DOCKER_HOST': 'tcp://synthetic.invalid:2375'}), \
                patch.object(bundle.subprocess, 'check_output') as check:
            with self.assertRaisesRegex(ValueError, 'local Linux Docker socket'): LOCAL_ENGINE()
            check.assert_not_called()

    def test_non_linux_engine_refused_with_local_socket(self):
        with patch.dict(os.environ, {'DOCKER_HOST': 'unix:///synthetic/docker.sock'}), \
                patch.object(bundle.subprocess, 'check_output', return_value='windows\n') as check:
            with self.assertRaisesRegex(ValueError, 'Linux Docker engine'): LOCAL_ENGINE()
            self.assertEqual(1, check.call_count)

    def test_missing_host_tool_is_refused_before_crypto_probe(self):
        with patch.object(bundle.shutil, 'which', side_effect=lambda name: None if name == 'curl' else '/synthetic/' + name), \
                patch.object(bundle.subprocess, 'run') as probe:
            with self.assertRaisesRegex(ValueError, 'prerequisite: curl'): HOST_TOOLS()
            probe.assert_not_called()

    def test_argon2_host_probe_requires_successful_32_byte_output(self):
        with patch.object(bundle.shutil, 'which', return_value='/synthetic/tool'):
            for code, output in ((1, 'PRIVATE_SENTINEL'), (0, 'bad')):
                with patch.object(bundle.subprocess, 'run', return_value=subprocess.CompletedProcess([], code, output, 'PRIVATE_SENTINEL')):
                    with self.assertRaisesRegex(ValueError, 'ARGON2ID') as raised: HOST_TOOLS()
                    self.assertNotIn('PRIVATE_SENTINEL', str(raised.exception))
            with patch.object(bundle.subprocess, 'run', return_value=subprocess.CompletedProcess([], 0, ':'.join(['aa'] * 32), '')) as run:
                HOST_TOOLS()
                self.assertEqual('ARGON2ID', run.call_args.args[0][-1])

    def test_standalone_launcher_uses_bundled_runner_and_cleans_source(self):
        self.pack();calls = []
        with patch.object(sys, 'argv', ['bootstrap.py', '--bundle', str(self.output), '--identity-file', str(self.identity),
                                     '--output', str(self.root / 'runs/standalone')]), \
                patch('owned_process.install_termination_handler'), patch('owned_process.run_owned', side_effect=lambda command, **kw: calls.append(command)):
            bootstrap.main()
        self.assertEqual(1, len(calls));self.assertIn('/.recovery-tools-', calls[0][1])
        self.assertTrue(calls[0][1].endswith('/tools/operations/recovery_bundle.py'))
        self.assertFalse(list(self.output.parent.glob('.recovery-tools-*')))


if __name__ == '__main__': unittest.main()
