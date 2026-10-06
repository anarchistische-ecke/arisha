import hashlib
from datetime import datetime, timedelta, timezone
import io
import json
import os
import shutil
from pathlib import Path
import subprocess
import tarfile
import tempfile
import unittest
from unittest.mock import patch

import recovery_preflight as recovery
import restore_drill
import run_encrypted_restore


class RecoveryPreflightTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name).resolve()
        self.backup = self.root / 'backup';self.backup.mkdir()
        self.env = ('APP_HOSTNAME=synthetic.invalid\nPOSTGRES_PASSWORD=SYNTHETIC_ONLY\n'
                    'POSTGRES_RUNTIME_PASSWORD=' + 'a' * 64 + '\nPOSTGRES_MIGRATION_PASSWORD=' + 'b' * 64 + '\n')
        contents = {'postgres.dump': b'PGDMP SYNTHETIC NOT RESTORABLE',
                    'configuration/.env.production': self.env.encode(),
                    'configuration/compose.prod.yml': b'# SYNTHETIC NEVER STARTED',
                    'configuration/deploy/sql/postgres-roles.sql': b'-- SYNTHETIC NEVER EXECUTED',
                    'artifacts/example.bin': b'SYNTHETIC EXPORT'}
        for name, raw in contents.items():
            path = self.backup / name;path.parent.mkdir(parents=True, exist_ok=True);path.write_bytes(raw)
        self.seal()

    def seal(self):
        self.manifest = {'format': 1, 'image': 'sha256:' + 'c' * 64,
                         'files': {p.relative_to(self.backup).as_posix(): hashlib.sha256(p.read_bytes()).hexdigest()
                                   for p in self.backup.rglob('*') if p.is_file() and p.name != 'manifest.json'}}
        self.write_manifest()

    def write_manifest(self):
        (self.backup / 'manifest.json').write_text(json.dumps(self.manifest))

    def archive(self, additions=(), omitted=()):
        path = self.root / 'backup.tar.gz'
        with tarfile.open(path, 'w:gz') as archive:
            for member in sorted(self.backup.rglob('*')):
                name = 'backup/' + member.relative_to(self.backup).as_posix()
                if name not in omitted:
                    archive.add(member, arcname=name, recursive=False)
            for member, raw in additions:
                archive.addfile(member, io.BytesIO(raw) if member.isfile() else None)
        return path

    def destination(self):
        path = self.root / 'extracted';path.mkdir();return path

    def assert_refused_without_extraction(self, archive):
        destination = self.destination()
        with self.assertRaises((ValueError, FileNotFoundError)):
            recovery.extract_backup(archive, destination)
        self.assertEqual([], list(destination.iterdir()))

    def test_complete_contents_and_private_extraction(self):
        restored, report = recovery.extract_backup(self.archive(), self.destination())
        self.assertEqual('VERIFIED_CONTENTS', report['status'])
        self.assertEqual(5, report['verifiedFiles'])
        self.assertTrue(report['databaseCredentialsChecked'])
        self.assertEqual(0, report['certificateKeyPairsChecked'])
        self.assertEqual(0o700, restored.stat().st_mode & 0o777)
        self.assertEqual(0o600, (restored / 'configuration/.env.production').stat().st_mode & 0o777)
        self.assertNotIn('SYNTHETIC_ONLY', json.dumps(report))

    def test_changed_file_is_refused_before_extraction(self):
        (self.backup / 'artifacts/example.bin').write_bytes(b'changed')
        self.assert_refused_without_extraction(self.archive())

    def test_missing_and_unlisted_files_are_refused(self):
        with self.assertRaisesRegex(ValueError, 'members differ'):
            (self.backup / 'extra-secret.txt').write_text('SYNTHETIC ONLY')
            recovery.verify_backup(self.backup)
        (self.backup / 'extra-secret.txt').unlink()
        self.assert_refused_without_extraction(self.archive(omitted=('backup/artifacts/example.bin',)))

    def test_required_database_configuration_and_roles_cannot_be_omitted(self):
        for name in recovery.REQUIRED:
            with self.subTest(name=name):
                original = self.manifest['files'].pop(name);self.write_manifest()
                with self.assertRaisesRegex(ValueError, 'incomplete'): recovery.verify_backup(self.backup)
                self.manifest['files'][name] = original;self.write_manifest()

    def test_manifest_format_identity_digests_and_paths_are_validated(self):
        raw = json.dumps(self.manifest).encode()
        for key, value in [('format', True), ('format', 2), ('image', 'fixture:latest'), ('files', [])]:
            with self.subTest(key=key, value=value):
                altered = dict(self.manifest);altered[key] = value
                with self.assertRaises(ValueError): recovery.manifest_bytes(json.dumps(altered).encode())
        for name in ('../secret', '/secret', 'artifacts/./secret', 'artifacts//secret', 'secret\\other', ''):
            with self.subTest(name=name):
                altered = json.loads(raw);altered['files'][name] = 'a' * 64
                with self.assertRaises(ValueError): recovery.manifest_bytes(json.dumps(altered).encode())
        altered = json.loads(raw);altered['files']['postgres.dump'] = 'bad'
        with self.assertRaises(ValueError): recovery.manifest_bytes(json.dumps(altered).encode())
        with self.assertRaisesRegex(ValueError, 'Duplicate'):
            recovery.manifest_bytes(raw.replace(b'"format": 1', b'"format": 1, "format": 1'))

    def test_tar_links_traversal_extra_roots_and_duplicates_write_nothing(self):
        for name, kind in [('backup/link', tarfile.SYMTYPE), ('backup/link', tarfile.LNKTYPE),
                           ('backup/fifo', tarfile.FIFOTYPE), ('../secret', tarfile.REGTYPE),
                           ('unexpected', tarfile.DIRTYPE), ('backup/artifacts/example.bin', tarfile.REGTYPE),
                           ('backup/configuration/./extra', tarfile.REGTYPE)]:
            with self.subTest(name=name, kind=kind):
                member = tarfile.TarInfo(name);member.type = kind;member.linkname = '../secret'
                self.assert_refused_without_extraction(self.archive([(member, b'')]))
                (self.root / 'extracted').rmdir()

    def test_direct_directory_and_file_symlinks_are_refused(self):
        link = self.root / 'link';link.symlink_to(self.backup, target_is_directory=True)
        with self.assertRaisesRegex(ValueError, 'Unsafe'): recovery.verify_backup(link)
        (self.backup / 'linked').symlink_to(self.backup / 'postgres.dump')
        with self.assertRaisesRegex(ValueError, 'link'): recovery.verify_backup(self.backup)

    def test_archive_bounds_and_existing_output_are_refused(self):
        archive = self.archive()
        for constant, value in [('MAX_MEMBERS', 2), ('MAX_RECOVERY_BYTES', 1), ('MAX_METADATA_BYTES', 1)]:
            with self.subTest(constant=constant), patch.object(recovery, constant, value):
                self.assert_refused_without_extraction(archive)
            (self.root / 'extracted').rmdir()
        destination = self.destination();(destination / 'keep').write_text('retained')
        with self.assertRaisesRegex(ValueError, 'empty private'): recovery.extract_backup(archive, destination)
        self.assertEqual('retained', (destination / 'keep').read_text())

    def test_dump_and_environment_failures_do_not_disclose_secrets(self):
        cases = [self.env.replace('APP_HOSTNAME=synthetic.invalid', 'APP_HOSTNAME=bad/host'),
                 self.env + 'POSTGRES_PASSWORD=PRIVATE_SENTINEL\n',
                 self.env.replace('b' * 64, 'a' * 64),
                 self.env.replace('b' * 64, 'PRIVATE_SENTINEL'),
                 self.env.replace('POSTGRES_PASSWORD=SYNTHETIC_ONLY', 'POSTGRES_PASSWORD=')]
        for env in cases:
            with self.subTest(env=env):
                (self.backup / 'configuration/.env.production').write_text(env);self.seal()
                with self.assertRaises(ValueError) as raised: recovery.verify_backup(self.backup)
                self.assertNotIn('PRIVATE_SENTINEL', str(raised.exception))
        (self.backup / 'configuration/.env.production').write_text(self.env)
        (self.backup / 'postgres.dump').write_bytes(b'not PG custom format');self.seal()
        with self.assertRaisesRegex(ValueError, 'custom format'): recovery.verify_backup(self.backup)

    def test_missing_https_material_is_refused(self):
        with self.assertRaisesRegex(ValueError, 'CA material'): recovery.verify_backup(self.backup, True)

    def test_original_dump_timestamp_survives_extraction_for_backup_age(self):
        os.utime(self.backup / 'postgres.dump', (1_700_000_000, 1_700_000_000))
        restored, _ = recovery.extract_backup(self.archive(), self.destination())
        self.assertEqual(1_700_000_000, (restored / 'postgres.dump').stat().st_mtime)

    def create_certificates(self):
        # Fresh ephemeral keys/certificates contain no real server material.
        ca = self.backup / recovery.CA_ROOT;ca.mkdir(parents=True)
        (self.backup / 'configuration/deploy/Caddyfile').write_text('# SYNTHETIC NOT STARTED')
        def run(*args):
            subprocess.run(['openssl', *map(str, args)], check=True,
                           stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        run('req', '-x509', '-newkey', 'ec', '-pkeyopt', 'ec_paramgen_curve:P-256', '-nodes',
            '-days', '1', '-subj', '/CN=Synthetic Recovery Root', '-addext', 'basicConstraints=critical,CA:TRUE',
            '-keyout', ca / 'root.key', '-out', ca / 'root.crt')
        run('req', '-new', '-newkey', 'ec', '-pkeyopt', 'ec_paramgen_curve:P-256', '-nodes',
            '-subj', '/CN=Synthetic Recovery Intermediate', '-keyout', ca / 'intermediate.key',
            '-out', self.root / 'intermediate.csr')
        (self.root / 'extensions').write_text('basicConstraints=critical,CA:TRUE\nkeyUsage=critical,keyCertSign,cRLSign\n')
        run('x509', '-req', '-in', self.root / 'intermediate.csr', '-CA', ca / 'root.crt',
            '-CAkey', ca / 'root.key', '-set_serial', '2', '-days', '1', '-extfile', self.root / 'extensions',
            '-out', ca / 'intermediate.crt')
        self.seal();return ca

    def test_real_synthetic_ca_chain_and_key_pairs_pass(self):
        self.create_certificates()
        restored, report = recovery.extract_backup(self.archive(), self.destination(), require_https=True)
        self.assertEqual(2, report['certificateKeyPairsChecked'])
        self.assertFalse(report['intermediateRenewalRequired'])
        self.assertEqual(10, report['verifiedFiles'])
        self.assertTrue((restored / recovery.CA_ROOT / 'root.key').is_file())

    def test_valid_certificate_with_wrong_key_is_refused(self):
        ca = self.create_certificates()
        (ca / 'intermediate.key').write_bytes((ca / 'root.key').read_bytes());self.seal()
        with self.assertRaisesRegex(ValueError, 'pair differs'): recovery.verify_backup(self.backup, True)

    def historical_intermediate(self, future=False, root_expired=False):
        ca = self.create_certificates()
        work = self.root / 'historical';work.mkdir();(work / 'certs').mkdir()
        (work / 'index').write_text('');(work / 'serial').write_text('10\n')
        config = work / 'openssl.conf'
        config.write_text('[ca]\ndefault_ca=test\n[test]\ndatabase=' + str(work / 'index') + '\nserial=' +
                          str(work / 'serial') + '\nnew_certs_dir=' + str(work / 'certs') + '\nprivate_key=' +
                          str(ca / 'root.key') + '\ncertificate=' + str(ca / 'root.crt') +
                          '\ndefault_md=sha256\npolicy=policy\n[policy]\ncommonName=supplied\n[extensions]\n'
                          'basicConstraints=critical,CA:TRUE\nkeyUsage=critical,keyCertSign,cRLSign\n')
        def run(*args):
            subprocess.run(['openssl', *map(str, args)], check=True,
                           stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        now = datetime.now(timezone.utc)
        date = lambda days: (now + timedelta(days=days)).strftime('%Y%m%d%H%M%SZ')
        run('req', '-new', '-key', ca / 'root.key', '-subj', '/CN=Synthetic Recovery Root', '-out', work / 'root.csr')
        run('ca', '-selfsign', '-batch', '-config', config, '-in', work / 'root.csr',
            '-startdate', date(-10), '-enddate', date(-1 if root_expired else 30),
            '-extensions', 'extensions', '-notext', '-out', work / 'root.crt')
        shutil.copy2(work / 'root.crt', ca / 'root.crt')
        run('ca', '-batch', '-config', config, '-in', self.root / 'intermediate.csr',
            '-startdate', date(1 if future else -8), '-enddate', date(8 if future else -2 if root_expired else -1),
            '-extensions', 'extensions', '-notext', '-out', ca / 'intermediate.crt')
        self.seal()

    def test_expired_intermediate_with_valid_root_and_keys_requires_renewal(self):
        self.historical_intermediate()
        report = recovery.verify_backup(self.backup, True)
        self.assertEqual(2, report['certificateKeyPairsChecked'])
        self.assertTrue(report['intermediateRenewalRequired'])

    def test_future_intermediate_is_refused(self):
        self.historical_intermediate(future=True)
        with self.assertRaisesRegex(ValueError, 'intermediate validity'): recovery.verify_backup(self.backup, True)

    def test_actual_expired_root_is_refused(self):
        self.historical_intermediate(root_expired=True)
        with self.assertRaisesRegex(ValueError, 'validation failed'): recovery.verify_backup(self.backup, True)

    def test_untrusted_certificate_is_refused(self):
        ca = self.create_certificates()
        subprocess.run(['openssl', 'req', '-x509', '-key', str(ca / 'intermediate.key'),
                        '-subj', '/CN=Synthetic Untrusted Issuer', '-days', '1',
                        '-out', str(ca / 'intermediate.crt')], check=True,
                       stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        self.seal()
        with self.assertRaisesRegex(ValueError, 'validation failed'): recovery.verify_backup(self.backup, True)

    def test_expired_certificate_check_refuses_before_private_key_inspection(self):
        self.create_certificates()
        with patch.object(recovery.subprocess, 'run', return_value=subprocess.CompletedProcess(
                [], 1, stdout=b'Certificate will expire', stderr=b'')) as run:
            with self.assertRaisesRegex(ValueError, 'validation failed'): recovery.verify_backup(self.backup, True)
        self.assertEqual(1, run.call_count)
        self.assertIn('-checkend', run.call_args.args[0])

    def test_open_ssl_failure_diagnostics_are_private(self):
        with patch.object(recovery.subprocess, 'run', return_value=subprocess.CompletedProcess(
                [], 1, stdout=b'', stderr=b'PRIVATE_SENTINEL')):
            with self.assertRaises(ValueError) as raised: recovery.openssl('x509')
        self.assertNotIn('PRIVATE_SENTINEL', str(raised.exception))

    def test_macos_restore_entrypoints_refuse_before_reading_real_material(self):
        for module, arguments in [(restore_drill, ['restore_drill.py', '/missing-real-backup']),
                                  (run_encrypted_restore, ['run_encrypted_restore.py', '--age', '/missing-age',
                                    '--identity-file', '/missing-identity', '--app-image', 'fixture:never-run'])]:
            with self.subTest(module=module.__name__), patch.object(module.sys, 'platform', 'darwin'), \
                    patch.object(module.sys, 'argv', arguments), patch.object(module, 'install_termination_handler'), \
                    patch.object(module.subprocess, 'run') as docker:
                with self.assertRaisesRegex(ValueError, 'remain on Linux'): module.main()
                docker.assert_not_called()

    def test_corrupt_backup_is_refused_before_any_docker_lookup(self):
        (self.backup / 'postgres.dump').write_bytes(b'changed')
        with patch.object(restore_drill.sys, 'platform', 'linux'), \
                patch.object(restore_drill.sys, 'argv', ['restore_drill.py', str(self.backup), '--app-image', 'fixture:never-run']), \
                patch.object(restore_drill, 'install_termination_handler'), \
                patch.object(restore_drill, 'verify_image') as image, patch.object(restore_drill.subprocess, 'run') as docker:
            with self.assertRaisesRegex(ValueError, 'checksum mismatch'): restore_drill.main()
            image.assert_not_called();docker.assert_not_called()

    def encrypted_inputs(self):
        directory = self.root / 'backups/encrypted';directory.mkdir(parents=True)
        archive = directory / 'synthetic.tar.gz.age';archive.write_bytes(b'SYNTHETIC CIPHERTEXT STUB')
        (directory / 'latest.json').write_text(json.dumps({'status': 'VERIFIED_LOCAL', 'archive': archive.name}))
        (directory / (archive.name + '.sha256')).write_text(recovery.file_sha256(archive) + '  ' + archive.name)
        return ['run_encrypted_restore.py', '--age', '/synthetic-age', '--identity-file', '/synthetic-identity',
                '--app-image', 'fixture:never-started']

    def test_failed_encrypted_preflight_erases_plaintext_without_starting_restore(self):
        arguments = self.encrypted_inputs()
        (self.backup / 'artifacts/example.bin').write_bytes(b'changed')
        archive = self.archive()
        def decrypt(command, **kwargs):
            self.assertIn('--decrypt', command)
            shutil.copy2(archive, command[command.index('--output') + 1])
        with patch.object(run_encrypted_restore, 'ROOT', self.root), \
                patch.object(run_encrypted_restore.sys, 'platform', 'linux'), \
                patch.object(run_encrypted_restore.sys, 'argv', arguments), \
                patch.object(run_encrypted_restore, 'install_termination_handler'), \
                patch.object(run_encrypted_restore, 'run_owned', side_effect=decrypt) as run:
            with self.assertRaisesRegex(ValueError, 'checksum mismatch'): run_encrypted_restore.main()
        self.assertEqual(1, run.call_count)
        self.assertEqual([], list((self.root / 'backups').glob('restore-exercise-*')))
        self.assertFalse((self.root / 'backups/encrypted/restore-verification.json').exists())

    def test_encrypted_wrapper_retains_preflight_and_original_backup_age(self):
        arguments = self.encrypted_inputs()
        original_time = 1_700_000_000
        os.utime(self.backup / 'postgres.dump', (original_time, original_time))
        archive = self.archive()
        def run(command, **kwargs):
            if '--decrypt' in command:
                shutil.copy2(archive, command[command.index('--output') + 1])
                return
            self.assertTrue(command[1].endswith('/tools/operations/restore_drill.py'))
            restored = Path(command[2])
            report = dict(result='PASS', application='SYNTHETIC COMMAND STUB', trusted_https_workflow=None,
                          verified_artifacts=1, restore_elapsed_seconds=0,
                          backup_age_at_exercise_start_seconds=0, resources_removed=True)
            (restored / 'restore-verification.json').write_text(json.dumps(report))
        with patch.object(run_encrypted_restore, 'ROOT', self.root), \
                patch.object(run_encrypted_restore.sys, 'platform', 'linux'), \
                patch.object(run_encrypted_restore.sys, 'argv', arguments), \
                patch.object(run_encrypted_restore, 'install_termination_handler'), \
                patch.object(run_encrypted_restore, 'run_owned', side_effect=run), patch('builtins.print'):
            run_encrypted_restore.main()
        report = json.loads((self.root / 'backups/encrypted/restore-verification.json').read_text())
        self.assertEqual('VERIFIED_CONTENTS', report['recovery_preflight']['status'])
        self.assertGreater(report['backup_age_at_exercise_start_seconds'], 60 * 60 * 24 * 365)
        self.assertEqual([], list((self.root / 'backups').glob('restore-exercise-*')))


if __name__ == '__main__':
    unittest.main()
