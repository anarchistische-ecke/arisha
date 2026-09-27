import unittest
from review_exceptions import type_category,punctuation_key,render,enrich


class ReviewExceptionTests(unittest.TestCase):
    def test_hyphen_variants_do_not_hide_model_differences(self):
        self.assertEqual(type_category('СПТ-943 ТВ1+ТВ2','СПТ943 ТВ1+ТВ2'),'TYPE_HYPHEN_ONLY')
        self.assertEqual(type_category('вкт','ВКТ-7'),'TYPE_SPECIFICITY_REVIEW')
        self.assertEqual(type_category('СПТ943','СПТ943 ТВ1+ТВ2'),'TYPE_SPECIFICITY_REVIEW')

    def test_punctuation_preserves_numbers_and_token_order(self):
        self.assertNotEqual(punctuation_key('1-3'),punctuation_key('13'))
        self.assertNotEqual(punctuation_key('Street 1 3'),punctuation_key('Street 3 1'))

    def test_report_escapes_untrusted_source_text(self):
        items=[{'sourceRow':2,'reviewCategory':'UNMATCHED','workbookAliases':{'F':'<script>alert(1)</script>'},'rawCalculatorNumber':'" onclick="evil',
                'workbookType':'<img src=x>','sourceDevices':[],'sourceNodes':[],'candidateSchemeIds':[],'reasons':['<b>test</b>']}]
        page=render(items)
        self.assertNotIn('<script>alert(1)</script>',page)
        self.assertIn('&lt;script&gt;',page)
        self.assertNotIn('<img src=x>',page)

    def test_review_does_not_promote_a_candidate(self):
        row={'sourceRow':2,'approved':False,'disposition':'ambiguous','reasons':['workbook calculator type differs'],
             'rawCalculatorNumber':'123','candidateDeviceIds':[1],'candidateNodeIds':[],'candidateSchemeIds':[]}
        report={'rows':[row],'cells':[{'cell':'S2','raw':'ТВ-7','type':'s'}]}
        data={'devices':[{'Id':1,'Name':'Test','SerialNumber':'123','EquipTypeId':1}],'types':[{'Id':1,'Name':'ТВ7'}],'nodes':[],'addresses':[]}
        out=enrich(report,data)[0]
        self.assertEqual(out['reviewCategory'],'TYPE_HYPHEN_ONLY')
        self.assertEqual(out['disposition'],'ambiguous')
        self.assertFalse(out['approved'])

    def test_missing_node_and_scheme_attachment_evidence_are_visible(self):
        row={'sourceRow':2,'approved':False,'disposition':'ambiguous','reasons':['binding review'],
             'rawCalculatorNumber':'123','candidateDeviceIds':[],'candidateNodeIds':[7],
             'candidateSchemeIds':[8],'candidateAttachmentIds':[9],'duplicateSourceRows':[2,3]}
        data={'devices':[],'types':[],'nodes':[],'addresses':[],
              'schemes':[{'Id':8,'NodeId':7,'NodeEquipId':10}]}
        item=enrich({'rows':[row],'cells':[]},data)[0]
        self.assertEqual(item['sourceNodes'][0]['label'],'[missing source node]')
        self.assertEqual(item['sourceSchemes'][0]['attachmentId'],10)
        page=render([item])
        self.assertIn('NodeEquip 10',page)
        self.assertIn('[2, 3]',page)
        self.assertIn('Привязки прибора: [9]',page)
