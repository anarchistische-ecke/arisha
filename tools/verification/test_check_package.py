import hashlib
import json
from pathlib import Path
import tempfile
import unittest
import zipfile
from check_package import check

CONFIG=b'''enabled: ${VZLJOT_INVENTORY_ENABLED:false}
enabled: ${OUTBOX_DISPATCH_ENABLED:false}
enabled: ${VZLJOT_SQL_ENABLED:false}
vzljot-write-enabled: false
'''


class PackageGateTests(unittest.TestCase):
    def setUp(self):
        temporary=tempfile.TemporaryDirectory();self.addCleanup(temporary.cleanup)
        self.root=Path(temporary.name);self.jar=self.root/'synthetic.jar';self.evidence=self.root/'source.json'
        self.resources={'application.yml':CONFIG,'db/migration/V17__synthetic.sql':b'SYNTHETIC SQL'}
        self.classes={'example/Pilot.class':b'SYNTHETIC BYTECODE'}
        source={'backend/src/main/resources/'+name:hashlib.sha256(value).hexdigest() for name,value in self.resources.items()}
        source['backend/src/main/java/example/Pilot.java']=hashlib.sha256(b'SYNTHETIC SOURCE').hexdigest()
        self.evidence.write_text(json.dumps(source));self.write()

    def write(self,extra=None,missing=None):
        with zipfile.ZipFile(self.jar,'w') as jar:
            for name,value in (self.resources|self.classes|(extra or {})).items():
                if name!=missing:jar.writestr('BOOT-INF/classes/'+name,value)

    def test_backend_gate_jar_binds_resources_and_classes_without_runtime_images(self):
        result=check(self.jar,self.evidence)
        self.assertEqual('PASS',result['result']);self.assertEqual(2,result['runtimeResources'])
        self.assertEqual(1,result['topLevelClasses']);self.assertEqual(0,result['packagedStaticFiles'])
        self.assertFalse(result['runtimeImagesAccessed'])
        self.assertEqual(hashlib.sha256(self.jar.read_bytes()).hexdigest(),result['jarSha256'])

    def test_missing_backend_members_or_ungated_static_payload_refuse(self):
        for missing in ('db/migration/V17__synthetic.sql','example/Pilot.class'):
            self.write(missing=missing)
            with self.assertRaises(ValueError):check(self.jar,self.evidence)
        self.write(extra={'static/index.html':b'UNVERIFIED FRONTEND'})
        with self.assertRaisesRegex(ValueError,'frontend differs'):check(self.jar,self.evidence)
