import json
import unittest
from publish_mapping import candidate_document


class MappingPublicationTests(unittest.TestCase):
    def inputs(self):
        catalog=[{'tableName':'Table_Test','channel':'M1','sqlType':'float','nullable':True,'unitCode':17,'unitLabel':'т','unitGroup':'Mass'}]
        profiles=[{'table':'Table_Test','samples':[{'EquipId':999,'SourceTime':'2026-01-01','M1':123456}],
                   'sourceTimeOffsets':[],'sourceToTimeSeconds':[],'duplicateDeviceSourceTimes':0}]
        identity={'devices':[{'Id':999,'Name':'SECRET_NAME','SerialNumber':'SECRET_SERIAL','EquipTypeId':1}], 'types':[{'Id':1,'Name':'TYPE'}]}
        return catalog,profiles,identity

    def test_published_metadata_has_no_sample_identity_or_values_and_no_approval(self):
        out=candidate_document(*self.inputs(),'a'*64)
        encoded=json.dumps(out)
        for token in ['SECRET_NAME','SECRET_SERIAL','123456','999']:
            self.assertNotIn(token,encoded)
        self.assertFalse(out['approved'])
        mapping=out['mappings'][0]
        self.assertEqual(mapping['timeZone'],'Europe/Moscow')
        self.assertIsNone(mapping['intervalMeaning'])
        self.assertIsNone(mapping['qualityDecoding'])
        self.assertFalse(mapping['channels'][0]['semanticApproved'])

    def test_missing_unit_and_missing_owner_remain_explicit(self):
        c,p,i=self.inputs();c[0]['unitLabel']=None;c[0]['unitCode']=None;i['devices']=[]
        mapping=candidate_document(c,p,i,'a'*64)['mappings'][0]
        self.assertTrue(mapping['sampleContainsMissingDevice'])
        self.assertIsNone(mapping['channels'][0]['unitLabel'])
        self.assertEqual(mapping['sampledDeviceTypes'],[])

    def test_duplicate_catalog_join_is_rejected(self):
        c,p,i=self.inputs()
        with self.assertRaises(ValueError):candidate_document(c+c,p,i,'a'*64)
