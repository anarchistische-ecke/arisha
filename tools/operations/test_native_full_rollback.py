import copy
import json
import os
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import patch

import native_full_rollback as full


class NativeFullRetentionTest(unittest.TestCase):
    def test_private_operator_umask_does_not_hide_synthetic_trust_from_runtime_uid(self):
        with tempfile.TemporaryDirectory() as directory:
            root=Path(directory)
            previous=os.umask(0o077)
            try:
                path=full.synthetic_trust_file(root)
            finally:
                os.umask(previous)
            self.assertEqual(path.stat().st_mode & 0o777,0o644)
            for child in ('deploy/inventory-permit','deploy/certs'):
                self.assertEqual((root/child).stat().st_mode & 0o777,0o755)
            self.assertIn(b'SYNTHETIC TRUST BYTES',path.read_bytes())

    def setUp(self):
        self.data = {
            'control': {'installationId':full.INSTALLATION,'owner':'FULL','ownerEpoch':2,'controlState':'PAUSED',
                        'policySha256':'c'*64,'nativeAuditValid':True},
            'vz_address_ref':[{'id':'a'}], 'vz_node_ref':[{'id':'n1','hidden':False},{'id':'n2','hidden':True}],
            'vz_device_ref':[{'id':'d1'},{'id':'d2'}],
            'vz_node_equip_ref':[{'id':'a1','active':True},{'id':'a2','active':True},{'id':'a3','active':False}],
            'vz_measure_scheme_ref':[{'id':'s','excluded':True}],
            'device_attachment_interval':[{'id':'i1','valid_to':None},{'id':'i2','valid_to':None},{'id':'i3','valid_to':'past'}],
            'change_event':[{'id':str(i),'metadata':{'native':i<2}} for i in range(4)],
            'outbox_event':[{'id':str(i),'attempt_count':0} for i in range(3)],
            'inventory_refresh_runtime':{'started_count':3,'success_count':2,'failure_count':1,'expired_count':1},
            'inventory_snapshot_state':{'generation':2}, 'pilot_reading':[{'source_key':1,'t1':12.34}]}
    def sql(self, query):
        if 'json_build_object' in query:return json.dumps(self.data['control'])
        if 'current_snapshot_version' in query:return full.POINTER
        if 'count(*) FROM pilot_reading' in query:return str(len(self.data['pilot_reading']))
        for table in sorted(self.data,key=len,reverse=True):
            if 'FROM '+table+' ' in query:return json.dumps(self.data[table])
        raise AssertionError(query)
    def test_changes_to_inactive_links_native_audit_outbox_or_reading_are_visible(self):
        original=full.frozen_state(self.sql)
        for table,field in [('vz_node_equip_ref','source_payload'),('change_event','metadata'),
                            ('outbox_event','payload'),('pilot_reading','t1')]:
            previous=copy.deepcopy(self.data)
            self.data[table][-1][field]='altered'
            self.assertNotEqual(original,full.frozen_state(self.sql))
            self.data=previous
    def test_missing_audit_hidden_topology_intervals_or_counters_cannot_pass(self):
        for table in ('change_event','outbox_event','vz_node_equip_ref','device_attachment_interval'):
            previous=copy.deepcopy(self.data);self.data[table].pop()
            with self.assertRaises(RuntimeError):full.frozen_state(self.sql)
            self.data=previous
        self.data['control']['nativeAuditValid']=False
        with self.assertRaisesRegex(RuntimeError,'audit'):full.frozen_state(self.sql)
    def test_linux_boundary_runs_before_image_access(self):
        with patch.object(full.sys,'platform','darwin'),patch.object(full,'saved_release') as image:
            with self.assertRaisesRegex(RuntimeError,'Linux'):full.execute(None,None,None,None)
            image.assert_not_called()
    def test_retained_control_must_match_requested_installation(self):
        other='12345678-1234-4234-8234-123456789abc'
        with self.assertRaisesRegex(RuntimeError,'audit'):full.frozen_state(self.sql,other)
        self.data['control']['installationId']=other
        self.assertEqual(full.frozen_state(self.sql,other)['installationId'],other)


class NativeFixtureBindingTest(unittest.TestCase):
    def test_alternate_binding_reaches_identity_topology_and_snapshot_sql(self):
        other='12345678-1234-4234-8234-123456789abc';fingerprint='c'*64
        identity=full.identity_sql(other,'$argon2id$synthetic',other,fingerprint)
        topology=full.retained_sql(other,fingerprint)
        self.assertIn(other,identity);self.assertIn(other,topology)
        self.assertIn(fingerprint,identity);self.assertIn(fingerprint,topology)
        self.assertNotIn(full.INSTALLATION,identity+topology)
        self.assertNotIn(full.FINGERPRINT,identity+topology)
    def test_invalid_metadata_is_refused_before_image_or_resource_access(self):
        for installation,fingerprint in [(full.INSTALLATION,'C'*64),(full.INSTALLATION,True),
                                         ("x';DROP TABLE app_user;",'c'*64)]:
            with self.subTest(installation=installation,fingerprint=fingerprint),patch.object(full.sys,'platform','linux'),patch.object(full,'saved_release') as image:
                with self.assertRaises(ValueError):full.execute(None,None,None,None,installation,fingerprint)
                image.assert_not_called()


class NativeFullResourceTest(unittest.TestCase):
    def setUp(self):
        self.temp=tempfile.TemporaryDirectory();self.addCleanup(self.temp.cleanup)
        self.drill=full.Drill(Path(self.temp.name),Path(self.temp.name))
    def test_database_accepts_only_reviewed_schema_versions(self):
        for version, accepted in ((20, True), (39, True), (38, False), (40, False)):
            def sql(query):
                return str(version) if 'flyway_schema_history' in query else ''

            migrated = {'State': {'Running': False, 'ExitCode': 0}}
            with self.subTest(version=version), \
                 patch.object(self.drill, 'create') as create, \
                 patch.object(self.drill, 'sql', side_effect=sql), \
                 patch.object(full, 'wait'), patch.object(full, 'run'), \
                 patch.object(full, 'inspect', return_value=migrated):
                if accepted:
                    self.drill.database('0' * 64)
                    self.assertEqual(self.drill.schema, version)
                else:
                    with self.assertRaisesRegex(RuntimeError, 'reviewed'):
                        self.drill.database('0' * 64)
                self.assertEqual(any(call.args[:2] == ('volume', self.drill.name + '-artifacts')
                                     for call in create.call_args_list), accepted)

    def test_creation_intent_survives_acknowledgement_failure(self):
        name=self.drill.name+'-app'
        with patch.object(full,'run',side_effect=RuntimeError('acknowledgement lost')):
            with self.assertRaises(RuntimeError):self.drill.create('container',name,[])
        self.assertEqual(self.drill.owned,[('container',name)])
        data={'Name':'/'+name,'NetworkSettings':{'Networks':{self.drill.net:{}}}}
        with patch.object(full,'inspect',side_effect=[data,subprocess.CalledProcessError(1,[])]) as inspect,patch.object(full,'run',return_value='') as run:
            self.drill.cleanup()
            self.assertEqual(run.call_args_list[0].args[0],['docker','rm','-f','-v',name])
            self.assertEqual(run.call_args_list[1].args[0],['docker','ps','--all','--format','{{.Names}}'])
            self.assertEqual(inspect.call_count,2)
    def test_cleanup_refuses_container_on_foreign_network(self):
        name=self.drill.name+'-app';self.drill.owned=[('container',name)]
        data={'Name':'/'+name,'NetworkSettings':{'Networks':{'production':{}}}}
        with patch.object(full,'inspect',return_value=data),patch.object(full,'run') as run:
            with self.assertRaisesRegex(RuntimeError,'ownership'):self.drill.cleanup()
            run.assert_not_called()

    def test_anonymous_and_named_container_volumes_are_verified_absent(self):
        name=self.drill.name;volume='a'*64;self.drill.owned=[('container',name)]
        data={'Name':'/'+name,'NetworkSettings':{'Networks':{self.drill.net:{}}},
              'Mounts':[{'Type':'volume','Name':volume,'Destination':'/var/lib/postgresql'}]}
        missing=subprocess.CalledProcessError(1,[])
        with patch.object(full,'inspect',side_effect=[data,missing,missing]),patch.object(full,'run',return_value='') as run:
            self.drill.cleanup()
            self.assertEqual(run.call_args_list[0].args[0],['docker','rm','-f','-v',name])
        audit=json.loads((self.drill.report/'container-volume-cleanup.json').read_bytes())
        self.assertEqual(audit['containerVolumesRemoved'],[volume])
        self.assertFalse(audit['globalVolumePruneUsed'])

    def test_surviving_volume_is_not_silently_accepted_or_globally_pruned(self):
        name=self.drill.name;volume='b'*64;self.drill.owned=[('container',name)]
        data={'Name':'/'+name,'NetworkSettings':{'Networks':{self.drill.net:{}}},
              'Mounts':[{'Type':'volume','Name':volume}]}
        with patch.object(full,'inspect',side_effect=[data,subprocess.CalledProcessError(1,[]),{'Name':volume}]), \
                patch.object(full,'run',return_value='') as run:
            with self.assertRaisesRegex(RuntimeError,'volume survived'):self.drill.cleanup()
            self.assertEqual(run.call_count,2)

    def test_unreachable_docker_is_not_evidence_of_successful_cleanup(self):
        self.drill.owned=[('container',self.drill.name)]
        with patch.object(full,'inspect',side_effect=subprocess.CalledProcessError(1,[])), \
                patch.object(full,'run',side_effect=RuntimeError('Docker unavailable')):
            with self.assertRaisesRegex(RuntimeError,'Docker unavailable'):self.drill.cleanup()


if __name__=='__main__':unittest.main()
