# Backup staging admission — 6 November 2026

The live V20 release and archived recovery pass. Its retained native policy and
original baseline now contribute 72 copied configuration files / 82,666,384 bytes.
The old `ensure_space` only allowed a fixed 16 MiB beyond database, application
artifacts and proxy data, so it could admit a low-space backup that could not
stage that configuration safely.

Backup capture and admission now share the same configuration roots and bounded
file validation: production environment, Compose file, the complete deploy tree
and optional discovery credential file. Admission includes their actual logical
size and the optional host status-history snapshot, including committed WAL data.
The existing 16 MiB safety overhead, four-copy multiplier and 1 GiB free reserve
remain. Invalid links/special files or oversized inputs fail before capture.
The encrypted source-size budget also includes these copied bytes.

Eleven focused tests pass. A sparse 80 MiB synthetic configuration reproduces the
old unsafe admission and verifies rejection below the new reserve and acceptance
at its exact boundary. The copied file set and byte count agree; actual SQLite
backup preserves uncheckpointed history within the estimated upper size. A
configuration failure during capture still restarts app and proxy and publishes
no recovery archive. Tests use only temporary synthetic files and mocked Docker
probes; live data and credentials remain on Linux.

This change is isolated on `codex/readiness-backup-config-budget-20261106`.
Complete verification, source-bound operator installation and a fresh encrypted
backup with the measured live configuration remain before deployment. It does
not remove the existing disk-capacity warning or retire historical archives.
