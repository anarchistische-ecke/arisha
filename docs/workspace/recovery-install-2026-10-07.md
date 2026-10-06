# Recovery installation on a replacement Linux host — 7 October 2026

`tools/operations/recovery_install.py` adds preparation and application of a
standalone recovery bundle to an unused `vzljot-operations` Compose project.
Development and verification use synthetic fixtures locally while production
is unavailable. Actual Linux installation, retained-CA renewal, measured recovery
and a clean replacement-host exercise remain pending. An isolated bundle exercise
has a different report scope and cannot establish replacement-host readiness.

The host must already have compatible Linux/Python, Git, local Docker, curl,
OpenSSL with ARGON2ID, an active cron service and `Europe/Moscow` timezone.
Docker must be enabled at boot. The installer checks these conditions; it does
not install OS packages, configure host networking/firewalls, provision hardware
or distribute client trust. The private recovery identity remains external to
the bundle and installation directory. The recipient file must encrypt a small
synthetic sample that this identity can decrypt before a plan is retained.

Preparation refuses an existing target directory, project-labelled resources
(including stopped containers), or collisions with the reserved container,
volume and network names. It loads no images and starts no services. It verifies
the bundle, its tested source/Git/gate binding, CPU architecture and decrypted
backup contents. It extracts tested code into a fresh private directory, retains
the original configuration privately for comparison, restores configuration and
source TLS files, and uses the tested role-provisioning SQL. Decrypted dumps and
web CA private keys are erased with the temporary extraction directory.
The original encrypted recovery point and public web root certificate are retained.

The active environment and Compose override disable SQL/source registration,
scheduled inventory, pilot refresh, bootstrap-admin creation, outbox delivery and
external alert delivery. Existing restored business data remains present. Only
the HTTPS proxy publishes ports, bound to an explicit private or loopback IPv4
address. The app retains its runtime role, secure cookies and UID 10001 image
contract; the saved image must explicitly select that UID before preparation or
application proceeds. Source TLS files remain private; later source activation requires its
own accessibility and source-bound review.

The private `artifacts/recovery-install/plan.json` records the source commit,
bundle manifest hash, immutable image identities, target/bind, original public
HTTPS CA hash, original crontab hash and complete prepared-file hashes.
`managed-cron.txt` is prepared alongside it. These files may contain private
paths and must stay on Linux. Preparation returns `PREPARED_NOT_STARTED`;
the operator can inspect the concrete plan before applying it.

Run these commands only on the replacement Linux host, with the bundle and
separately retained identity already present:

```sh
python3 /private/recovery-bundle/bootstrap.py \
  --operation prepare-install \
  --identity-file /private/identity.agekey \
  --recipient-file /private/recipients.txt \
  --target /home/appserver/vzljot-operations \
  --bind-ip <replacement-LAN-or-VPN-IPv4>

# Review the private plan and prepared schedule on Linux before application.
python3 /private/recovery-bundle/bootstrap.py \
  --operation apply-install \
  --target /home/appserver/vzljot-operations
```

The launcher verifies bundle payloads, extracts archived tools temporarily and
dispatches the installer. Direct `recovery_install.py prepare` / `apply` commands
are also available in the tested checkout. Mac entry points refuse before
reading recovery material. Neither invocation enables source access.

Application revalidates prepared files, bundle, host services, existing resources
and unchanged scheduler state. It loads only the bundle's verified tag-free images
and adjusts immutable IDs if the Docker storage backend gives the same reviewed
image body a different loaded ID. It starts PostgreSQL, restores the dump in one
transaction, provisions retained separate credentials, and checks role privilege
boundaries. It restores artifact and Caddy data volumes, assigns artifact ownership,
then starts app/proxy with build and pull disabled. Critical code/configuration
hashes are checked again before startup and scheduler activation.

Success requires healthy database/application services, running proxy, the exact
original public CA hash, and a trusted unauthenticated HTTPS session probe. A new
verified encrypted backup, metrics collection and backup-hash monitor must succeed
before schedules are installed. Four managed jobs provide minute collection and
monitoring, a 03:30 backup, and a 05:03 hash check in Moscow time. Backup retention
is seven points with a 15 GB bound. Jobs use a private umask and private logs.
Unrelated existing crontab entries are preserved. Existing application schedules
are refused; this installer cannot be applied to the current production project.

The private result has scope `NEW_HOST_RECOVERY_INSTALLATION`, stage, result,
elapsed time, source-access-disabled state and scheduler outcome. It records only
the failure type, without raw credentials or private command output. On failure
after startup, it stops the newly created project and retains data volumes for
diagnosis. Temporary plaintext is removed. If a failed schedule write installed
the exact generated crontab, the original is restored; intervening operator edits
are preserved and rollback refusal is reported. Failed attempts retain their
report and cannot silently be reapplied. Diagnosis/repair requires separate
operator work, rather than deleting recovered volumes automatically.

Local tests use real synthetic Git and ephemeral OpenSSL certificates, with
Docker, encryption, database restore and scheduler command stubs. They verify
ordering, changed-plan/configuration refusals, original-CA binding, role checks,
resource collisions, OS service prerequisites, scheduler preservation/rollback,
private settings and plaintext cleanup. Their `PASS` result proves these code
paths against fixtures. Actual Docker restore, HTTPS and backup execution and
their elapsed times require the pending Linux exercise.
