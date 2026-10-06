# Reusable release source preparation — 6 October 2026

The full verification command now retains `tested-source-hashes.json` before
running tests, `expected-static.json` after the frontend build, and a final
`workspace-comparison.json`. A successful gate requires the complete source
mapping to remain unchanged, including added/deleted files. Ignored local
configuration, credentials, build output and artifacts are excluded by Git;
the ignore rules themselves are part of the tested source. Linked source/build
members are refused. The hosted workflow already retains the gate directory on
success and failure, so these records are retained with its other diagnostics.

`tools/operations/release_source.py` prepares a committed source release from an
exact forty-character commit and a successful retained full gate. It compares
every archived Git blob against the tested hashes and requires identical member
sets. Uncommitted additions cannot be silently dropped from the release. Gate
success and source MATCH are required; source links, unsafe paths, missing static
entrypoints, changed evidence and an existing output directory are refused.

Preparation produces:

- `source.tar.gz`: the exact pinned commit, validated against the gate.
- `source.bundle`: retained Git history; consumers must check out the manifest's
  exact commit rather than assume the bundle's default HEAD is the candidate.
- `verification.tar.gz`: retained full-gate evidence.
- `expected-static.json`: the built frontend file hashes.
- `source-manifest.json`: commit/gate identities, member counts and SHA-256 for
  all four artifacts, with `nativeActivationAllowed=false`.

The source snapshot is independent of subsequent working-tree edits. Preparation
does not build a runtime image, deploy, change source configuration or approve
native registration. Application images, real recovery material and source
records remain on Linux. The source/evidence preparation can run on the developer
machine because it packages code and synthetic verification data only.

Example of the actual preparation against the retained startup-initialization
gate (the output is reserved and a repeated command will refuse to overwrite it):

```sh
python3 tools/operations/release_source.py \
  --source-commit 7eb0467f0db1a1476d780e71b4f55cc1517d8636 \
  --verification artifacts/verification/20261006T124211Z-bigwork-verify-2f95719c8e8d \
  --output artifacts/deployment/release-source-proof-20261006
```

Four verification tests cover source mutation/addition/deletion, ignored private
files and source/build links. Seven real-Git preparation tests cover exact archive
and cloned-bundle identity, incomplete or changed gates, source drift/uncommitted
members, linked Git blobs, unsafe metadata and output preservation. Source `d6d2cc089c543f5c1d01a5ede16ac7bacdb7caed` passed full gate
`20261006T141559Z-bigwork-verify-5d7780d2142a`: 340 backend tests (zero skips),
119 frontend, 14 Chromium, 146 discovery, 127 operations and six verification
checks, plus contract/lint/build/security/runtime-role checks, source MATCH.
The actual CLI then prepared all 487 committed source members and three static
hashes into `artifacts/deployment/release-source-candidate-20261006`.
Its source archive SHA-256 is
`ca811302d290f245aabca5337fce1bcc9326986a1be69f4751eeb436f0d43dd5`;
Git bundle SHA-256 is
`a4cb788fd4e9ba73d2ec739b45b0fc2666578551b03d2ac30d1123c24e1a67d0`;
verification archive SHA-256 is
`71f1af7638c87e2c3851783603535ac108af4d70b01bcb66ea9efd0c1282e7c5`.
These are source/evidence preparation results, not a saved or deployed image.

Reusable Linux build/save/inspection, general deployment/rollback automation and
measured bootstrap remain open. Hosted runs and branch protection still require
a Git remote and administration access. The preparation tool closes no wider
source, business or Phase 1 acceptance gate.
