import copy
import json
from pathlib import Path
import tempfile
from types import SimpleNamespace
import unittest

from binding_review import inputs, packet
from discovery_bundle import sha
from prepare_uute_import import COLUMNS, SHEET, build_plan, prepare
from reconcile_workbook import CURRENT_MAPPING, candidates, workbook_columns
from revalidate_bindings import compare_approved, reconcile_retained, replay_rows
from test_discovery_bundle import identity


class ImportPlanTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.args = SimpleNamespace(**{name: self.root / (name + '.json') for name in (
            'old_report', 'old_identity', 'old_packet', 'decisions', 'current_identity',
            'current_report', 'current_packet', 'revalidation', 'workbook', 'inventory', 'field_map')},
            output=self.root / 'prepared')
        self.args.workbook.write_bytes(b'opaque synthetic workbook: never opened or evaluated')
        self.args.field_map.write_text('synthetic field map')
        self.original = identity()
        self.save(self.args.old_identity, self.original)
        values = [None] * 44
        values[5], values[11], values[18] = 'Street 7', '001', 'Type'
        self.report = {'reconciliationVersion': 2, 'sheet': SHEET,
                       'headerReview': [{'column': col, 'compatible': True} for col in COLUMNS],
                       'sourceSha256': sha(self.args.workbook), 'identitySha256': sha(self.args.old_identity),
                       'fieldMapSha256': sha(self.args.field_map),
                       'rows': candidates([{'sourceRow': 2, 'values': values}], self.original),
                       'cells': [{'cell': col + '2', 'type': kind, 'raw': value, 'cached': cached}
                                 for col, kind, value, cached in (
                                     ('B', 's', '000045', None), ('F', 's', 'Street 7', None),
                                     ('L', 's', '001', None), ('S', 's', 'Type', None),
                                     ('T', 'f', '=NEVER_EXECUTE()', 'Historical note'),
                                     ('AB', 'n', -72.5, None), ('AM', 'd', '2026-01-01T00:00:00', None))],
                       'summary': {'dispositions': {'matched': 1}}, 'automaticImportAllowed': False}
        self.save(self.args.old_report, self.report)
        hashes = inputs(self.args.old_report, self.args.old_identity, self.args.workbook, self.args.field_map)
        self.packet = packet(self.report, self.original, hashes, 'original fixture')
        self.save(self.args.old_packet, self.packet)
        self.decisions = {'decisionVersion': 1, 'packetSha256': sha(self.args.old_packet), 'decisions': [{
            'sourceRow': 2, 'rowEvidenceSha256': self.packet['rows'][0]['rowEvidenceSha256'],
            'decision': 'APPROVE_BINDING', 'reviewer': 'Original external reviewer', 'reason': 'Reviewed fixture',
            'decidedAtUtc': '2026-01-01T00:00:00Z',
            'binding': {'kind': 'NODE_AND_SCHEME', 'deviceId': 3, 'nodeId': 2, 'attachmentId': 4, 'schemeId': 5}}]}
        self.save(self.args.decisions, self.decisions)
        self.save(self.args.inventory, {'installationId': 'cd4f4ecb-e079-4ecf-b9db-b60541c53813',
            'generation': 3, 'ownerEpoch': 1, 'contentHash': 'a' * 64, 'schemaFingerprint': 'b' * 64})
        self.revalidate(self.original)

    def save(self, path, value):
        path.write_text(json.dumps(value, ensure_ascii=False))

    def revalidate(self, current):
        self.save(self.args.current_identity, current)
        report = reconcile_retained(self.report, self.original, current, sha(self.args.current_identity), 'fresh fixture')
        self.save(self.args.current_report, report)
        hashes = inputs(self.args.current_report, self.args.current_identity, self.args.workbook, self.args.field_map)
        current_packet = packet(report, current, hashes, 'fresh fixture')
        self.save(self.args.current_packet, current_packet)
        continuity = compare_approved(self.packet, current_packet, self.decisions, self.original, current)
        continuity['inputHashes'] = {name: sha(getattr(self.args, attr)) for name, attr in (
            ('originalPacket', 'old_packet'), ('originalDecisions', 'decisions'), ('originalIdentity', 'old_identity'),
            ('currentIdentity', 'current_identity'), ('workbook', 'workbook'), ('fieldMap', 'field_map'),
            ('currentPacket', 'current_packet'))}
        self.save(self.args.revalidation, continuity)

    def test_plan_keeps_original_decision_all_primary_columns_and_raw_formulas(self):
        before = self.args.decisions.read_bytes()
        summary = prepare(self.args)
        plan = json.loads((self.args.output / 'plan.json').read_text())
        row = plan['entries'][0]
        self.assertEqual(row['approval']['reviewer'], 'Original external reviewer')
        self.assertEqual(row['approval']['decidedAt'], '2026-01-01T00:00:00Z')
        self.assertEqual(len(row['cells']), 44)
        self.assertEqual(row['cells']['B']['raw'], '000045')
        self.assertEqual(row['cells']['T'], {'type': 'f', 'raw': '=NEVER_EXECUTE()', 'cached': 'Historical note'})
        self.assertEqual(row['cells']['J'], {'type': 'blank', 'raw': None, 'cached': None})
        self.assertNotIn('AS', row['cells'])
        self.assertEqual(row['cells']['AM']['raw'], '2026-01-01T00:00:00')
        self.assertEqual(row['reviewedIdentity'], {
            'nodeName': '7', 'addresses': [{'id': 1, 'name': 'Street', 'parentId': None}],
            'device': {'name': 'Meter', 'serial': '001', 'typeId': 6, 'typeName': 'Type'},
            'scheme': {'name': 'scheme', 'definitionId': 7, 'start': None}})
        self.assertEqual(summary['eligibleRows'], 1)
        self.assertFalse(summary['productionImportPerformed'])
        self.assertEqual(before, self.args.decisions.read_bytes())
        self.assertEqual((self.args.output / 'plan.json').stat().st_mode & 0o777, 0o600)
        with self.assertRaises(FileExistsError):
            prepare(self.args)

    def test_reviewed_local_time_is_not_rounded_or_assigned_a_timezone(self):
        self.original['schemes'][0]['TimeStart'] = '2026-01-01 23:59:59.1234567'
        self.save(self.args.old_identity, self.original)
        self.report['identitySha256'] = sha(self.args.old_identity)
        self.save(self.args.old_report, self.report)
        hashes = inputs(self.args.old_report, self.args.old_identity, self.args.workbook, self.args.field_map)
        self.packet = packet(self.report, self.original, hashes, 'original fixture')
        self.save(self.args.old_packet, self.packet)
        self.decisions['packetSha256'] = sha(self.args.old_packet)
        self.decisions['decisions'][0]['rowEvidenceSha256'] = self.packet['rows'][0]['rowEvidenceSha256']
        self.save(self.args.decisions, self.decisions)
        self.revalidate(self.original)
        prepare(self.args)
        plan = json.loads((self.args.output / 'plan.json').read_text())
        self.assertEqual(plan['entries'][0]['reviewedIdentity']['scheme']['start'], '2026-01-01T23:59:59.1234567')

    def test_current_layout_retains_extra_cells_and_replays_primary_address(self):
        columns = workbook_columns(CURRENT_MAPPING)
        self.report.update(mappingVersion=CURRENT_MAPPING, primaryAddressOnly=True,
                           headerReview=[{'column': col, 'compatible': True} for col in columns])
        self.report['cells'].extend([
            {'cell': 'H2', 'type': 's', 'raw': 'Different 2К address', 'cached': None},
            {'cell': 'X2', 'type': 's', 'raw': 'Unlabelled column', 'cached': None},
            {'cell': 'AS2', 'type': 'f', 'raw': '=NEVER_EXECUTE()', 'cached': 'Shifted original tail'},
        ])
        self.report['rows'] = replay_rows(self.report, self.original)
        self.save(self.args.old_report, self.report)
        hashes = inputs(self.args.old_report, self.args.old_identity, self.args.workbook, self.args.field_map)
        self.packet = packet(self.report, self.original, hashes, 'original fixture')
        self.save(self.args.old_packet, self.packet)
        self.decisions['packetSha256'] = sha(self.args.old_packet)
        self.decisions['decisions'][0]['rowEvidenceSha256'] = self.packet['rows'][0]['rowEvidenceSha256']
        self.save(self.args.decisions, self.decisions)
        self.revalidate(self.original)
        self.assertEqual(prepare(self.args)['eligibleRows'], 1)
        plan = json.loads((self.args.output / 'plan.json').read_text())
        self.assertEqual(plan['evidence']['mappingVersion'], CURRENT_MAPPING)
        cells = plan['entries'][0]['cells']
        self.assertEqual(set(cells), set(columns))
        self.assertEqual(cells['X']['raw'], 'Unlabelled column')
        self.assertEqual(cells['AS']['cached'], 'Shifted original tail')
        self.assertEqual(self.packet['rows'][0]['workbookAliases'], {'F': 'Street 7'})

    def test_changed_context_does_not_become_an_importable_approval(self):
        changed = copy.deepcopy(self.original)
        changed['nodes'][0]['Name'] = 'Changed node'
        self.revalidate(changed)
        with self.assertRaisesRegex(ValueError, 'No eligible'):
            prepare(self.args)
        self.assertFalse(self.args.output.exists())

    def test_mixed_batch_keeps_only_unchanged_original_approvals(self):
        self.original['nodes'].append({'Id': 20, 'Name': '8', 'AddressId': 1})
        self.original['devices'].append({'Id': 30, 'Name': 'Second', 'SerialNumber': '002', 'EquipTypeId': 6})
        self.original['attachments'].append({'Id': 40, 'NodeId': 20, 'EquipId': 30})
        self.original['schemes'].append({'Id': 50, 'Name': 'Second scheme', 'NodeId': 20, 'NodeEquipId': 40,
                                         'SchemeId': 7, 'TimeStart': None, 'TimeEnd': None})
        self.save(self.args.old_identity, self.original)
        self.report['identitySha256'] = sha(self.args.old_identity)
        self.report['rows'].append({'sourceRow': 3})
        self.report['cells'].extend({'cell': col + '3', 'type': 's', 'raw': value, 'cached': None}
                                    for col, value in (('F', 'Street 8'), ('L', '002'), ('S', 'Type')))
        self.report['rows'] = replay_rows(self.report, self.original)
        self.save(self.args.old_report, self.report)
        hashes = inputs(self.args.old_report, self.args.old_identity, self.args.workbook, self.args.field_map)
        self.packet = packet(self.report, self.original, hashes, 'original fixture')
        self.save(self.args.old_packet, self.packet)
        first = self.decisions['decisions'][0]
        first['rowEvidenceSha256'] = self.packet['rows'][0]['rowEvidenceSha256']
        second = {**first, 'sourceRow': 3, 'rowEvidenceSha256': self.packet['rows'][1]['rowEvidenceSha256'],
                  'binding': {'kind': 'NODE_AND_SCHEME', 'deviceId': 30, 'nodeId': 20, 'attachmentId': 40, 'schemeId': 50}}
        self.decisions.update(packetSha256=sha(self.args.old_packet), decisions=[first, second])
        self.save(self.args.decisions, self.decisions)
        changed = copy.deepcopy(self.original)
        changed['devices'][1]['SerialNumber'] = '003'
        self.revalidate(changed)
        summary = prepare(self.args)
        plan = json.loads((self.args.output / 'plan.json').read_text())
        self.assertEqual([entry['sourceRow'] for entry in plan['entries']], [2])
        self.assertEqual(summary['eligibleRows'], 1)
        self.assertEqual(summary['previouslyApprovedRowsNeedingReview'], 1)

    def test_tampered_files_are_rejected_before_any_output(self):
        for field in ('workbook', 'field_map', 'old_identity', 'old_packet', 'decisions',
                      'current_identity', 'current_report', 'current_packet', 'revalidation'):
            with self.subTest(field=field):
                path = getattr(self.args, field)
                before = path.read_bytes()
                if field in ('workbook', 'field_map'):
                    path.write_bytes(before + b'changed')
                else:
                    data = json.loads(before)
                    if field == 'revalidation':
                        data['rows'][0]['currentRowEvidenceSha256'] = 'f' * 64
                    elif field == 'current_identity':
                        data['nodes'][0]['Name'] = 'Changed'
                    elif field == 'current_packet':
                        data['rows'][0]['rowEvidenceSha256'] = 'f' * 64
                    else:
                        data['tampered'] = True
                    self.save(path, data)
                with self.assertRaises(ValueError):
                    prepare(self.args)
                self.assertFalse(self.args.output.exists())
                path.write_bytes(before)

    def test_inventory_pointer_is_required_and_never_inferred(self):
        pointer = json.loads(self.args.inventory.read_text())
        for field, value in (('generation', 0), ('ownerEpoch', -1), ('contentHash', 'unknown'),
                             ('installationId', 'invalid'), ('generation', True)):
            self.save(self.args.inventory, {**pointer, field: value})
            with self.assertRaises(ValueError):
                prepare(self.args)
        self.assertFalse(self.args.output.exists())

    def test_binding_approval_cannot_override_incompatible_or_incomplete_headers(self):
        headers = self.report['headerReview']
        variants = [None, headers[:-1], [{**row, 'compatible': False} if row['column'] == 'L' else row for row in headers],
                    [{**row, 'column': 'AS'} if row['column'] == 'L' else row for row in headers],
                    [{**row, 'compatible': 'true'} if row['column'] == 'L' else row for row in headers]]
        for variant in variants:
            with self.subTest(headers=variant):
                with self.assertRaisesRegex(ValueError, 'headers must match'):
                    build_plan({**self.report, 'headerReview': variant}, {'sourceSheet': SHEET}, {}, {}, {}, {})


if __name__ == '__main__':
    unittest.main()
