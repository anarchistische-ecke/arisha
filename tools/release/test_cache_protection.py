import json
import os
import tempfile
import unittest
from contextlib import contextmanager
from pathlib import Path
from unittest import mock

import clean_cache as cc
import host


@contextmanager
def workspace():
    with tempfile.TemporaryDirectory() as tmp:
        old = Path.cwd()
        os.chdir(tmp)
        try:
            with mock.patch.object(cc, 'ROOT', Path.cwd()):
                yield Path.cwd()
        finally:
            os.chdir(old)


def write(path, value):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(value) if not isinstance(value, str) else value)


class ProtectedImagesTest(unittest.TestCase):
    def test_includes_live_rollback_permit_bundle_and_backup(self):
        with workspace() as root, mock.patch.object(host, 'CONFIG', root / 'config.json'):
            record = {'candidate': 'candidate/image', 'rollback': 'rollback/image'}
            write(root / 'deploy/inventory-permit/p.json', {
                'applicationImageSha256': 'a' * 64,
                'compatibleRollbackImageSha256': 'b' * 64})
            write(root / 'backups/recovery-bundles/b/bundle.json', {
                'backupImageId': 'sha256:' + 'c' * 64,
                'images': {'x': {'capturedImageId': 'sha256:' + 'd' * 64,
                                 'configImageId': 'sha256:' + 'e' * 64}}})
            write(root / 'backups/encrypted/latest.json', {'archive': 'x.tar.gz.age', 'retained': 2})
            write(root / 'backups/encrypted/x.tar.gz.age', 'x')
            write(root / 'backups/encrypted/y.tar.gz.age', 'y')
            write(host.CONFIG, {})
            with mock.patch.object(host, 'release_id', side_effect=['sha256:' + k * 64 for k in 'f0']), \
                    mock.patch.object(cc, 'assess_backup', return_value=None), \
                    mock.patch.object(cc, 'backup_image', side_effect=['sha256:' + k * 64 for k in '12']):
                got = cc.protected_images(record)
            self.assertEqual(got, {
                'sha256:' + 'f' * 64, 'sha256:' + 'a' * 64,
                'sha256:' + 'b' * 64, 'sha256:' + 'c' * 64,
                'sha256:' + 'd' * 64, 'sha256:' + 'e' * 64,
                'sha256:' + '1' * 64, 'sha256:' + '2' * 64, 'sha256:' + '0' * 64})

    def test_rejects_assessment_failure(self):
        with workspace() as root:
            write(root / 'deploy/inventory-permit/p.json', {})
            (root / 'backups/recovery-bundles').mkdir(parents=True)
            (root / 'backups/encrypted').mkdir()
            with mock.patch.object(host, 'release_id', return_value='sha256:' + 'f' * 64), \
                    mock.patch.object(cc, 'assess_backup', return_value={'error': 'bad'}):
                with self.assertRaisesRegex(RuntimeError, 'Latest backup unavailable'):
                    cc.protected_images({'candidate': 'c', 'rollback': 'r'})


class CheckImageTest(unittest.TestCase):
    def test_archive_hash_mismatch_aborts_before_docker(self):
        with workspace() as root:
            data = {'image_id': 'sha256:' + 'a' * 64, 'image': 'img:tag',
                    'image_archive_sha256': '0' * 64}
            write(root / 'saved.json', data)
            write(root / 'image.tar', 'archive')
            with mock.patch.object(cc, 'docker', side_effect=AssertionError('docker called')):
                with self.assertRaisesRegex(RuntimeError, 'Saved release has changed'):
                    cc.check_image(root / 'saved.json', data)


if __name__ == '__main__':
    unittest.main()
