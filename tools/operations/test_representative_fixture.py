from datetime import timedelta
import unittest
from pathlib import Path
import re
from representative_fixture import fixture, statistics, seed_sql, expected_device, device_id, reading, reading_period, START, END


def source():
    return {'counts':{'addresses':40,'nodes':386,'devices':2247,'attachments':2269,'schemes':385},
            'attachmentHistogram':{'0':12,'1':2201,'2':34},'maximumDevicesPerNode':13}


class RepresentativeFixtureTest(unittest.TestCase):
    def test_workload_selects_issues_for_v20_and_v39_and_preserves_earlier_schemas(self):
        from representative_load_drill import issue_workload_for
        for days in (7, 31):
            for schema in (17, 18, 19, 20, 39):
                with self.subTest(days=days, schema=schema):
                    self.assertEqual(issue_workload_for(schema, days), schema in (20, 39))
        self.assertFalse(issue_workload_for(16, 7))
        with self.assertRaises(RuntimeError):
            issue_workload_for(16, 31)
        with self.assertRaises(RuntimeError):
            issue_workload_for(99, 7)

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
        self.assertEqual(timedelta(days=31),END-START)
        self.assertEqual({'value':None,'quality':'MISSING_TIMESTAMP'},reading(3,'t1'))
        self.assertEqual({'value':None,'quality':'NULL_VALUE'},reading(5,'t1'))
        self.assertEqual({'value':0,'quality':'UNKNOWN'},reading(7,'t1'))
        self.assertEqual({'value':2.5,'quality':'UNKNOWN'},reading(5,'t2'))


    def test_default_month_and_explicit_historical_week_seed_exact_periods(self):
        for days,hours in ((31,744),(7,168)):
            data=fixture(source(),days);end,count=reading_period(data)
            self.assertEqual(hours,count);self.assertEqual(START+timedelta(days=days),end)
            sql=seed_sql(data,'$argon2id$synthetic-only')
            self.assertIn("generate_series(0,"+str(hours-1)+") h",sql)
            self.assertIn("'"+end.isoformat()+"'",sql)
        self.assertEqual(744,fixture(source())['readingHours'])

    def test_invalid_or_inconsistent_periods_refuse_before_seeding(self):
        from representative_requests import Oracle
        for value in (True,0,8,32,'31',None):
            with self.assertRaises(ValueError):fixture(source(),value)
        for value in (743,True,'744'):
            data=fixture(source());data['readingHours']=value
            with self.assertRaises(ValueError):seed_sql(data,'$argon2id$synthetic-only')
            with self.assertRaises(ValueError):Oracle(data)

    def test_month_pagination_reconciles_last_hour_and_refuses_repeat_or_loss(self):
        from representative_requests import Oracle
        from representative_load_drill import reading_limits
        from unittest.mock import Mock
        from urllib.parse import urlparse,parse_qs
        for days in (7,31):
            oracle=Oracle(fixture(source(),days));drill=Mock();drill.sql.return_value='t'
            class Client:
                fault=None
                def request(self,path,method='GET',payload=None,status=200,key=None):
                    if status!=200:return {'code':('EXPORT_RANGE_TOO_LARGE' if method=='POST' else 'READING_RANGE_REQUIRES_EXPORT' if status==413 else 'PILOT_PERIOD_OUTSIDE_SNAPSHOT')},0
                    query=parse_qs(urlparse(path).query);begin=int(query.get('cursor',['0'])[0]);end=min(begin+37,oracle.hours)
                    if self.fault=='lost' and end==oracle.hours:end-=1
                    rows=[{'timestamp':(START+timedelta(hours=h)).isoformat().replace('+00:00','Z'),
                           'values':{c:reading(h,c) for c in ('t1','t2')}} for h in range(begin,end)]
                    cursor=None if end>=oracle.hours else str(end)
                    if self.fault=='repeat' and begin>0:cursor=str(begin)
                    return {'totalEstimate':oracle.hours,'items':rows,'nextCursor':cursor,
                        'query':{'deviceId':device_id(1)},'source':{'kind':'VZLJOT','mappingVersion':'synthetic-representative-spt940-v1',
                        'table':'dbo.Table_SPT940_Present_Hour','timeZone':'Europe/Moscow'}},0
            client=Client();report=reading_limits(client,oracle,drill)
            self.assertEqual(oracle.hours,report['reconciledHours'])
            self.assertEqual(21 if days==31 else 5,report['paginationPages'])
            self.assertEqual(days==31,report['thirtyOneDayTargetMet'])
            self.assertIn("interval '32 days'",drill.sql.call_args.args[0])
            for fault in ('lost','repeat'):
                client.fault=fault
                with self.assertRaises(RuntimeError):reading_limits(client,oracle,drill)

    def test_historical_database_cannot_claim_month_capacity(self):
        from representative_requests import Oracle
        from representative_load_drill import reading_limits
        from unittest.mock import Mock
        from urllib.parse import urlparse,parse_qs
        oracle=Oracle(fixture(source(),7));drill=Mock();drill.sql.side_effect=['f','t']
        class Client:
            def request(self,path,method='GET',payload=None,status=200,key=None):
                if status!=200:return {'code':('EXPORT_RANGE_TOO_LARGE' if method=='POST' else 'READING_RANGE_REQUIRES_EXPORT' if status==413 else 'PILOT_PERIOD_OUTSIDE_SNAPSHOT')},0
                begin=int(parse_qs(urlparse(path).query).get('cursor',['0'])[0]);end=min(begin+37,168)
                return {'items':[None]*(end-begin),'nextCursor':str(end) if end<168 else None},0
        # This case isolates the real migration-capacity branch; the previous
        # test independently verifies every reading value/page through Oracle.
        oracle.readings=Mock()
        result=reading_limits(Client(),oracle,drill)
        self.assertEqual(7,result['databaseMaximumDays']);self.assertFalse(result['thirtyOneDayTargetMet'])
        self.assertIn("interval '8 days'",drill.sql.call_args.args[0])


if __name__=='__main__':unittest.main()
