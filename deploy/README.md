# Deploying openregistry

This guide is for the **administrator deploying the application**. You do
not need the source code, a Java/Node toolchain, or any build step — all
application images are pre-built and published to
[Docker Hub](https://hub.docker.com/u/krixerx) on every change. Everything
you need is in this `deploy/` folder:

```
deploy/
├── docker-compose.yml                 the whole stack, pull-only
├── deploy.sh                          one-command upgrade + smoke test
├── backup.sh                          encrypted off-host backup + restore check
├── backup.env.example                 where backup.sh sends the backups
├── .env.example                       configuration template
├── keycloak/openregistry-realm.json       realm: roles, groups, OAuth clients
├── keycloak/openregistry-users-0.json     the realm's users
├── keycloak/themes/                   login theme
├── branding/                          login-page branding (not in the kit; the Deploy
│                                        to VM workflow copies frontend/public/branding)
├── graylog/provision-inputs.sh        creates the GELF inputs on first start
├── traefik/dynamic/routes.yml.example ingress routing (only for the HTTPS setup)
└── traefik/dynamic/tls.yml.example    supplied-cert TLS config (optional)
```

**Contents**

1. [Prerequisites](#prerequisites)
2. [Getting the deploy folder](#getting-the-deploy-folder)
3. [Quick start — single machine](#quick-start--single-machine)
4. [Configuration reference](#configuration-reference)
5. [Deploying with real hostnames + TLS](#deploying-with-real-hostnames--tls)
6. [Day-2 operations](#day-2-operations)
7. [Known limitations (this is a POC)](#known-limitations-this-is-a-poc)
8. [Troubleshooting](#troubleshooting)

---

## Prerequisites

- **Docker ≥ 24 with the Compose plugin ≥ 2.24.0** — `docker compose version`
  must work (the standalone `docker-compose` binary is not tested). Compose
  2.24.0 is the first that accepts an optional `env_file` (`required: false`),
  which the `patchbay` service uses for `patchbay-pack.env`; an older Compose
  refuses the file. Checked with Compose v5.5.0 (Docker Engine 29.7.2); the
  VM's own version has not been checked yet: run `docker compose version`
  there before the first deploy of this kit.
- ~6 GB free RAM for the stack (about 5 GB in use on the demo server, Graylog and its
  stores 1.8 GB of it).
- Free host ports — single-machine mode: **3000** (app), **3001** (mobile
  app direct door), **8180** (Keycloak), **9000** (object storage),
  **127.0.0.1:8103** (Patchbay console, loopback only), optionally 9901
  (mail inbox). TLS mode additionally: **80** and **443**.
- **Room for 27 Docker networks.** Docker's default address ranges hold about that
  many, fewer where the host's own network overlaps them, and then `up` stops with
  "all predefined address pools have been fully subnetted". Put smaller ranges in
  `/etc/docker/daemon.json` before the first start, on a range your network does not use:
  ```json
  {
    "default-address-pools": [
      { "base": "172.17.0.0/16", "size": 16 },
      { "base": "10.201.0.0/16", "size": 24 }
    ]
  }
  ```
  Docker reads the file when it starts (`sudo systemctl restart docker`), which stops
  every container for about a minute. Networks made earlier keep their addresses.

No git, no JDK, no Node.

## Getting the deploy folder

Download just this folder — no repository clone needed:

```bash
curl -L https://github.com/krixerx/openregistry/archive/refs/heads/main.tar.gz \
  | tar xz --strip-components=1 "openregistry-main/deploy"
cd deploy
```

(Or download the repo ZIP from GitHub and keep only `deploy/`.)

## Quick start — single machine

For evaluating the POC on one machine where the browser runs on (or can
reach) the Docker host as `localhost`. All defaults target localhost and
match the shipped Keycloak realm; the one setting needed is to let the
engine start on its dev-default secrets, which it otherwise refuses:

```bash
echo APP_REQUIRE_REAL_SECRETS=false > .env
docker compose up -d
```

Never keep that line on a public host; `deploy.sh` refuses it there.

First start pulls ~2 GB of images and takes a couple of minutes; the
process engine intentionally waits for Keycloak to become healthy. Watch
with `docker compose logs -f` until things go quiet, then open
**<http://localhost:3000>**.

### Demo logins

| Who | URL | Login |
|---|---|---|
| Applicant (citizen) | <http://localhost:3000> | `bart` / `bart` |
| Civil servant (case worker), back office | <http://127.0.0.1:3002> | `homer` / `homer` |
| Mobile applicant app (Flutter, POC) | <http://localhost:3000/mobile/> | `bart` / `bart` |
| Keycloak admin console | <http://localhost:8180/admin/> | `admin` / `admin` |
| Process-sent emails (Mailpit) | <http://localhost:9901/mailpit/> — needs `docker compose --profile mail up -d mailpit-ui`; on a TLS host `${PUBLIC_FRONTEND_URL}/mailpit/` behind a Keycloak login | — locally; any account on TLS |
| MCP endpoint for AI clients | `http://localhost:3000/mcp` | OAuth2 (browser pops; log in as `bart`) |
| Graylog (logs from every service) | <http://localhost:9900> — loopback only; SSH-tunnel it on a real server | `admin` / `admin` |

The emails the processes send (approvals, owner confirmations with
clickable links, reminders) never leave the machine — they land in the
Mailpit inbox above. Enable it for any end-to-end walkthrough. On a TLS
host the `mailpit-auth` service (oauth2-proxy) serves the inbox at
`/mailpit/` to any logged-in user, and every such user sees every message,
capability links included. That is a deliberate demo exemption, see
`docs/security.md`. Route it with the `mailpit` router from
`routes.yml.example`, and set `KEYCLOAK_MAILPIT_CLIENT_SECRET` and
`MAILPIT_PROXY_COOKIE_SECRET` in `.env`.

### Smoke test

```bash
curl -s  http://localhost:3000/api/public/services | head -c 200              # → JSON array
curl -s  http://localhost:3000/registry/vehicles | head -c 200              # → JSON array
curl -sI http://localhost:8180/realms/openregistry/.well-known/openid-configuration     # → 200
```

Then in a browser: log in as `bart`, start a *Vehicle registration*, and
the case appears under *My cases*.

## Configuration reference

All knobs live in one file. To change anything:

```bash
cp .env.example .env
# edit, then:
docker compose up -d        # recreates only the affected containers
```

| Variable | Default | What it does |
|---|---|---|
| `IMAGE_PREFIX` | `docker.io/krixerx/openregistry` | The images: `<prefix>-frontend`, `-engine`, `-backend`, `-document-service`, `-document-renderer`, `-mcp`, `-mobile`, `-patchbay`, `-person-registry`, `-domain-registry`. |
| `TAG` | `latest` | The image tag (the deployed commit's 7-char SHA; the Deploy to VM workflow pins it). |
| `PUBLIC_KEYCLOAK_URL` | `http://localhost:8180` | Browser-visible Keycloak URL. Stamped into every JWT — must match the address bar exactly. |
| `PUBLIC_FRONTEND_URL` | `http://localhost:3000` | Browser-visible app URL. Embedded in confirmation-email links. |
| `PUBLIC_BACKOFFICE_URL` | `http://localhost:3002` | The back office as staff browsers on the internal network see it: its login redirects, and a second origin the document bucket accepts uploads from. |
| `PUBLIC_S3_URL` | `http://localhost:9000` | Browser-visible object-storage URL (presigned upload/download links). |
| `MCP_RESOURCE_URL` | `http://localhost:3000/mcp` | Where AI clients reach the MCP sidecar. Does not follow `PUBLIC_FRONTEND_URL`: on a real hostname set it to `<PUBLIC_FRONTEND_URL>/mcp`. |
| `HIDDEN_SERVICES` | empty | Comma-separated service folders this deployment does not offer, e.g. `business-registration`. At start the engine deletes them **with all their cases and history**, so no page, the mobile app or MCP shows them and a start answers 404; an unknown name, or a deployment shared with a visible service (fix it in Cockpit), stops the engine. Take a `pg_dump` of the `cib7` database before setting it. Clearing it deploys the services again, empty; the deleted cases come back only from that dump. |
| `FRONTEND_HTTP_PORT` | `3000` | Host port (or `ip:port` binding) for the plain-HTTP front door. |
| `MOBILE_HTTP_PORT` | `3001` | Same, for the mobile app's direct door (it is also served at `/mobile` through the front door and Traefik). |
| `BACKOFFICE_HTTP_PORT` | `127.0.0.1:3002` | The back office's `ip:port` binding. An internal interface only, never the internet (`docs/security.md` §14). |
| `KEYCLOAK_HTTP_PORT` / `RUSTFS_HTTP_PORT` | `8180` / `9000` | Direct doors of Keycloak and the object storage. Bind them to loopback when Traefik or another TLS terminator serves them. |
| `KEYCLOAK_ADMIN` / `KEYCLOAK_ADMIN_PASSWORD` | `admin` / `admin` | Keycloak's master admin. Created only when Keycloak's database has none, so a later change here changes nothing in Keycloak; `keycloak-config` and `deploy.sh` log in with these values, so change the password in Keycloak and here together. |
| `POSTGRES_PASSWORD`, `ENGINE_DB_PASSWORD`, `BACKEND_DB_PASSWORD`, `DOCUMENTS_DB_PASSWORD`, `KEYCLOAK_DB_PASSWORD`, `PERSONS_DB_PASSWORD`, `PERSONS_AUTHENTICATOR_PASSWORD`, `REGISTRY_DB_PASSWORD`, `REGISTRY_AUTHENTICATOR_PASSWORD` | dev values | The Postgres superuser and the `cib7`, `backend`, `documents`, `keycloak`, `persons`, `persons_authenticator`, `registry` and `registry_authenticator` (the two PostgRESTs') login roles. Each role's password is set only when the role is created; a later change also needs `ALTER ROLE` in Postgres. |
| `KEYCLOAK_BACKEND_CLIENT_SECRET` | dev value | OAuth client secret. Written into the realm on every `up` by `keycloak-config`, so this file is its only home. |
| `KEYCLOAK_WEBAPPS_CLIENT_SECRET` | dev value | Same, for the Cockpit/Tasklist SSO client. |
| `WEBCLIENT_JWT_SECRET` | dev value | Signs the session of the engine's own web client, which has no public route. Longer than the others, or the engine does not start: `openssl rand -hex 64`. |
| `KEYCLOAK_BUSINESS_CLIENT_SECRET` | dev value | Same, for the backend's service account. |
| `KEYCLOAK_MAILPIT_CLIENT_SECRET` | dev value | Same, for the `openregistry-mailpit` client that `mailpit-auth` logs users in with (tls profile). |
| `KEYCLOAK_SMTP_HOST`, `_PORT`, `_STARTTLS`, `_SSL`, `_AUTH`, `_USER`, `_PASSWORD`, `_FROM`, `_FROM_NAME` | Mailpit (`mailpit`, `1025`, no TLS, no login) | Where Keycloak sends account mail (password reset). Mailpit's inbox needs a login on a TLS host, so a locked-out user cannot read a reset there: set a relay. Gmail: `smtp.gmail.com`, `587`, `STARTTLS=true`, `AUTH=true`, the address as `USER` and `FROM`, an app password. Applied by `keycloak-config` on the next `up -d`. |
| `MAILPIT_PROXY_COOKIE_SECRET` | dev value | Encrypts `mailpit-auth`'s session cookie. Exactly 32 characters: `openssl rand -hex 16`. |
| `RUSTFS_ACCESS_KEY` / `RUSTFS_SECRET_KEY` | dev values | Object-storage root credentials. |
| `DOCUMENTS_BACKEND_TOKEN`, `DOCUMENTS_ENGINE_TOKEN` | dev values | The backend's and the engine's secrets for the document service. They must differ, or it does not start. |
| `INTERNAL_TASK_TOKEN` | dev value | Shared secret for the backend's `/api/internal/**` calls; the engine sends it as `X-Internal-Token` on those paths only, the backend verifies it. |
| `BACKOFFICE_INGRESS_TOKEN` | dev value | Shared secret the back-office ingress sends as `X-Backoffice-Ingress`; the backend and engine honour a staff role only with it (`docs/security.md` §14). |
| `LINK_SIGNING_SECRET` | dev value | Signs the capability links in emails (co-signing, payment, invoice). Rotating it invalidates every link already sent. |
| `PAYMENT_PROVIDER_SECRET` | dev value | The key the payment provider signs its callbacks with; the backend verifies it. |
| `APP_REQUIRE_REAL_SECRETS` | `true` | The engine, the backend and the document service refuse to start while one of their secrets is its dev default (`deploy.sh --check` names them). `false` only for a single-machine evaluation. |
| `PATCHBAY_API_KEY` | dev value | The key the engine and the backend send as `X-API-Key` to Patchbay's integrations; Patchbay's `INBOUND_API_KEY`. |
| `PATCHBAY_ADMIN_USER` / `PATCHBAY_ADMIN_PASSWORD` | `admin` / dev value | Patchbay console and admin API login (HTTP Basic, no lockout). `deploy.sh` wants at least 20 characters on a public host. |
| `PATCHBAY_CALL_LOG` | `off` | `on` keeps the last payloads per integration in memory for the console's Calls view: names, addresses, capability links, whole PDFs. Only while debugging. |
| `PATCHBAY_HTTP_PORT` | `127.0.0.1:8103` | The console's `ip:port` binding. Keep it on loopback (see [Patchbay console](#patchbay-console)). |
| `PERSON_REGISTRY_JWT_SECRET` | dev value | Signs every token the person registry (PostgREST) accepts; at least 32 characters. Rotating it invalidates every token. |
| `PERSON_REGISTRY_TOKEN` | dev token | The token Patchbay sends to the person registry: `./person-registry-token.sh --no-expiry`, minted from `PERSON_REGISTRY_JWT_SECRET`, so mint it again after rotating that. |
| `PERSONS_WRITES` | `true` | `false` when the person registry behind Patchbay accepts no writes: the back-office then refuses a create or an edit with 501 `not_supported` without calling Patchbay. |
| `PERSON_REGISTRY_PORT` | `127.0.0.1:9910` | The person registry API's `ip:port` binding, for administrators over an SSH tunnel with a one-hour token from `./person-registry-token.sh`. Keep it on loopback. |
| `REGISTRY_JWT_SECRET` | dev value | Signs every token the domain registry (PostgREST) accepts; at least 32 characters. Rotating it invalidates every token. |
| `REGISTRY_TOKEN` | dev token | The token the engine sends to the domain registry's `/rpc/`: `./domain-registry-token.sh --no-expiry`, minted from `REGISTRY_JWT_SECRET`, so mint it again after rotating that. |
| `REGISTRY_BACKEND_TOKEN` | dev token | The same for the backend, in its own role: `./domain-registry-token.sh --role backend --no-expiry`. |
| `REGISTRY_PORT` | `127.0.0.1:9911` | The domain registry API's `ip:port` binding, for administrators over an SSH tunnel with a one-hour token from `./domain-registry-token.sh`. Keep it on loopback. |
| `GRAYLOG_PASSWORD_SECRET` | dev value | Encrypts secrets Graylog stores in MongoDB. At least 16 characters; must NOT change once there is data. |
| `GRAYLOG_ROOT_PASSWORD` | `admin` | Graylog web UI password for `admin`, in plaintext. Used by the `graylog-init` sidecar, which calls the REST API. |
| `GRAYLOG_ROOT_PASSWORD_SHA2` | sha256 of `admin` | The same password as a SHA-256 hash, which is the only form Graylog itself takes. |
| `GRAYLOG_HTTP_EXTERNAL_URI` | `http://127.0.0.1:9900/` | What the browser types once the SSH tunnel is up. Change it if you tunnel to a different local port. |
| `GRAYLOG_TIMEZONE` | `UTC` | The time zone of the `admin` user in Graylog's web UI. |
| `GRAYLOG_IMAGE` | `graylog/graylog:7.2.3-1` | Pin a different Graylog line without editing the compose file. |

> **Rule of thumb:** `.env` is the only place the three
> `KEYCLOAK_*_CLIENT_SECRET` values live. `keycloak/openregistry-realm.json`
> carries `${KEYCLOAK_..._CLIENT_SECRET}` placeholders resolved from the
> environment, so there is nothing to keep in sync. `keycloak-config`
> applies the realm file on every `docker compose up -d`, so a changed
> secret reaches the realm with the next `up -d` or deploy (a `restart` is
> not enough); see [Changing the realm](#changing-the-realm).

## Deploying with real hostnames + TLS

For a server where browsers connect via DNS names instead of localhost.
The same images are used — the frontend reads its Keycloak URL at
container start, so nothing is rebuilt.

You need:

- **DNS**: three names pointing at the host — the app
  (`app.example.com`), Keycloak (`kc.example.com`), and object storage
  (`s3.example.com`).
- **TLS certificates**, one of:
  - **automatic Let's Encrypt** — nothing to supply; needs port 443
    reachable from the internet and `ACME_EMAIL` in `.env`, or
  - **your own certificate + key** covering the app hostname (a SAN cert
    or separate certs; see `traefik/dynamic/tls.yml.example`).

### 1. Nothing to edit in `keycloak/openregistry-realm.json`

**Not even the secrets, as of the placeholder change.** The
browser-facing clients (`openregistry-frontend`,
`openregistry-webapps`, `openregistry-mobile`) already carry `${PUBLIC_FRONTEND_URL}`
placeholders for their redirect URIs, web origins and post-logout URLs,
and the realm's own `frontendUrl` attribute carries
`${PUBLIC_KEYCLOAK_URL}`. Both are resolved from the environment, and
`docker-compose.yml` passes those two variables from your `.env`, so a real
hostname needs no JSON editing at all.

That `frontendUrl` attribute is worth knowing about: it decides every
URL Keycloak writes into a login page for this realm and **overrides**
`KC_HOSTNAME`. If your login form posts to `http://localhost:8180` on a
public host, that attribute is what to look at. It is written into the
realm on every `up -d`, so fixing `PUBLIC_KEYCLOAK_URL` in `.env` and running
`docker compose up -d` is enough; a `restart` is not.

The three confidential clients read theirs from the environment too:

```jsonc
// openregistry-webapps (Cockpit/Tasklist/Admin SSO)
"secret": "${KEYCLOAK_WEBAPPS_CLIENT_SECRET}"

// openregistry-backend          → "secret": "${KEYCLOAK_BACKEND_CLIENT_SECRET}"
// openregistry-business         → "secret": "${KEYCLOAK_BUSINESS_CLIENT_SECRET}"
```

Put the values in `.env` (step 2) and they reach the realm on the next
`up -d`. When they disagreed — which was easy while the same value had to be
written in two files — the engine died on startup with
`unauthorized_client / Invalid client credentials` from the token
endpoint, an error that names neither file.

The localhost entries stay in the file next to the placeholders. They are
what single-machine evaluation runs on, and they are harmless on a real
deployment because nothing can reach them.

Generate secrets with `openssl rand -hex 32` (hex only — a `+`/`/`/`=`
from base64 inside a Keycloak client secret breaks the form-encoded token
request with `401 invalid_client`). Consider removing the
demo users (`bart`, `homer` — username equals password) before exposing
the host.

### 2. Write `.env`

```bash
cp .env.example .env
```

Set **all** of: `PUBLIC_KEYCLOAK_URL`, `PUBLIC_FRONTEND_URL`,
`PUBLIC_S3_URL`, `KEYCLOAK_ADMIN_PASSWORD`, the three
`KEYCLOAK_*_CLIENT_SECRET` values, `RUSTFS_ACCESS_KEY`,
`RUSTFS_SECRET_KEY`, `INTERNAL_TASK_TOKEN`,
`DOCUMENTS_BACKEND_TOKEN`, `DOCUMENTS_ENGINE_TOKEN`. Also bind the plain-HTTP port
to loopback so only Traefik is internet-facing:

```
FRONTEND_HTTP_PORT=127.0.0.1:3000
```

### 3. Write the routing file

Traefik reads its routes from files only, so it needs no access to the Docker
socket:

```bash
cp traefik/dynamic/routes.yml.example traefik/dynamic/routes.yml
$EDITOR traefik/dynamic/routes.yml
```

The example routes everything by path on any hostname. Scope the rules
with `` Host(`app.example.com`) `` if the box serves multiple names.
Changes to files in `traefik/dynamic/` are hot-reloaded — no restart.

The example also carries the security headers (HSTS, CSP for the APIs,
nosniff, `X-Frame-Options`, `Referrer-Policy`), per-IP rate limits on
`/api/public` and `/mcp`, keeps `/api/internal/**` unrouted, and has
commented routers for serving Keycloak (with a login rate limit) and RustFS
through Traefik. **Upgrading an older `routes.yml`:** the frontend and
mobile containers now listen on 8080, not 80. `deploy.sh` refuses to run
while `routes.yml` still points at `frontend:80` or `mobile:80`, or lacks a
middleware the example defines; re-copy the example and re-apply your
`Host()` rules.

### 4. Set up TLS certificates

**Option A — automatic Let's Encrypt.** Set `ACME_EMAIL=you@example.com`
in `.env`, and in `routes.yml` replace each router's `tls: true` with:

```yaml
      tls:
        certResolver: le
```

Routers must use `` Host(`…`) `` rules so Traefik knows which hostname to
put on the certificate. Issued certs are stored in `traefik/acme/` — keep
that directory across redeploys, or re-issuance will hit Let's Encrypt
rate limits (5 identical certs per week).

**Option B — supply your own certificate.**

```bash
cp traefik/dynamic/tls.yml.example traefik/dynamic/tls.yml
$EDITOR traefik/dynamic/tls.yml                  # point at your cert filenames

cp /path/to/cert.crt traefik/certs/app.example.com.crt
cp /path/to/key.key  traefik/certs/app.example.com.key
chmod 644 traefik/certs/*.crt
chmod 600 traefik/certs/*.key
```

Cert rotation later is hot-reload: replace the files, Traefik picks them
up in seconds — no restart.

### 5. Start

```bash
docker compose --profile tls up -d
```

Traefik terminates TLS on :443 ( :80 just redirects) and routes the app,
the engine APIs, the Camunda webapps, `/mobile`, and `/mcp` under
`https://app.example.com`.

**Keycloak and object storage need their own TLS.** They are *not* behind
the bundled Traefik:

- Keycloak listens plain-HTTP on host port 8180. Put your TLS terminator
  (nginx, Caddy, a cloud LB) in front of it for `kc.example.com`. It
  already trusts `X-Forwarded-*` headers.
- RustFS listens on host port 9000. Front it the same way for
  `s3.example.com` — browsers hit it directly with presigned URLs, and it
  is deliberately not proxied through Traefik (S3 request signatures
  break if a proxy rewrites the host or path).

### 6. Verify

| Check | Expected |
|---|---|
| `curl -sI http://app.example.com/` | `308` redirect to `https://…` |
| `curl -sI https://app.example.com/` | `200` |
| `curl -s https://app.example.com/api/public/services` | JSON array naming the pack's process keys |
| `curl -sI https://kc.example.com/realms/openregistry/.well-known/openid-configuration` | `200`, issuer = `https://kc.example.com/realms/openregistry` |
| Browser: `https://app.example.com` | Redirects to Keycloak login, then back into the app |
| AI client at `https://app.example.com/mcp` | OAuth pop, then tools list |

## Day-2 operations

### Logs

```bash
docker compose logs -f                # everything
docker compose logs -f cib7           # process engine
docker compose logs -f backend        # business API
docker compose logs -f keycloak       # auth
docker compose logs -f mcp            # AI sidecar
docker compose logs -f patchbay       # every outbound integration call
tail -F traefik/logs/access.log       # ingress access log (TLS mode)
```

Every application service also ships structured logs to **Graylog**, which is
the tool for anything spanning more than one container — see
[Centralised logging (Graylog)](#centralised-logging-graylog) below.

### Centralised logging (Graylog)

`cib7`, `backend`, `document-service` and `mcp` all send their logs to a
Graylog instance inside the stack, as structured GELF. Patchbay is the one
service that does not: it logs one line per call to stdout, read with
`docker compose logs patchbay` (rotated by Docker's json-file driver). Each message carries the
**service name**, the **log level** (`level` as a numeric syslog severity plus a
readable `level_name`), and the **Keycloak user id** of whoever's request
produced it, where there is one. That makes questions like "what failed for
`bart` this morning, across all services" a single search instead of five
`docker compose logs` invocations.

**Access is loopback plus an SSH tunnel — never public.** The web UI is
published on `127.0.0.1:9900` on this host, the GELF inputs are not published at
all, and Traefik has no route to Graylog. From your workstation:

```bash
ssh -N -L 9900:127.0.0.1:9900 <user>@<host>
```

Then open <http://localhost:9900> and log in as `admin` with
`GRAYLOG_ROOT_PASSWORD`. If you tunnel to a different local port, set
`GRAYLOG_HTTP_EXTERNAL_URI` in `.env` to match — Graylog hands that URI to the
browser for its own API calls, so a mismatch shows up as a UI that loads and
then fails every request.

Searches worth knowing:

```
service:cib7 AND level_name:ERROR
user_id:bart
service:mcp AND _tool:start_process
```

Before first use, set real values for `GRAYLOG_PASSWORD_SECRET`,
`GRAYLOG_ROOT_PASSWORD` and `GRAYLOG_ROOT_PASSWORD_SHA2` in `.env`:

```bash
head -c 96 /dev/urandom | base64 | tr -d '\n=+/' | head -c 96   # PASSWORD_SECRET
echo -n 'your-password' | sha256sum                             # ROOT_PASSWORD_SHA2
```

The GELF UDP input is created automatically on first start by the one-shot
`graylog-init` sidecar (Graylog keeps inputs in MongoDB, so a fresh volume has
nothing listening on 12201). If no messages ever appear, that is the first place
to look:

```bash
docker compose logs graylog-init      # echoes every API response
docker compose logs graylog           # cold start takes a couple of minutes
```

Budget roughly **2 GB of extra memory** for the three Graylog containers
(Graylog, OpenSearch, MongoDB) on top of the rest of the stack.

A failed connector, DMN or FreeMarker template also shows up as a retryable
incident on the back office's **Incidents** page.

### Patchbay console

Patchbay maps the platform's `mail-send` payload to Mailpit and
the `person-*` calls to the person registry. Its
console and admin API are published on the host's loopback only
(`PATCHBAY_HTTP_PORT`, default `127.0.0.1:8103`) and Traefik has no route to
them. From your workstation:

```bash
ssh -N -L 8103:127.0.0.1:8103 <user>@<host>
# then open http://localhost:8103 — PATCHBAY_ADMIN_USER / PATCHBAY_ADMIN_PASSWORD
```

The console is for watching calls, testing an integration and trying a
change. **A change made there is lost on the next restart**: `/config` is a
`tmpfs`, and every start imports the packages baked into the image again.
To keep a change, export it and unpack it into the repository's
`patchbay/packages/` (or the pack's `patchbay/`), then build and deploy
that commit. The Calls view stays empty unless `PATCHBAY_CALL_LOG=on`.

**Connections configured per instance.** An integration whose system's
address differs per instance reads it, and any credential, from
`patchbay-pack.env` beside `.env`: only `MAPPER_URL_PACK_*`,
`MAPPER_HEADER_PACK_*` and `MAPPER_SECRET_PACK_*` keys, one `KEY=VALUE` per
line. It is host-local like `.env` (git-ignored, never shipped by the
workflow). No package needs one today; when one does and the line is missing,
Patchbay lists that integration as broken and the deploy's smoke test fails
([`docs/deployment.md`](../docs/deployment.md#day-2-operations)). `deploy.sh`
refuses the file if it holds any other key, a `MAPPER_URL_PACK_*` that is not
an http(s) URL, or a URL to a core service (any service or container name in
`docker-compose.yml`, or loopback), because Patchbay would call that host
for the pack. It does not catch a raw IP address or a network-qualified name
(`backend.openregistry-app`); there the network map is the guard, since Patchbay
shares a network with no core service but the engine (`integration`), and
holds no token it accepts.

### Upgrading — from GitHub Actions

If you have push access to the repository, you do not need to log in to
the host at all. Every green build of `main` deploys itself, and **Actions →
Deploy to VM → Run workflow** deploys a commit you pick: it ships that commit's bundle, pins the image tag to it and runs
`deploy.sh` on the host for you; the run log is the deployment record.
Setup, inputs and how to roll back: [`../docs/ci-cd.md`](../docs/ci-cd.md).

The manual path below stays valid and is what that workflow drives, so
neither replaces the other.

### Upgrading — the deploy script

`deploy.sh` runs the whole upgrade on the host in one command: refreshes
the bundle from git (when it is a clone), counts the realm's accounts,
dumps all databases and backs up the document volume, pulls images,
restarts what changed, smoke-tests the public endpoints and fails if the
realm lost accounts:

```bash
./deploy.sh                  # interactive confirmation
./deploy.sh --yes            # non-interactive (cron / ssh one-liner)
./deploy.sh --no-backup      # skip the dumps and the volume tar (the
                             # account count still runs)
./deploy.sh --no-git         # skip the git refresh — for a bundle that
                             # arrived some other way (what CI passes)
./deploy.sh --check          # only the host checks; changes nothing
```

Every run starts with the host checks and stops before touching anything if
one fails: `routes.yml` out of step with `routes.yml.example`; a
`patchbay-pack.env` with a key or URL it may not hold (see [Patchbay
console](#patchbay-console)); or, when `PUBLIC_FRONTEND_URL` is not
localhost, a secret or password from `docker-compose.yml` that is unset in
`.env`, still its committed default or still a `CHANGE_ME` placeholder, a `PATCHBAY_ADMIN_PASSWORD` under
20 characters, or `APP_REQUIRE_REAL_SECRETS=false`; on a local run,
a secret unset while the engine would refuse its default. It also warns, without
stopping, when there is no recent off-host backup. Fix the `FAIL` lines and
re-run. A deploy also refuses to start while a Keycloak container exists
but is stopped (it names the `docker start` command), and when it cannot log
in to the running Keycloak with `KEYCLOAK_ADMIN` / `KEYCLOAK_ADMIN_PASSWORD`
from `.env`: the realm sync uses the same login and would otherwise fail
after the images changed. `--check` does not test that login. After the start it also waits for Patchbay's readiness and checks,
inside the container, that its admin API lists `mail-send`
active and nothing broken.

Set `COMPOSE_PROFILES=tls` in `.env` once and every compose command —
including the script's — picks the TLS profile up automatically;
otherwise pass `--profile tls`. From an admin PC the upgrade is then:

```bash
ssh root@your-server /opt/…/deploy/deploy.sh --yes
```

If you hold per-host edits on tracked files via `git update-index
--skip-worktree`, the script refuses to pull when upstream changed those
files and asks for a hand-merge — it will never silently clobber or
silently keep stale config.

Manual equivalent:

```bash
docker compose pull
docker compose up -d            # add --profile tls in the TLS setup
```

If you pinned `TAG`, change it in `.env` first (and replace `branding/` with
that commit's `frontend/public/branding`). The manual path takes no backup,
no account count and no cut-over.

To check by hand that accounts survived an upgrade (an account of your own
with a case and a document, signed in before and after), follow *Check that
accounts survived an upgrade* in
[`docs/deployment.md`](https://github.com/krixerx/openregistry/blob/main/docs/deployment.md#day-2-operations).

**First deploy onto a Keycloak without a database (cut-over).** When the
running Keycloak has no `KC_DB`, its accounts are in a file inside the
container, and `deploy.sh` moves them once: it stops that Keycloak, copies
its data to `keycloak-devfile-<stamp>/` here, exports the accounts with
their password hashes to `keycloak-devfile-<stamp>/export.json`, starts only
the new Keycloak and the realm sync, imports every account that does not
exist yet and checks that each runtime account kept its id, and only then
starts the rest of the stack. Postgres and `postgres-setup` are started and
checked before the old Keycloak is stopped, so a database problem refuses the
deploy with the old Keycloak still running. Logins are down
from the stop until the new Keycloak is healthy. A failed export starts the
old container again and refuses the deploy; an export not imported yet (no
`imported` file beside it) is imported on the next run. Keep the folder
until the users have confirmed they can sign in, then delete it: it holds
every password hash. Rolling back is in *Rolling back the cut-over* in
`docs/deployment.md`. The manual path above does no cut-over and loses those
accounts.

### Changing the realm

`keycloak-config`, a one-shot, applies `keycloak/openregistry-realm.json` to the
running realm on every `docker compose up -d` (and so on every deploy):
settings, roles, groups, client scopes, clients and their service accounts.
It deletes only what it created itself and changes no other account. A
`restart` does not run it. If `cib7`, `backend` and `mcp` stay unstarted,
`docker compose logs keycloak-config` names the cause, usually a wrong admin
login or `Cannot resolve variable '<NAME>'`. The users in
`keycloak/openregistry-users-0.json` are created only when the realm is
created, on an empty `keycloak` database; a user added there later does not
appear.

### What persists, what doesn't

| Data | Where | Survives restart? |
|---|---|---|
| Uploaded documents + generated PDFs | named volume `rustfs-data` | **yes** |
| Process instances, tasks, history | `cib7` database, volume `postgres-data` | **yes** |
| Document records | `documents` database, volume `postgres-data` | **yes** |
| Payments, case cards | `backend` database, volume `postgres-data` | **yes** |
| Keycloak accounts, passwords, groups | `keycloak` database, volume `postgres-data` | **yes** (also across a Keycloak recreate and image bump) |
| Emails | Mailpit (in-memory) | no |
| Changes made in the Patchbay console | Patchbay's `tmpfs` `/config` | **no** (packages re-imported from the image) |
| Logs | named volumes `graylog-data`, `graylog-opensearch-data`, `graylog-mongodb-data` | **yes** (wiped by `docker compose down -v`) |

`deploy.sh` backs up the databases and the documents before every deploy:
`pg-<db>-<stamp>.dump` for each database and `rustfs-backup-<stamp>.tgz`,
in this folder. A good deploy keeps the five newest of each. Keep the
`pg-openregistry_keycloak-*.dump` and `pg-openregistry_persons-*.dump` files private, since they hold every password hash and every person's personal code and contacts.
Restoring is in *Back up and restore the databases* in
`docs/deployment.md`. `docker compose down -v` deletes everything.

## Known limitations (this is a POC)

This stack demonstrates the architecture; it is **not hardened for
production traffic**. The big ones an administrator must know:

- **One database, backed up on the same host by default.** The engine, the backend
  and Keycloak share one Postgres container with no replication, and the
  backups `deploy.sh` takes stay on the host. Set up `backup.sh` to send them
  elsewhere (*Off-host backups* in `docs/deployment.md`).
- **Anyone can register** without email verification.
- **Process mail goes to Mailpit only.** The processes talk Mailpit's HTTP API,
  not standard SMTP — pointing them at a real mail server requires
  changes to the process definitions, not just configuration. Keycloak's
  account mail (password reset) goes wherever `KEYCLOAK_SMTP_*` points.
- **Demo users ship enabled** (`bart`/`bart`, `homer`/`homer`,
  `admin`/`admin` in two places). Remove or change them before exposing
  the stack.
- **Secrets have dev defaults.** The engine, the backend and the document service
  refuse to start on theirs, and `deploy.sh` refuses all of them on a public host. A plain
  `docker compose up` does not check the rest, so run `./deploy.sh --check`.

A longer engineering-oriented gap list lives in the repository at
[`docs/deployment.md`](https://github.com/krixerx/openregistry/blob/main/docs/deployment.md).

## Troubleshooting

**Login works but every page says 401 / "session expired".**
`iss` mismatch — `PUBLIC_KEYCLOAK_URL` must be byte-for-byte what the
browser shows during login (scheme, host, port, no trailing slash). Fix
`.env`, `docker compose up -d`, and hard-refresh the browser.

**Keycloak shows "Client not found" or redirects to a localhost URL.**
The running realm differs from `keycloak/openregistry-realm.json` or `.env`.
Run `docker compose up -d` (a `restart` does not apply the realm) and read
`docker compose logs keycloak-config`.

**The app loads but the login page is `http://localhost:8180/...` on a
remote server.** The frontend container didn't get `PUBLIC_KEYCLOAK_URL`.
Confirm it's set in `.env` and recreate: `docker compose up -d frontend`.
Verify with `curl -s http://localhost:3000/env.js` — it must show your
Keycloak URL.

**`docker compose up` hangs on the engine.** Normal for the first minute:
the engine waits for Keycloak's health check. If it loops longer, check
`docker compose logs keycloak-config` and `docker compose logs keycloak`:
usually a malformed edit to `openregistry-realm.json`, a placeholder with no
value in `.env`, or an admin password changed in one place only.

**Document upload fails in the browser.** The browser must be able to
reach `PUBLIC_S3_URL` directly (default `http://localhost:9000`). On a
remote server this needs the `s3.` hostname + TLS terminator described
above; check the browser dev-tools network tab for the failing presigned
URL.

**Port already in use.** Single-machine mode binds 3000, 3001, 8180, 9000
(+ 9901 with the `mail` profile); TLS mode adds 80/443. Move the app ports
with `FRONTEND_HTTP_PORT` / `MOBILE_HTTP_PORT`; the others are fixed in
`docker-compose.yml`.
