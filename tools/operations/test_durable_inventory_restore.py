import copy
import io
import unittest
import xml.etree.ElementTree as ET
import zipfile

from durable_inventory_restore import HEADERS, NS, workbook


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


if __name__ == '__main__': unittest.main()
