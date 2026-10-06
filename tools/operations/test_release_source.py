import hashlib
import json
from pathlib import Path
import subprocess
import tarfile
import tempfile
import unittest
from release_source import prepare, sha


class ReleaseSourceTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory();self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name).resolve()
        self.git('init', '--quiet')
        (self.root / '.gitignore').write_text('artifacts/\n')
        (self.root / 'app.txt').write_text('SYNTHETIC VERIFIED SOURCE')
        self.git('add', '.gitignore', 'app.txt')
        self.git('-c', 'user.name=Release Fixture', '-c', 'user.email=fixture@invalid', 'commit', '-qm', 'Synthetic fixture')
        self.commit = self.git('rev-parse', 'HEAD').strip()
        self.gate = self.root / 'artifacts/verification/synthetic-gate';self.gate.mkdir(parents=True)
        (self.gate / 'SUCCESS.txt').write_text('Backend: 1 tests, zero skips. All verification stages passed.\n')
        self.write('workspace-comparison.json', {'status': 'MATCH', 'changedDuringGate': []})
        self.tested = {name: sha(self.root / name) for name in ('.gitignore', 'app.txt')}
        self.write('tested-source-hashes.json', self.tested)
        self.write('expected-static.json', {'index.html': hashlib.sha256(b'SYNTHETIC HTML').hexdigest()})
        self.output = self.root / 'artifacts/releases/synthetic-release'

    def git(self, *args):
        return subprocess.check_output(['git', *args], cwd=self.root, text=True, stderr=subprocess.DEVNULL)

    def write(self, name, value):
        (self.gate / name).write_text(json.dumps(value))

    def prepare(self, **options):
        return prepare(self.root, options.get('commit', self.commit), options.get('gate', self.gate), options.get('output', self.output))

    def test_prepared_archive_and_bundle_retain_exact_verified_commit(self):
        result = self.prepare()
        self.assertEqual(self.commit, result['source_commit'])
        self.assertFalse(result['nativeActivationAllowed'])
        for name in ('source.tar.gz', 'source.bundle', 'verification.tar.gz', 'expected-static.json'):
            self.assertEqual(sha(self.output / name), result[name.replace('.', '_') + '_sha256'])
        with tarfile.open(self.output / 'source.tar.gz') as tar:
            self.assertEqual(b'SYNTHETIC VERIFIED SOURCE', tar.extractfile('app.txt').read())
        clone = self.root / 'artifacts/clone'
        subprocess.run(['git', 'clone', '--quiet', str(self.output / 'source.bundle'), str(clone)], check=True)
        self.assertEqual(self.commit, subprocess.check_output(['git', 'rev-parse', 'HEAD'], cwd=clone, text=True).strip())

    def test_changed_committed_bytes_or_uncommitted_extra_source_cannot_pass(self):
        for hashes in (self.tested | {'app.txt': 'f' * 64}, self.tested | {'uncommitted.java': 'e' * 64}):
            with self.subTest(hashes=hashes):
                self.write('tested-source-hashes.json', hashes)
                with self.assertRaisesRegex(ValueError, 'differs from full gate'): self.prepare()
                self.assertFalse(self.output.exists())

    def test_failed_or_changed_gate_cannot_prepare_a_release(self):
        (self.gate / 'SUCCESS.txt').write_text('Failed gate')
        with self.assertRaisesRegex(ValueError, 'did not pass'): self.prepare()
        (self.gate / 'SUCCESS.txt').write_text('Backend: 1 tests, zero skips. All verification stages passed.\n')
        self.write('workspace-comparison.json', {'status': 'CHANGED', 'changedDuringGate': ['app.txt']})
        with self.assertRaisesRegex(ValueError, 'did not match'): self.prepare()

    def test_existing_release_is_never_overwritten(self):
        self.output.mkdir(parents=True);(self.output / 'retained.txt').write_text('retained')
        with self.assertRaisesRegex(ValueError, 'already exists'): self.prepare()
        self.assertEqual('retained', (self.output / 'retained.txt').read_text())

    def test_evidence_links_and_release_path_escapes_are_refused(self):
        original = (self.gate / 'SUCCESS.txt').read_text()
        target = self.root / 'elsewhere.txt';target.write_text(original)
        (self.gate / 'SUCCESS.txt').unlink();(self.gate / 'SUCCESS.txt').symlink_to(target)
        with self.assertRaisesRegex(ValueError, 'Symlinked verification'): self.prepare()
        with self.assertRaisesRegex(ValueError, 'escapes'): self.prepare(output=self.root / '../escape')
        with self.assertRaisesRegex(ValueError, 'exact source'): self.prepare(commit='--all')

    def test_invalid_static_hash_paths_and_missing_entrypoint_are_refused(self):
        for value in ({'../outside': 'f' * 64}, {'app.js': 'f' * 64}):
            self.write('expected-static.json', value)
            with self.assertRaises(ValueError): self.prepare()

    def test_linked_git_source_is_refused_even_with_a_matching_hash_record(self):
        (self.root / 'link.txt').symlink_to('app.txt');self.git('add', 'link.txt')
        self.git('-c', 'user.name=Release Fixture', '-c', 'user.email=fixture@invalid', 'commit', '-qm', 'Linked fixture')
        self.commit = self.git('rev-parse', 'HEAD').strip()
        self.write('tested-source-hashes.json', self.tested | {'link.txt': 'f' * 64})
        with self.assertRaisesRegex(ValueError, 'Unsupported linked'): self.prepare()
