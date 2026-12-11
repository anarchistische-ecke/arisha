"""Decide whether a commit range only touches frontend files."""

from __future__ import annotations

import argparse
import os
import re
import subprocess
import sys
from pathlib import Path

_HEX40 = re.compile(r"^[0-9a-f]{40}$")
_ZERO = "0" * 40


def frontend_only(paths: list[str]) -> bool:
    return bool(paths) and all(
        path.startswith("frontend/") and all(segment not in ("", ".", "..") for segment in path.split("/"))
        for path in paths
    )


def _git(root: Path, *args: str) -> subprocess.CompletedProcess[bytes]:
    return subprocess.run(
        ["git", *args],
        cwd=os.fspath(root),
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
        check=False,
    )


def changed_paths(root: Path, before: str, after: str) -> list[str]:
    for oid in (before, after):
        if not _HEX40.fullmatch(oid):
            raise ValueError(f"invalid object id: {oid!r}")
    if before == _ZERO or after == _ZERO:
        return []
    if before == after:
        return []
    for oid in (before, after):
        if _git(root, "rev-parse", "--verify", "--quiet", oid).returncode != 0:
            raise RuntimeError(f"missing git object: {oid}")
    anc = _git(root, "merge-base", "--is-ancestor", before, after)
    if anc.returncode != 0:
        raise RuntimeError(f"{before} is not an ancestor of {after}")
    out = _git(root, "diff", "--name-only", "--no-renames", "-z", before, after, "--")
    if out.returncode != 0:
        raise RuntimeError(out.stderr.decode("utf-8", "replace").strip())
    parts = out.stdout.split(b"\0")
    return [os.fsdecode(p) for p in parts if p]


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("before")
    parser.add_argument("after")
    parser.add_argument("--root", default=Path(__file__).resolve().parents[2])
    args = parser.parse_args(argv)
    try:
        paths = changed_paths(Path(args.root), args.before, args.after)
        result = frontend_only(paths)
    except (ValueError, RuntimeError, OSError) as exc:
        print(f"error: {exc}", file=sys.stderr)
        return 1
    sys.stdout.write("true\n" if result else "false\n")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
