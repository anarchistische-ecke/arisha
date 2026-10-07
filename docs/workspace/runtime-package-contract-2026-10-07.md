# Source-bound runtime package inspection — 7 October 2026

The builder and retained-release preflight previously checked the complete
frontend, application configuration and a fixed V16 migration/two control-class
presence list. That list did not cover V17, additional profiles, activation SQL,
password corpus/license/manifest or newly introduced source classes. Package
inspection now derives the runtime contract from each release's independently
verified Git/gate/source archive map.

All files under `backend/src/main/resources` must match their packaged names and
SHA-256 exactly. The current source has twenty-six resources, including seventeen
versioned migrations, the dev repeatable migration, all three profiles, activation
predicates and the password policy corpus/manifest/license. Missing, changed or
additional runtime resources fail inspection. Configuration retains its separate
hash/error classification and all existing default-off safety requirements.
The complete built frontend still has its own exact manifest, with missing,
changed and additional files refused.

Every top-level Java source path must have its compiled class in the package.
The current source has 128 top-level classes, including `PilotCaptureExecutor`.
Extra top-level classes fail; compiler-generated nested/anonymous classes are
allowed only under a declared source outer class, which must itself be present.
This is class membership verification; compiled bytecode is not compared with
cross-platform compiler output. Existing trusted source/build inputs, immutable
image/revision and JAR/hash binding remain necessary. Duplicate/traversing/
noncanonical archive names and declared oversized members fail before body checks.

The candidate and fallback each use their own validated source contract. An older
reviewed fallback must prove its own profiles/migrations/classes and is not forced
to contain features introduced only by a new candidate. The general default-off,
runtime user/entrypoint and native/compatibility safeguards still apply. No stored
release manifests or legacy source archive bytes are rewritten by this change.

## Gate and verification scope

The ordinary full gate now runs `tools/verification/check_package.py` against its
actual newly compiled backend JAR and frozen source map before browser startup.
This gate JAR is backend-only: the existing gate builds `frontend/dist` separately
and serves that exact build to browser checks. It must contain zero unexpected
static files. Linux Docker build/preflight continue to require the complete
packaged frontend map, in addition to all backend resources/classes.
The new retained `packaged-runtime-contract.log` records actual resource/class
counts, JAR hash and explicit backend-only scope. No runtime image is used for
this local package check.

Eighteen build/resource tests and twenty preflight/runtime tests pass against
actual synthetic Git/JAR/image-metadata fixtures. Six new build cases cover all
migration/profile/audit/password policy resource bytes, missing V17 and capture
classes, extra resources/classes, compiler nested classes, unsafe/duplicate names,
invalid source contracts and independent legacy release membership. A new
preflight case verifies both candidate and fallback resource refusals before any
successful plan. Eight verification-tool tests pass, including two new backend
JAR cases for missing runtime members and unexpected ungated static payloads.
Docker commands in these fixture cases remain stubs; no real application image,
source capture, backup or key is transferred to or executed on the Mac.

The final complete gate and committed code-only source package are recorded below
once terminal and independently reconciled. Actual Linux build/save/JAR inspection,
saved-image migration/rollback/load, release/recovery installation integration and
external owner/host/remote acceptance remain open in the full ledger. The server
remains unavailable and no SSH or production connection is attempted.
