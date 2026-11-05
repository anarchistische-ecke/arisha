from pathlib import Path
import unittest
from unittest.mock import patch

import inventory_image_upgrade_drill as drill


class UpgradeDrillBoundaryTest(unittest.TestCase):
    def test_linux_boundary_precedes_image_access_or_resource_creation(self):
        with patch.object(drill.sys,'platform','darwin'),patch.object(drill,'compatibility') as proof:
            with self.assertRaisesRegex(RuntimeError,'Linux'):
                drill.execute(*([Path('unused')]*6))
            proof.assert_not_called()


if __name__=='__main__':unittest.main()
