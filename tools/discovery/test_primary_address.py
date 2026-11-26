import unittest

from binding_review import packet
from discovery_bundle import digest
from reconcile_workbook import candidates
from revalidate_bindings import replay_rows
from test_discovery_bundle import identity


class PrimaryAddressTest(unittest.TestCase):
    def setUp(self):
        self.source = identity()
        self.source['addresses'][0]['Name'] = 'Проверочный 2-й переулок'
        self.source['nodes'][0]['Name'] = '12'
        self.values = [None] * 44
        self.values[5] = 'Санкт-Петербург, 2-й Проверочный переулок, д. 12'
        self.values[7] = 'Проверочный 2-й переулок 12'
        self.values[11] = '001'

    def match(self, primary=True):
        return candidates([{'sourceRow': 2, 'values': self.values}], self.source,
                          primary_address_only=primary)[0]

    def test_2k_address_cannot_confirm_a_different_house(self):
        self.values[5] = 'Проверочный 2-й переулок, дом 17'
        self.assertEqual(self.match(primary=False)['disposition'], 'matched')
        actual = self.match()
        self.assertEqual(actual['disposition'], 'ambiguous')
        self.assertIn('different house number', actual['reasons'][0])

    def test_primary_address_resolves_same_serial_at_two_houses(self):
        self.values[5] = 'г. Санкт-Петербург, Проверочный 2-й пер., дом 12'
        self.source['devices'].append({**self.source['devices'][0], 'Id': 30})
        self.source['nodes'].append({**self.source['nodes'][0], 'Id': 20, 'Name': '17'})
        self.source['attachments'].append({'Id': 40, 'NodeId': 20, 'EquipId': 30})
        self.source['schemes'].append({**self.source['schemes'][0], 'Id': 50, 'NodeId': 20, 'NodeEquipId': 40})
        actual = self.match()
        self.assertEqual(actual['disposition'], 'matched')
        self.assertEqual(actual['candidateDeviceIds'], [3])
        self.assertEqual(actual['candidateAttachmentIds'], [4])
        self.assertEqual(actual['candidateSchemeIds'], [5])

    def test_building_qualifiers_and_serial_digits_keep_their_meaning(self):
        self.values[5] = 'Проверочный 2-й переулок, дом 12/1'
        self.source['nodes'][0]['Name'] = '12-1'
        self.assertEqual(self.match()['disposition'], 'ambiguous')
        self.source['nodes'][0]['Name'] = '12/1 ГВС'
        self.assertEqual(self.match()['disposition'], 'matched')
        self.values[11] = '1'
        self.assertEqual(self.match()['disposition'], 'unmatched')

    def test_replay_and_review_packet_keep_the_primary_address_rule(self):
        self.values[5] = 'Проверочный 2-й переулок, дом 12'
        report = {
            'reconciliationVersion': 2, 'primaryAddressOnly': True, 'sheet': 'УУТЭ',
            'rows': [self.match()],
            'cells': [{'cell': f'{column}2', 'type': 's', 'raw': self.values[index], 'cached': None}
                      for column, index in [('F', 5), ('H', 7), ('L', 11)]],
        }
        hashes = {key: digest(key) for key in ('reconciliation', 'identity', 'workbook', 'fieldMap')}
        reviewed = packet(report, self.source, hashes, 'Synthetic fixture')['rows'][0]
        self.assertEqual(reviewed['reviewCategory'], 'PROVISIONAL_MATCH')
        self.assertEqual(reviewed['workbookAliases'], {'F': self.values[5]})
        self.assertEqual(replay_rows(report, self.source), report['rows'])
