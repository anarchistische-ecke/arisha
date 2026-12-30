# Automatic frontend releases

Merge into `main`. The **Queue frontend production release** job runs after **Full verification**, and publishes a release only when every changed path is under `frontend/`. GitHub compares the previous main tip with the pushed commit, including deletions and both sides of renames. Pull request runs, empty pushes and pushes with backend or deployment changes do not enter the queue.

The production server polls the queue every five minutes. It matches the GitHub release asset to the successful workflow and exact commit, checks that the commit follows the running release and is on main, and validates the asset SHA-256 and its source archive before building. If production is behind on backend or deployment changes, a frontend push cannot bring those changes into production automatically.

The same Linux release tools rehearse rollback, take encrypted backups, verify restore, switch the application, verify trusted HTTPS and static assets, and resume FULL inventory. The server uses its dedicated Arisha account for the audited inventory transitions. The GitHub job shows when a release is queued. The production journal records when the release and inventory verification finish, which can take an hour or longer.

## Production operation

The production host runs `tools/release/poll.py OWNER/REPOSITORY` from its private crontab. To check the queue without deploying, add `--dry-run`. The deployment host does not run GitHub workflow jobs. It pulls the public source bundle from the repository's `frontend-deploy-queue` prerelease. The bundle includes only the verified public source and the four files needed to validate it. Full test diagnostics stay in the standard GitHub Actions artifact.

The worker keeps each release and its journals under `artifacts/releases/one-button/`. The attempt's `receipt.json` confirms the production image and fresh FULL publication. It will make one recovery attempt if the guarded switch succeeded and inventory resume was interrupted. For other failures, inspect the application's release journal and follow the [reviewed release procedure](../../docs/workspace/release-application-2026-10-07.md).

On the Linux host, place `host.py` and `poll.py` under `tools/release/` within the deployment root. The private `.env.one-button-release.json` supplies:

- `adminOrigin` and `ca` for the trusted administration HTTPS endpoint.
- `age`, `recipient`, and `identity` for the existing encrypted backup tooling.

The production account credential is a mode-0600 JSON file at `~/.config/arisha/frontend-release-account.json`, with `username` and `password`. It stays on the production host.

The deployment root's `artifacts/releases/one-button/current.json` records the current release directory (`candidate`), its preceding release (`rollback`), the compatibility proof (`compatibility`), the approval record (`upgrade`), and its immutable `permit`. Use paths relative to the deployment root. A successful automated release advances this record. After a manual release, update it from the new release's verified evidence. Check it with `python3 tools/release/host.py status`.

Staging rechecks the active baseline after the rollback rehearsal, then saves an exact read-only copy of the running permit in the new attempt's `prior-permit.json`. The upgrade record pins that copy under `artifacts/releases/` so the approval history remains verifiable after a switch. The deployment baseline continues to point at the installed permit in `deploy/inventory-permit/`. Preserve both records. If a failed attempt already holds a copy, reserve a fresh attempt.

## Check the live site before rollout

Run `python3 tools/release/check_public.py https://HOST path/to/expected-static.json`
from outside the production network. Use the retained manifest for the **running**
release. This checks all named files and both entrypoints, anonymous session
state, readiness and the age and components of the public status report.
Review the private monitor separately. A green public page can coexist with a
host disk warning.

## Reclaim unused Arisha cache

On the Linux deployment host, run `python3 tools/release/clean_cache.py` for
a dry run. The production operator installs the same tested file alongside
`host.py`. Schedule `python3 tools/release/clean_cache.py --apply` weekly under
the deployment account, outside the backup window. Run from the project root
with the local default Docker context. An overlapping release or backup skips
the job with exit 75. The next scheduled run re-evaluates eligibility.

Only singly tagged Arisha images with release metadata at least 14 days old,
a matching saved archive, configuration and layers are eligible. Running and
stopped containers, the current and rollback releases, all inventory permits,
retained recovery bundles and encrypted backups protect their images. A missing
or unverifiable backup stops cleanup. Unarchived images remain loaded.
Only exact private JAR and ownership layers released by this run qualify for
BuildKit deletion. Archives, volumes, recovery points and other projects stay
in place. The job holds the release and backup locks and reads encrypted
manifests in memory. It never restarts services.

Inspect `artifacts/releases/one-button/cache-maintenance.json` and the cron log.
On STOPPED inspect the pending ID and compare the saved archive and Docker
state before retrying. A removed image can be loaded from its verified
`image.tar` after checking the tag is free and the checksum matches
`image_archive_sha256` in `release.json`. Remove only the cron line marked
`arisha-cache-maintenance` to disable scheduled cleanup.
