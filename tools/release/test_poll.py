import io
import tarfile
import tempfile
import unittest
from pathlib import Path
from unittest import mock

import poll

REPO = "owner/project"
WF = ".github/workflows/verify.yml"
SHA = "0123456789abcdef0123456789abcdef01234567"


def _run(**kw):
    r = {
        "event": "push",
        "head_branch": "main",
        "head_repository": {"full_name": REPO},
        "path": WF,
        "status": "completed",
        "conclusion": "success",
        "head_sha": SHA,
        "id": 7,
        "run_attempt": 1,
    }
    r.update(kw)
    return r


def _tar(names):
    buf = io.BytesIO()
    with tarfile.open(fileobj=buf, mode="w") as tf:
        for n in names:
            data = b"x" if n else b""
            info = tarfile.TarInfo(n)
            info.size = len(data)
            tf.addfile(info, io.BytesIO(data))
    buf.seek(0)
    return buf


class EligibleTest(unittest.TestCase):
    def test_ok(self):
        self.assertTrue(poll.eligible_run(_run(), REPO, "f" * 40))

    def test_bad(self):
        for bad in (_run(event="pull_request"), _run(conclusion="failure"),
                    _run(head_sha=SHA.upper()), _run(id=False),
                    _run(run_attempt=0), _run(head_sha="ab")):
            self.assertFalse(poll.eligible_run(bad, REPO, "f" * 40))
        self.assertFalse(poll.eligible_run(_run(), REPO, SHA))


class CandidatesTest(unittest.TestCase):
    def test_candidates(self):
        good = _run(id=9, run_attempt=2)
        name = f"frontend-{SHA}-9-2.tar"
        release = {"draft": False, "tag_name": "frontend-deploy-queue",
                   "assets": [{"name": name, "state": "uploaded"},
                              {"name": f"frontend-{SHA}-9-1.tar", "state": "uploaded"}]}
        runs = [good, _run(id=8, conclusion="failure"),
                _run(id=10, event="pull_request")]
        job = {"name": "Queue frontend production release", "head_sha": SHA, "conclusion": "success",
               "steps": [{"name": "Publish verified source", "conclusion": "success"}]}
        with mock.patch.object(poll, "github", side_effect=[release, {"workflow_runs": runs}, {"jobs": [job]}]) as gh:
            got = poll.candidates(REPO, "f" * 40)
        self.assertEqual([(commit, asset["name"]) for commit, asset in got], [(SHA, name)])
        self.assertTrue(gh.call_args.args[0].endswith("/actions/runs/9/attempts/2/jobs?per_page=100"))

        job["steps"][0]["conclusion"] = "skipped"
        with mock.patch.object(poll, "github", side_effect=[release, {"workflow_runs": runs}, {"jobs": [job]}]):
            self.assertEqual(poll.candidates(REPO, "f" * 40), [])


class ExtractTest(unittest.TestCase):
    def test_extract_ok(self):
        names = sorted(poll.INPUTS)
        with tempfile.TemporaryDirectory() as d:
            poll.extract(Path(d), _tar(names))
            self.assertEqual(sorted(p.name for p in Path(d).iterdir()), names)

    def test_extract_rejects(self):
        bad = [sorted(poll.INPUTS) + ["extra"], ["../x"], [next(iter(poll.INPUTS))] * 2]
        for names in bad:
            with tempfile.TemporaryDirectory() as d:
                with self.assertRaisesRegex(RuntimeError, "unexpected members"):
                    poll.extract(Path(d), _tar(names))
                self.assertEqual(list(Path(d).iterdir()), [])

    def test_extract_rejects_symlink(self):
        buf = io.BytesIO()
        with tarfile.open(fileobj=buf, mode="w") as tf:
            for n in poll.INPUTS - {"source.bundle"}:
                info = tarfile.TarInfo(n)
                info.size = 1
                tf.addfile(info, io.BytesIO(b"x"))
            link = tarfile.TarInfo("source.bundle")
            link.type = tarfile.SYMTYPE
            link.linkname = "x"
            tf.addfile(link)
        buf.seek(0)
        with tempfile.TemporaryDirectory() as d:
            with self.assertRaisesRegex(RuntimeError, "unexpected members"):
                poll.extract(Path(d), buf)
            self.assertEqual(list(Path(d).iterdir()), [])


if __name__ == "__main__":
    unittest.main()
