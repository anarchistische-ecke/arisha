# Offline synthetic HTTPS CA renewal — 7 October 2026

## Scope and prerequisite

The recovery preflight accepts an expired HTTPS intermediate only when the
retained root is currently valid, both certificate/key pairs match, and the
intermediate's original chain verifies at issuance. Existing OpenSSL tests prove
that classification and refuse expired roots, future intermediates, wrong keys
and foreign chains. They did not prove that the pinned public Caddy process
actually renews the intermediate while preserving the client root.

This rehearsal now proves that behavior using the unchanged pinned public image
`sha256:6aeddd44c3078b0f9a35206472a11420648a79c184603ef95957d0a20044cb2b` and freshly generated synthetic certificates/keys.
It runs on the local Docker engine, with an owned public proxy, private temporary
backup fixture, volume and network, and a random HTTPS port bound to loopback.
The proxy serves a fixed synthetic response. No application image, SQL Server,
real backup, retained certificate/key, production database or server connection
is used. It does not prove application/database restore, installation, backup,
scheduler or replacement-host recovery. All real material remains on Linux.

Code at `732b8c4900075a3ab54153c7b6cceda6167ba385` is unchanged from full gate
`20261007T105154Z-bigwork-verify-b24f6c709261` (364 backend tests, zero skips,
314 operations, 119 frontend, 14 Chromium and all remaining checks).
Independent comparison matches every non-document source hash to that gate.
All 532 current source names/hashes remain fixed throughout the rehearsal.
There is no application source change and no new full-gate claim.

## Actual renewal and trust checks

The complete ten-file synthetic backup passes the actual private archive
extraction/content/certificate preflight before Docker startup, reporting two
verified key pairs and `intermediateRenewalRequired=true`. The dump and runtime
image identity are synthetic placeholders; neither is restored or loaded.
The intermediate expired on 6 October 2026; the still-valid root was issued
before its historical validity interval.

The generated public proxy is created but not started. The exact extracted
Caddy data is copied into its owned data volume; root certificate/key and expired
intermediate bytes are checked before startup. The actual Caddy log records a
negative intermediate lifetime, renewal and successful local leaf issuance.
Trusted HTTPS becomes available in 0.680 seconds;
this is a local proxy-only observation, not an application/full-host RTO.

Caddy issues a new intermediate valid through 14 October and serves a leaf
valid for twelve hours. The original root certificate and private-key bytes
remain unchanged. The leaf and intermediate actually returned by the TLS wire
are inspected with OpenSSL; the served intermediate matches the newly stored
certificate. The leaf verifies for `synthetic.invalid` to the original backed-up
root, with no alternate trust or disabled validation. The live runner compares
root-key hashes before/after startup and restart without retaining private keys.

A request with an unrelated valid root is refused with curl exit 60. An unknown
SNI name is refused during handshake (curl exit 35); independent certificate
verification also refuses that name with a hostname mismatch. Successful HTTPS
continues after an actual proxy restart using the same original client root.
Both the renewed intermediate and original root stay unchanged across restart.
The original backup fixture's root/key/expired intermediate bytes are untouched.

## Independent evidence and cleanup

The independent audit reopens all nine retained public certificates and proves:

- The old intermediate is expired now but chains successfully at issuance.
- The renewed intermediate is currently trusted by the original root.
- The served leaf chains to that root and refuses the wrong hostname/valid foreign root.
- Root bytes match original, renewed and restarted copies; the renewed and served/restarted intermediate match.
- One expired-intermediate renewal and two process startups are present in the actual proxy log.
- Source hashes are unchanged, every owned container/volume/network from all three attempts is absent, and no private key material is retained.

The initial successful proof and a stricter negative-probe attempt are preserved.
The latter incorrectly expected curl's certificate-validation exit for an unknown
SNI name; the actual proxy had already refused the handshake. The final runner
accepts either documented TLS refusal stage for that name and still requires
exit 60 for the valid foreign root. Independent OpenSSL hostname verification
provides the direct certificate-name refusal. No successful response is accepted
for either negative case, and no application condition or trust requirement is
relaxed.

The live runner removes its private generated keys/plaintext and owned Docker
resources after success and failure. The retained directory contains public
certificates, metadata, source hashes, logs, runner and independent auditor only:
`artifacts/deployment/offline-ca-renewal-20261007`.

- Terminal report SHA-256: `a7239a002dc6bd4cff89cc11c4649c967dc27b57636e15042448ba892eb6e62a`.
- Independent audit SHA-256: `091c3d03261389a23775b53ebad24d666be74db0bd7c268c8ecd5c107ad640a3`.
- Actual proxy log SHA-256: `02178db1c1d2f036a68804bcd2e16adbfecb5ddb1787a6f9222d8cc42d24163a`.
- Final runner SHA-256: `24b5d6d097664605c527808aae33e9c945dab0d681d3e63eb58a3fd8bc6f2126`.
- Original public root SHA-256: `1ad7ab2558ab836ee11b72c0ab1d03a28d8c7054a1019f3f9e342b1fee7b56cf`.
- Renewed intermediate SHA-256: `aa7906e9e382e1dd16be4edb0e8117171d6936263b721e40938df240f6fafddb`.

This closes the offline public-proxy renewal prerequisite. The unavailable server
still gates actual retained-material bundle/restore/install/release integration,
measured full-host recovery and the month-sized saved-image load run. External
replacement-host/browser trust, source/business review and remote/recipient
requirements remain open in the [execution ledger](remaining-engineering-goal-2026-10-05.md).
The full objective stays active; no production connection or excluded later-phase
implementation occurred.
