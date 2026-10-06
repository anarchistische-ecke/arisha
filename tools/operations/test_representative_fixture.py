from datetime import timedelta
import unittest
from pathlib import Path
import re
from representative_fixture import fixture, statistics, seed_sql, expected_device, device_id, reading, START, END


def source():
    return {'counts':{'addresses':40,'nodes':386,'devices':2247,'attachments':2269,'schemes':385},
            'attachmentHistogram':{'0':12,'1':2201,'2':34},'maximumDevicesPerNode':13}


class RepresentativeFixtureTest(unittest.TestCase):
    def test_measured_attachment_filters_match_the_actual_api_enum(self):
        from representative_requests import ATTACHMENT_STATES
        source=(Path(__file__).resolve().parents[2]/'backend/src/main/java/ru/vzljot/platform/inventory/AttachmentState.java').read_text()
        constants=re.search(r'enum AttachmentState\s*\{\s*([A-Z_,\s]+);',source).group(1)
        self.assertEqual(set(ATTACHMENT_STATES),{value.strip() for value in constants.split(',')})

    def test_reconciles_current_measured_volume_and_adds_adverse_relationships(self):
        data=fixture(source())
        self.assertEqual((4494,772,80,770,816),tuple(data[k] for k in ('devices','nodes','addresses','schemes','uutes')))
        self.assertEqual({'0':24,'1':4402,'2':68},data['baseAttachmentHistogram'])
        self.assertGreaterEqual(len(data['links']),4538)
        self.assertEqual(len(data['links']),len(set(data['links'])))
        self.assertEqual(0,expected_device(1,data)['attachmentCount'])
        self.assertGreater(expected_device(101,data)['attachmentCount'],2)
        self.assertIsNone(expected_device(1,data)['primaryAddress'])

    def test_invalid_source_counts_links_and_injected_hash_refuse_before_sql(self):
        for bad in (-1,True,100001,None):
            data=source();data['counts']['devices']=bad
            with self.assertRaises(ValueError):fixture(data)
        data=source();data['attachmentHistogram']['1']=2200
        with self.assertRaises(ValueError):fixture(data)
        data=source();data['counts']['attachments']=1
        with self.assertRaises(ValueError):fixture(data)
        for bad in ("' DROP TABLE",'$argon2id$evil\''):
            with self.assertRaises(ValueError):seed_sql(fixture(source()),bad)

    def test_statistics_refuses_links_outside_the_device_corpus(self):
        snapshot={'addresses':[{'id':1}],'nodes':[{'id':1}],'schemes':[{'id':1}],
            'devices':[{'id':1}],'attachments':[{'id':1,'deviceId':2,'nodeId':1}]}
        with self.assertRaises(ValueError):statistics(snapshot)

    def test_noncanonical_histogram_keys_and_insufficient_null_binding_capacity_refuse(self):
        data=source();data['attachmentHistogram']={'0':12,'1':2201,'02':34}
        with self.assertRaises(ValueError):fixture(data)
        data=source();data['counts'].update(schemes=25,nodes=25)
        with self.assertRaises(ValueError):fixture(data)

    def test_hourly_oracle_distinguishes_gaps_nulls_zero_and_unknown_quality(self):
        self.assertEqual(timedelta(days=7),END-START)
        self.assertEqual({'value':None,'quality':'MISSING_TIMESTAMP'},reading(3,'t1'))
        self.assertEqual({'value':None,'quality':'NULL_VALUE'},reading(5,'t1'))
        self.assertEqual({'value':0,'quality':'UNKNOWN'},reading(7,'t1'))
        self.assertEqual({'value':2.5,'quality':'UNKNOWN'},reading(5,'t2'))


if __name__=='__main__':unittest.main()
