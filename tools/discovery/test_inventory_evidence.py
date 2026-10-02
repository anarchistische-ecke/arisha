import json
from pathlib import Path
import subprocess
import tempfile
import unittest
import zipfile
from capture_inventory_evidence import extract_adapter, private_environment, public_summary, ROOT, JAVA


class InventoryEvidenceBoundaryTest(unittest.TestCase):
    def test_public_report_cannot_forward_source_rows_queries_or_unexpected_nested_fields(self):
        secret='synthetic-source-value'
        report={'capabilityApproved': True,'mappingReviewed': True,'published': True,'password': secret,
            'projections': [{'index': 0,'status': 'COLLECTED','expectedTypesMatched': True,'query': secret,'columns': [{'label': secret}]}],
            'capture': {'status': 'VALIDATED_READ_ONLY','snapshot': secret,'counts': {'devices': 2,'addresses': True,'notes': secret,'schemes': 10001},'errorMessage': secret},
            'projectionFailure': {'status':'UNAVAILABLE','reasonCode':'INVENTORY_SCHEMA_CHANGED','message':secret},
            'dateConversions': {'Equip': {'rows': secret,'fields': {'TimeLastChecking': {'matchedLocalDateTimeCount': 2,'rawDate': secret,'nullCount': True},'password': secret}}}}
        summary=public_summary(report)
        self.assertNotIn(secret,json.dumps(summary))
        self.assertEqual(summary['capture']['counts'],{'devices':2})
        self.assertFalse(summary['capabilityApproved']);self.assertFalse(summary['mappingReviewed']);self.assertFalse(summary['published'])
        self.assertIsNone(summary['dateConversions']['Equip']['rows'])
        self.assertEqual(summary['dateConversions']['Equip']['fields']['TimeLastChecking'],{'matchedLocalDateTimeCount':2})

    def test_private_environment_accepts_literal_special_characters_and_rejects_injection(self):
        self.assertEqual(private_environment(['OTHER=ignored','VZLJOT_SQL_PASSWORD=$# synthetic','VZLJOT_SQL_HOST=fixture']),
            'VZLJOT_SQL_PASSWORD=$# synthetic\nVZLJOT_SQL_HOST=fixture\n')
        for value in ['VZLJOT_SQL_PASSWORD=x\nOTHER=value','VZLJOT_SQL_PASSWORD=x\rOTHER=value','VZLJOT_SQL_PASSWORD=x\0']:
            with self.assertRaises(ValueError):private_environment([value])

    def test_image_extraction_is_bounded_to_classes_and_jars_and_rejects_traversal(self):
        with tempfile.TemporaryDirectory() as temp:
            folder=Path(temp);jar=folder/'app.jar';target=folder/'valid'
            with zipfile.ZipFile(jar,'w') as z:
                z.writestr('BOOT-INF/classes/ru/vzljot/platform/inventory/MssqlInventoryGateway.class',b'fixture')
                z.writestr('BOOT-INF/lib/driver.jar',b'fixture');z.writestr('META-INF/ignored',b'ignored')
            extract_adapter(jar,target)
            self.assertTrue((target/'lib/driver.jar').is_file());self.assertFalse((target/'META-INF').exists())
            for name in ['BOOT-INF/classes/../../escape','BOOT-INF/lib/subdir/driver.jar','BOOT-INF/lib/driver.txt']:
                with zipfile.ZipFile(jar,'w') as z:z.writestr(name,b'fixture')
                with self.assertRaises(ValueError):extract_adapter(jar,folder/'invalid')
            with zipfile.ZipFile(jar,'w') as z:z.writestr('META-INF/empty',b'fixture')
            with self.assertRaises(ValueError):extract_adapter(jar,folder/'empty')

    def test_probe_compiles_and_serializes_fixture_records_without_exposing_exception_messages(self):
        # Full gate packages the application before running discovery tests.
        jars=list((ROOT/'backend/target').glob('operations-platform-*.jar'))
        self.assertEqual(len(jars),1,'Run after the required backend build')
        with tempfile.TemporaryDirectory() as temp:
            folder=Path(temp);extract_adapter(jars[0],folder)
            harness=folder/'InventoryEvidenceFixture.java'
            harness.write_text('''import java.util.*;
public class InventoryEvidenceFixture {
    public record Value(String name, List<String> rows) {}
    public static void main(String[] args) throws Exception {
        var fields=new LinkedHashMap<String,Object>();
        fields.put("record",new Value("fixture\\n\\\"\\\\",List.of("value")));
        fields.put("failure",InventoryMappingEvidence.failure(new IllegalStateException("private source value")));
        System.out.println(InventoryMappingEvidence.json(fields));
    }
}''')
            subprocess.run(['javac','--release','21','-cp',str(folder/'lib/*'),'-d',str(folder),str(JAVA),str(harness)],check=True,capture_output=True)
            result=subprocess.check_output(['java','-cp',str(folder)+':'+str(folder/'lib/*'),'InventoryEvidenceFixture'],text=True)
            parsed=json.loads(result)
            self.assertEqual(parsed['record']['name'],'fixture\n"\\')
            self.assertEqual(parsed['failure']['reasonCode'],'NATIVE_INVENTORY_PROBE_FAILED')
            self.assertNotIn('private source value',result)


if __name__=='__main__':unittest.main()
