import json
from pathlib import Path
import subprocess
import tempfile
import unittest
from source_evidence import freeze, compare, static_files


class SourceEvidenceTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name).resolve()
        subprocess.run(['git', 'init', '--quiet', str(self.root)], check=True)
        (self.root / '.gitignore').write_text('artifacts/\nsecret.env\n')
        (self.root / 'app.txt').write_text('tested source')
        (self.root / 'secret.env').write_text('PRIVATE FIXTURE SECRET')
        subprocess.run(['git', 'add', '.gitignore', 'app.txt'], cwd=self.root, check=True)
        self.evidence = self.root / 'artifacts/gate'
        self.evidence.mkdir(parents=True)

    def test_gate_binds_tracked_and_untracked_source_without_ignored_credentials(self):
        (self.root / 'new.txt').write_text('new implementation')
        hashes = freeze(self.root, self.evidence)
        self.assertEqual({'.gitignore', 'app.txt', 'new.txt'}, set(hashes))
        compare(self.root, self.evidence, hashes)
        self.assertEqual('MATCH', json.loads((self.evidence / 'workspace-comparison.json').read_text())['status'])

    def test_mutation_addition_and_deletion_invalidate_the_gate(self):
        hashes = freeze(self.root, self.evidence)
        (self.root / 'app.txt').unlink()
        (self.root / 'added.txt').write_text('different')
        (self.root / '.gitignore').write_text('artifacts/\nsecret.env\nother/\n')
        with self.assertRaisesRegex(RuntimeError, 'changed during'): compare(self.root, self.evidence, hashes)
        self.assertEqual(['.gitignore', 'added.txt', 'app.txt'],
                         json.loads((self.evidence / 'workspace-comparison.json').read_text())['changedDuringGate'])

    def test_source_links_cannot_supply_tested_bytes(self):
        (self.root / 'app.txt').unlink()
        (self.root / 'app.txt').symlink_to(self.root / 'secret.env')
        with self.assertRaisesRegex(RuntimeError, 'Symlinked'): freeze(self.root, self.evidence)

    def test_frontend_manifest_requires_real_entrypoint_and_retains_every_file(self):
        build = self.evidence / 'dist';build.mkdir()
        with self.assertRaisesRegex(RuntimeError, 'index.html'): static_files(build)
        (build / 'index.html').write_text('entrypoint')
        (build / 'app.js').write_text('script')
        self.assertEqual({'index.html', 'app.js'}, set(static_files(build)))
        (build / 'linked.js').symlink_to(build / 'app.js')
        with self.assertRaisesRegex(RuntimeError, 'Symlinked'): static_files(build)
