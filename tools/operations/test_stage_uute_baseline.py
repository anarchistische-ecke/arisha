import json
from pathlib import Path
import shutil
import unittest

import stage_uute_baseline as stage
from discovery_bundle import read, sha
from prepare_uute_import import INPUT_ROLES, prepare
import test_prepare_uute_import as fixture


class BaselinePreservationTests(unittest.TestCase):
    save=fixture.ImportPlanTests.save
    revalidate=fixture.ImportPlanTests.revalidate

    def setUp(self):
        fixture.ImportPlanTests.setUp(self)
        self.root=self.root.resolve()
        discovery=self.root/'artifacts/discovery/fixture'
        discovery.mkdir(parents=True)
        (self.root/'docs').mkdir()
        (self.root/'deploy').mkdir()
        for role in INPUT_ROLES:
            old=getattr(self.args,role)
            target=self.root/'docs/11-uute-sheet-field-map.md' if role=='field_map' else discovery/old.name
            old.rename(target)
            setattr(self.args,role,target)
        self.args.output=discovery/'prepared'
        prepare(self.args)
        self.preview=discovery/'preview.json'
        self.write(self.preview,{'canApply':True,'blockers':[],'planSha256':'c'*64,'previewSha256':'d'*64,
            'totalRows':1,'readyRows':1,'rows':[{'sourceRow':2,'state':'READY','reasons':[]}]})
        self.destination=self.root/'deploy/private-baselines'/('c'*64)

    def write(self,path,value):
        path.write_text(json.dumps(value,ensure_ascii=False))

    def preserve(self):
        return stage.stage(self.root,self.args.output,self.preview)

    def test_full_original_bytes_are_private_recoverable_and_reusable_without_import(self):
        result=self.preserve()
        self.assertFalse(result['productionImportPerformed'])
        self.assertFalse(result['backupVerified'])
        self.assertFalse(result['reused'])
        self.assertEqual(result['preservedFiles'],14)
        self.assertEqual((self.destination/'workbook.xlsx').read_bytes(),self.args.workbook.read_bytes())
        for path in self.destination.iterdir():
            self.assertEqual(path.stat().st_mode & 0o777,0o600)
        manifest=(self.destination/'manifest.json').read_bytes()
        self.assertTrue(self.preserve()['reused'])
        self.assertEqual((self.destination/'manifest.json').read_bytes(),manifest)
        # A recovered bundle can validate itself without original discovery paths.
        shutil.rmtree(self.root/'artifacts')
        self.assertEqual(stage.verify(self.destination)['status'],'PRESERVED_VERIFIED')

    def test_changed_preparation_input_is_rejected_before_staging(self):
        self.args.workbook.write_bytes(b'changed opaque workbook')
        with self.assertRaisesRegex(ValueError,'bytes changed'):
            self.preserve()
        self.assertFalse(self.destination.exists())

    def test_copied_evidence_corruption_and_manifest_symlink_cannot_pass(self):
        self.preserve()
        workbook=self.destination/'workbook.xlsx'
        original=workbook.read_bytes()
        workbook.write_bytes(b'corrupted retained original')
        with self.assertRaisesRegex(ValueError,'bytes changed'):
            stage.verify(self.destination)
        workbook.write_bytes(original)
        record=self.destination/'manifest.json'
        outside=self.root/'manifest.json'
        record.rename(outside)
        record.symlink_to(outside)
        with self.assertRaises(ValueError):
            stage.verify(self.destination)

    def test_changed_plan_must_reproduce_from_reviewed_inputs(self):
        plan_file=self.args.output/'plan.json'
        plan=read(plan_file)
        plan['entries'][0]['approval']['reason']='not in the original reviewed decision'
        self.write(plan_file,plan)
        manifest=read(self.args.output/'inputs.json')
        manifest['planFileSha256']=sha(plan_file)
        self.write(self.args.output/'inputs.json',manifest)
        with self.assertRaisesRegex(ValueError,'do not reproduce'):
            self.preserve()
        self.assertFalse(self.destination.exists())

    def test_preview_must_be_wholly_ready_and_cannot_replace_an_existing_snapshot(self):
        original=read(self.preview)
        for change in ({'canApply':False},{'readyRows':0},{'blockers':['INVENTORY_NOT_PUBLISHED']},
                       {'rows':[{'sourceRow':2,'state':'BLOCKED','reasons':['CHANGED']}]},
                       {'rows':[{'sourceRow':3,'state':'READY','reasons':[]}]}):
            self.write(self.preview,{**original,**change})
            with self.assertRaises(ValueError):
                self.preserve()
            self.assertFalse(self.destination.exists())
        self.write(self.preview,original)
        self.preserve()
        self.write(self.preview,{**original,'previewSha256':'a'*64})
        with self.assertRaisesRegex(ValueError,'different plan/preview'):
            self.preserve()

    def test_unconfined_and_symlink_inputs_are_rejected(self):
        manifest_path=self.args.output/'inputs.json'
        original=read(manifest_path)
        for role,path in (('workbook',self.root/'source.xlsx'),('field_map',self.root/'docs/other.md')):
            shutil.copyfile(getattr(self.args,role),path)
            modified=json.loads(json.dumps(original))
            modified['files'][role]['path']=str(path)
            self.write(manifest_path,modified)
            with self.assertRaises(ValueError):
                self.preserve()
        self.write(manifest_path,original)
        backup=self.args.workbook.with_suffix('.original')
        self.args.workbook.rename(backup)
        self.args.workbook.symlink_to(backup)
        with self.assertRaisesRegex(ValueError,'Symlinks'):
            self.preserve()

    def test_partial_existing_directory_is_never_overwritten(self):
        self.destination.mkdir(parents=True,mode=0o700)
        self.destination.parent.chmod(0o700)
        sentinel=self.destination/'retained.txt'
        sentinel.write_bytes(b'preserve interrupted operator evidence')
        with self.assertRaises(ValueError):
            self.preserve()
        self.assertEqual(sentinel.read_bytes(),b'preserve interrupted operator evidence')

    def test_recovery_requires_originals_for_each_committed_import_receipt(self):
        plan=read(self.args.output/'plan.json')
        batch={'plan_sha256':'c'*64,'preview_sha256':'d'*64,'installation_id':plan['installationId'],
               'inventory_generation':plan['inventory']['generation'],'owner_epoch':plan['inventory']['ownerEpoch'],
               'source_evidence':plan['evidence'],'row_count':1}
        def sql(query):
            return 't' if 'to_regclass' in query else json.dumps([batch])
        with self.assertRaises(ValueError):
            stage.verify_imported(self.root,sql)
        self.preserve()
        self.assertEqual(stage.verify_imported(self.root,sql)['verifiedImports'],1)
        batch['row_count']=2
        with self.assertRaisesRegex(ValueError,'committed import'):
            stage.verify_imported(self.root,sql)
        self.assertEqual(stage.verify_imported(self.root,lambda _: 'f')['status'],'NOT_APPLICABLE')


if __name__=='__main__':
    unittest.main()
