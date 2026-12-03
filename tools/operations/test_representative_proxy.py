import gzip
import json
import unittest

from representative_proxy import check_detail_encoding


PAYLOAD = {"detail": "x" * 5000, "devices": [{"id": i, "name": "d" * 100} for i in range(200)]}


def make_request():
    body = json.dumps(PAYLOAD).encode("utf-8")
    gz = gzip.compress(body)

    def request(path, accepts_gzip, authenticated):
        if not authenticated:
            return (401, {"content-type": "text/plain"}, b"unauthorized")
        headers = {"content-type": "application/json", "vary": "Accept-Encoding"}
        if accepts_gzip:
            headers["content-encoding"] = "gzip"
            return (200, headers, gz)
        return (200, headers, body)

    return request, len(body), len(gz)


class TestDetailEncoding(unittest.TestCase):
    def setUp(self):
        self.request, self.plain_size, self.gz_size = make_request()

    def test_reduced_bytes_for_both_keys(self):
        seen = []

        def request(path, accepts_gzip, authenticated):
            seen.append((path, accepts_gzip, authenticated))
            return self.request(path, accepts_gzip, authenticated)

        result = check_detail_encoding(request, "/detail")
        for key in ("detail", "devices"):
            self.assertEqual(result[key], {"identityBytes": self.plain_size, "gzipBytes": self.gz_size})
            self.assertLess(result[key]["gzipBytes"], result[key]["identityBytes"])
        self.assertEqual(seen, [(path, gzip_requested, authenticated)
                        for path in ("/detail", "/detail/devices")
                        for gzip_requested, authenticated in ((False, True), (True, True), (True, False))])

    def test_mutations_refused(self):
        request, _, _ = make_request()
        def missing_vary(path, accepts_gzip, authenticated):
            status, headers, data = request(path, accepts_gzip, authenticated)
            headers.pop("vary", None)
            return status, headers, data

        def wrong_gzip(path, accepts_gzip, authenticated):
            status, headers, data = request(path, accepts_gzip, authenticated)
            return status, headers, gzip.compress(b"{}") if accepts_gzip and authenticated else data

        def anonymous_ok(path, accepts_gzip, authenticated):
            return request(path, accepts_gzip, True)

        cases = [
            ("missing_vary", missing_vary),
            ("wrong_json_in_gzip", wrong_gzip),
            ("anonymous_200", anonymous_ok),
        ]
        for name, fn in cases:
            with self.subTest(name=name):
                with self.assertRaises(RuntimeError):
                    check_detail_encoding(fn, "detail")


if __name__ == "__main__":
    unittest.main()
