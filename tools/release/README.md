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
