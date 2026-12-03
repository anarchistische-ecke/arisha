import copy
from datetime import datetime, timezone
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

from inventory_handoff_review import (POLICY, VERSION, ROOT, canonical, capture, digest,
    local_file, packet, prepare, public, read, revalidate, sha, template, validate_decision)


class NativeHandoffReviewTest(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory()
        self.addCleanup(self.temporary.cleanup)
        self.root = Path(self.temporary.name)
        self.current = 'artifacts/discovery/z-current'
        self.previous = 'artifacts/discovery/a-previous'
        self.release = 'artifacts/releases/current'
        self.fingerprint = 'a' * 64
        self.image = 'sha256:' + 'b' * 64
        self.private = 'PRIVATE source address credential reviewer'
        for directory, started in [(self.current, '2026-01-02T00:00:00Z'), (self.previous, '2026-01-01T00:00:00Z')]:
            folder = self.root / directory
            folder.mkdir(parents=True)
            snapshot = {'captureStartedAt': started, 'captureCompletedAt': started, 'schemaFingerprint': self.fingerprint,
                'addresses': [{'id': 1, 'name': self.private, 'parentId': None}],
                'nodes': [{'id': 1, 'name': self.private, 'addressId': 1, 'hidden': True},
                          {'id': 2, 'name': self.private, 'addressId': 1, 'hidden': False}],
                'devices': [{'id': 1, 'serial': self.private}, {'id': 2, 'serial': self.private}],
                'attachments': [{'id': 1, 'nodeId': 1, 'deviceId': 1}, {'id': 2, 'nodeId': 2, 'deviceId': 1}],
                'schemes': [{'id': 1, 'excluded': True}]}
            self.write(folder / 'snapshot.json', snapshot)
            field = {'nullCount': 1, 'matchedLocalDateTimeCount': 1, 'mismatchCount': 0, 'nonMidnightCount': 1}
            evidence = {'capabilityApproved': False, 'mappingReviewed': False, 'published': False,
                'projectionStatus': 'MATCHED', 'projectionFingerprint': self.fingerprint, 'snapshotIsolationState': 1,
                'projections': [{'index': i, 'status': 'COLLECTED', 'expectedTypesMatched': True, 'query': self.private} for i in range(5)],
                'capture': {'status': 'VALIDATED_READ_ONLY', 'consistentSnapshot': True,
                    'snapshotSha256': sha(folder / 'snapshot.json'), 'startedAtUtc': started, 'completedAtUtc': started,
                    'counts': {group: len(snapshot[group]) for group in ('addresses', 'nodes', 'devices', 'attachments', 'schemes')}},
                'dateConversions': {table: {'rows': 2, 'fields': {name: copy.deepcopy(field) for name in fields}}
                    for table, fields in [('Equip', ['TimeLastChecking', 'TimeNextChecking']), ('MeasureScheme', ['TimeStart', 'TimeEnd'])]}}
            self.write(folder / 'evidence.json', evidence)
            self.write(folder / 'public-summary.json', {'mode': 'capture', 'capabilityApproved': False,
                'mappingReviewed': False, 'published': False, 'imageId': self.image,
                'evidenceSha256': sha(folder / 'evidence.json'), 'projectionFingerprint': self.fingerprint})
        folder = self.root / self.release
        folder.mkdir(parents=True)
        (folder / 'image.tar').write_bytes(b'private saved image fixture')
        self.write(folder / 'release.json', {'status': 'DEPLOYED_VERIFIED', 'image_id': self.image,
            'image_archive_sha256': sha(folder / 'image.tar'), 'password': self.private})

    def write(self, path, value):
        path.write_bytes(canonical(value) + b'\n')

    def make(self):
        return packet(self.root, self.current, self.previous, self.release, self.fingerprint)

    def edit(self, name, transform, directory=None):
        folder = self.root / (directory or self.current)
        path = folder / name
        value = read(path)
        transform(value)
        self.write(path, value)
        # Rebind fixture hashes to distinguish content validation from hash checks.
        if name == 'snapshot.json':
            self.edit('evidence.json', lambda v: v['capture'].update(snapshotSha256=sha(path)), directory)
        elif name == 'evidence.json':
            self.edit('public-summary.json', lambda v: v.update(evidenceSha256=sha(path)), directory)

    def decision(self, value):
        decision = template(value, digest(value))
        decision.update(decision='APPROVE_SCOPE_AND_DATE_PROJECTION', reviewer=self.private,
            reason='Reviewed complete topology and local dates', decidedAtUtc='2026-01-03T00:00:00Z')
        return decision

    def test_review_packet_and_public_output_only_include_aggregate_facts_and_hashes(self):
        value = self.make()
        report = public(value, digest(value))
        self.assertNotIn(self.private, json.dumps(value))
        self.assertNotIn(self.private, json.dumps(report))
        self.assertEqual(value['current']['scope'], {'unattachedDevices': 1, 'multipleAttachmentDevices': 1,
            'hiddenNodes': 1, 'excludedSchemes': 1})
        self.assertEqual(value['imageRecoveryScope'], 'PILOT_ONLY_FULL_COMPATIBILITY_UNPROVEN')
        self.assertFalse(value['runtimeActivationAllowed'])
        self.assertEqual(value['changes']['devices'], {'added': 0, 'noLongerObserved': 0, 'changed': 0})

    def test_changes_are_by_external_identity_ignore_capture_time_and_preserve_unknown_deletion(self):
        self.edit('snapshot.json', lambda v: v['devices'].append({'id': 3, 'serial': self.private}))
        self.edit('evidence.json', lambda v: v['capture']['counts'].update(devices=3))
        self.edit('snapshot.json', lambda v: v['devices'][0].update(serial='changed private value'))
        self.edit('snapshot.json', lambda v: v['schemes'].clear())
        self.edit('evidence.json', lambda v: v['capture']['counts'].update(schemes=0))
        value = self.make()
        self.assertEqual(value['changes']['devices'], {'added': 1, 'noLongerObserved': 0, 'changed': 1})
        self.assertEqual(value['changes']['schemes']['noLongerObserved'], 1)
        self.assertNotIn('changed private value', json.dumps(value))

    def test_date_counts_refuse_mismatch_incomplete_or_boolean_data(self):
        for field, number in [('mismatchCount', 1), ('nullCount', 0), ('nonMidnightCount', 2), ('nullCount', True)]:
            with self.subTest(field=field, number=number):
                original = read(self.root / self.current / 'evidence.json')
                self.edit('evidence.json', lambda v: v['dateConversions']['Equip']['fields']['TimeLastChecking'].update({field: number}))
                with self.assertRaises(ValueError): self.make()
                self.write(self.root / self.current / 'evidence.json', original)
                self.edit('public-summary.json', lambda v: v.update(evidenceSha256=sha(self.root / self.current / 'evidence.json')))

    def test_native_capture_must_be_consistent_complete_and_unapproved(self):
        original = read(self.root / self.current / 'evidence.json')
        changes = [lambda v: v.update(published=True), lambda v: v.update(mappingReviewed=True),
            lambda v: v.update(snapshotIsolationState=0), lambda v: v['capture'].update(consistentSnapshot=False),
            lambda v: v['capture'].update(status='UNAVAILABLE'), lambda v: v['capture']['counts'].update(devices=True),
            lambda v: v['projections'].pop(), lambda v: v['projections'][0].update(expectedTypesMatched=False),
            lambda v: v.update(dateConversionFailure={'error': self.private})]
        for change in changes:
            self.write(self.root / self.current / 'evidence.json', original)
            self.edit('evidence.json', change)
            with self.assertRaises(ValueError): self.make()

    def test_snapshot_hash_projection_and_duplicate_identity_changes_fail_closed(self):
        value = self.make()
        self.edit('snapshot.json', lambda v: v['devices'].append(v['devices'][0]))
        self.edit('evidence.json', lambda v: v['capture']['counts'].update(devices=3))
        with self.assertRaises(ValueError): self.make()
        with self.assertRaises(ValueError): revalidate(self.root, value)
        with self.assertRaises(ValueError): capture(self.root, self.previous, 'c' * 64)

    def test_source_capture_times_need_offsets_chronology_and_no_future_values(self):
        original = read(self.root / self.current / 'snapshot.json')
        for value in ['2026-01-02T00:00:00', '2999-01-02T00:00:00Z', '2025-01-02T00:00:00Z']:
            self.write(self.root / self.current / 'snapshot.json', original)
            self.edit('snapshot.json', lambda v: v.update(captureStartedAt=value))
            self.edit('evidence.json', lambda v: v['capture'].update(startedAtUtc=value))
            with self.assertRaises(ValueError): self.make()

    def test_saved_image_archive_and_native_probe_must_match_verified_release(self):
        path = self.root / self.release / 'release.json'
        original = read(path)
        for update in [{'image_id': 'sha256:' + 'c'*64}, {'status': 'RESTORE_FAILED'}, {'image_archive_sha256': 'c'*64}]:
            self.write(path, {**original, **update})
            with self.assertRaises(ValueError): self.make()
        self.write(path, original)
        (self.root / self.release / 'image.tar').write_bytes(b'changed image')
        with self.assertRaises(ValueError): self.make()

    def write_deployment_receipt(self):
        release_path = self.root / self.release / 'release.json'
        value = read(release_path)
        value.update(status='BUILT_VERIFIED_NOT_DEPLOYED', source_commit='d' * 40)
        self.write(release_path, value)
        execution = {
            'version': 'release-apply-v1',
            'project': 'vzljot-operations',
            'status': 'DEPLOYED_VERIFIED',
            'stage': 'COMPLETE',
            'productionModified': True,
            'migrationContractVerified': True,
            'finalImageId': self.image,
            'candidate': {
                'directory': self.release,
                'sourceCommit': 'd' * 40,
                'imageId': self.image,
                'files': {
                    'release.json': sha(release_path),
                    'image.tar': sha(self.root / self.release / 'image.tar')}},
            'runtime': {'app': {'imageId': self.image}}}
        self.write(self.root / 'artifacts/releases/execution.json', execution)
        return 'artifacts/releases/execution.json'

    def test_built_release_requires_deployment_receipt_and_verifies_hashes(self):
        receipt = self.write_deployment_receipt()
        with self.assertRaises(ValueError):
            self.make()
        value = packet(self.root, self.current, self.previous, self.release, self.fingerprint,
                       deployment_receipt=receipt)
        self.assertEqual(value['sources']['deploymentReceipt'], receipt)
        self.assertEqual(value['inputHashes'][receipt], sha(self.root / receipt))
        revalidate(self.root, value)
        self.assertFalse(value['runtimeActivationAllowed'])

    def test_receipt_digest_change_is_rejected(self):
        receipt = self.write_deployment_receipt()
        value = packet(self.root, self.current, self.previous, self.release, self.fingerprint,
                       deployment_receipt=receipt)
        receipt_path = self.root / receipt
        self.write(receipt_path, {**read(receipt_path), 'unrelatedMetadata': 'changed'})
        rebuilt = packet(self.root, self.current, self.previous, self.release, self.fingerprint,
                         deployment_receipt=receipt)
        self.assertNotEqual(value['inputHashes'][receipt], rebuilt['inputHashes'][receipt])
        with self.assertRaises(ValueError):
            revalidate(self.root, value)

    def test_rebuild_rejects_partial_deployment_and_mismatched_release_bindings(self):
        receipt = self.write_deployment_receipt()
        receipt_path = self.root / receipt
        original = read(receipt_path)
        for label, change in (
                ('status', lambda v: v.update(status='DEPLOYED')),
                ('stage', lambda v: v.update(stage='PARTIAL')),
                ('migration', lambda v: v.update(migrationContractVerified=1)),
                ('source', lambda v: v['candidate'].update(sourceCommit='c' * 40)),
                ('directory', lambda v: v['candidate'].update(directory=self.previous)),
                ('runtime', lambda v: v['runtime']['app'].update(imageId='sha256:' + 'c' * 64)),
                ('manifest', lambda v: v['candidate']['files'].update({'release.json': 'c' * 64})),
                ('archive', lambda v: v['candidate']['files'].update({'image.tar': 'c' * 64}))):
            with self.subTest(field=label):
                value = copy.deepcopy(original)
                change(value)
                self.write(receipt_path, value)
                with self.assertRaises(ValueError):
                    packet(self.root, self.current, self.previous, self.release, self.fingerprint,
                           deployment_receipt=receipt)

    def test_revalidation_recomputes_policy_facts_gates_and_rejects_any_input_drift(self):
        original = self.make()
        # Canonically sorted serialization must preserve current/previous ordering.
        revalidate(self.root, json.loads(canonical(original)))
        for change in [lambda v: v['current']['counts'].update(devices=999),
                       lambda v: v['policy'].update(scope='ONLY_VISIBLE'), lambda v: v['openGates'].clear(),
                       lambda v: v.update(runtimeActivationAllowed=True), lambda v: v.update(policySha256='c'*64)]:
            value = copy.deepcopy(original); change(value)
            with self.assertRaises(ValueError): revalidate(self.root, value)
        self.edit('snapshot.json', lambda v: v['devices'][0].update(serial='new private value'))
        with self.assertRaises(ValueError): revalidate(self.root, original)

    def test_approval_record_validates_structure_but_never_authenticates_or_activates(self):
        value = self.make()
        result = validate_decision(self.root, value, digest(value), self.decision(value))
        self.assertEqual(result['decision'], 'APPROVE_SCOPE_AND_DATE_PROJECTION')
        self.assertNotIn(self.private, json.dumps(result))
        self.assertFalse(result['reviewerAuthenticated'])
        self.assertFalse(result['capabilityApproved'])
        self.assertFalse(result['runtimeActivationAllowed'])
        self.assertIn('FULL_IMAGE_ROLLBACK_EVIDENCE', result['openGates'])

    def test_decisions_require_bound_hashes_explicit_action_actor_reason_and_offset_time(self):
        value = self.make()
        for update in [{'packetSha256': 'c'*64}, {'policySha256': 'c'*64}, {'decision': 'ACTIVATE'},
                       {'reviewer': ''}, {'reason': ''}, {'reason': 'unsafe\nmessage'},
                       {'decidedAtUtc': '2026-01-03'}, {'decidedAtUtc': '2999-01-03T00:00:00Z'},
                       {'capabilityApproved': True}]:
            decision = {**self.decision(value), **update}
            with self.assertRaises(ValueError): validate_decision(self.root, value, digest(value), decision)
        decision = self.decision(value); decision['decision'] = 'DEFER'
        self.assertEqual(validate_decision(self.root, value, digest(value), decision)['decision'], 'DEFER')

    def test_prepare_is_private_immutable_and_never_writes_inputs(self):
        before = {str(path): sha(path) for path in (self.root / 'artifacts').rglob('*') if path.is_file()}
        output = self.root / 'artifacts/discovery/review'
        report = prepare(self.root, self.current, self.previous, self.release, self.fingerprint, output)
        self.assertEqual(output.stat().st_mode & 0o777, 0o700)
        for name in ['packet.json', 'decision-template.json']:
            self.assertEqual((output/name).stat().st_mode & 0o777, 0o600)
        self.assertEqual(report['packetSha256'], sha(output/'packet.json'))
        self.assertEqual(read(output/'decision-template.json')['decision'], 'DEFER')
        self.assertTrue(all(sha(Path(path)) == value for path, value in before.items()))
        with self.assertRaises(ValueError): prepare(self.root, self.current, self.previous, self.release, self.fingerprint, output)

    def test_paths_symlinks_and_output_escape_are_refused(self):
        source = self.root / self.current / 'evidence.json'
        link = self.root / 'artifacts/discovery/link.json'; link.symlink_to(source)
        for relative in ['/etc/passwd', '../escape', 'artifacts/../escape', str(link.relative_to(self.root))]:
            with self.assertRaises(ValueError): local_file(self.root, relative)
        folder = self.root/'artifacts/discovery/linkdir'; folder.symlink_to(self.root / self.current, target_is_directory=True)
        with self.assertRaises(ValueError): local_file(self.root, 'artifacts/discovery/linkdir/evidence.json')
        with self.assertRaises(ValueError): prepare(self.root, self.current, self.previous, self.release, self.fingerprint, self.root/'outside')
        with self.assertRaises(ValueError): prepare(self.root, self.current, self.previous, self.release, self.fingerprint, folder/'output')
        with self.assertRaises(ValueError): packet(self.root, self.current, self.current, self.release, self.fingerprint)

    def test_duplicate_json_keys_nonfinite_numbers_and_large_inputs_are_refused(self):
        path = self.root/'bad.json'
        for content in [b'{"key":1,"key":2}', b'{"key":NaN}', b'{"key":Infinity}', b'[]', b' '*(16*1024*1024+1)]:
            path.write_bytes(content)
            with self.assertRaises(ValueError): read(path)

    def test_policy_matches_fixture_contract_without_claiming_fixture_descriptor_is_native_approval(self):
        java = (ROOT/'backend/src/main/java/ru/vzljot/platform/inventory/InventoryHandoffReview.java').read_text()
        for name in ['scope', 'dates', 'rollback']:
            self.assertIn(POLICY[name], java)
        self.assertNotEqual(VERSION, 'inventory-fixture-handoff-v1')

    def test_new_source_binding_requires_both_captures_from_the_same_configured_identity(self):
        self.edit('public-summary.json',lambda v:v.update(sourceIdentitySha256='d'*64))
        with self.assertRaises(ValueError):self.make()
        self.edit('public-summary.json',lambda v:v.update(sourceIdentitySha256='e'*64),self.previous)
        with self.assertRaises(ValueError):self.make()
        self.edit('public-summary.json',lambda v:v.update(sourceIdentitySha256='d'*64),self.previous)
        value=self.make()
        self.assertEqual(value['policy']['sourceIdentitySha256'],'d'*64)
        revalidate(self.root,value)
        self.edit('public-summary.json',lambda v:v.update(sourceIdentitySha256='e'*64))
        with self.assertRaises(ValueError):revalidate(self.root,value)

    def test_cli_refuses_source_review_storage_on_mac_without_reading_private_inputs(self):
        result = subprocess.run([sys.executable, '-c',
            'import runpy,sys; sys.platform="darwin"; runpy.run_path(sys.argv.pop(1),run_name="__main__")',
            str(ROOT/'tools/discovery/inventory_handoff_review.py'),
            'prepare', '--current', self.private, '--previous', self.private, '--release', self.private,
            '--fingerprint', self.fingerprint, '--output', self.private], capture_output=True, text=True)
        self.assertNotEqual(result.returncode, 0)
        self.assertNotIn(self.private, result.stdout + result.stderr)
        self.assertIn('No activation performed', result.stderr)
