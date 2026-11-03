import json
import hashlib
import subprocess
import sys
from pathlib import Path
import shutil
import tempfile
import unittest
from unittest.mock import patch

import native_release_guard_drill as guard


class NativeCliIsolationTest(unittest.TestCase):
    def test_real_cli_child_binds_fixture_without_changing_source_or_production_default(self):
        with tempfile.TemporaryDirectory() as temporary:
            production=Path(temporary).resolve()/'production'
            private=production/'artifacts/releases/rehearsal/private';private.mkdir(parents=True)
            operations=private/'tools/operations';operations.mkdir(parents=True)
            for name in ('backup.py','compose_runtime.py'):
                shutil.copyfile(Path(__file__).with_name(name),operations/name)
            (private/'.env.production').write_text('')
            (private/'compose.prod.yml').write_text(json.dumps({'name':'vzljot-restore-012345abcdef'}))
            (operations/'probe.py').write_text("import argparse,json;from backup import COMPOSE;parser=argparse.ArgumentParser();parser.add_argument('--label',required=True);value=parser.parse_args();print(json.dumps({'compose':COMPOSE,'label':value.label}))")
            before={p.name:hashlib.sha256(p.read_bytes()).hexdigest() for p in operations.glob('*.py')}
            with patch.object(guard,'ROOT',production):
                command=guard.isolated_cli(private,'probe.py','--label','two words')
                value=json.loads(subprocess.check_output(command,text=True))
            self.assertEqual(value['compose'][value['compose'].index('--project-name')+1],'vzljot-restore-012345abcdef')
            self.assertEqual(value['label'],'two words')
            default=json.loads(subprocess.check_output([sys.executable,'-c',
                "import sys,json;sys.path.insert(0,sys.argv[1]);from backup import COMPOSE;print(json.dumps(COMPOSE))",str(operations)],text=True))
            self.assertEqual(default[default.index('--project-name')+1],'vzljot-operations')
            self.assertEqual(before,{p.name:hashlib.sha256(p.read_bytes()).hexdigest() for p in operations.glob('*.py')})

    def test_isolated_cli_refuses_production_project_escaping_root_and_linked_source(self):
        with tempfile.TemporaryDirectory() as temporary:
            production=Path(temporary).resolve()/'production'
            private=production/'artifacts/releases/rehearsal/private';private.mkdir(parents=True)
            operations=private/'tools/operations';operations.mkdir(parents=True)
            module=operations/'probe.py';module.write_text('raise SystemExit(99)')
            config=private/'compose.prod.yml';config.write_text(json.dumps({'name':'vzljot-operations'}))
            with patch.object(guard,'ROOT',production):
                with self.assertRaisesRegex(RuntimeError,'generated restore'):guard.isolated_cli(private,'probe.py')
                config.write_text(json.dumps({'name':'vzljot-restore-012345abcdef'}))
                with self.assertRaisesRegex(RuntimeError,'outside generated'):guard.isolated_cli(production,'probe.py')
                with self.assertRaisesRegex(RuntimeError,'arguments'):guard.isolated_cli(private,'../probe.py')
                module.unlink();module.symlink_to(Path(__file__).resolve())
                with self.assertRaisesRegex(RuntimeError,'linked'):guard.isolated_cli(private,'probe.py')

    def test_linux_boundary_precedes_any_saved_image_or_production_access(self):
        with patch.object(guard.sys,'platform','darwin'),patch.object(guard,'compatibility') as proof:
            with self.assertRaisesRegex(RuntimeError,'Linux'):guard.execute(None,None,None,None,None)
            proof.assert_not_called()

    def test_failed_negative_probe_restores_original_bound_bytes_and_mode(self):
        with tempfile.TemporaryDirectory() as temporary:
            root=Path(temporary);file=root/'decision.json';file.write_bytes(b'original bound decision');file.chmod(0o444)
            commands=guard.Commands(root,root)
            with patch.object(commands,'cli',side_effect=RuntimeError('unexpected acceptance')):
                with self.assertRaises(RuntimeError):commands.file_probe('defer',file,b'changed',[])
            self.assertEqual(file.read_bytes(),b'original bound decision')
            self.assertEqual(file.stat().st_mode & 0o777,0o444)

    def test_private_archive_links_and_code_copies_do_not_modify_saved_inputs(self):
        with tempfile.TemporaryDirectory() as temporary:
            root=Path(temporary)/'saved';root.mkdir();private=Path(temporary)/'private';private.mkdir()
            for name in ('tools/operations/check.py','tools/discovery/check.py',
                         'backend/src/main/resources/inventory/activation-audit.sql',
                         'backend/src/main/resources/inventory/activation-source.sql'):
                file=root/name;file.parent.mkdir(parents=True,exist_ok=True);file.write_text('synthetic source')
            releases=[Path('artifacts/releases')/name for name in ('candidate','rollback','obsolete')]
            for release in releases:
                path=root/release;path.mkdir(parents=True);(path/'release.json').write_text('{}')
                (path/'image.tar').write_bytes(b'SYNTHETIC UNIT ARCHIVE');(path/'image.tar').chmod(0o444)
            proof_path=Path('artifacts/releases/proof.json');(root/proof_path).write_text('{}')
            state=Path('artifacts/releases/state.json');(root/state).write_text('{}')
            with patch.object(guard,'ROOT',root):
                sources=guard.copy_inputs(private,*releases,proof_path,{'stateFiles':{'before':str(state)}})
            self.assertEqual(len(sources),4)
            for release in releases:
                self.assertEqual((root/release/'image.tar').stat().st_ino,(private/release/'image.tar').stat().st_ino)
            (private/'tools/operations/check.py').write_text('private alteration')
            shutil.rmtree(private)
            self.assertEqual((root/'tools/operations/check.py').read_text(),'synthetic source')
            for release in releases:
                self.assertEqual((root/release/'image.tar').read_bytes(),b'SYNTHETIC UNIT ARCHIVE')
                self.assertEqual((root/release/'image.tar').stat().st_mode & 0o777,0o444)
                self.assertEqual((root/release/'image.tar').stat().st_nlink,1)


if __name__=='__main__':unittest.main()
