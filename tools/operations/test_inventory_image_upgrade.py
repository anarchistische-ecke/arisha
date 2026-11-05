import copy
import json
from pathlib import Path
import unittest
from unittest.mock import patch

import inventory_image_upgrade as upgrade
from inventory_production_release import write_permit,sha
import test_inventory_production_release as native_fixtures


class ImageUpgradeTest(unittest.TestCase):
    def setUp(self):
        self.old=native_fixtures.ProductionReleaseTest();self.old.setUp();self.addCleanup(self.old.doCleanups)
        self.root=self.old.root;self.inspect=self.old.inspect
        self.original_permit=self.root/'artifacts/releases/original-permit.json'
        self.permit=self.old.permit();write_permit(self.root,self.original_permit,self.permit)
        self.candidate='artifacts/releases/next-candidate';folder=self.root/self.candidate;folder.mkdir()
        (folder/'image.tar').write_bytes(b'SYNTHETIC NEW SAVED IMAGE')
        self.old.ids['vzljot-operations:next']='d'*64
        self.old.fixture.write(folder/'release.json',{'status':'BUILT_VERIFIED_NOT_DEPLOYED',
            'image':'vzljot-operations:next','image_id':'sha256:'+'d'*64,'image_archive_sha256':sha(folder/'image.tar')})
        self.compat='artifacts/releases/next-proof.json'
        proof=copy.deepcopy(json.loads((self.root/self.old.compat).read_bytes()))
        proof.update(candidateRelease=self.candidate,rollbackRelease=self.old.candidate,
            candidateImageSha256='d'*64,rollbackImageSha256='b'*64,
            stateImages={phase:'b'*64 if phase=='rollback' else 'd'*64 for phase in proof['stateImages']})
        self.old.fixture.write(self.root/self.compat,proof)
        self.original={k:getattr(self.old,k) for k in ('packet','decision','compatibility','retirement','candidate','rollback') if k!='compatibility'}
        self.original.update(compatibility=self.old.compat,permit=str(self.original_permit.relative_to(self.root)))
        self.path='artifacts/releases/upgrade.json'
        self.value={'version':upgrade.VERSION,'original':self.original,
            'originalSha256':{k:sha(self.root/self.original[k]) for k in upgrade.PINNED},
            'candidateImageSha256':'d'*64,'rollbackImageSha256':'b'*64,
            'compatibilityEvidenceSha256':sha(self.root/self.compat),
            'operator':'Synthetic technical operator','reason':'Synthetic image binding; no source approval',
            'recordedAtUtc':'2026-01-05T00:00:00Z','scopeChanged':False}
        self.save()
        self.sources={directory:{name:'a'*64 for name in upgrade.ANCHORS}
                      for directory in (self.old.candidate,self.candidate)}
        self.sources[self.candidate]['frontend/src/new-issue.ts']='b'*64
        for directory in self.sources:
            self.old.edit(str(Path(directory)/'release.json'),lambda v:v.update(source_commit='a'*40,source_tar_gz_sha256='e'*64))
        # The approved packet pins original release metadata. Rebuild this
        # synthetic review before creating the final original permit/record.
        self.old.fixture.write(self.root/self.old.packet,self.old.fixture.make())
        self.old.edit(self.old.decision,lambda v:v.update(packetSha256=sha(self.root/self.old.packet),
            policySha256=json.loads((self.root/self.old.packet).read_bytes())['policySha256']))
        self.permit=self.old.permit();self.original_permit.chmod(0o644)
        self.old.fixture.write(self.original_permit,self.permit);self.original_permit.chmod(0o444)
        self.value['originalSha256']={k:sha(self.root/self.original[k]) for k in upgrade.PINNED};self.save()
        self.addCleanup(patch.stopall)
        patch.object(upgrade,'validate_source',side_effect=lambda path:(
            {'source_commit':'a'*40,'source_tar_gz_sha256':'e'*64},{},self.sources[str(path.relative_to(self.root))])).start()

    def save(self):self.old.fixture.write(self.root/self.path,self.value)
    def prepare(self):return upgrade.prepare_upgrade(self.root,self.path,self.compat,self.candidate,
        self.old.candidate,self.old.env,self.inspect)

    def test_only_three_technical_image_fields_change_original_approval_is_preserved(self):
        result=self.prepare()
        self.assertEqual({k for k in self.permit if self.permit[k]!=result[k]},
                         {'applicationImageSha256','compatibleRollbackImageSha256','compatibilityEvidenceSha256'})
        for key in ('scopeDateDecisionSha256','legacyRetirementEvidenceSha256','sourceIdentitySha256','evidenceSha256'):
            self.assertEqual(result[key],self.permit[key])

    def test_source_mutation_addition_or_removal_is_refused_but_ui_change_is_allowed(self):
        original=copy.deepcopy(self.sources[self.candidate]);key=next(iter(upgrade.ANCHORS))
        for mutation in ('change','remove','add'):
            self.sources[self.candidate]=copy.deepcopy(original)
            if mutation=='change':self.sources[self.candidate][key]='f'*64
            if mutation=='remove':self.sources[self.candidate].pop(key)
            if mutation=='add':self.sources[self.candidate][upgrade.PREFIX+'inventory/InventoryProductionNew.java']='f'*64
            with self.subTest(mutation=mutation),self.assertRaises(ValueError):self.prepare()
        self.sources[self.candidate]=original;self.prepare()

    def test_scope_source_image_proof_and_original_pins_cannot_be_substituted(self):
        original=copy.deepcopy(self.value)
        for key,value in [('scopeChanged',True),('candidateImageSha256','e'*64),
                          ('rollbackImageSha256','c'*64),('compatibilityEvidenceSha256','e'*64),
                          ('originalSha256',self.value['originalSha256']|{'decision':'f'*64})]:
            self.value=original|{key:value};self.save()
            with self.subTest(key=key),self.assertRaises(ValueError):self.prepare()
        self.value=original;self.save()
        self.old.edit(self.compat,lambda v:v.update(projectionFingerprint='f'*64))
        self.value['compatibilityEvidenceSha256']=sha(self.root/self.compat);self.save()
        with self.assertRaises(ValueError):self.prepare()

    def test_changed_original_permit_or_deferred_owner_decision_cannot_carry_forward(self):
        self.original_permit.chmod(0o644)
        with self.assertRaises(ValueError):self.prepare()
        self.original_permit.chmod(0o444)
        self.old.edit(self.old.decision,lambda v:v.update(decision='DEFER'))
        self.value['originalSha256']['decision']=sha(self.root/self.old.decision);self.save()
        with self.assertRaises(ValueError):self.prepare()

    def test_rewritten_permit_and_unrelated_original_path_are_refused(self):
        self.original_permit.chmod(0o644)
        self.old.fixture.write(self.original_permit,self.permit|{'evidenceSha256':'f'*64})
        self.original_permit.chmod(0o444)
        self.value['originalSha256']['permit']=sha(self.original_permit);self.save()
        with self.assertRaises(ValueError):self.prepare()
        self.value['original']['candidate']='../outside'
        self.save()
        with self.assertRaises(ValueError):self.prepare()

    def test_upgrade_mode_cannot_mix_another_owner_decision_into_the_chain(self):
        with self.assertRaises(ValueError):upgrade.authorized_permit(self.root,
            {'upgrade':self.path,'packet':self.old.packet,'compatibility':self.compat},self.candidate,
            self.old.candidate,self.old.env,self.inspect)

    def test_dependencies_pin_original_sources_and_proof_state_files(self):
        for name in ('source-manifest.json',*upgrade.INPUTS):
            (self.root/self.old.candidate/name).write_bytes(b'SYNTHETIC PINNED SOURCE')
        paths=upgrade.dependencies(self.root,self.path,self.compat)
        self.assertEqual(paths[self.old.decision],sha(self.root/self.old.decision))
        self.assertIn(str(Path(self.old.candidate)/'source.tar.gz'),paths)
        for path in json.loads((self.root/self.compat).read_bytes())['stateFiles'].values():
            self.assertIn(path,paths)


if __name__=='__main__':unittest.main()
