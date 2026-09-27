import copy
import unittest
from pathlib import Path
import json
import tempfile
from binding_review import packet, validate_decisions, inputs
from discovery_bundle import sha
from discovery_bundle import digest
from test_discovery_bundle import identity


class ReviewTests(unittest.TestCase):
    def test_field_map_must_match_reconciliation(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            workbook = root / 'source.xlsx'; workbook.write_bytes(b'opaque workbook')
            identity_path = root / 'identity.json'; identity_path.write_text('{}')
            field_map = root / 'fields.md'; field_map.write_text('original')
            report = root / 'report.json'
            report.write_text(json.dumps({'sourceSha256': sha(workbook), 'identitySha256': sha(identity_path), 'fieldMapSha256': sha(field_map)}))
            self.assertEqual(inputs(report, identity_path, workbook, field_map)['fieldMap'], sha(field_map))
            field_map.write_text('changed')
            with self.assertRaises(ValueError): inputs(report, identity_path, workbook, field_map)

    def setUp(self):
        self.identity = identity()
        self.hashes = {k: k * 5 for k in ('workbook', 'identity', 'fieldMap', 'reconciliation')}
        self.report = {'sheet': 'test', 'cells': [], 'rows': [{'sourceRow': 2, 'approved': False,
                       'disposition': 'matched', 'reasons': ['provisional'], 'rawAddress': 'Street 7',
                       'rawCalculatorNumber': '001', 'candidateDeviceIds': [3], 'candidateNodeIds': [2],
                       'candidateAttachmentIds': [4], 'candidateSchemeIds': [5], 'duplicateSourceRows': []}]}
        self.packet = packet(self.report, self.identity, self.hashes, 'historical')
        self.phash = digest(self.packet)
        self.decisions = {'decisionVersion': 1, 'packetSha256': self.phash, 'decisions': [{
            'sourceRow': 2, 'rowEvidenceSha256': self.packet['rows'][0]['rowEvidenceSha256'],
            'decision': 'APPROVE_BINDING', 'reviewer': 'Owner', 'reason': 'Reviewed against supplied evidence',
            'decidedAtUtc': '2026-01-01T00:00:00Z', 'binding': {'kind': 'NODE_AND_SCHEME', 'nodeId': 2,
            'schemeId': 5, 'deviceId': 3, 'attachmentId': 4}}]}

    def validate(self):
        return validate_decisions(self.packet, self.phash, self.decisions, self.hashes, self.identity)

    def test_prepare_does_not_approve_and_includes_source_evidence(self):
        row = self.packet['rows'][0]
        self.assertFalse(row['approved'])
        self.assertEqual(row['reviewCategory'], 'PROVISIONAL_MATCH')
        self.assertEqual(row['sourceDevices'][0]['id'], 3)
        self.assertEqual(row['sourceSchemes'][0]['attachmentId'], 4)

    def test_explicit_decision_validates_without_import(self):
        result = self.validate()
        self.assertEqual(result['decisionCounts'], {'APPROVE_BINDING': 1})
        self.assertFalse(result['capabilityApproved'])
        self.assertFalse(result['automaticImportAllowed'])

    def test_stale_inputs_packet_or_row_rejected(self):
        for target, key in [(self.hashes, 'workbook'), (self.decisions, 'packetSha256'),
                            (self.decisions['decisions'][0], 'rowEvidenceSha256')]:
            original = target[key]; target[key] = 'changed'
            with self.assertRaises(ValueError): self.validate()
            target[key] = original

    def test_template_no_reviewer_or_unknown_action_rejected(self):
        row = self.decisions['decisions'][0]
        for field, bad in [('decision', None), ('reviewer', ''), ('reason', ''), ('decidedAtUtc', '2026-01-01')]:
            original = row[field]; row[field] = bad
            with self.assertRaises(ValueError): self.validate()
            row[field] = original

    def test_duplicate_decisions_rejected(self):
        self.decisions['decisions'].append(copy.deepcopy(self.decisions['decisions'][0]))
        with self.assertRaises(ValueError): self.validate()

    def test_invalid_link_and_expired_scheme_rejected(self):
        self.identity['schemes'][0]['NodeEquipId'] = 999
        with self.assertRaises(ValueError): self.validate()
        self.identity['schemes'][0]['NodeEquipId'] = 4
        self.identity['schemes'][0]['TimeEnd'] = '2025-01-01'
        with self.assertRaises(ValueError): self.validate()

    def test_exclude_and_defer_require_no_binding(self):
        decision = self.decisions['decisions'][0]
        for action in ('EXCLUDE', 'DEFER'):
            decision['decision'] = action
            with self.assertRaises(ValueError): self.validate()
            binding = decision['binding']; decision['binding'] = None
            self.assertEqual(self.validate()['decisionCounts'], {action: 1})
            decision['binding'] = binding

    def test_no_first_attachment_wins(self):
        self.identity['attachments'].append({'Id': 9, 'EquipId': 3, 'NodeId': 2})
        self.report['rows'][0]['candidateAttachmentIds'] = [4, 9]
        prepared = packet(self.report, self.identity, self.hashes, 'historical')
        self.assertFalse(prepared['rows'][0]['approved'])
        self.assertNotIn('binding', prepared['rows'][0])

    def test_duplicate_workbook_resolution_required(self):
        self.packet['rows'][0]['duplicateSourceRows'] = [2, 3]
        with self.assertRaises(ValueError): self.validate()
        self.decisions['decisions'][0]['duplicateResolution'] = 'Other row deferred pending current source'
        self.assertEqual(self.validate()['decisionCounts'], {'APPROVE_BINDING': 1})


if __name__ == '__main__': unittest.main()
