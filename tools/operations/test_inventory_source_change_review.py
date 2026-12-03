#!/usr/bin/env python3
"""Tests for inventory protected source review packet preparation."""
from datetime import datetime, timezone
import hashlib
import json
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest import mock

from inventory_image_upgrade import ANCHORS, PREFIX
from inventory_source_change_review import DECISION_VERSION, prepare, verify, verify_owner_decision


ANCHOR = sorted(ANCHORS)[0]
EXTRA_ADDED = PREFIX + 'inventory/InventoryProductionExtra.java'
EXTRA_REMOVED = PREFIX + 'inventory/InventoryProductionRemoved.java'
FRONTEND = 'frontend/src/App.js'
BACKUP_NAME = '20260101T000000.000001Z.tar.gz.age'


def _sha(data):
    return hashlib.sha256(data).hexdigest()


def _write(path, data=b'synthetic'):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(data)
    return _sha(data)


class InventorySourceChangeReviewTest(unittest.TestCase):
    def setUp(self):
        self._tmp = TemporaryDirectory()
        self.root = Path(self._tmp.name).resolve()
        self.releases = self.root / 'artifacts/releases'
        self.releases.mkdir(parents=True)
        self.candidate = self._subject('candidate', added=True)
        self.fallback = self._subject('fallback', added=False)
        self.report = self.releases / 'evidence/report.json'
        self.report.parent.mkdir(parents=True)
        self.report.write_text('{"evidence": true}\n')
        self.report_hash = _sha(self.report.read_bytes())

    def tearDown(self):
        self._tmp.cleanup()

    def _subject(self, name, *, added):
        directory = f'artifacts/releases/{name}'
        base = self.root / directory
        base.mkdir(parents=True)
        files = {}
        for anchor in ANCHORS:
            files[anchor] = _write(base / 'src' / anchor, b'content:' + anchor.encode())
        if added:
            files[ANCHOR] = _write(base / 'src' / ANCHOR, b'changed')
            files[EXTRA_ADDED] = _write(base / 'src' / EXTRA_ADDED, b'added')
        else:
            files[EXTRA_REMOVED] = _write(base / 'src' / EXTRA_REMOVED, b'removed')
        files[FRONTEND] = _write(base / 'src' / FRONTEND, name.encode())
        subject_files = {}
        for artifact in ('release.json', 'source-manifest.json', 'source.tar.gz'):
            subject_files[artifact] = _write(base / artifact, (name + artifact).encode())
        return {
            'directory': directory,
            'files': subject_files,
            'imageId': 'sha256:' + ('a' if added else 'b') * 64,
            'architecture': 'amd64',
            'source': files,
        }

    def _preflight_release(self, root, name, *, candidate=False):
        self.assertEqual(root, self.root)
        self.assertEqual(candidate, name == 'candidate')
        subject = self.candidate if candidate else self.fallback
        return {key: value for key, value in subject.items() if key != 'source'}

    def _preflight_source(self, directory, *, legacy):
        subject = self.fallback if legacy else self.candidate
        self.assertEqual(directory, self.root / subject['directory'])
        return {}, {}, subject['source']

    def _recovery_point(self, root, name):
        self.assertEqual(root, self.root)
        self.assertEqual(name, BACKUP_NAME)
        return {'archive': name, 'sha256': 'c' * 64}

    def _restored_evidence(self, root, report, point, initial, *, upgrade, now):
        self.assertEqual(root, self.root)
        self.assertEqual(report, self.report)
        self.assertEqual(point, {'archive': BACKUP_NAME, 'sha256': 'c' * 64})
        self.assertEqual(initial['releases']['candidate']['imageId'], self.candidate['imageId'])
        self.assertEqual(initial['releases']['fallback']['imageId'], self.fallback['imageId'])
        self.assertTrue(upgrade)
        return {
            'path': str(report.relative_to(root)),
            'sha256': self.report_hash,
            'schemaBefore': {'schema': 'before'},
            'schemaAfter': {'schema': 'after'},
            'webCaRootSha256': 'd' * 64,
            'finishedAtUtc': '2024-01-01T00:00:00Z',
        }

    def _prepare(self, *, output=None, proof=None):
        output = output if output is not None else self.releases / 'review'
        with mock.patch('inventory_source_change_review.preflight.release', side_effect=self._preflight_release), \
             mock.patch('inventory_source_change_review.preflight.source', side_effect=self._preflight_source), \
             mock.patch('inventory_source_change_review.recovery_point', side_effect=self._recovery_point), \
             mock.patch('inventory_source_change_review.restored_evidence', side_effect=proof or self._restored_evidence):
            return prepare(self.root, 'candidate', 'fallback', self.report, BACKUP_NAME, output)

    def _verify(self, *, packet_path=None, candidate='candidate', fallback='fallback',
                now=lambda: datetime.now(timezone.utc), proof=None):
        packet_path = packet_path or (self.releases / 'review/packet.json')
        with mock.patch('inventory_source_change_review.preflight.release', side_effect=self._preflight_release), \
             mock.patch('inventory_source_change_review.preflight.source', side_effect=self._preflight_source), \
             mock.patch('inventory_source_change_review.recovery_point', side_effect=self._recovery_point), \
             mock.patch('inventory_source_change_review.restored_evidence', side_effect=proof or self._restored_evidence):
            return verify(self.root, candidate, fallback, packet_path, now=now)

    def _issue_owner_decision(self, **changes):
        base = self.releases / 'review'
        packet_path = base / 'packet.json'
        native_path = base / 'native-compatibility.json'
        native_path.write_text(json.dumps({'completedAtUtc': '2024-01-02T00:00:00Z'}))
        decision_path = base / 'decision.json'
        decision = {
            'version': DECISION_VERSION,
            'decision': 'APPROVE_PROTECTED_SOURCE_CHANGES',
            'packetSha256': _sha(packet_path.read_bytes()),
            'nativeCompatibilitySha256': _sha(native_path.read_bytes()),
            'reviewer': 'Synthetic reviewer',
            'reason': 'Reviewed synthetic protected source changes',
            'decidedAtUtc': '2024-01-03T00:00:00Z',
        }
        decision_path.write_text(json.dumps(decision | changes))
        return packet_path, decision_path, native_path

    def _run_owner_decision(self, paths):
        with mock.patch('inventory_source_change_review.preflight.release', side_effect=self._preflight_release), \
             mock.patch('inventory_source_change_review.preflight.source', side_effect=self._preflight_source), \
             mock.patch('inventory_source_change_review.recovery_point',
                        side_effect=AssertionError('Historical decision must survive backup rotation')), \
             mock.patch('inventory_source_change_review.restored_evidence', side_effect=self._restored_evidence):
            return verify_owner_decision(self.root, 'candidate', 'fallback', *paths,
                                         now=lambda: datetime(2024, 1, 4, tzinfo=timezone.utc))

    def test_owner_decision_replays_bound_evidence_without_the_rotated_backup(self):
        self._prepare()
        packet, decision, native = paths = self._issue_owner_decision()
        self.assertEqual(self._run_owner_decision(paths), {
            'packetSha256': _sha(packet.read_bytes()),
            'decisionSha256': _sha(decision.read_bytes()),
            'nativeCompatibilitySha256': _sha(native.read_bytes()),
            'changedProtectedFiles': 3,
        })

    def test_owner_decision_rejects_nonapproval_unbound_input_and_invalid_timing(self):
        self._prepare()
        for change in (
                {'decision': 'DEFER'}, {'packetSha256': '0' * 64}, {'nativeCompatibilitySha256': '0' * 64},
                {'reviewer': ' '}, {'reason': 'line\nfeed'}, {'decidedAtUtc': '2024-01-02T00:00:00'},
                {'decidedAtUtc': '2024-01-01T12:00:00Z'}, {'decidedAtUtc': '2024-01-05T00:00:00Z'}):
            with self.subTest(change=change), self.assertRaises((ValueError, TypeError)):
                self._run_owner_decision(self._issue_owner_decision(**change))

    def test_owner_decision_rejects_edits_to_bound_packet_or_proof(self):
        self._prepare()
        paths = self._issue_owner_decision()
        for path in (paths[0], paths[2]):
            with self.subTest(file=path.name):
                original = path.read_bytes()
                path.write_bytes(original + b' ')
                with self.assertRaises(ValueError):
                    self._run_owner_decision(paths)
                path.write_bytes(original)

    def test_success_writes_packet(self):
        result = self._prepare()
        output = self.releases / 'review'
        packet_path = output / 'packet.json'
        self.assertTrue(packet_path.exists())
        packet = json.loads(packet_path.read_text())
        changed = [change['path'] for change in packet['protectedChanges']]
        expected = sorted([ANCHOR, EXTRA_ADDED, EXTRA_REMOVED])
        self.assertEqual(changed, expected)
        self.assertNotIn(FRONTEND, changed)
        self.assertIn({'path': ANCHOR, 'beforeSha256': self.fallback['source'][ANCHOR],
                       'afterSha256': self.candidate['source'][ANCHOR]}, packet['protectedChanges'])
        self.assertEqual(output.stat().st_mode & 0o777, 0o700)
        self.assertEqual(packet_path.stat().st_mode & 0o777, 0o600)
        self.assertEqual(packet['isolatedCompatibility']['evidenceSha256'], self.report_hash)
        added = next(c for c in packet['protectedChanges'] if c['path'] == EXTRA_ADDED)
        self.assertIsNone(added['beforeSha256'])
        self.assertIsNotNone(added['afterSha256'])
        removed = next(c for c in packet['protectedChanges'] if c['path'] == EXTRA_REMOVED)
        self.assertIsNotNone(removed['beforeSha256'])
        self.assertIsNone(removed['afterSha256'])
        self.assertEqual(packet['status'], 'OWNER_REVIEW_REQUIRED')
        self.assertFalse(packet['nativeActivationAllowed'])
        self.assertFalse(packet['productionModified'])
        self.assertEqual(packet['isolatedCompatibility']['scope'], 'ISOLATED_UPGRADED_DATABASE')
        self.assertEqual(result['status'], 'OWNER_REVIEW_REQUIRED')
        self.assertEqual(result['changedProtectedFiles'], len(expected))
        self.assertEqual(result['packetSha256'], _sha(packet_path.read_bytes()))

    def test_unchanged_leaves_no_output(self):
        self.fallback['source'] = {k: v for k, v in self.candidate['source'].items()}
        self.fallback['source'].pop(EXTRA_REMOVED, None)
        with self.assertRaises(ValueError):
            self._prepare()
        self.assertFalse((self.releases / 'review').exists())

    def test_same_image_leaves_no_output(self):
        self.fallback['imageId'] = self.candidate['imageId']
        with self.assertRaises(ValueError):
            self._prepare()
        self.assertFalse((self.releases / 'review').exists())

    def test_changed_source_archive_leaves_no_output(self):
        archive = self.root / self.candidate['directory'] / 'source.tar.gz'
        archive.write_bytes(b'mutated')
        with self.assertRaises(ValueError):
            self._prepare()
        self.assertFalse((self.releases / 'review').exists())

    def test_verified_file_mismatch_leaves_no_output(self):
        self.candidate['files']['release.json'] = '0' * 64
        with self.assertRaises(ValueError):
            self._prepare()
        self.assertFalse((self.releases / 'review').exists())

    def test_forged_report_leaves_no_output(self):
        def forged(*args, **kwargs):
            proof = self._restored_evidence(*args, **kwargs)
            proof['sha256'] = '0' * 64
            return proof
        with self.assertRaisesRegex(ValueError, 'Compatibility evidence changed'):
            self._prepare(proof=forged)
        self.assertFalse((self.releases / 'review').exists())

    def test_report_changed_during_verification_leaves_no_output(self):
        def changed(*args, **kwargs):
            proof = self._restored_evidence(*args, **kwargs)
            self.report.write_text('{"substituted": true}\n')
            return proof

        with self.assertRaisesRegex(ValueError, 'Compatibility evidence changed'):
            self._prepare(proof=changed)
        self.assertFalse((self.releases / 'review').exists())

    def test_existing_destination_leaves_no_output(self):
        target = self.releases / 'review'
        target.mkdir()
        with self.assertRaises(ValueError):
            self._prepare(output=target)
        self.assertFalse((target / 'packet.json').exists())

    def test_escaping_destination_leaves_no_output(self):
        with self.assertRaises(ValueError):
            self._prepare(output=self.root / 'outside/review')
        self.assertFalse((self.root / 'outside').exists())

    def test_verify_replays_and_preserves_packet(self):
        self._prepare()
        packet_path = self.releases / 'review/packet.json'
        original = packet_path.read_bytes()
        result = self._verify()
        self.assertEqual(result['status'], 'OWNER_REVIEW_PACKET_VERIFIED')
        self.assertEqual(result['packetSha256'], _sha(original))
        self.assertEqual(result['changedProtectedFiles'], 3)
        self.assertEqual(packet_path.read_bytes(), original)

    def test_verify_uses_recorded_completion_with_newer_clock(self):
        self._prepare()
        proof = mock.Mock(side_effect=self._restored_evidence)
        result = self._verify(now=lambda: datetime(2099, 1, 1, tzinfo=timezone.utc), proof=proof)
        self.assertEqual(result['status'], 'OWNER_REVIEW_PACKET_VERIFIED')
        self.assertEqual(proof.call_args.kwargs['now'], datetime(2024, 1, 1, tzinfo=timezone.utc))

    def test_verify_rejects_edited_contents(self):
        self._prepare()
        packet_path = self.releases / 'review/packet.json'
        packet = json.loads(packet_path.read_text())
        packet['protectedChanges'][0]['afterSha256'] = '0' * 64
        packet_path.write_text(json.dumps(packet, indent=2) + '\n')
        with self.assertRaises(ValueError):
            self._verify()

    def test_verify_rejects_substituted_candidate(self):
        self._prepare()
        self.candidate['imageId'] = 'sha256:' + 'e' * 64
        with self.assertRaises(ValueError):
            self._verify()

    def test_verify_rejects_changed_report(self):
        self._prepare()
        self.report.write_text('{"substituted": true}\n')
        with self.assertRaises(ValueError):
            self._verify()


if __name__ == '__main__':
    unittest.main()
