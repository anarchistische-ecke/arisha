import copy
import hashlib
import io
import json
import re
import unittest
import uuid
import xml.etree.ElementTree as ET
import zipfile

from durable_inventory_restore import HEADERS, NS, verify, workbook


class InventoryWorkbookRecoveryTest(unittest.TestCase):
    def setUp(self):
        self.snapshot = {'capturedAt': '2026-10-06T00:00:00Z', 'devices': [{
            'id': '11111111-1111-1111-1111-111111111111', 'vzljotDeviceId': 42, 'name': '=LITERAL SYNTHETIC',
            'serial': None, 'type': 'Тип', 'modification': None, 'lastVerificationDate': None,
            'nextVerificationDate': '2027-01-01', 'attachmentCount': 2, 'primaryAddress': 'Тест', 'sourceUpdatedAt': None}]}
        self.digest = 'a' * 64
    def archive(self, values=None, formula=False, hash_value=None, repeat=False, shared=False):
        def row(parent, index, values):
            r = ET.SubElement(parent, NS+'row', r=str(index))
            for column, value in enumerate(values):
                if value is None: continue
                cell = ET.SubElement(r, NS+'c', r=chr(65+column)+str(index))
                if isinstance(value, int): ET.SubElement(cell, NS+'v').text = str(value)
                else:
                    cell.set('t', 'inlineStr'); ET.SubElement(ET.SubElement(cell, NS+'is'), NS+'t').text = value
                if formula and index == 6 and column == 2: ET.SubElement(cell, NS+'f').text = '1+1'
        sheet = ET.Element(NS+'worksheet'); data = ET.SubElement(sheet, NS+'sheetData')
        row(data, 5, HEADERS)
        d = self.snapshot['devices'][0]
        row(data, 6, values or [d['id'], 42, d['name'], None, 'Тип', None, None, '2027-01-01', 2, 'Тест', None])
        if repeat: row(data, 6, [d['id']])
        provenance = ET.Element(NS+'worksheet'); p = ET.SubElement(provenance, NS+'sheetData')
        row(p, 1, ['snapshot_sha256', hash_value or self.digest]); row(p, 2, ['captured_at_utc', self.snapshot['capturedAt']])
        buffer = io.BytesIO()
        with zipfile.ZipFile(buffer, 'w') as z:
            if shared:
                cell = sheet.find('.//'+NS+'row[@r="6"]/'+NS+'c[@r="C6"]')
                cell.clear();cell.set('r', 'C6');cell.set('t', 's');ET.SubElement(cell, NS+'v').text = '0'
                strings = ET.Element(NS+'sst'); ET.SubElement(ET.SubElement(strings, NS+'si'), NS+'t').text = d['name']
                z.writestr('xl/sharedStrings.xml', ET.tostring(strings))
            z.writestr('xl/worksheets/sheet1.xml', ET.tostring(sheet));z.writestr('xl/worksheets/sheet2.xml', ET.tostring(provenance))
        return buffer.getvalue()
    def test_frozen_literal_text_unknowns_and_multiple_attachments_reconcile(self):
        workbook(self.archive(), self.snapshot, self.digest)
        workbook(self.archive(shared=True), self.snapshot, self.digest)
    def test_changed_live_name_cannot_replace_frozen_value(self):
        changed = copy.deepcopy(self.snapshot);changed['devices'][0]['name'] = 'LIVE CHANGED'
        with self.assertRaisesRegex(RuntimeError, 'frozen value differs'): workbook(self.archive(), changed, self.digest)
    def test_formula_wrong_provenance_and_duplicate_rows_are_refused(self):
        for raw in (self.archive(formula=True), self.archive(hash_value='b'*64), self.archive(repeat=True)):
            with self.assertRaises(RuntimeError): workbook(raw, self.snapshot, self.digest)
    def test_missing_selected_row_is_refused(self):
        extra = copy.deepcopy(self.snapshot); extra['devices'].append(extra['devices'][0])
        with self.assertRaisesRegex(RuntimeError, 'row count differs'): workbook(self.archive(), extra, self.digest)
    def test_immediate_format_without_provenance_keeps_value_and_formula_checks(self):
        raw = io.BytesIO()
        with zipfile.ZipFile(io.BytesIO(self.archive())) as source, zipfile.ZipFile(raw, 'w') as target:
            target.writestr('xl/worksheets/sheet1.xml', source.read('xl/worksheets/sheet1.xml'))
        workbook(raw.getvalue(), self.snapshot, None)
        with self.assertRaises(KeyError): workbook(raw.getvalue(), self.snapshot, self.digest)
        with self.assertRaises(RuntimeError): workbook(self.archive(formula=True), self.snapshot, None)
        changed = copy.deepcopy(self.snapshot); changed['devices'][0]['attachmentCount'] = 1
        with self.assertRaisesRegex(RuntimeError, 'frozen value differs'): workbook(raw.getvalue(), changed, None)


class RepeatedDurableProbeTest(unittest.TestCase):
    """Synthetic transport: exercise the whole probe twice with retained alerts/jobs."""
    def setUp(self):
        self.fixture = InventoryWorkbookRecoveryTest();self.fixture.setUp()
        self.selected = self.fixture.snapshot['devices'][0]['id']
        self.live_name = "SYNTHETIC 'quote' \\ path"
        self.normalized = 'synthetic normalization'
        self.jobs = {};self.snapshots = {};self.downloads = {};self.alerts = [];self.receipts = set()
        self.base_queued = 3;self.pair_restores = 0;self.mutations = []

    def alert(self, transition):
        item = dict(id=str(uuid.uuid4()), code='EXPORT_QUEUE_STALE', transition=transition, deliveredAt='2026-10-07T00:00:00Z')
        self.alerts.append(item);self.receipts.add(item['id'])

    def job(self, frozen=None, source=None):
        identity = str(uuid.uuid4())
        value = dict(id=identity, state='QUEUED', progressTotal=1, snapshotSha256='a'*64, source={}, inputRetainUntil='2026-10-21T00:00:00Z')
        frozen = frozen or copy.deepcopy(self.fixture.snapshot)
        if source is None: frozen['devices'][0]['name'] = self.live_name
        self.jobs[identity] = value;self.snapshots[identity] = frozen
        return value

    def request(self, path, method='GET', payload=None, csrf=None, key=None):
        result = {}
        status = 200
        if path == '/api/v1/administration/operations/current':
            result = {'jobs': {'inventory': {'queued': self.base_queued+sum(j['state']=='QUEUED' for j in self.jobs.values())}},
                      'jvm': {'heapUsedBytes': {'available': True}}}
        elif path == '/api/v1/administration/operations/alerts':
            result = {'destination': 'SIMULATED', 'items': list(reversed(self.alerts))}
        elif path.startswith('/api/v1/administration/operations/history'):
            result = {'items': [{'state': 'WARNING', 'reasonCodes': ['EXPORT_QUEUE_STALE'], 'http': {}, 'jvm': {}}]}
        elif path == '/api/v1/inventory-export-jobs':
            result = self.job();status = 202
        elif path.startswith('/api/v1/inventory-export-artifacts/'):
            return 200, self.downloads[path.split('/')[4]]
        else:
            parts = path.split('/');job = self.jobs[parts[4]]
            if parts[-1] == 'cancel':
                job['state'] = 'CANCELLED'
                if job.get('aged'): self.alert('RECOVERED')
            if parts[-1] == 'retry':
                result = self.job(copy.deepcopy(self.snapshots[job['id']]), source=job);status = 202
            else: result = job
        return status, json.dumps(copy.deepcopy(result))

    def sql(self, statement):
        if statement.startswith('SELECT source_snapshot'):
            return json.dumps(self.snapshots[re.search("id='([^']+)'", statement)[1]])
        if 'jsonb_agg(id::text)' in statement: return json.dumps([a['id'] for a in self.alerts])
        if statement.startswith('SELECT count(*) FROM operational_incident'): return '0'
        if statement.startswith('SELECT count(*) FROM operational_alert_simulated_receipt'):
            return str(len(set(re.findall(r"'([0-9a-f-]{36})'", statement)) & self.receipts))
        if statement.startswith('SELECT jsonb_build_object'):
            return json.dumps({'name': self.live_name, 'normalized_name': self.normalized})
        if statement.startswith('INSERT INTO inventory_export_job'):
            ids = re.findall(r"'([0-9a-f-]{36})'", statement)
            value = copy.deepcopy(self.jobs[ids[-1]]);value.update(id=ids[0], aged=True)
            self.jobs[ids[0]] = value;self.snapshots[ids[0]] = copy.deepcopy(self.snapshots[ids[-1]])
            self.alert('OPENED');return ''
        if statement.startswith('UPDATE vz_device_ref'):
            if "decode('" in statement:
                values = re.findall(r"decode\('([0-9a-f]+)'", statement)
                self.live_name, self.normalized = [bytes.fromhex(value).decode() for value in values]
            else:
                self.live_name = re.search("SET name='([^']+)'", statement)[1]
                self.normalized = self.live_name.lower();self.mutations.append(self.live_name)
            return ''
        self.fail('Unexpected SQL')

    def restart(self, enabled):
        if not enabled: return
        self.base_queued = 0
        for job in self.jobs.values():
            if job['state'] != 'QUEUED': continue
            job['state'] = 'SUCCEEDED';identity = str(uuid.uuid4())
            self.fixture.snapshot = copy.deepcopy(self.snapshots[job['id']])
            raw = self.fixture.archive();self.downloads[identity] = raw
            job['artifact'] = {'id': identity, 'sha256': hashlib.sha256(raw).hexdigest()}

    def pair(self): self.pair_restores += 1

    def test_two_generations_reconcile_frozen_workbooks_restore_source_and_keep_old_receipts(self):
        original = self.live_name
        for _ in range(2):
            result = verify(self.request, self.sql, 'synthetic-csrf', self.selected, self.restart, self.pair, restore_live_change=True)
            self.assertEqual('PASS', result['result']);self.assertTrue(result['sourceFixtureRestored'])
            self.assertEqual(original, self.live_name);self.assertEqual('synthetic normalization', self.normalized)
        self.assertEqual(2, self.pair_restores);self.assertEqual(4, len(self.receipts))
        self.assertEqual(4, len(self.downloads));self.assertEqual(2, len(set(self.mutations)))
        self.assertEqual(4, len(self.alerts))

    def test_existing_stale_incident_is_refused_before_admitting_a_new_job(self):
        def sql(statement):
            return '1' if statement.startswith('SELECT count(*) FROM operational_incident') else self.sql(statement)
        with self.assertRaisesRegex(RuntimeError, 'already has a stale incident'):
            verify(self.request, sql, 'synthetic-csrf', self.selected, self.restart, self.pair, restore_live_change=True)
        self.assertFalse(self.jobs)


if __name__ == '__main__': unittest.main()
