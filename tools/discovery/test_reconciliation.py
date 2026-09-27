import unittest
from reconcile_workbook import candidates, serial


def row(number=2, address='Street 7', value='00123'):
    values=[None]*44;values[5]=address;values[11]=value
    return {'sourceRow':number,'values':values}


def inventory():
    return {'devices':[{'Id':1,'SerialNumber':'00123'}], 'attachments':[{'Id':1,'EquipId':1,'NodeId':1}],
            'nodes':[{'Id':1,'Name':'7','AddressId':1}], 'addresses':[{'Id':1,'Name':'Street'}],
            'schemes':[{'Id':1,'NodeId':1,'NodeEquipId':1}]}


class ReconciliationTests(unittest.TestCase):
    def test_exact_match_remains_unapproved(self):
        out=candidates([row()],inventory())[0]
        self.assertEqual(out['disposition'],'matched')
        self.assertFalse(out['approved'])

    def test_duplicate_serial_never_first_wins(self):
        result=candidates([row(),row(3)],inventory())
        self.assertEqual([r['disposition'] for r in result],['duplicate','duplicate'])

    def test_stale_attachments_are_ambiguous(self):
        data=inventory();data['attachments'].append({'Id':2,'EquipId':1,'NodeId':2})
        out=candidates([row()],data)[0]
        self.assertEqual(out['disposition'],'ambiguous')
        self.assertEqual(out['candidateNodeIds'],[1,2])

    def test_address_disagreement_blocks_match(self):
        self.assertEqual(candidates([row(address='Other 7')],inventory())[0]['disposition'],'ambiguous')

    def test_blank_primary_and_missing_identity_are_distinct(self):
        self.assertEqual(candidates([row(address=None,value=None)],inventory())[0]['disposition'],'excluded')
        self.assertEqual(candidates([row(value=None)],inventory())[0]['disposition'],'unmatched')

    def test_normalization_preserves_leading_zeroes_and_punctuation(self):
        self.assertEqual(serial(' 00 123 '),'00123')
        self.assertNotEqual(serial('00123'),serial(123.0))
        self.assertNotEqual(serial('AB-1'),serial('AB1'))

    def test_multiple_schemes_require_business_binding(self):
        data=inventory();data['schemes'].append({'Id':2,'NodeId':1})
        self.assertEqual(candidates([row()],data)[0]['disposition'],'ambiguous')

    def test_duplicate_serial_is_visible_even_without_source_match(self):
        out=candidates([row(value='missing'),row(4,value=' mis sing ')],inventory())
        self.assertEqual([r['disposition'] for r in out],['duplicate','duplicate'])
        for r in out:
            self.assertEqual(r['duplicateSourceRows'],[2,4])
            self.assertEqual(r['candidateDeviceIds'],[])
            self.assertIn('no exact normalized serial match in backup',r['reasons'])
            self.assertFalse(r['approved'])

    def test_same_node_does_not_prove_scheme_device_binding(self):
        for attachment in (None,2):
            data=inventory();data['schemes'][0]['NodeEquipId']=attachment
            out=candidates([row()],data)[0]
            self.assertEqual(out['disposition'],'ambiguous')
            self.assertEqual(out['candidateSchemeIds'],[1])
            self.assertEqual(out['candidateAttachmentIds'],[1])
            self.assertIn('not explicitly bound',out['reasons'][0])

    def test_missing_node_or_address_never_becomes_a_match(self):
        for key in ('nodes','addresses'):
            data=inventory();data[key]=[]
            out=candidates([row()],data)[0]
            self.assertEqual(out['disposition'],'ambiguous')
            self.assertFalse(out['approved'])

    def test_duplicate_evidence_preserves_all_source_attachments_and_schemes(self):
        data=inventory()
        data['devices'].append({'Id':2,'SerialNumber':'00123'})
        data['attachments'].append({'Id':2,'EquipId':2,'NodeId':2})
        data['schemes'].append({'Id':2,'NodeId':2,'NodeEquipId':2})
        out=candidates([row(),row(3)],data)[0]
        self.assertEqual(out['candidateAttachmentIds'],[1,2])
        self.assertEqual(out['candidateSchemeIds'],[1,2])
        self.assertEqual(out['disposition'],'duplicate')
