"""Unit tests for inspect_staging_copy.inspect_copy using in-memory fixtures."""
import json
import unittest
from urllib.parse import parse_qs, urlparse

from inspect_staging_copy import inspect_copy
from read_staging_events import ExportError

BOOK = "book-xyz-123"
UUID_A = "3f2b6c4e-8a1d-4f5e-9c7b-2d4e6f8a0b1c"
UUID_B = "9a0b1c2d-3e4f-4a5b-8c6d-7e8f9a0b1c2d"
TITLE = "Текущее состояние УУТЭ"
HEADER = ["_app_uute_id", "_app_version", "_app_sync_status", "_app_projected_at"]


def val(s):
    return {"userEnteredValue": {"stringValue": s}}


def meta(cols, titles):
    sheets = [{"properties": {"sheetId": i, "title": t,
                               "gridProperties": {"rowCount": 6, "columnCount": cols}}}
              for i, t in enumerate(titles)]
    return {"spreadsheetId": BOOK, "sheets": sheets}


def rows(*data):
    return [{"values": [val(c) for c in r]} for r in data]


def resp(data, book=BOOK, start=52):
    return {"spreadsheetId": book, "sheets": [{
        "properties": {"sheetId": 0, "title": TITLE,
                       "gridProperties": {"rowCount": 6, "columnCount": 56}},
        "data": [{"startColumn": start, "rowData": data}]}]}


class FakeFetch:
    def __init__(self, meta_obj, data_obj):
        self.meta_obj, self.data_obj, self.paths = meta_obj, data_obj, []

    def __call__(self, path):
        self.paths.append(path)
        return self.meta_obj if len(self.paths) == 1 else self.data_obj


class TestInspectStagingCopy(unittest.TestCase):
    def test_paged_scan_detects_duplicates_across_batches(self):
        metadata = meta(56, [TITLE])
        first = resp(rows(HEADER, [UUID_A, "0"]))
        second = resp(rows([UUID_A.upper(), "0"]))
        for response in (metadata, first, second):
            response["sheets"][0]["properties"]["gridProperties"]["rowCount"] = 501
        second["sheets"][0]["data"][0]["startRow"] = 500
        pages = iter([metadata, first, second])
        paths = []

        def fetch(path):
            paths.append(path)
            return next(pages)

        report = inspect_copy(fetch, BOOK, 0)
        self.assertEqual(report["boundRows"], 2)
        self.assertEqual(report["duplicateIds"], 1)
        self.assertEqual(report["status"], "REVIEW_REQUIRED")
        self.assertEqual([parse_qs(urlparse(path).query)["ranges"] for path in paths[1:]],
                         [["'Текущее состояние УУТЭ'!BA1:BD500"], ["'Текущее состояние УУТЭ'!BA501:BD501"]])

    def test_scan_rejects_structural_drift(self):
        for defect in ("columns", "height", "offset", "tab"):
            with self.subTest(defect=defect):
                page = resp(rows(HEADER))
                sheet = page["sheets"][0]
                if defect == "columns":
                    sheet["data"][0]["rowData"][0]["values"].append(val("extra"))
                elif defect == "height":
                    sheet["properties"]["gridProperties"]["rowCount"] = 5
                elif defect == "offset":
                    sheet["data"][0]["startRow"] = 1
                else:
                    sheet["properties"]["sheetId"] = 2
                with self.assertRaises(ExportError):
                    inspect_copy(FakeFetch(meta(56, [TITLE]), page), BOOK, 0)

    def test_fresh_single_tab(self):
        fetch = FakeFetch(meta(52, [TITLE]), resp([]))
        rep = inspect_copy(fetch, BOOK, 0)
        self.assertEqual(rep["status"], "REVIEW_REQUIRED")
        self.assertEqual(rep["headings"], "MISSING")
        self.assertEqual(rep["eventTab"], "MISSING")
        self.assertEqual(len(fetch.paths), 1)

    def test_structure_present_and_ranges(self):
        metadata = meta(56, [TITLE, "Issues", "_sync_events"])
        metadata["sheets"][2]["properties"]["hidden"] = True
        data = rows(HEADER, [UUID_A, "0", "sensitive-status"])
        data[1]["values"][1] = {"userEnteredValue": {"numberValue": 0}}
        fetch = FakeFetch(metadata, resp(data))
        rep = inspect_copy(fetch, BOOK, 0)
        self.assertEqual(rep["status"], "STRUCTURE_PRESENT")
        self.assertEqual(rep["boundRows"], 1)
        out = json.dumps(rep, ensure_ascii=False)
        self.assertNotIn(UUID_A, out)
        self.assertNotIn(BOOK, out)
        self.assertNotIn("sensitive-status", out)
        data_path = fetch.paths[1]
        q = parse_qs(urlparse(data_path).query)
        self.assertEqual(q["ranges"], ["'Текущее состояние УУТЭ'!BA1:BD6"])

    def test_review_required_defects(self):
        data = rows(HEADER,
            [UUID_A, "0", "ok", "t"],
            [UUID_A.upper(), "1", "ok", "t"],
            ["=1+1", "0", "ok", "t"],
            [UUID_B, "01", "ok", "t"],
        )
        data[3]["values"][0] = {"userEnteredValue": {"formulaValue": "=1+1"}}
        data.append({"values": [{}, {}, val("orphan")]})
        fetch = FakeFetch(meta(56, [TITLE, "_sync_events"]), resp(data))
        rep = inspect_copy(fetch, BOOK, 0)
        self.assertEqual(rep["status"], "REVIEW_REQUIRED")
        self.assertEqual(rep["boundRows"], 2)
        self.assertEqual(rep["duplicateIds"], 1)
        self.assertEqual(rep["invalidRows"], 3)
        self.assertEqual(rep["eventTab"], "VISIBLE")

    def test_export_errors(self):
        for bad in (resp(rows(HEADER), book="other"), resp(rows(HEADER), start=51)):
            fetch = FakeFetch(meta(56, [TITLE]), bad)
            with self.assertRaises(ExportError):
                inspect_copy(fetch, BOOK, 0)


if __name__ == "__main__":
    unittest.main()
