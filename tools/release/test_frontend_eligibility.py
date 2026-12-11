"""Tests for frontend_eligibility using real temporary Git repositories."""

from __future__ import annotations

import subprocess
import sys
import unittest
from pathlib import Path
from tempfile import TemporaryDirectory

sys.path.insert(0, str(Path(__file__).resolve().parent))

from frontend_eligibility import changed_paths, frontend_only  # noqa: E402

_ENV = {
    "GIT_AUTHOR_NAME": "t",
    "GIT_AUTHOR_EMAIL": "t@example.com",
    "GIT_COMMITTER_NAME": "t",
    "GIT_COMMITTER_EMAIL": "t@example.com",
}


class Repo:
    def __init__(self, root: Path) -> None:
        self.root = root
        self.git("init", "-q")
        self.git("config", "user.name", "t")
        self.git("config", "user.email", "t@example.com")

    def git(self, *args: str) -> str:
        import os

        env = dict(os.environ)
        env.update(_ENV)
        out = subprocess.run(
            ["git", *args], cwd=self.root, env=env,
            stdout=subprocess.PIPE, stderr=subprocess.PIPE, check=True,
        )
        return out.stdout.decode("utf-8")

    def write(self, rel: str, data: str = "x\n") -> None:
        p = self.root / rel
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_text(data, encoding="utf-8")

    def rm(self, rel: str) -> None:
        (self.root / rel).unlink()

    def commit(self, msg: str = "c") -> str:
        self.git("add", "-A")
        self.git("commit", "-q", "-m", msg)
        return self.git("rev-parse", "HEAD").strip()


class FrontendEligibilityTest(unittest.TestCase):
    def setUp(self) -> None:
        self._tmp = TemporaryDirectory()
        self.repo = Repo(Path(self._tmp.name))
        self.repo.write("backend/init.txt")
        self.repo.write("frontend/init.txt")
        self.base = self.repo.commit("base")

    def tearDown(self) -> None:
        self._tmp.cleanup()

    def test_frontend_only_commit(self) -> None:
        self.repo.write("frontend/app.js")
        head = self.repo.commit()
        self.assertTrue(frontend_only(changed_paths(self.repo.root, self.base, head)))

    def test_backend_deletion_blocks(self) -> None:
        self.repo.rm("backend/init.txt")
        self.repo.write("frontend/app.js")
        head = self.repo.commit()
        self.assertFalse(frontend_only(changed_paths(self.repo.root, self.base, head)))

    def test_rename_across_boundary_blocks(self) -> None:
        self.repo.git("mv", "backend/init.txt", "frontend/moved.txt")
        head = self.repo.commit()
        self.assertFalse(frontend_only(changed_paths(self.repo.root, self.base, head)))

    def test_empty_diff(self) -> None:
        self.assertEqual(changed_paths(self.repo.root, self.base, self.base), [])
        self.assertFalse(frontend_only([]))

    def test_space_and_utf8_filename(self) -> None:
        self.repo.write("frontend/sp ace\u00e9.txt")
        head = self.repo.commit()
        paths = changed_paths(self.repo.root, self.base, head)
        self.assertIn("frontend/sp ace\u00e9.txt", paths)
        self.assertTrue(frontend_only(paths))

    def test_nonancestor_fails(self) -> None:
        self.repo.write("frontend/a.txt")
        side = self.repo.commit()
        self.repo.git("checkout", "-q", self.base)
        self.repo.write("frontend/b.txt")
        main = self.repo.commit()
        with self.assertRaises(RuntimeError):
            changed_paths(self.repo.root, side, main)


if __name__ == "__main__":
    unittest.main()
