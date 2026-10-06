import copy
import fcntl
import hashlib
import io
import json
from pathlib import Path
import subprocess
import tarfile
import tempfile
import unittest
from unittest.mock import patch
import zipfile
from release_source import prepare, sha
from release_build import archive_hashes, validate, inspect_jar, runtime_identity, inspect_application, build

CONFIG = b'''app:
  inventory:
    production:
      enabled: ${VZLJOT_INVENTORY_ENABLED:false}
  outbox:
    enabled: ${OUTBOX_DISPATCH_ENABLED:false}
  vzljot-sql:
    enabled: ${VZLJOT_SQL_ENABLED:false}
  features:
    vzljot-write-enabled: false
'''


class ReleaseBuildTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory();self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name).resolve()
        self.git('init', '--quiet')
        (self.root / '.gitignore').write_text('artifacts/\n')
        (self.root / 'Dockerfile').write_text('FROM scratch\n# SYNTHETIC, NEVER BUILT\n')
        config = self.root / 'backend/src/main/resources/application.yml';config.parent.mkdir(parents=True)
        config.write_bytes(CONFIG)
        self.files = {str(p.relative_to(self.root)): sha(p) for p in (self.root / '.gitignore', self.root / 'Dockerfile', config)}
        self.git('add', '.');self.git('-c', 'user.name=Build Fixture', '-c', 'user.email=fixture@invalid', 'commit', '-qm', 'Synthetic source')
        self.commit = self.git('rev-parse', 'HEAD').strip()
        self.gate = self.root / 'artifacts/verification/synthetic-gate';self.gate.mkdir(parents=True)
        (self.gate / 'SUCCESS.txt').write_text('Backend: 1 tests, zero skips. All verification stages passed.\n')
        self.write_gate('workspace-comparison.json', {'status': 'MATCH', 'changedDuringGate': []})
        self.write_gate('tested-source-hashes.json', self.files)
        self.static_bytes = {'index.html': b'SYNTHETIC HTML', 'assets/app.js': b'SYNTHETIC SCRIPT'}
        self.static = {name: hashlib.sha256(value).hexdigest() for name, value in self.static_bytes.items()}
        self.write_gate('expected-static.json', self.static)
        self.release = self.root / 'artifacts/releases/synthetic-build'
        prepare(self.root, self.commit, self.gate, self.release)
        self.jar = self.root / 'synthetic.jar'
        self.write_jar()

    def git(self, *args):
        return subprocess.check_output(['git', *args], cwd=self.root, text=True, stderr=subprocess.DEVNULL)

    def write_gate(self, name, value): (self.gate / name).write_text(json.dumps(value))

    def write_jar(self, static=None, config=CONFIG, missing=None):
        prefix = 'BOOT-INF/classes/'
        entries = {prefix + 'static/' + name: value for name, value in (self.static_bytes if static is None else static).items()}
        entries.update({prefix + name: b'SYNTHETIC BYTECODE/SQL ONLY' for name in
            ('db/migration/V16__operational_telemetry.sql',
             'ru/vzljot/platform/inventory/InventoryProductionPermit.class',
             'ru/vzljot/platform/administration/OperationalTelemetry.class')})
        entries[prefix + 'application.yml'] = config
        if missing: entries.pop(prefix + missing)
        with zipfile.ZipFile(self.jar, 'w') as jar:
            for name, value in entries.items(): jar.writestr(name, value)

    def update_manifest(self):
        path = self.release / 'source-manifest.json';value = json.loads(path.read_text())
        for name in ('source.tar.gz', 'source.bundle', 'verification.tar.gz', 'expected-static.json'):
            value[name.replace('.', '_') + '_sha256'] = sha(self.release / name)
        path.write_text(json.dumps(value))

    def test_prepared_source_matches_gate_and_actual_pinned_git_bundle(self):
        manifest, static, source = validate(self.release)
        self.assertEqual(self.commit, manifest['source_commit'])
        self.assertEqual(self.static, static);self.assertEqual(self.files, source)

    def test_modified_input_is_refused_before_build(self):
        path = self.release / 'source.tar.gz';path.write_bytes(path.read_bytes() + b'changed')
        with self.assertRaisesRegex(ValueError, 'input hash differs'): validate(self.release)

    def test_rewritten_tar_manifest_and_gate_cannot_replace_the_pinned_git_source(self):
        contents = {name: (self.root / name).read_bytes() for name in self.files}
        contents['Dockerfile'] = b'FROM forged\n'
        with tarfile.open(self.release / 'source.tar.gz') as tar: members = tar.getmembers()
        with tarfile.open(self.release / 'source.tar.gz', 'w:gz') as tar:
            for member in members:
                if member.isfile():
                    value = contents[member.name];member.size = len(value);tar.addfile(member, io.BytesIO(value))
                else: tar.addfile(member)
        self.write_gate('tested-source-hashes.json', {name: hashlib.sha256(value).hexdigest() for name, value in contents.items()})
        with tarfile.open(self.release / 'verification.tar.gz', 'w:gz') as tar: tar.add(self.gate, arcname=self.gate.name)
        self.update_manifest()
        with self.assertRaisesRegex(ValueError, 'Git bundle/commit differs'): validate(self.release)

    def test_unchanged_file_hashes_cannot_hide_executable_mode_or_directory_changes(self):
        path = self.release / 'source.tar.gz';original = path.read_bytes()
        for change in ('executable', 'directory'):
            with self.subTest(change=change):
                path.write_bytes(original)
                with tarfile.open(path) as tar:
                    members = [(member, tar.extractfile(member).read() if member.isfile() else None) for member in tar]
                with tarfile.open(path, 'w:gz') as tar:
                    for member, value in members:
                        if member.name == 'Dockerfile' and change == 'executable': member.mode |= 0o111
                        tar.addfile(member, io.BytesIO(value) if value is not None else None)
                    if change == 'directory':
                        member = tarfile.TarInfo('unexpected-directory');member.type = tarfile.DIRTYPE;tar.addfile(member)
                self.update_manifest()
                with self.assertRaisesRegex(ValueError, 'Git bundle/commit differs'): validate(self.release)

    def test_failed_gate_still_refused_if_outer_archive_hash_is_rewritten(self):
        (self.gate / 'SUCCESS.txt').write_text('FAILED')
        with tarfile.open(self.release / 'verification.tar.gz', 'w:gz') as tar: tar.add(self.gate, arcname=self.gate.name)
        self.update_manifest()
        with self.assertRaisesRegex(ValueError, 'did not pass'): validate(self.release)

    def test_archive_links_traversal_and_duplicate_members_are_refused(self):
        path = self.root / 'unsafe.tar'
        for mode in ('link', 'traversal', 'duplicate'):
            with self.subTest(mode=mode):
                with tarfile.open(path, 'w') as tar:
                    member = tarfile.TarInfo('../outside' if mode == 'traversal' else 'safe')
                    if mode == 'link': member.type = tarfile.SYMTYPE;member.linkname = '/outside'
                    else: member.size = 1
                    tar.addfile(member, None if mode == 'link' else io.BytesIO(b'x'))
                    if mode == 'duplicate': tar.addfile(member, io.BytesIO(b'x'))
                with self.assertRaisesRegex(ValueError, 'Unsafe or duplicate'): archive_hashes(path)

    def test_packaged_all_static_files_config_and_required_migrations_are_bound(self):
        config_sha = hashlib.sha256(CONFIG).hexdigest()
        self.assertEqual(sha(self.jar), inspect_jar(self.jar, self.static, config_sha))
        for static in (self.static_bytes | {'assets/extra.js': b'extra'}, {'index.html': b'changed'}):
            self.write_jar(static=static)
            with self.assertRaisesRegex(ValueError, 'frontend differs'): inspect_jar(self.jar, self.static, config_sha)
        self.write_jar(config=CONFIG + b'# changed\n')
        with self.assertRaisesRegex(ValueError, 'configuration differs'): inspect_jar(self.jar, self.static, config_sha)
        self.write_jar(missing='db/migration/V16__operational_telemetry.sql')
        with self.assertRaisesRegex(ValueError, 'migration/control missing'): inspect_jar(self.jar, self.static, config_sha)

    def test_runtime_identity_requires_linux_unmodified_java_uid_and_commit_label(self):
        value = {'Id': 'sha256:' + 'f' * 64, 'Os': 'linux', 'Config': {'User': '10001',
            'Entrypoint': ['java', '-jar', '/app/app.jar'], 'Labels': {'org.opencontainers.image.revision': self.commit}}}
        self.assertEqual(value['Id'], runtime_identity(value, self.commit))
        for field, change in [('Os', 'windows'), ('User', '0'), ('Entrypoint', ['sh']), ('Labels', {})]:
            candidate = copy.deepcopy(value)
            if field == 'Os': candidate[field] = change
            else: candidate['Config'][field] = change
            with self.assertRaises(ValueError): runtime_identity(candidate, self.commit)

    def test_mac_build_is_refused_without_any_docker_action(self):
        with patch('release_build.sys.platform', 'darwin'), patch('release_build.subprocess.run') as run:
            with self.assertRaisesRegex(ValueError, 'remain on Linux'): build(self.release, 'vzljot-operations:synthetic')
            run.assert_not_called()

    def test_concurrent_workspace_build_is_refused_before_any_docker_action(self):
        with (self.root / 'artifacts/releases/.release-build.lock').open('a') as lock:
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
            with patch('release_build.sys.platform', 'linux'), patch('release_build.ROOT', self.root), \
                 patch('release_build.subprocess.run') as run:
                with self.assertRaises(BlockingIOError): build(self.release, 'vzljot-operations:synthetic')
                run.assert_not_called()

    def test_inspection_copy_failure_still_removes_its_confined_container_and_volumes(self):
        with patch('release_build.sys.platform', 'linux'), \
             patch('release_build.subprocess.check_output', return_value='synthetic-container\n') as create, \
             patch('release_build.subprocess.run', side_effect=[subprocess.CalledProcessError(1, 'synthetic copy'),
                    subprocess.CompletedProcess('synthetic cleanup', 0)]) as run:
            with self.assertRaises(subprocess.CalledProcessError):
                inspect_application('synthetic:image', self.jar, self.static, hashlib.sha256(CONFIG).hexdigest())
            self.assertIn('none', create.call_args.args[0])
            self.assertEqual(['docker', 'rm', '--volumes', 'synthetic-container'], run.call_args_list[-1].args[0])

    def test_inspection_validation_failure_still_removes_its_container(self):
        self.write_jar(config=CONFIG + b'changed')
        with patch('release_build.sys.platform', 'linux'), \
             patch('release_build.subprocess.check_output', return_value='synthetic-container\n'), \
             patch('release_build.subprocess.run') as run:
            with self.assertRaisesRegex(ValueError, 'configuration differs'):
                inspect_application('synthetic:image', self.jar, self.static, hashlib.sha256(CONFIG).hexdigest())
            self.assertEqual(['docker', 'rm', '--volumes', 'synthetic-container'], run.call_args_list[-1].args[0])
