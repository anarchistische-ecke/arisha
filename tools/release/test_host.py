import hashlib
import os
from pathlib import Path
import tempfile
import unittest
from unittest import mock

import host
import inventory_image_upgrade


class FrontendChangesTest(unittest.TestCase):
    def test_allows_frontend_and_launcher_edits(self):
        before = {'frontend/index.html': 'old', 'docs/guide.md': 'same'}
        after = {'frontend/app.js': 'new', 'docs/guide.md': 'same', 'tools/release/host.py': 'new'}
        self.assertEqual(host.frontend_changes(before, after), set())

    def test_rejects_changes_and_deletions_outside_allowed_paths(self):
        before = {'frontend-tools/script.js': 'old', 'backend/old.java': 'old', 'README.md': 'same'}
        after = {'frontend-tools/script.js': 'new', 'compose.prod.yml': 'new', 'README.md': 'same'}
        self.assertEqual(host.frontend_changes(before, after),
                         {'frontend-tools/script.js', 'backend/old.java', 'compose.prod.yml'})


class RetainPermitTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name).resolve()
        self.addCleanup(os.chdir, Path.cwd())
        os.chdir(self.root)
        patch = mock.patch.object(host, 'ROOT', self.root)
        patch.start()
        self.addCleanup(patch.stop)
        self.attempt = host.QUEUE / ('2' * 40 + '-' + 'a' * 12)
        self.attempt.mkdir(parents=True)
        self.live = Path('deploy/inventory-permit/inventory.json')
        self.live.parent.mkdir(parents=True)
        self.live_bytes = b'{ "applicationImageSha256" : "' + b'a' * 64 + b'" }\n'
        self.sha = hashlib.sha256(self.live_bytes).hexdigest()
        self.live.write_bytes(self.live_bytes)
        self.live.chmod(0o400)
        self.archive = self.attempt / 'prior-permit.json'

    def test_staged_chain_validates_offline_and_rejects_archive_tampering(self):
        prior = {'candidate': 'artifacts/releases/old', 'rollback': 'artifacts/releases/older',
                 'upgrade': 'artifacts/releases/upgrade.json', 'compatibility': 'artifacts/releases/compat.json',
                 'permit': str(self.live)}
        host.write(Path(prior['compatibility']), {'installationId': 'example', 'projectionFingerprint': 'f' * 64})
        host.write(Path(prior['upgrade']), {'version': 'inventory-production-image-upgrade-v2'})
        proof = self.attempt / 'compatibility' / 'compatibility.json'
        proof.parent.mkdir()
        host.write(proof, {'candidateImageSha256': 'b' * 64, 'rollbackImageSha256': 'a' * 64})

        def tool(attempt, action, module, *args):
            if action == 'verify-permit':
                prepared = attempt / 'prepared-permit.json'
                host.write(prepared, {'applicationImageSha256': 'b' * 64,
                                      'compatibleRollbackImageSha256': 'a' * 64,
                                      'compatibilityEvidenceSha256': host.sha(proof)})
                prepared.chmod(0o400)

        def release(digit):
            return {'source_commit': digit * 40}, {}, {'frontend/index.html': digit}

        with mock.patch.object(host, 'active_baseline', return_value=prior.copy()), \
                mock.patch.object(host, 'validate', side_effect=[release('2'), release('1')]), \
                mock.patch.object(host, 'tested_tools'), mock.patch.object(host, 'tool', side_effect=tool):
            host.stage(self.attempt, '2' * 40)

        self.assertEqual(host.read(self.attempt / 'staged.json')['prior'], prior)
        self.assertEqual(self.live.read_bytes(), self.live_bytes)
        self.live.unlink()
        upgrade = self.attempt / 'image-upgrade.json'
        record = inventory_image_upgrade.record(self.root, upgrade)
        self.assertEqual(record['previous'], {'upgrade': prior['upgrade'], 'compatibility': prior['compatibility'],
                                              'permit': str(self.archive)})
        self.assertEqual(record['previousSha256']['permit'], self.sha)
        self.assertEqual(self.archive.read_bytes(), self.live_bytes)
        self.assertFalse(self.archive.stat().st_mode & 0o222)
        self.archive.chmod(0o600)
        self.archive.write_bytes(b'{}')
        with self.assertRaises(ValueError):
            inventory_image_upgrade.record(self.root, upgrade)

    def test_refuses_to_replace_existing_archive(self):
        self.archive.write_bytes(b'{"old": true}\n')
        with self.assertRaises(FileExistsError):
            host.retain_permit(self.attempt, self.live, self.sha)
        self.assertEqual(self.archive.read_bytes(), b'{"old": true}\n')

    def test_rejects_digest_drift(self):
        with self.assertRaises(RuntimeError):
            host.retain_permit(self.attempt, self.live, '0' * 64)
        self.assertFalse(self.archive.exists())

    def test_rejects_writable_live_permit(self):
        self.live.chmod(0o600)
        with self.assertRaises(RuntimeError):
            host.retain_permit(self.attempt, self.live, self.sha)
        self.assertFalse(self.archive.exists())

    def test_rejects_symlink_live(self):
        real = self.root / 'real.json'
        real.write_bytes(self.live_bytes)
        real.chmod(0o400)
        self.live.unlink()
        self.live.symlink_to(real)
        with self.assertRaises(RuntimeError):
            host.retain_permit(self.attempt, self.live, self.sha)
        self.assertFalse(self.archive.exists())

    def test_rejects_symlink_archive(self):
        decoy = self.root / 'decoy.json'
        decoy.write_bytes(b'')
        self.archive.symlink_to(decoy)
        with self.assertRaises(RuntimeError):
            host.retain_permit(self.attempt, self.live, self.sha)
        self.assertEqual(decoy.read_bytes(), b'')


if __name__ == '__main__':
    unittest.main()
