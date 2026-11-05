import copy
import hashlib
import json
from pathlib import Path
import subprocess
import sys
import unittest

from inventory_production_release import (CHECKS, STATES, POLICY, ROOT, compatibility,
    native_configuration, preflight, prepare, production_policy, source_identity, write_permit)
sys.path.insert(0, str(ROOT/'tools/discovery'))
import test_inventory_handoff_review as handoff_tests
from inventory_handoff_review import canonical, read, sha, template


class ProductionReleaseTest(unittest.TestCase):
    def setUp(self):
        fixture = handoff_tests.NativeHandoffReviewTest('test_review_packet_and_public_output_only_include_aggregate_facts_and_hashes')
        fixture.setUp()
        self.addCleanup(fixture.doCleanups)
        self.fixture = fixture
        self.root = fixture.root.resolve()
        fixture.root = self.root
        self.candidate = fixture.release
        self.rollback = 'artifacts/releases/rollback'
        self.installation = '10000000-0000-0000-0000-000000000094'
        self.private = fixture.private
        self.ids = {'vzljot-operations:candidate': 'b'*64, 'vzljot-operations:rollback': 'c'*64}
        metadata_path = self.root/self.candidate/'release.json'
        fixture.write(metadata_path, read(metadata_path)|{'image': 'vzljot-operations:candidate'})
        folder = self.root/self.rollback;folder.mkdir()
        (folder/'image.tar').write_bytes(b'synthetic separate rollback image')
        fixture.write(folder/'release.json', {'status': 'BUILT_VERIFIED_NOT_DEPLOYED', 'image': 'vzljot-operations:rollback',
            'image_id': 'sha256:'+'c'*64, 'image_archive_sha256': sha(folder/'image.tar')})
        self.packet = 'artifacts/discovery/packet.json'
        fixture.write(self.root/self.packet, fixture.make())
        self.decision = 'artifacts/discovery/decision.json'
        value = template(read(self.root/self.packet), sha(self.root/self.packet))
        value.update(decision='APPROVE_SCOPE_AND_DATE_PROJECTION', reviewer=self.private,
                     reason='Synthetic decision; never production approval', decidedAtUtc='2026-01-03T00:00:00Z')
        fixture.write(self.root/self.decision, value)
        self.env = self.root/'.env.production'
        trust = self.root/'deploy/certs/trust.p12';trust.parent.mkdir(parents=True)
        trust.write_bytes(b'synthetic trust bytes')
        self.env.write_text("VZLJOT_SQL_ENABLED=true\nVZLJOT_SQL_HOST=FIXTURE.HOST\nVZLJOT_SQL_PORT=1433\nVZLJOT_SQL_DATABASE=fixture_database\nVZLJOT_SQL_USER=fixture_reader\nVZLJOT_SQL_TRUST_STORE=/app/certs/trust.p12\nVZLJOT_SQL_PASSWORD="+self.private+'\n')
        source_hash=source_identity(self.root,self.env)
        for directory in (fixture.current,fixture.previous):
            summary=self.root/directory/'public-summary.json'
            fixture.write(summary,read(summary)|{'sourceIdentitySha256':source_hash})
        fixture.write(self.root/self.packet,fixture.make())
        decision=read(self.root/self.decision)
        decision.update(packetSha256=sha(self.root/self.packet),policySha256=read(self.root/self.packet)['policySha256'])
        fixture.write(self.root/self.decision,decision)
        self.retirement = 'artifacts/discovery/retirement.json'
        fixture.write(self.root/self.retirement, {'version': 'inventory-legacy-retirement-v1',
            'installationId': self.installation, 'sourceIdentitySha256': source_identity(self.root,self.env),
            'status': 'RETIRED', 'reviewer': self.private, 'reason': 'Synthetic retired process record',
            'decidedAtUtc': '2026-01-03T00:00:00Z'})
        self.compat = 'artifacts/releases/full-proof.json'
        state = {'installationId': self.installation, 'owner': 'FULL', 'ownerEpoch': 2,
            'controlState': 'PAUSED', 'nativeAuditValid': True, 'pilotReadingPointer': 'synthetic pilot pointer',
            **{name: 'e'*64 for name in ('policySha256','topologySha256','attachmentHistorySha256',
                                      'historyOutboxSha256','durableCountersSha256')}}
        files = {}
        for phase in STATES:
            name = 'artifacts/releases/'+phase+'-state.json';fixture.write(self.root/name,state);files[phase]=name
        proof = {'version': 'inventory-full-image-compatibility-v1', 'status': 'VERIFIED', 'scope': 'FULL',
            'validationData': 'SYNTHETIC', 'productionModified': False, 'vendorSourceAccessed': False,
            'fixtureCanApproveSource': False, 'resourcesRemoved': True,
            'candidateRelease': self.candidate, 'rollbackRelease': self.rollback,
            'candidateImageSha256': 'b'*64, 'rollbackImageSha256': 'c'*64, 'policy': POLICY,
            'projectionFingerprint': fixture.fingerprint, 'installationId': self.installation,
            'checks': dict.fromkeys(CHECKS, True), 'stateFiles': files,
            'stateSha256': {p: sha(self.root/n) for p,n in files.items()},
            'stateImages': {p: 'c'*64 if p=='rollback' else 'b'*64 for p in STATES},
            'completedAtUtc': '2026-01-04T00:00:00Z', 'elapsedSeconds': 42.5}
        fixture.write(self.root/self.compat, proof)

    def inspect(self, image):
        return self.ids[image]

    def permit(self):
        return prepare(self.root,self.packet,self.decision,self.compat,self.retirement,
                       self.candidate,self.rollback,self.env,self.inspect)

    def edit(self, path, update):
        value = read(self.root/path);update(value);self.fixture.write(self.root/path,value)

    def control(self):
        permit = self.permit()
        return {'installationId': self.installation, 'ownerEpoch': 2, 'controlEpoch': 2,
            'state': 'PAUSED', 'auditValid': True, 'sourceValid': True,
            'reviewedFingerprint': self.fixture.fingerprint,
            'review': permit|{'version':'inventory-production-handoff-v1'}}

    def test_approved_exact_evidence_creates_readonly_bound_permit_without_activation(self):
        value = self.permit()
        self.assertEqual(set(value), {'version','mapping','scope','dates','rollback','maxRowsPerGroup',
            'installationId','projectionFingerprint','evidenceSha256','applicationImageSha256',
            'compatibleRollbackImageSha256','compatibilityEvidenceSha256','sourceIdentitySha256',
            'scopeDateDecisionSha256','legacyRetirementEvidenceSha256','scopeDateDecision',
            'compatibilityScope','legacyProcessStatus','fixtureOnly'})
        output=self.root/'artifacts/releases/permit.json'
        report=write_permit(self.root,output,value)
        self.assertEqual(output.stat().st_mode&0o777,0o444)
        self.assertEqual(report['permitSha256'],sha(output))
        self.assertEqual(report['policySha256'],production_policy(value,sha(output)))
        self.assertFalse(report['runtimeActivationAllowed']);self.assertFalse(report['ownershipChanged'])
        self.assertFalse(report['reviewerAuthenticatedByTool'])
        self.assertNotIn(self.private,json.dumps(value)+json.dumps(report))
        with self.assertRaises(ValueError):write_permit(self.root,output,value)

    def test_deferred_forged_or_changed_scope_decisions_do_not_prepare_permit(self):
        original=read(self.root/self.decision)
        for patch in [{'decision':'DEFER'},{'reviewer':''},{'packetSha256':'f'*64},{'policySha256':'f'*64}, {'decision':'ACTIVATE'}]:
            self.fixture.write(self.root/self.decision,original|patch)
            with self.subTest(patch=patch),self.assertRaises(ValueError):self.permit()
        self.fixture.write(self.root/self.decision,original)
        self.edit(self.packet,lambda v:v['policy'].update(scope='VISIBLE_ONLY'))
        with self.assertRaises(ValueError):self.permit()

    def test_pilot_same_image_wrong_fingerprint_missing_checks_or_changed_archive_fail(self):
        original=read(self.root/self.compat)
        for patch in [{'scope':'PILOT'},{'rollbackImageSha256':'b'*64},{'projectionFingerprint':'f'*64},
                      {'checks':dict.fromkeys(CHECKS,False)},{'resourcesRemoved':False},{'productionModified':True},
                      {'fixtureCanApproveSource':True},{'elapsedSeconds':True},{'validationData':'PRODUCTION'}]:
            self.fixture.write(self.root/self.compat,original|patch)
            with self.subTest(patch=patch),self.assertRaises(ValueError):self.permit()
        self.fixture.write(self.root/self.compat,original)
        (self.root/self.rollback/'image.tar').write_bytes(b'changed saved bytes')
        with self.assertRaises(ValueError):self.permit()

    def test_actual_docker_image_identity_is_checked_instead_of_trusting_tag(self):
        self.ids['vzljot-operations:rollback']='b'*64
        with self.assertRaises(ValueError):self.permit()

    def test_historical_packet_without_captured_source_identity_cannot_enable_native_runtime(self):
        for directory in (self.fixture.current,self.fixture.previous):
            summary=self.root/directory/'public-summary.json'
            value=read(summary);value.pop('sourceIdentitySha256');self.fixture.write(summary,value)
        self.fixture.write(self.root/self.packet,self.fixture.make())
        decision=read(self.root/self.decision)
        decision.update(packetSha256=sha(self.root/self.packet),policySha256=read(self.root/self.packet)['policySha256'])
        self.fixture.write(self.root/self.decision,decision)
        with self.assertRaises(ValueError):self.permit()

    def test_full_state_retention_hashes_and_each_actual_image_must_match(self):
        original=read(self.root/self.compat)
        for patch in [{'stateSha256':dict.fromkeys(STATES,'f'*64)}, {'stateImages':dict.fromkeys(STATES,'b'*64)},
                      {'stateFiles':dict.fromkeys(STATES,original['stateFiles']['before'])}]:
            self.fixture.write(self.root/self.compat,original|patch)
            with self.subTest(patch=patch),self.assertRaises(ValueError):self.permit()
        self.fixture.write(self.root/self.compat,original)
        self.edit(original['stateFiles']['rollback'],lambda v:v.update(owner='PILOT'))
        with self.assertRaises(ValueError):self.permit()

    def test_volume_cleanup_audit_is_pinned_and_cannot_claim_global_pruning(self):
        path='artifacts/releases/container-volume-cleanup.json'
        audit={'status':'VERIFIED','containerVolumesRemoved':['a'*64],
            'dockerReachabilityVerified':True,'globalVolumePruneUsed':False}
        self.fixture.write(self.root/path,audit)
        self.edit(self.compat,lambda v:v.update(containerVolumeCleanup={'file':path,'sha256':sha(self.root/path)}))
        self.permit()
        self.fixture.write(self.root/path,audit|{'containerVolumesRemoved':['b'*64]})
        with self.assertRaises(ValueError):self.permit()
        self.fixture.write(self.root/path,audit)
        for changed in (audit|{'globalVolumePruneUsed':True},audit|{'dockerReachabilityVerified':False},
                        audit|{'containerVolumesRemoved':[]}):
            self.fixture.write(self.root/path,changed)
            self.edit(self.compat,lambda v:v['containerVolumeCleanup'].update(sha256=sha(self.root/path)))
            with self.assertRaises(ValueError):self.permit()

    def test_issue_evidence_must_be_bound_into_every_identical_full_state(self):
        proof=read(self.root/self.compat)
        issue={'counts':{'issue':1,'issue_comment':1,'issue_transition':3,'issue_command':6,
                         'change_event':6,'outbox_event':6},'sha256':'a'*64,
               'allFourPhasesIdentical':True,'authenticatedCreateEditWorkLogResolveReopen':True,
               'originalResponseReplayAfterCandidateReturn':True,'staleWriteRefused':True}
        proof['issueRetention']=issue
        self.fixture.write(self.root/self.compat,proof)
        with self.assertRaises(ValueError):self.permit()
        for path in proof['stateFiles'].values():
            self.edit(path,lambda v:v.update(issues={k:issue[k] for k in ('counts','sha256')}))
        proof['stateSha256']={p:sha(self.root/n) for p,n in proof['stateFiles'].items()}
        self.fixture.write(self.root/self.compat,proof)
        self.permit()
        for key,replacement in [('sha256','f'*64),('staleWriteRefused',False),
                                ('counts',issue['counts']|{'issue_command':0})]:
            self.fixture.write(self.root/self.compat,proof|{'issueRetention':issue|{key:replacement}})
            with self.subTest(key=key),self.assertRaises(ValueError):self.permit()

    def test_legacy_retirement_requires_same_source_installation_and_explicit_review(self):
        original=read(self.root/self.retirement)
        for patch in [{'status':'RUNNING'},{'sourceIdentitySha256':'f'*64},{'installationId':str(__import__('uuid').uuid4())},
                      {'reviewer':''},{'reason':'unsafe\nvalue'},{'decidedAtUtc':'2999-01-01T00:00:00Z'}]:
            self.fixture.write(self.root/self.retirement,original|patch)
            with self.subTest(patch=patch),self.assertRaises(ValueError):self.permit()

    def test_source_and_certificate_identity_matches_java_contract_and_ignores_password(self):
        trust=hashlib.sha256(b'synthetic trust bytes').hexdigest()
        expected=hashlib.sha256(('fixture.host|1433|fixture_database|fixture_reader|'+trust).encode()).hexdigest()
        self.assertEqual(expected,source_identity(self.root,self.env))
        self.env.write_text(self.env.read_text().replace(self.private,'changed password'))
        self.assertEqual(expected,source_identity(self.root,self.env))
        (self.root/'deploy/certs/trust.p12').write_bytes(b'changed certificate')
        with self.assertRaises(ValueError):self.permit()

    def test_source_literal_parser_rejects_disabled_duplicate_expanded_and_escaped_values(self):
        original=self.env.read_text()
        for text in [original.replace('ENABLED=true','ENABLED=false'),original+'VZLJOT_SQL_HOST=other\n',
                     original.replace('FIXTURE.HOST','$PRIVATE_HOST'), original.replace('/app/certs/trust.p12','/app/certs/../secret')]:
            self.env.write_text(text)
            with self.subTest(text=text[:30]),self.assertRaises(ValueError):source_identity(self.root,self.env)

    def test_paths_symlinks_duplicate_json_and_output_escape_refused(self):
        permit=self.permit()
        for path in [self.root/'outside.json',self.root/'artifacts/releases/../outside.json']:
            with self.assertRaises(ValueError):write_permit(self.root,path,permit)
        path=self.root/'artifacts/releases/linked.json';path.symlink_to(self.root/self.compat)
        with self.assertRaises(ValueError):write_permit(self.root,path,permit)
        (self.root/self.decision).write_text('{"decision":"DEFER","decision":"APPROVE_SCOPE_AND_DATE_PROJECTION"}')
        with self.assertRaises(ValueError):self.permit()

    def test_image_preflight_permits_only_reviewed_paused_full_pair(self):
        control=self.control()
        for release in [self.candidate,self.rollback]:
            report=preflight(self.root,release,[control],self.compat,self.inspect)
            self.assertEqual(report['fullInstallationsChecked'],1)
            self.assertFalse(report['ownershipChanged']);self.assertFalse(report['sourceAccessed'])
        for patch in [{'state':'ACTIVE'},{'auditValid':False},{'sourceValid':False},{'controlEpoch':1},
                      {'controlEpoch':True},{'reviewedFingerprint':'f'*64},{'review':{'version':'inventory-fixture-handoff-v1'}}]:
            with self.subTest(patch=patch),self.assertRaises(ValueError):
                preflight(self.root,self.rollback,[control|patch],self.compat,self.inspect)
        with self.assertRaises(ValueError):preflight(self.root,self.rollback,[control],None,self.inspect)
        control['review']['compatibilityEvidenceSha256']='f'*64
        with self.assertRaises(ValueError):preflight(self.root,self.rollback,[control],self.compat,self.inspect)

    def test_unrelated_old_image_is_refused_for_full_ownership_and_pilot_can_deploy_without_permit(self):
        control=self.control()
        old='artifacts/releases/old';folder=self.root/old;folder.mkdir()
        (folder/'image.tar').write_bytes(b'old fixture image')
        self.fixture.write(folder/'release.json',{'status':'DEPLOYED_VERIFIED','image':'vzljot-operations:old',
            'image_id':'sha256:'+'d'*64,'image_archive_sha256':sha(folder/'image.tar')})
        self.ids['vzljot-operations:old']='d'*64
        with self.assertRaises(ValueError):preflight(self.root,old,[control],self.compat,self.inspect)
        self.assertEqual(preflight(self.root,self.candidate,[],None,self.inspect)['fullInstallationsChecked'],0)

    def test_cli_refuses_mac_before_reading_any_private_inputs(self):
        result=subprocess.run([sys.executable,'-c',
            'import runpy,sys;sys.platform="darwin";runpy.run_path(sys.argv.pop(1),run_name="__main__")',
            str(ROOT/'tools/operations/inventory_production_release.py'),'preflight','--release',self.private],capture_output=True,text=True)
        self.assertNotEqual(result.returncode,0)
        self.assertNotIn(self.private,result.stdout+result.stderr)
        self.assertIn('No activation performed',result.stderr)

    def configuration(self):
        permit = self.permit()
        folder=self.root/'deploy/inventory-permit';folder.mkdir()
        path=folder/'permit.json';self.fixture.write(path,permit);path.chmod(0o444)
        env={line.split('=',1)[0]:line.split('=',1)[1] for line in self.env.read_text().splitlines()}
        env.update(VZLJOT_INVENTORY_ENABLED='true',VZLJOT_INVENTORY_RUNNING_IMAGE_SHA256='b'*64,
            VZLJOT_INVENTORY_PERMIT_FILE='/app/inventory-permit/permit.json',VZLJOT_INVENTORY_PERMIT_SHA256=sha(path))
        app={'image':'vzljot-operations:candidate','environment':env,'volumes':[
            {'type':'bind','source':str(self.root/'deploy'/name),'target':'/app/'+name,'read_only':True}
            for name in ('inventory-permit','certs')]}
        return {'services':{'app':app}},permit

    def test_compose_registration_checks_actual_image_env_source_readonly_mount_and_permit(self):
        config,permit=self.configuration()
        self.assertTrue(native_configuration(self.root,config,'b'*64,permit,self.inspect)['permitVerified'])
        original=copy.deepcopy(config)
        for key,value in [('VZLJOT_INVENTORY_RUNNING_IMAGE_SHA256','f'*64),
                          ('VZLJOT_INVENTORY_PERMIT_SHA256','f'*64),('VZLJOT_SQL_HOST','different.host'),
                          ('VZLJOT_INVENTORY_PERMIT_FILE','/app/inventory-permit/../escape')]:
            config=copy.deepcopy(original);config['services']['app']['environment'][key]=value
            with self.subTest(key=key),self.assertRaises(ValueError):
                native_configuration(self.root,config,'b'*64,permit,self.inspect)
        for key,value in [('read_only',False),('source','/unreviewed/permit')]:
            config=copy.deepcopy(original);config['services']['app']['volumes'][0][key]=value
            with self.subTest(key=key),self.assertRaises(ValueError):
                native_configuration(self.root,config,'b'*64,permit,self.inspect)
        with self.assertRaises(ValueError):native_configuration(self.root,original,'b'*64,None,self.inspect)
        path=self.root/'deploy/inventory-permit/permit.json';path.chmod(0o644)
        with self.assertRaises(ValueError):native_configuration(self.root,original,'b'*64,permit,self.inspect)

    def test_disabled_registration_requires_only_the_actual_selected_image(self):
        config={'services':{'app':{'image':'vzljot-operations:candidate','environment':{'VZLJOT_INVENTORY_ENABLED':'false'}}}}
        self.assertFalse(native_configuration(self.root,config,'b'*64,None,self.inspect)['nativeRegistrationEnabled'])
        with self.assertRaises(ValueError):native_configuration(self.root,config,'c'*64,None,self.inspect)
