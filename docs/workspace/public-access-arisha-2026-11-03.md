# Public HTTPS access — 3 November 2026

The application is available at:

**https://arisha.188-143-156-30.sslip.io/**

The existing LAN address, `https://192.168.1.4/`, remains available with its
original internal CA. Existing router forwarding rules were not edited by this
work. The user added WAN TCP 80/443 forwarding to `192.168.1.4`; no database or
application-container ports were published.

## Address and configuration

The observed public IPv4 is `188.143.156.30`, reached through the server's normal
LAN gateway. The free [sslip.io/nip.io service](https://sslip.io/) resolves the
embedded IP without registration or a purchased domain. Both the server and the
Mac resolved the chosen hostname to that address. This is a temporary IP-based
hostname: an ISP address change requires a new hostname/configuration, or a move
to a separately managed domain/DDNS address.

`deploy/Caddyfile` retains the original internal site and imports optional public
sites from `/data/caddy/public-access/*.caddy` in persistent Caddy storage.
The actual public site is `/data/caddy/public-access/arisha.caddy` in the proxy
container. It forwards to `app:8080` and strips client-supplied RFC `Forwarded`
headers, matching the existing LAN site's source-address protection. The public
site uses Caddy's automatic public HTTPS; the internal site keeps `tls internal`.
No application, database, Compose, credential or image configuration was changed.

The staged configuration passed the pinned Caddy 2.11.4 validator in a disposable
network-isolated container. The host Caddyfile was updated in place to preserve
its read-only file bind mount, then gracefully reloaded. Original bytes and
baseline metadata are retained in
`artifacts/releases/public-access-arisha-20261103` on Linux.

## Verification and backup

All checks pass:

- Let's Encrypt completed external `tls-alpn-01` domain authorization and issued
  a public certificate for the exact hostname. Live HTTPS verifies with the
  system trust store, without a certificate-verification bypass.
- All three public frontend assets and the entrypoint match the saved V17 release.
  Anonymous session is unauthenticated; protected device access returns 401.
  A forged `Forwarded` header does not alter the anonymous-session boundary.
- The Mac reaches the public hostname normally: readiness is UP, and HTTP returns
  308 to the same HTTPS hostname. This client check may use router NAT reflection;
  the user's mobile-data/browser check remains useful as an outside-network test.
- App/PostgreSQL/proxy container IDs, images and mounts are preserved. The
  environment, Compose files, image pins and role SQL remain unchanged.
- The original internal CA SHA-256 is unchanged:
  `394c86e054607083c9f5c52db70215e701e33a9519aba944f454d4843328d3d2`.
- After the normal brief backup restart, both HTTPS routes are UP and the ordinary
  collector and backup-hash monitor return OK, no failures or deferrals.

The new verified encrypted recovery point is
`20261103T202123.963388Z.tar.gz.age`, SHA-256
`2c2b3171d16a25aa0945b40e0d4c83f3fd06504db6913d4b2888d6a61a640052`.
A private Linux-only decrypt/preflight confirms the updated Caddyfile, imported
public-site file, hostname validity and matching public certificate/private key.
Decrypted temporary material was removed. Keys, certificates, raw captures and
runtime archives remain on Linux; only sanitized summaries are held on the Mac.
The earlier V17 recovery-bundle exercise remains historical pre-public-site
recovery evidence; no new full-host or public-ingress restore drill is claimed.

Caddy manages certificate renewal. Keep the public hostname pointed at this
server and the required web forwarding available. The existing application login
and all source/ownership controls continue to apply; public access grants no
native inventory activation or wider source approval.
