import copy
import hashlib
import io
import json
from pathlib import Path
import tarfile
import tempfile
import unittest

from restore_image import archive_config, verify_image


class RestoreImageTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name).resolve()
        self.directory = self.root / 'artifacts/releases/candidate'
        self.directory.mkdir(parents=True)
        self.config = {'config': {'Env': ['SYNTHETIC=true']}, 'rootfs': {'diff_ids': ['sha256:' + 'd' * 64]},
                       'architecture': 'amd64', 'os': 'linux'}
        self.raw = json.dumps(self.config).encode()
        self.config_id = 'sha256:' + hashlib.sha256(self.raw).hexdigest()
        self.backup_id = 'sha256:' + 'a' * 64
        self.loaded_id = 'sha256:' + 'b' * 64
        self.image = 'fixture:candidate'
        self.archive = self.directory / 'image.tar'
        self.save()
        self.inspected = {'Id': self.loaded_id, 'Config': self.config['config'],
                          'RootFS': {'Layers': self.config['rootfs']['diff_ids']},
                          'Architecture': 'amd64', 'Os': 'linux'}
        self.metadata = {'status': 'BUILT_VERIFIED_NOT_DEPLOYED', 'image': self.image,
                         'image_id': self.loaded_id, 'source_commit': 'c' * 40,
                         'image_archive_sha256': self.sha(self.archive)}
        for name in ('source.tar.gz', 'source.bundle', 'verification.tar.gz', 'expected-static.json'):
            path = self.directory / name
            path.write_bytes(b'SYNTHETIC SOURCE/EVIDENCE ONLY')
            self.metadata[name.replace('.', '_') + '_sha256'] = self.sha(path)
        self.write_metadata()

    @staticmethod
    def sha(path): return hashlib.sha256(path.read_bytes()).hexdigest()

    def save(self, config=None, entries=None):
        with tarfile.open(self.archive, 'w') as archive:
            for name, raw in [('manifest.json', json.dumps(entries or [{'Config': 'config.json'}]).encode()),
                              ('config.json', json.dumps(config or self.config).encode())]:
                member = tarfile.TarInfo(name); member.size = len(raw)
                archive.addfile(member, io.BytesIO(raw))

    def write_metadata(self):
        (self.directory / 'release.json').write_text(json.dumps(self.metadata))

    def verify(self, candidate=False, **kwargs):
        return verify_image(self.image, self.backup_id, self.archive,
                            self.directory if candidate else None,
                            root=self.root, inspect=lambda image: copy.deepcopy(self.inspected), **kwargs)

    def test_exact_backup_image_needs_no_candidate_override(self):
        self.inspected['Id'] = self.backup_id
        result = verify_image(self.image, self.backup_id, inspect=lambda image: self.inspected)
        self.assertEqual('EXACT_BACKUP_IMAGE', result['scope'])

    def test_different_image_without_explicit_candidate_is_refused(self):
        with self.assertRaisesRegex(ValueError, 'backup image identity'): self.verify()
        with self.assertRaisesRegex(ValueError, 'supply its saved archive'):
            verify_image(self.image, self.backup_id, inspect=lambda image: self.inspected)

    def test_classic_config_identity_can_match_containerd_loaded_image(self):
        result = verify_image(self.image, self.config_id, self.archive, inspect=lambda image: self.inspected)
        self.assertEqual('EXACT_BACKUP_IMAGE', result['scope'])
        self.assertEqual(self.config_id, result['backupImageId'])

    def test_explicit_candidate_binds_both_images_and_source_without_relabeling_recovery(self):
        result = self.verify(candidate=True)
        self.assertEqual('CANDIDATE_UPGRADE', result['scope'])
        self.assertEqual(self.backup_id, result['backupImageId'])
        self.assertEqual(self.loaded_id, result['loadedImageId'])
        self.assertEqual(self.metadata['source_commit'], result['sourceCommit'])
        self.assertEqual(self.sha(self.archive), result['imageArchiveSha256'])

    def test_candidate_without_an_archive_argument_uses_its_pinned_archive(self):
        result = verify_image(self.image, self.backup_id, candidate_release=self.directory,
                              root=self.root, inspect=lambda image: self.inspected)
        self.assertEqual('CANDIDATE_UPGRADE', result['scope'])

    def test_mutated_archive_and_each_source_evidence_member_are_refused(self):
        for name in ('image.tar', 'source.tar.gz', 'source.bundle', 'verification.tar.gz', 'expected-static.json'):
            with self.subTest(name=name):
                path = self.directory / name; original = path.read_bytes()
                path.write_bytes(original + b'changed')
                with self.assertRaises(ValueError): self.verify(candidate=True)
                path.write_bytes(original)

    def test_different_loaded_tag_and_archive_path_are_refused(self):
        self.metadata['image'] = 'fixture:other'; self.write_metadata()
        with self.assertRaisesRegex(ValueError, 'Candidate image differs'): self.verify(candidate=True)
        self.metadata['image'] = self.image; self.write_metadata()
        with self.assertRaisesRegex(ValueError, 'Candidate archive differs'):
            verify_image(self.image, self.backup_id, self.root / 'other.tar', self.directory,
                         root=self.root, inspect=lambda image: self.inspected)

    def test_archive_layers_config_architecture_and_os_must_match_loaded_image(self):
        for field in ('config', 'rootfs', 'architecture', 'os'):
            with self.subTest(field=field):
                config = copy.deepcopy(self.config)
                config[field] = {'Env': []} if field == 'config' else {'diff_ids': []} if field == 'rootfs' else 'different'
                self.save(config); self.metadata['image_archive_sha256'] = self.sha(self.archive); self.write_metadata()
                with self.assertRaisesRegex(ValueError, 'Saved/loaded release content differs'): self.verify(candidate=True)

    def test_source_identity_is_required_and_unknown_release_status_is_refused(self):
        for key, value in [('source_commit', None), ('source_commit', 'bad'), ('status', 'UNVERIFIED'), ('image_id', self.backup_id)]:
            with self.subTest(key=key, value=value):
                original = self.metadata[key]; self.metadata[key] = value; self.write_metadata()
                with self.assertRaises(ValueError): self.verify(candidate=True)
                self.metadata[key] = original; self.write_metadata()

    def test_symlinked_release_or_source_cannot_supply_candidate_evidence(self):
        link = self.root / 'artifacts/releases/link'; link.symlink_to(self.directory, target_is_directory=True)
        with self.assertRaises(ValueError):
            verify_image(self.image, self.backup_id, candidate_release=link, root=self.root, inspect=lambda image: self.inspected)
        source = self.directory / 'source.bundle'; source.rename(self.directory / 'original.bundle'); source.symlink_to(self.directory / 'original.bundle')
        with self.assertRaises(ValueError): self.verify(candidate=True)

    def test_multiple_image_and_traversal_archive_entries_are_refused(self):
        self.save(entries=[{'Config': 'config.json'}, {'Config': 'config.json'}])
        with self.assertRaisesRegex(ValueError, 'one saved release'): archive_config(self.archive)
        self.save(entries=[{'Config': '../private'}])
        with self.assertRaisesRegex(ValueError, 'Invalid saved image member'): archive_config(self.archive)

    def test_exact_config_digest_accepts_docker_inspection_projection_defaults(self):
        self.inspected['Id'] = self.config_id; self.metadata['image_id'] = self.config_id; self.write_metadata()
        self.inspected['Config'].update(AttachStdout=False, Hostname='', Cmd=None, Labels=None)
        self.assertEqual('CANDIDATE_UPGRADE', self.verify(candidate=True)['scope'])

    def test_cross_backend_projection_accepts_only_known_empty_defaults(self):
        self.inspected['Config'].update(AttachStdout=False, Hostname='', Cmd=None)
        result = verify_image(self.image, self.config_id, self.archive, inspect=lambda image: self.inspected)
        self.assertEqual('EXACT_BACKUP_IMAGE', result['scope'])
        for key, value in [('AttachStdout', True), ('Hostname', 'different'), ('Cmd', ['different']), ('Unknown', None), ('AttachStdin', 0)]:
            with self.subTest(key=key):
                loaded = copy.deepcopy(self.inspected); loaded['Config'][key] = value
                with self.assertRaisesRegex(ValueError, 'Saved/loaded release content differs'):
                    verify_image(self.image, self.config_id, self.archive, inspect=lambda image: loaded)


if __name__ == '__main__': unittest.main()
