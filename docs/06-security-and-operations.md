# Security and operations

## 1. Security objectives

- Only authenticated employees can access operational data.
- Roles restrict actions even though read visibility is global.
- Browser users cannot obtain database, Google, or artifact-storage credentials.
- Vzljot writes are narrowly allowlisted, version-gated, previewed, verified,
  and auditable.
- Audit history resists modification through both the application and its
  database role.
- Backups can restore application-owned history and generated artifacts.

## 2. Authentication

Use server-side local sessions.

### 2.1 Passwords

- Hash with Argon2id using parameters selected through a deployment benchmark
  and reviewed annually.
- Require at least 12 characters; permit passphrases and all Unicode characters.
- Reject known-compromised/common passwords using an offline list.
- Do not impose periodic expiration without an incident or policy requirement.
- Administrator-created/reset accounts must change password at next login.
- Never email or log plaintext passwords.

### 2.2 Login protection

- Rate-limit by username and source address.
- Apply increasing delays and temporary account lock after repeated failures.
- Log successful login, failed login, lockout, password change, reset, disable,
  and role change.
- Administrators can revoke all sessions for a user.

### 2.3 Sessions

- Store only a high-entropy random token in the cookie; store its hash in
  PostgreSQL.
- Cookie flags: `Secure`, `HttpOnly`, and `SameSite=Lax`.
- Rotate session identifier on login and password change.
- Default idle timeout: 30 minutes.
- Default absolute timeout: 12 hours.
- Reauthentication proof for bulk/dangerous operations: five minutes and bound
  to the current session/action.

## 3. Authorization

Enforce permissions in backend application services, not only routes or SPA
controls.

Representative permissions:

- `inventory.read`
- `readings.read`, `readings.export`
- `operations.edit`
- `issues.edit`, `issues.assign`
- `device.edit`, `device.reassign`
- `reports.run`, `reports.schedule`, `reports.download`
- `verification.bulk`
- `users.manage`, `dictionaries.manage`
- `integrations.manage`, `sheet_conflicts.resolve`

The SPA hides unavailable actions for usability, but the server remains the
authority.

Report and export downloads recheck current permission; possession of an
artifact ID or old page URL is insufficient.

## 4. Web security

- TLS is required from browser to reverse proxy.
- Redirect HTTP to HTTPS or do not listen on HTTP.
- Use CSRF tokens on state-changing requests.
- Configure a restrictive Content Security Policy.
- Set frame-ancestor restrictions unless embedding is explicitly approved.
- Use `X-Content-Type-Options: nosniff`, appropriate Referrer Policy, and secure
  cache headers.
- Escape displayed data and sanitize any future rich-text support.
- Accept only expected upload media types and extensions; inspect actual file
  signatures and enforce size/row limits.
- Generate download filenames on the server and prevent path traversal.
- Do not render spreadsheet cells as executable formulas in exported
  user-controlled text; prefix dangerous formula-leading values as required.

## 5. Network and database controls

### 5.1 Network

- Expose only reverse-proxy HTTPS to employee networks/VPN.
- Do not expose PostgreSQL publicly.
- Permit backend egress only to PostgreSQL, required Vzljot endpoints/MSSQL,
  Google APIs, time/DNS, and approved backup destination.
- Restrict MSSQL ingress to the application VM and existing Vzljot components.

### 5.2 PostgreSQL roles

Use separate roles:

- migration owner, used only during controlled deployment;
- runtime application role;
- backup role;
- monitoring role.

The runtime role has no schema-owner or superuser rights. For `change_event`,
it receives insert/select but no update/delete rights. Retention procedures
operate through separately controlled administrative credentials where needed.

### 5.3 MSSQL roles

Use distinct read and write logins. The write login has only discovered,
approved rights and is not `sa`, database owner, or server administrator.

The read login also uses an explicit column allowlist; “all employees may read
operational data” never includes vendor credentials or connection secrets. The
DDL shows sensitive fields in `Equip`, `User`, `SipAccount`, `LoRaServer`,
`GroupConnection`, and generic `SystemProperty` values. Do not grant broad
`SELECT` on those tables, do not issue `SELECT *`, and do not snapshot or audit
unapproved columns. If SQL Server column grants cannot produce a maintainable
boundary, use security-reviewed projection views outside the vendor-owned
schema/database.

The supplied export contains widespread delete cascades (136 of 157 foreign
keys) plus cleanup triggers. The application write login receives no `DELETE`
permission. Any attachment operation that would require deleting `NodeEquip`
remains disabled until an approved stored/API operation and restored-fixture
tests prove that dependent `MeasureScheme` data is preserved.

Configure TLS with certificate validation where organizational PKI permits.
`trustServerCertificate=true` is acceptable only as a documented temporary
exception on a controlled network.

## 6. Secrets

Secrets include:

- PostgreSQL credentials;
- MSSQL read/write credentials;
- Vzljot API credentials;
- Google service-account private key;
- session/signing keys;
- backup encryption credentials.

Store them outside Git and images, supplied through protected deployment secret
files or the organization’s secret manager. File permissions allow only the
service account. Rotate without rebuilding images. Logs and health responses
redact values and connection-string credentials.

## 7. Audit protection and privacy

Audit events include work-related identities and may include operational notes.

- Do not place passwords, session tokens, database credentials, uploaded file
  contents, or raw reading datasets in audit JSON.
- Restrict detailed user-administration audit to Administrators.
- Record audit export actions.
- Use database constraints and permissions to prevent application updates or
  deletion.
- Include event and artifact hashes in daily backup verification.
- Preserve external actor as an email only when Google supplies it and the
  mapping is authorized.

## 8. Deployment topology

Target: separate internal Linux VM with Docker Compose.

Logical containers/components:

- TLS reverse proxy;
- Spring Boot application containing API, workers, and static SPA;
- PostgreSQL;
- scheduled backup component.

Persistent mounts:

- PostgreSQL data;
- report/import/export artifact volume;
- encrypted backup staging;
- reverse-proxy certificates;
- read-only secret files.

Application images run as non-root with read-only root filesystems where
practical. Only artifact/temp directories are writable. Pin image versions and
record build provenance.

## 9. Environments

Maintain:

- development with generated/non-sensitive fixtures;
- integration/staging with a sanitized Vzljot database fixture and a copied
  Google workbook;
- production with live Vzljot and workbook credentials.

Production credentials and data must not be used in developer environments.
Feature/capability flags default to write-disabled in every new environment.

## 10. Configuration

Configuration groups:

- application/base URL and timezone;
- PostgreSQL;
- Vzljot API and MSSQL endpoints;
- recognized Vzljot mapping versions;
- Google workbook/service account and sync intervals;
- artifact directories/retention;
- job concurrency/timeouts;
- session and login policy;
- integration kill switches;
- observability and backup targets.

Secret and non-secret values are separated. Startup validates mandatory
configuration and refuses to start with unsafe defaults in production.

## 11. Observability

### 11.1 Logging

Emit structured logs with:

- timestamp, level, service/module;
- correlation ID;
- user ID when relevant;
- job/command/report IDs;
- safe error code and integration;
- duration and outcome.

Do not log raw passwords, cookies, authorization headers, connection strings,
full upload contents, or unbounded SQL results.

### 11.2 Metrics

Minimum metrics:

- HTTP rate, latency, and errors by route template;
- authentication failures/lockouts;
- PostgreSQL and MSSQL pool usage;
- Vzljot read/write success and latency;
- current schema/capability status;
- inventory snapshot age;
- Sheet event/reconciliation lag and conflicts;
- jobs by type/state and oldest heartbeat;
- report item success/failure;
- artifact disk usage;
- backup age and verification status.

### 11.3 Health

- Liveness checks only process health.
- Readiness checks PostgreSQL and required local storage.
- External Vzljot/Google failures appear as degraded dependencies rather than
  restarting a healthy application.
- An authenticated admin health page shows dependency detail; the public health
  response is minimal.

### 11.4 Alerts

Alert on:

- application or PostgreSQL unavailable;
- unknown Vzljot schema/version or write kill switch unexpectedly changed;
- MSSQL unavailable beyond agreed threshold;
- Sheet event lag over five minutes or repeated quota/auth errors;
- unresolved `NEEDS_REVIEW` commands;
- report queue stalled or recurring schedule failures;
- disk above 80/90 percent;
- backup missing, failed, or unverifiable.

## 12. Backup and recovery

### 12.1 Included data

- PostgreSQL logical backup;
- report/import/export artifacts;
- non-secret configuration;
- encrypted secret backup through the organization’s approved mechanism;
- Apps Script source and workbook mapping specification.

The existing team remains responsible for Vzljot/MSSQL backups. A verified
Vzljot backup is mandatory before enabling direct-write capabilities.

### 12.2 Schedule and retention

- Daily encrypted off-VM PostgreSQL and artifact backup.
- Retain 30 daily and 12 monthly recovery points.
- Retain report artifacts for five years in the live/archived store unless an
  organizational policy requires longer.
- Quarterly restore test into an isolated environment.

Default targets:

- RPO: 24 hours.
- RTO: four hours.

### 12.3 Restore procedure

1. Provision a clean compatible VM/runtime.
2. Restore PostgreSQL and verify migrations/schema version.
3. Restore artifact volume and verify stored hashes.
4. Restore non-secret configuration and secrets.
5. Start with Vzljot writes and Sheet projection disabled.
6. Verify users, history, reports, and integration health.
7. Reconcile inventory read-only.
8. Re-enable Sheet and Vzljot capabilities through an Administrator decision.

## 13. Upgrades and rollback

- Database changes use Flyway and expand/contract sequencing.
- Deployments run automated backup checks before migrations.
- Vzljot write capabilities remain off until the new application version
  validates the installed schema fingerprint.
- Roll back the application image only when its database compatibility range
  includes the current schema; otherwise restore/forward-fix according to the
  migration runbook.
- Updating Vzljot itself triggers capability rediscovery and write disablement
  until validation passes.

## 14. Operational runbooks

Before production handover, provide runbooks for:

- create/disable/reset local user;
- rotate each integration credential;
- enable/disable Vzljot write kill switch;
- diagnose unknown schema;
- resolve interrupted/ambiguous change command;
- resolve Sheet conflict and reinstall trigger;
- retry or investigate failed report schedule;
- restore PostgreSQL/artifacts;
- respond to low disk or stuck jobs;
- perform application and Vzljot upgrades.
