# Offline password policy — 2 October 2026

All new application credentials use one server policy: bootstrap provisioning,
administrator creation/reset and personal password change. It requires 12–1024
Unicode code points, rejects whitespace-only or malformed Unicode strings, and
rejects exact matches in the bundled common-password snapshot with HTTP 422 /
`PASSWORD_COMPROMISED`. Case, leading/trailing whitespace and Unicode are preserved
in accepted passwords; no normalization, trimming or case-folding occurs.
Ordinary login and reauthentication do not revalidate existing credentials.
Forced rotation after creation/reset remains enforced.

## Corpus and provenance

The source is the public
[SecLists xato top-one-million list](https://github.com/danielmiessler/SecLists/blob/bd8f9b5501f9257e9d39c733540e793602c3da6f/Passwords/Common-Credentials/xato-net-10-million-passwords-1000000.txt),
pinned to commit `bd8f9b5501f9257e9d39c733540e793602c3da6f`. Its bytes were downloaded
over verified HTTPS on 2 October 2026; source SHA-256 is
`424a3e03a17df0a2bc2b3ca749d81b04e79d59cb7aeec8876a5a3f308d0caf51`.
The upstream MIT license is retained inside the application resources.

The million source rows yield **999,996 distinct nonempty entries**, removing one
empty row and three duplicates. **46,296** distinct entries satisfy the new
12–1024-code-point length rule, so a length-only check would permit them.
The application packages sorted, fixed-width 32-byte SHA-256 corpus hashes in
`backend/src/main/resources/security/passwords/blocked-sha256.bin`, with no
plaintext source list. Its 31,999,872 bytes have SHA-256
`ff2318ec55e202878ad390b8c87f7953254ac2f7d866f34167e61436762dbac4`.
`manifest.json` records the source, counts, format and checksum.

This is a finite common-password snapshot, not the entire Have I Been Pwned
corpus or proof that an unlisted password has never been compromised. No
application password, hash prefix or complete user hash leaves the application
for screening. The running policy has no HTTP client/download path and needs no
API key. Argon2id remains the credential-storage algorithm; SHA-256 is used only
to search the public corpus. Existing stored hashes are never scanned or replaced.

## Integrity, state and recovery

Startup verifies the manifest format, nonzero bounded count, exact binary size,
checksum, sorted order and uniqueness. Missing/corrupt resources prevent startup;
there is no bypass flag or online fallback. The compact index uses about 32 MB
per application instance and binary search, with no per-request file/network I/O.

A rejected change preserves the existing password, sessions and forced-change
state. Rejected administrator creation/reset does not consume its one-use proof,
create/mutate an account, revoke sessions or publish a History/outbox event.
Errors give a generic explanation and never return the supplied password/hash.
Password-bearing DTO/bootstrap diagnostics are redacted.

The full verification gate includes the corpus builder's regressions and
mandatory PostgreSQL regressions for these API flows. Browser rotation tests
exercise an offline-list rejection followed by a successful replacement.
The isolated HTTPS restore supports `--password-policy` together with `--users
--metrics --https-workflow`, checking creation/reset/rotation rejection and
preserved account/session/proof state. All fixture mutations occur only in the
disposable restored database. The corpus travels inside the saved application
image/source archive, so restoration needs no third-party service.

## Updating the snapshot

Select a reviewed public source revision, verify its license and independently
record the plaintext source SHA-256. Download only public corpus bytes, never
derive a refresh request from a production password or hash. Build locally:

```sh
python3 tools/security/build_password_blocklist.py \
  --source /path/to/public-corpus.txt \
  --expected-sha256 EXPECTED_PUBLIC_CORPUS_SHA256 \
  --source-url https://public.example/pinned-corpus.txt \
  --source-version REVIEWED_SOURCE_REVISION \
  --output backend/src/main/resources/security/passwords
```

Review count/checksum/license/provenance changes and retain the applicable license.
The builder preserves password bytes, validates UTF-8 and source checksum,
deduplicates entries and emits the deterministic sorted index. Its maximum of
two million unique entries bounds memory; a larger dataset requires a reviewed
implementation/benchmark change. Run the full gate, build and save a new image,
and perform the encrypted recovery workflow as for other releases. Updating
the list does not rewrite existing credentials. Named ownership and a refresh
cadence remain part of operations/departmental acceptance; no scheduled external
download or independent password-audit service is configured.
