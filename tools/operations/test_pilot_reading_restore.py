import os
from pathlib import Path
import secrets
import subprocess
import time
import unittest
import uuid
from pilot_reading_restore import retained_reading_config


class PilotReadingRestoreTest(unittest.TestCase):
    def test_full_inventory_keeps_reading_pointer_independent_and_skips_unrelated_devices(self):
        name='pilot-restore-probe-'+uuid.uuid4().hex[:10]
        env={k:v for k,v in os.environ.items() if not k.startswith(('POSTGRES_','PG'))}
        env['POSTGRES_PASSWORD']=secrets.token_urlsafe(24)
        subprocess.run(['docker','run','-d','--rm','--name',name,'--network','none',
            '-e','POSTGRES_PASSWORD','-e','POSTGRES_USER=probe','-e','POSTGRES_DB=probe','postgres:18.6-alpine3.23'],env=env,check=True,stdout=subprocess.DEVNULL)
        try:
            def sql(query):
                return subprocess.check_output(['docker','exec','-i',name,'psql','-X','-At','-v','ON_ERROR_STOP=1','-U','probe','-d','probe'],input=query,text=True,stderr=subprocess.PIPE).strip()
            deadline=time.monotonic()+30
            while True:
                try:sql('SELECT 1');break
                except subprocess.CalledProcessError:
                    if time.monotonic()>deadline:raise
                    time.sleep(.2)
            root=Path(__file__).resolve().parents[2]
            migrations=root/'backend/src/main/resources/db/migration'
            for path in sorted(migrations.glob('V*__*.sql'),key=lambda p:int(p.name.split('__')[0][1:])):sql(path.read_text())
            installation='25dddb59-781d-48c4-9c2d-8f090b5b5df1'
            sql("INSERT INTO vzljot_installation(id,installation_code,database_product,recognized_mapping_version,created_at,updated_at) VALUES ('"+installation+"','synthetic-reading-probe','SYNTHETIC','inventory-topology-v1',now(),now());")
            devices=[str(uuid.uuid4()) for _ in range(3)]
            for number,device in enumerate(devices,1):
                sql("INSERT INTO vz_device_ref(id,installation_id,external_device_id,name,normalized_name,source_hash,observed_at,last_seen_at) VALUES ('"+device+"','"+installation+"',"+str(number)+",'Synthetic device','SYNTHETIC',repeat('a',64),now(),now());")
            for version,start in [('old','2026-10-01'),('current','2026-11-01')]:
                sql("INSERT INTO pilot_snapshot(version,installation_id,schema_fingerprint,period_start,period_end,captured_at) VALUES ('"+version+"','"+installation+"',repeat('b',64),'"+start+"'::timestamptz,'"+start+"'::timestamptz+interval '1 day',now());")
            sql("INSERT INTO pilot_reading VALUES ('old','"+devices[1]+"',1,'2026-10-01T01:00:00Z',1,2),('current','"+devices[2]+"',1,'2026-11-01T01:00:00Z',3,4); INSERT INTO pilot_refresh_status(id,last_attempt_at,current_snapshot_version) VALUES (1,now(),'current');")
            result=retained_reading_config(sql)
            self.assertEqual(devices[2],result['deviceId']);self.assertEqual(3,result['externalId']);self.assertTrue(result['start'].startswith('2026-11-01'))
            sql("UPDATE vz_device_ref SET active=false WHERE id='"+devices[2]+"'")
            with self.assertRaisesRegex(RuntimeError,'retained pilot snapshot'):retained_reading_config(sql)
            sql("UPDATE pilot_refresh_status SET current_snapshot_version='old'")
            self.assertEqual(devices[1],retained_reading_config(sql)['deviceId'])
        finally:
            subprocess.run(['docker','rm','-f','-v',name],check=True,stdout=subprocess.DEVNULL)
