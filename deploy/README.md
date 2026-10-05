# Linux application + Windows Vzljot SQL Server

## What this deploys

Browser → Linux HTTPS port 443 → Caddy → Java application → local PostgreSQL.
The Java application also connects outbound to Windows SQL Server's fixed TCP
port. PostgreSQL stores application users, sessions, jobs and reference data;
it is not a replacement for the vendor SQL Server database. Neither PostgreSQL
nor the application's port 8080 is published on the host.

The SQL connector is disabled until configured. It currently supports an
administrator-only connectivity probe. An optional [SPT940 pilot](PILOT.md)
adds explicit limited snapshot capture, readings and CSV export. A fresh production database therefore has no inventory. The
existing UI integration status accurately continues to say that live adapters
are unavailable. Do not enable the dev profile on this deployment to fill it
with demonstration data. No vendor migrations or writes run through this connector.

## Values needed before deployment

Record the Linux LAN IP, SSH account, distribution, Windows LAN IP, SQL Server
instance, actual database name and chosen fixed TCP port. Reserve both server
IPs or use stable DHCP leases. Create LAN DNS names for the application and SQL
Server. The SQL DNS name must match the server certificate. SQL Server need not
be domain joined; this setup uses a dedicated SQL-authenticated login. If your
organization requires Windows authentication, configure Kerberos separately;
Windows integrated authentication is not provided by this setup.

## Windows setup (SQL Server administrator)

1. In SQL Server Configuration Manager, select the **actual Vzljot instance**
   under SQL Server Network Configuration and enable TCP/IP. Set a fixed TCP
   port for its active listening addresses (for Listen All, use IPAll): clear
   TCP Dynamic Ports and set TCP Port to the chosen unused port, e.g. 1433.
   A named instance can also use a fixed port; the Linux client supplies host
   and port, not `HOST\\INSTANCE`, and needs no SQL Browser UDP rule.
2. Install a SQL Server TLS certificate issued by the organization's trusted
   CA, with the SQL DNS name in its SAN, and configure the instance to use it.
   Ensure the SQL service account can read the private key. Arrange a service
   restart with the Vzljot operator: port, TLS, and authentication-mode changes
   can interrupt collection. Do not restart the wrong instance.
3. If SQL authentication is not enabled, arrange enabling mixed mode and its
   required restart. In SSMS create a dedicated SQL login
   `vzljot_operations_read` with a generated password, map it to the actual
   Vzljot database, and grant CONNECT there. Do not use `sa`, `db_owner`, or
   `db_datareader`. The connection probe needs no application-table SELECT.
   Later, grant SELECT only on reviewed operational columns/views for the
   inventory/readings adapters. ReadOnly application intent is a routing hint,
   not authorization; enforce read-only access with SQL permissions.
4. Add a Windows firewall rule limited to the Linux source IP. In elevated
   PowerShell, replace these example values with the actual deployment values:

   ```powershell
   New-NetFirewallRule -DisplayName 'Vzljot SQL from Linux app' `
     -Direction Inbound -Action Allow -Protocol TCP -LocalPort 1433 `
     -RemoteAddress 192.0.2.10 -Profile Domain,Private
   ```

   Confirm the active Windows network profile matches the rule. Keep the scope
   restricted; do not open SQL Server to the Internet or disable the firewall.
   Check any VLAN/router ACLs too. Docker bridge egress normally appears as the
   Linux host IP; verify that source address if your network uses different NAT.

Microsoft references: [fixed TCP ports](https://learn.microsoft.com/en-us/sql/database-engine/configure-windows/configure-a-server-to-listen-on-a-specific-tcp-port),
[SQL firewall configuration](https://learn.microsoft.com/en-us/sql/sql-server/install/configure-the-windows-firewall-to-allow-sql-server-access),
and [JDBC TLS validation](https://learn.microsoft.com/en-us/sql/connect/jdbc/connecting-with-ssl-encryption).

## Prepare Linux

Install Docker Engine and the Docker Compose plugin using the official packages
for the server distribution. Enable Docker at boot. Copy this project to, for
example, `/opt/vzljot-operations`, excluding `.env*`, `artifacts`, `backups`,
`tmp`, `node_modules`, and build directories. Keep a release copy for rollback.
Builds require access to the container, npm and Maven registries; an isolated
server needs an image built for its CPU architecture and transferred beforehand.

From the project root:

```sh
cp deploy/production.env.example .env.production
chmod 600 .env.production
```

Edit `.env.production` on the server. Set the LAN bind IP and application DNS
name; generate different long passwords for PostgreSQL, the initial admin and
the SQL login. Use Compose single quotes for literal passwords containing `$`
or `#`; do not source this file in a shell. Leave SQL disabled until Windows is
ready. Never paste this file or rendered Compose configuration into a ticket.

For a private SQL CA, copy its **public CA certificate** to a restricted local
location and create a Java truststore (keytool prompts for its password):

```sh
keytool -importcert -alias vzljot-sql-ca -file /path/to/sql-ca.crt \
  -keystore deploy/certs/sql-truststore.p12 -storetype PKCS12
chmod 644 deploy/certs/sql-truststore.p12
```

The store must contain the relevant issuing/root CA chain and be readable by
container UID 10001. It contains public trust certificates, not private keys.
Set `VZLJOT_SQL_TRUST_STORE_PASSWORD` accordingly. If the SQL certificate chains
to the JRE's existing trust roots, leave both truststore settings empty. Do not
turn off certificate validation to work around a hostname or CA error.

Set `VZLJOT_SQL_ENABLED=true`, SQL host/port/database/login/password when ready.
The application uses a 5-second login/query timeout and a 10-second socket timeout.
A Windows outage does not block startup or mark the Linux process unhealthy.
Invalid enabled configuration does fail startup with a sanitized message.

## Build, start and trust HTTPS

Production now requires separate runtime and migration roles. Follow
[deployment hardening](HARDENING.md) to provision roles and run the one-shot
migration before starting the application. The startup commands below alone do
not initialize a fresh application schema.


```sh
docker compose --env-file .env.production -f compose.prod.yml config --quiet
docker compose --env-file .env.production -f compose.prod.yml up -d --build --wait --wait-timeout 180
docker compose --env-file .env.production -f compose.prod.yml ps
```

Allow inbound 443 (and 80 for HTTPS redirects) only from the intended LAN or VPN
on Linux/network firewalls. Docker-published ports require Docker-aware firewall
rules; do not assume a generic UFW deny protects published ports. Do not add
router port forwarding. Preserve SSH access when editing firewall rules.

The supplied Caddy configuration issues HTTPS certificates using its local CA.
Export its **public root certificate**, verify its fingerprint through your
trusted administrative channel, and install it in client OS/browser trust stores:

```sh
docker compose --env-file .env.production -f compose.prod.yml cp \
  proxy:/data/caddy/pki/authorities/local/root.crt ./caddy-root.crt
openssl x509 -in caddy-root.crt -noout -fingerprint -sha256
```

Never distribute Caddy's root private key. For an existing organizational web
certificate, adapt the Caddy TLS configuration and mount that certificate/key
instead. The web CA and SQL CA serve separate connections.

Open `https://YOUR_APP_HOSTNAME`, sign in and change the initial password.
Then set `BOOTSTRAP_ADMIN_ENABLED=false` and clear the bootstrap password in
`.env.production`; repeat `up -d --wait`. Existing users are preserved.

## Verify the actual Windows connection

From Linux first check DNS and TCP reachability:

```sh
getent hosts YOUR_SQL_DNS_NAME
nc -vz -w 5 YOUR_SQL_DNS_NAME YOUR_SQL_TCP_PORT
```

After signing in as an administrator and changing its initial password, open
`https://YOUR_APP_HOSTNAME/api/v1/administration/vzljot-connection` in the same
browser. It returns a timestamp and one of:

- `AVAILABLE / CONNECTION_VERIFIED_ONLY`: encrypted login succeeded and the
  selected database name matched. This does **not** prove table permissions,
  correct schema mappings, inventory freshness, or working readings.
- `UNAVAILABLE / CONNECTION_FAILED`: inspect DNS/routing, Windows port/firewall,
  SQL login/database mapping, password and certificate chain/name/expiry. SQL
  Server's own logs can distinguish login failures; the API deliberately omits
  driver messages that may reveal connection details.
- `UNAVAILABLE / DATABASE_MISMATCH`: configured and returned database names differ.
- `UNAVAILABLE / CONNECTION_BUSY`: another read or probe is still running,
  including connection cleanup. The probe returns immediately without opening a
  second connection. Retry after the active operation completes.
- `UNAVAILABLE / CONNECTION_INTERRUPTED`: the request thread was already
  interrupted; no connection was attempted.
- `DISABLED`: SQL connectivity is switched off.

For application startup failures use `docker compose --env-file .env.production
-f compose.prod.yml logs --tail=100 app` locally. Do not publish logs without
review. The new connection is deliberately not a Spring DataSource bean, so
PostgreSQL auto-configuration, JdbcTemplate, transaction management and Flyway
continue to target only PostgreSQL. The public readiness probe checks PostgreSQL;
SQL connectivity is checked explicitly by administrators.

For the limited vertical slice, follow [the SPT940 pilot runbook](PILOT.md).
For wider live data, collect and review current source evidence using the existing
[DBA package](../tools/discovery/dba/README.md), implement inventory synchronization
and the approved readings provider, and verify results against Vzljot. Connectivity
alone does not complete those separate features.

## Persistence, backups and upgrades

Compose named volumes retain PostgreSQL, exports and Caddy state across restarts.
Never use `down -v` on this deployment. Before an upgrade, stop the app to avoid
exports changing while the database/artifact backup pair is captured:

```sh
mkdir -p backups
chmod 700 backups
docker compose --env-file .env.production -f compose.prod.yml stop app
umask 077
docker compose --env-file .env.production -f compose.prod.yml exec -T postgres \
  pg_dump -U vzljot_app -d vzljot_operations -Fc > backups/postgres.dump
docker compose --env-file .env.production -f compose.prod.yml cp \
  app:/app/artifacts backups/artifacts
docker compose --env-file .env.production -f compose.prod.yml start app
```

Use a new dated backup directory each time, verify commands succeeded and the
app returned healthy, then encrypt and retain backups on Linux under the current
[homeserver storage policy](homeserver.md). Protect and back
up `.env.production` and Caddy state (including its CA private key) through your
organization's secret-backup process. Practice restoring PostgreSQL and artifacts
together to an isolated deployment before relying on recovery. SQL Server backups
remain the responsibility of the Windows/Vzljot operator.

Run `python3 tools/verification/verify.py` before releasing changes. Then build
and start the chosen release. Changing PostgreSQL major versions requires an
explicit migration/restore, not merely editing the image tag. Rolling back a Java
image does not reverse Flyway migrations; validate schema compatibility first.
