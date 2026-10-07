from pathlib import Path
import tempfile
import unittest

import compose_runtime as runtime
import release_preflight
import recovery_install
import backup


class RuntimeComposeTest(unittest.TestCase):
    def test_shared_explicit_project_and_override_order_includes_persistent_release(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary).resolve();(root/'deploy').mkdir()
            self.assertNotIn(str(root/runtime.RELEASE_OVERLAY),runtime.compose(root))
            (root/'deploy/compose.homeserver.yml').write_text('SYNTHETIC HOST CONFIGURATION')
            (root/runtime.RELEASE_OVERLAY).write_text('SYNTHETIC RELEASE CONFIGURATION')
            expected = runtime.compose(root)
            self.assertEqual(['docker','compose','--project-name',runtime.PROJECT],expected[:4])
            self.assertEqual([str(root/'compose.prod.yml'),str(root/'deploy/compose.homeserver.yml'),str(root/runtime.RELEASE_OVERLAY)],
                             [expected[i+1] for i,value in enumerate(expected) if value=='-f'])
            self.assertEqual(expected,release_preflight.compose(root));self.assertEqual(expected,recovery_install.compose(root))
            self.assertIs(backup.compose,runtime.compose)

    def test_linked_overrides_and_nonfile_overrides_refuse_instead_of_silently_omitting(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary).resolve();(root/'deploy').mkdir()
            path = root/runtime.RELEASE_OVERLAY;path.symlink_to(root/'missing')
            with self.assertRaisesRegex(ValueError,'Linked'): runtime.compose(root)
            path.unlink();path.mkdir()
            with self.assertRaisesRegex(ValueError,'not a file'): runtime.compose(root)


if __name__=='__main__': unittest.main()
