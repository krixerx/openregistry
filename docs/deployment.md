# Deployment (from source)

> **Most administrators should use [`deploy/README.md`](../deploy/README.md)
> instead** — a pull-only setup: the deploy kit with the images CI
> publishes for one commit (`openregistry-<module>`) and the branding in the
> host's `branding/`, deployed by the Deploy to VM
> workflow ([`ci-cd.md`](ci-cd.md)). This document covers deploying **from
> source**, which you only need when running unpushed changes. It builds
> this repository's compose, so the instance runs every service in the
> checked-out commit.

**When to read this:** when deploying the POC to a server other than your
laptop — anywhere browsers reach the SPA on something other than
`http://localhost:3000`. Pairs with [`architecture.md`](architecture.md)
(topology) and the [`README.md`](../README.md) (single-machine dev).

**Contents**
1. [Status — this is a POC](#status--this-is-a-poc)
2. [Prerequisites](#prerequisites)
3. [Files you touch](#files-you-touch)
4. [Step-by-step](#step-by-step)
5. [TLS termination](#tls-termination)
6. [Day-2 operations](#day-2-operations)
7. [Production gaps the overlay does not solve](#production-gaps-the-overlay-does-not-solve)

---

## Status — this is a POC

This stack is a proof of concept, not a production system. The overlay
described here makes it **runnable on a public host with real
hostnames**, but several defaults must be replaced before exposing it
to real users — see
[Production gaps the overlay does not solve](#production-gaps-the-overlay-does-not-solve).
If you are evaluating whether this is the right shape for your
production system, deploy it, but treat it as a staging/demo
environment, not as a production target.

## Prerequisites

On the target server (assumed Linux — the `/opt/volumes/...` paths
below are POSIX; Windows hosts need a different mount path):

- **Docker** ≥ 24 with the Compose plugin (`docker compose version`
  works — not the standalone `docker-compose`).
- **TLS certificate + private key** for the SPA hostname. The prod
  Traefik terminates TLS itself — no separate Caddy / nginx in front.
  Certs are loaded from `/opt/volumes/traefik/certs/`; see step 3.
  ACME / Let's Encrypt is **not** configured — extend
  `docker-compose.prod.yml` if you need auto-issuance.
- **Public DNS** for two hostnames (the prior three-host split is no
  longer needed because Traefik path-routes SPA + API + MCP through
  a single origin):
  - SPA + API + MCP — `app.example.com` → host `:443` (Traefik fronts
    `frontend`, `backend`, `mcp`; the engine has no public route)
  - Keycloak — `kc.example.com` → container `keycloak:8080` (kept
    separate to preserve the issuer URL stamped into existing JWTs;
    front it with its own TLS terminator or extend Traefik to route
    it too)
  - RustFS (object storage) — `s3.example.com` → container `rustfs:9000`,
    fronted by your own TLS terminator. Browsers hit it directly with
    presigned PUT/GET URLs minted by the backend, so it needs its own
    public hostname (`PUBLIC_S3_URL` in `.env`); set `RUSTFS_DOMAIN`
    inside the rustfs container to match so virtual-host signing passes.
- **A clone of this repo on the server.** This document's path builds
  from source (`--build`). If you don't need unpushed changes, skip the
  clone entirely and use the pull-only setup in
  [`deploy/README.md`](../deploy/README.md) instead.
- **Ports 80 and 443 free** on the host — Traefik binds both. :80
  exists only to issue a 308 redirect to :443.

## Files you touch

| File | Purpose |
|---|---|
| `.env` | Per-deploy hostnames + secrets. Copy from `.env.example`. |
| `keycloak/openregistry-realm.json` | **Nothing to edit for a deployment.** Client secrets, redirect URIs, web origins, post-logout URLs and the realm's `frontendUrl` all carry `${...}` placeholders resolved from the environment, so `.env` is the single source. Keycloak imports the file when it creates the realm on an empty `keycloak` database, and the one-shot `keycloak-config` applies it to the running realm on every `docker compose up`, so a change here or in `.env` takes effect on the next `up -d` (not on `restart`). The seeded users are a second file, `keycloak/openregistry-users-0.json`, read only when the realm is created; a user added to it later does not appear on an existing deployment. Developers: the bundle's `deploy/keycloak/` holds copies of `keycloak/openregistry-realm.json` and `keycloak/openregistry-users-0.json`; `RealmFilesTest` fails when they differ. |
| `/opt/volumes/traefik/certs/*.{crt,key}` | TLS certificate + private key. Read by Traefik via the file provider. |
| `/opt/volumes/traefik/dynamic/tls.yml` | Tells Traefik which cert files to load. Copied from `traefik/dynamic/tls.yml.example`. Hot-reloaded (no restart on cert rotation). |
| `/opt/volumes/traefik/dynamic/routes.yml` | Every route, plus the security-header and rate-limit middlewares. Copied from `traefik/dynamic/routes.yml.example`. The prod Traefik uses the file provider only and mounts no Docker socket, so the `traefik.*` labels in `docker-compose.yml` do nothing here. Hot-reloaded. |
| `docker-compose.prod.yml` | Overlay that reads `.env`. Don't normally edit. |
| `docker-compose.yml` | Base file. Don't edit — overrides go in the overlay. |

## Step-by-step

### 1. Edit the realm export

**URLs are automatic.** The three browser-facing clients carry
`${PUBLIC_FRONTEND_URL}` placeholders, and the realm's own `frontendUrl`
attribute carries `${PUBLIC_KEYCLOAK_URL}`; Keycloak resolves both from
the environment while it imports the realm, and the compose files pass
those two variables to the Keycloak container. Nothing to edit for a new
hostname:

```jsonc
// openregistry-frontend (public SPA)
"redirectUris": ["http://localhost:3000/*", "http://localhost:5173/*",
                 "${PUBLIC_FRONTEND_URL}/*"]

// openregistry-webapps (Cockpit/Tasklist/Admin SSO). No ingress routes
// /camunda, /login or /oauth2, so only the :8080 pair (the engine run
// standalone with `mvn spring-boot:run`) can complete this flow.
"redirectUris": ["http://localhost:3000/login/oauth2/code/keycloak",
                 "http://localhost:3000/camunda/*",
                 "http://localhost:8080/login/oauth2/code/keycloak",
                 "http://localhost:8080/camunda/*",
                 "${PUBLIC_FRONTEND_URL}/login/oauth2/code/keycloak",
                 "${PUBLIC_FRONTEND_URL}/camunda/*"]

// openregistry-mobile (Flutter app, served under /mobile on the SPA host)
"redirectUris": ["http://localhost:3001/*", "http://localhost:3000/mobile/*",
                 "${PUBLIC_FRONTEND_URL}/mobile/*"]

// openregistry-api-docs (Swagger UI of the citizen API, docs/api.md)
"redirectUris": ["http://localhost:3000/api/public/docs/swagger-ui/oauth2-redirect.html",
                 "http://localhost:8085/api/public/docs/swagger-ui/oauth2-redirect.html",
                 "${PUBLIC_FRONTEND_URL}/api/public/docs/swagger-ui/oauth2-redirect.html"]
```

**Neither are the secrets.** The three confidential clients carry
placeholders as well, so they come from `.env` alone:

```jsonc
// openregistry-webapps  (Cockpit/Tasklist/Admin SSO)
"secret": "${KEYCLOAK_WEBAPPS_CLIENT_SECRET}"

// openregistry-backend  (engine's identity-plugin service account)
"secret": "${KEYCLOAK_BACKEND_CLIENT_SECRET}"

// openregistry-business (business microservice's /engine-rest service account)
"secret": "${KEYCLOAK_BUSINESS_CLIENT_SECRET}"
```

Generate them with `openssl rand -hex 32`. Hex only: a `+`, `/` or `=`
from base64 inside a Keycloak client secret breaks the form-encoded token
request with `401 invalid_client`. Set them in `.env` (next step) and
nothing else needs touching — when the same value had to be written into
both files, a mismatch took the engine down at startup with
`unauthorized_client / Invalid client credentials`, an error that names
neither file.

The placeholders are resolved on every `up`: `keycloak-config` applies the
realm file with the values in `.env`, so a changed `PUBLIC_FRONTEND_URL` or
client secret reaches the running realm with the next
`docker compose ... up -d`. A `restart` does not run it. A placeholder with
no value in the environment stops the sync with `Cannot resolve variable`,
and `cib7`, `backend` and `mcp` then do not start (see
[Day-2 operations](#day-2-operations)).

Also consider removing or renaming the seeded `bart`/`homer` users —
they exist for demo logins.

### 2. Write `.env`

```bash
cp .env.example .env
# edit with your values
```

Minimum fields: `PUBLIC_KEYCLOAK_URL`, `PUBLIC_FRONTEND_URL`,
`PUBLIC_BACKOFFICE_URL` (the back office's address on the internal network), `BACKOFFICE_INGRESS_TOKEN`,
`PUBLIC_ENGINE_URL`, `PUBLIC_S3_URL`, `KEYCLOAK_ADMIN_PASSWORD`,
`KEYCLOAK_BACKEND_CLIENT_SECRET`, `KEYCLOAK_WEBAPPS_CLIENT_SECRET`,
`KEYCLOAK_BUSINESS_CLIENT_SECRET`, `RUSTFS_ACCESS_KEY`,
`RUSTFS_SECRET_KEY`, `INTERNAL_TASK_TOKEN`, `PATCHBAY_API_KEY`,
`PATCHBAY_ADMIN_PASSWORD`, `LINK_SIGNING_SECRET`,
`PAYMENT_PROVIDER_SECRET`, `PERSON_REGISTRY_JWT_SECRET` (at least 32
characters) and `PERSON_REGISTRY_TOKEN`, which is not random but minted from
that secret with `deploy/person-registry-token.sh --no-expiry`, and likewise
`REGISTRY_JWT_SECRET` and `REGISTRY_TOKEN` for the domain registry
(`deploy/domain-registry-token.sh --no-expiry`). The overlay has no
defaults for the secrets, so an unset one reaches the service as an empty
string; generate each with `openssl rand -hex 32`. The database passwords
(`POSTGRES_PASSWORD`, `ENGINE_DB_PASSWORD`, `BACKEND_DB_PASSWORD`,
`KEYCLOAK_DB_PASSWORD`, `PERSONS_DB_PASSWORD`, `PERSONS_AUTHENTICATOR_PASSWORD`,
`REGISTRY_DB_PASSWORD`, `REGISTRY_AUTHENTICATOR_PASSWORD`) come from the base file, whose defaults are the
published `-change-me` values, so set them too. Each role's password is set
only when the role is created; changing one later needs `ALTER ROLE` in
Postgres as well as the new value in `.env`. The overlay sets
`APP_REQUIRE_REAL_SECRETS=true` on `cib7` and on `backend`, so the engine
refuses to start while `PATCHBAY_API_KEY` or `INTERNAL_TASK_TOKEN` is its dev
default, and the backend while any secret it holds is. The `deploy/` kit sets it on `cib7` only; its backend logs a
warning for a dev default and starts. `.env` is git-ignored, as is every
`.env.*` except `.env.example`.

Patchbay's other settings: `PATCHBAY_ADMIN_USER` (default `admin`),
`PATCHBAY_CALL_LOG` (`off` in the overlay; see "Patchbay console" under
[Day-2 operations](#day-2-operations)) and `PATCHBAY_HTTP_PORT`, the host port of the
loopback-only console binding (default `8090`).

**Account mail.** Keycloak sends password-reset mail to the server the
`KEYCLOAK_SMTP_*` variables name. Unset, that is Mailpit, whose inbox sits
behind a Keycloak login on a TLS host, so a locked-out user cannot read the
reset there. A public deployment therefore sets a relay. For Gmail:

1. On the Google account, turn on 2-step verification and create an app
   password at <https://myaccount.google.com/apppasswords>.
2. From the host, check the relay is reachable: `nc -vz smtp.gmail.com 587`
   (some providers block outbound SMTP).
3. In `.env`: `KEYCLOAK_SMTP_HOST=smtp.gmail.com`, `KEYCLOAK_SMTP_PORT=587`,
   `KEYCLOAK_SMTP_STARTTLS=true`, `KEYCLOAK_SMTP_AUTH=true`,
   `KEYCLOAK_SMTP_USER` and `KEYCLOAK_SMTP_FROM` set to the Gmail address
   (Gmail rewrites any other sender), `KEYCLOAK_SMTP_PASSWORD` set to the app
   password, and optionally `KEYCLOAK_SMTP_FROM_NAME`.
4. `docker compose up -d`: `keycloak-config` writes the settings into the
   realm. Gmail allows about 500 mails a day from one account.

### 3. Prepare `/opt/volumes/traefik/`

Traefik mounts four bind-mount paths from the host. Create them and
seed the dynamic config:

```bash
sudo mkdir -p /opt/volumes/traefik/{certs,dynamic,logs,acme}
sudo chmod 700 /opt/volumes/traefik/certs       # private keys live here
sudo chmod 700 /opt/volumes/traefik/acme        # reserved for future ACME use

# Drop the static-cert dynamic config template into place.
sudo cp traefik/dynamic/tls.yml.example /opt/volumes/traefik/dynamic/tls.yml
sudo $EDITOR /opt/volumes/traefik/dynamic/tls.yml   # set the cert filenames

# Routes + security headers + rate limits. Scope the rules with Host(...)
# if several hostnames point at this box.
sudo cp traefik/dynamic/routes.yml.example /opt/volumes/traefik/dynamic/routes.yml

# Drop your cert + key. Filenames must match what tls.yml points at.
sudo cp /path/to/your-cert.crt /opt/volumes/traefik/certs/app.example.com.crt
sudo cp /path/to/your-key.key  /opt/volumes/traefik/certs/app.example.com.key
sudo chmod 644 /opt/volumes/traefik/certs/*.crt
sudo chmod 600 /opt/volumes/traefik/certs/*.key
```

After the stack is up, **cert rotation is hot-reload**: replace the
files in `/opt/volumes/traefik/certs/` and Traefik picks them up
within a few seconds — no `docker compose restart`. Same for any
changes to `dynamic/tls.yml`.

> The `acme/` directory is reserved. If you later switch from static
> certs to ACME / Let's Encrypt, the acme.json account file lands here
> — no compose changes beyond the `command:` flags in the overlay.

### 4. Build and start

```bash
docker compose -f docker-compose.yml -f docker-compose.prod.yml \
    --profile traefik up -d --build
```

`--profile traefik` is required: Traefik is profile-gated in the base
compose file because Docker Desktop on Windows leaves its docker
provider in a retry loop (the dev frontend nginx already covers every
public path, so dev runs without Traefik). In prod Traefik IS the
ingress, so the flag must be passed on every prod `up`. The overlay
replaces the base file's Docker provider with the file provider and drops
the Docker socket mount: a socket inside the internet-facing container would
make a Traefik compromise a root compromise of the host.

First boot takes a few minutes: Maven downloads engine deps, Vite
builds the SPA (with your Keycloak URL baked in), `postgres-setup` creates
the five databases, Keycloak creates the realm and the seeded users in the
empty `keycloak` database, `keycloak-config` applies the realm file, and the
engine, the backend and MCP start once that has succeeded.

Watch progress:

```bash
docker compose logs -f
```

### 5. Verify

| Check | Expected |
|---|---|
| `curl -sI http://app.example.com/` | `308`, `Location: https://app.example.com/` (Traefik :80→:443 redirect) |
| `curl -sI https://app.example.com/` | `200`, with `strict-transport-security`, `content-security-policy` (naming your Keycloak and S3 origins), `x-frame-options: DENY`, `x-content-type-options: nosniff`, `referrer-policy: no-referrer` and `permissions-policy` |
| `curl -s -o /dev/null -w '%{http_code}\n' https://app.example.com/api/internal/documents/index-case` | `404` (engine-only paths are never routed from outside) |
| `for i in $(seq 40); do curl -s -o /dev/null -w '%{http_code} ' https://app.example.com/registry/vehicles; done` | `200`s, then `429`s once the burst of 20 is spent |
| `openssl s_client -connect app.example.com:443 -servername app.example.com </dev/null 2>/dev/null \| openssl x509 -noout -subject -dates` | Your cert's subject + validity window |
| Open `https://app.example.com/` in a browser | Redirects to `https://kc.example.com/realms/openregistry/...` |
| Log in with a Keycloak user | Lands on the SPA |
| `curl -s https://app.example.com/api/public/services` | `200`, JSON array naming the services' process keys (the backend reads them from the engine) |
| `curl -s -o /dev/null -w '%{http_code}' https://app.example.com/engine-rest/process-definition` | `404`: the engine has no public route |
| `curl -s https://app.example.com/registry/vehicles` | `200`, JSON array of ten vehicles (Traefik's `registry-public` router rewrites it to the domain registry's `/rpc/list_vehicles`) |
| `curl -s -o /dev/null -w '%{http_code}' https://app.example.com/registry/rpc/lookup_vehicles` | `404`: of the domain registry only `GET /registry/<entity>` is routed |
| `curl -s -o /dev/null -w '%{http_code}' https://app.example.com/camunda/app/cockpit/` | `404`: the engine webapps have no public route |
| `curl -sI https://kc.example.com/realms/openregistry/.well-known/openid-configuration` | `200`, `issuer: https://kc.example.com/realms/openregistry` |
| Open MCP from Claude Desktop / Cursor at `https://app.example.com/mcp` | OAuth pop, then `list_services` returns the two services |
| `tail -f /opt/volumes/traefik/logs/access.log` | Lines for each request, with router + service columns |
| On the login page, "Forgot password" for an account whose mailbox you can read | A reset mail from `KEYCLOAK_SMTP_FROM` arrives in that mailbox (not in Mailpit), its link sets a new password, and the new password signs in |

If the SPA loads but engine calls 401, the most common cause is an
`iss` mismatch — `PUBLIC_KEYCLOAK_URL` in `.env` must equal exactly
what browsers see in the address bar during login (including scheme
and trailing-slash policy).

## TLS termination

**Traefik terminates TLS directly.** No host-level Caddy / nginx is
needed in front for the SPA + engine + MCP hostname — Traefik binds
`:80` (redirect) and `:443` (TLS) on the host. Certs are static
(admin-supplied) and loaded via the file provider from
`/opt/volumes/traefik/dynamic/tls.yml`. Rotate certs by replacing the
files under `/opt/volumes/traefik/certs/` — Traefik hot-reloads them.

The MCP `/mcp` endpoint streams Server-Sent Events. Traefik passes
SSE through cleanly with its defaults; if you ever put another
TLS proxy in front (e.g. a cloud load balancer), set long read
timeouts and disable response buffering on `/mcp` — otherwise
Claude Desktop sees a stalled stream.

### Keycloak's TLS

Keycloak still listens on plain HTTP (`:8180` published to the host)
and is **not** fronted by this stack's Traefik. Either:

- put your own TLS terminator (Caddy, nginx, cloud LB) in front of
  `localhost:8180` for the `kc.example.com` hostname, **or**
- extend this Traefik to route a second hostname to the `keycloak:8080`
  service: uncomment the two `keycloak` routers in `routes.yml`. The
  `keycloak-login` one rate-limits the login and token endpoints per IP
  (docs/security.md rule 8). Traefik already shares the `ingress-idp`
  network with Keycloak, and `KC_PROXY_HEADERS=xforwarded` is already set
  in the prod overlay; drop the `8180:8080` host port mapping.

Keeping Keycloak on its own port is the documented compromise for the
POC: the issuer URL every token carries stays the same. Moving Keycloak to
another address means setting `PUBLIC_KEYCLOAK_URL` in `.env` and running
`up -d`, which writes the new `frontendUrl` into the realm (the sync) and
gives every service the new issuer; tokens issued under the old URL are then
refused, so users and MCP clients sign in again. Accounts are not affected.

**Changing the portal's address.** Every certificate printed so far carries a
QR code with the address the portal had then (`PUBLIC_FRONTEND_URL`). An address
that is no longer used must keep redirecting `/verify/` to the new one, path
included, for as long as those certificates are in use; otherwise their QR
codes stop working.

## Day-2 operations

**Back up and restore the databases.** All five live in the `postgres`
container: `openregistry_cib7` (cases), `openregistry_backend` (document
metadata, payments, case cards), `openregistry_keycloak` (every account, its
password hash and groups), `openregistry_persons` (the person registry) and
`openregistry_registry` (the registries, every submitted application and the
register that says which certificates are valid). Back
them up together, so document rows never point at process instances the
engine no longer has and cases never name an account that is gone. The
`keycloak` dump holds every password hash, so keep it readable by you only.
The `openregistry_persons` and `openregistry_registry` dumps hold personal data,
so treat them the same way. The deploy kit's `deploy.sh` takes these five dumps
before every deploy ([`deploy/README.md`](../deploy/README.md)); from source,
take them by hand:

```bash
(umask 077
 for db in openregistry_cib7 openregistry_backend openregistry_keycloak openregistry_persons openregistry_registry; do
   docker exec openregistry-postgres pg_dump -U postgres -Fc "$db" > "$db.dump"
 done)
```

Restore into empty databases, because `pg_restore --clean` drops only what
the dump contains and would leave tables a newer Keycloak or a later
migration added. `postgres-setup` creates the dropped databases again with
their owners and grants:

```bash
compose="docker compose -f docker-compose.yml -f docker-compose.prod.yml --profile traefik"
$compose stop cib7 backend mcp keycloak person-registry domain-registry
dbs="openregistry_cib7 openregistry_backend openregistry_keycloak openregistry_persons openregistry_registry"
for db in $dbs; do
  docker exec openregistry-postgres dropdb -U postgres "$db"
done
$compose run --rm postgres-setup
for db in $dbs; do
  docker exec -i openregistry-postgres pg_restore -U postgres -d "$db" < "$db.dump"
done
$compose up -d
```

A Keycloak image bump migrates the `keycloak` schema on start, and an older
image does not run on the migrated schema. To go back after one, restore the
dump taken before it and run the older image (the previous commit) together.

Uploaded files live in RustFS, not in Postgres; back up its volume at the
same time.

**Change the Keycloak admin password in Keycloak and in `.env` together.**
`KEYCLOAK_ADMIN` / `KEYCLOAK_ADMIN_PASSWORD` create the master realm's
admin only when Keycloak's database has none, so changing them in `.env`
later changes nothing in Keycloak. `keycloak-config` and `deploy.sh` log in
with the `.env` values, so after a change in one place only, the sync fails
and `cib7`, `backend` and `mcp` do not start. Set the new password in the
admin console (realm `master`, Users, `admin`, Credentials), put the same
value in `.env`, then run `up -d`.

**When the realm sync fails.** `keycloak-config` is a one-shot that runs on
every `up` after Keycloak is healthy; `cib7`, `backend` and `mcp` wait for
it to succeed. `docker compose logs keycloak-config` names the cause. The
two usual ones are a wrong admin login (the paragraph above) and
`Cannot resolve variable '<NAME>'`, a realm placeholder with no value in the
environment of `keycloak-config`.

**Check that accounts survived an upgrade.** Run this around any deploy that
changes images, the realm file or Keycloak's settings. It needs an account
you can sign in as that is not a seeded one, so make one first:

1. Before the deploy, register an account on the login page (for example
   `upgrade-check-<date>`), start a case with it and upload a document.
2. Count the realm's accounts. Service accounts are not counted, so a fresh
   realm counts 3 (the seeded users):

   ```bash
   docker compose exec -T keycloak sh -c '
     k=/opt/keycloak/bin/kcadm.sh
     KC_CLI_PASSWORD="$KC_BOOTSTRAP_ADMIN_PASSWORD" $k config credentials --config /tmp/kc \
       --server http://localhost:8080 --realm master --user "$KC_BOOTSTRAP_ADMIN_USERNAME" >/dev/null &&
     $k get users/count -r openregistry --config /tmp/kc; rm -f /tmp/kc'
   ```

   `KC_CLI_PASSWORD` keeps the password off the command line, where `ps`
   would show it.

3. Deploy.
4. Count again: the number is the same or higher.
5. Sign in as the account from step 1 with its old password. The SPA lists
   its case, and the document opens.

The command reads the admin login the container was created with, which is
the one in `.env` when the rule above is kept. `deploy.sh` in the kit runs
steps 2 and 4 itself and fails the deploy when the count drops; step 5 stays
a manual check. Afterwards disable the check account in the admin console
rather than deleting it (see the username note in
[`security.md`](security.md#demo-exemptions)).

**Moving an existing Keycloak to Postgres (cut-over).** A Keycloak
container without `KC_DB` keeps every account in a file inside the
container, and the `up -d` that gives it `KC_DB` replaces the container and
that file with it. The kit's `deploy.sh` handles this once per host: when
the running Keycloak has no `KC_DB`, it first starts Postgres and the
`postgres-setup` one-shot and refuses without touching Keycloak if that
fails. It then stops the old Keycloak, copies its data
(`/opt/keycloak/data/h2`) into `keycloak-devfile-<stamp>/` in the deploy
directory and exports the realm's accounts with their password hashes into
`keycloak-devfile-<stamp>/export.json`. Next it starts only the new Keycloak
and the realm sync, imports every account that does not exist yet and checks
that each runtime account kept its exported id, before the rest of the stack
starts; a username taken in the meantime fails the deploy and names it. Then
it runs the full `up -d` and compares the counts. A failed or interrupted
export starts the old container again, renames the export to
`export.json.refused` so it is never imported, and refuses the deploy. An export that was
taken but not imported (a file `imported` beside it marks a finished one) is
imported on the next run, unless that run takes a fresh export, which
renames the older one `export.json.superseded`. Logins are unavailable from the stop until the new
Keycloak is healthy.

The from-source upgrade below has no such step: on a from-source host whose
Keycloak predates `KC_DB`, `up -d --build` loses every account registered at
runtime. Export them first the way the cut-over block of
[`deploy/deploy.sh`](../deploy/deploy.sh) does, or move the host to the kit.

**Rolling back the cut-over.** Deploying the previous commit gives a
Keycloak without `KC_DB` again, which starts with only the seeded users. The
accounts as they were at the cut-over are in
`keycloak-devfile-<stamp>/opt/keycloak/data/h2`; put them back into that
container while it is stopped, owned by uid 1000 (Keycloak's user in the
image):

```bash
d=keycloak-devfile-<stamp>
docker compose stop keycloak
tar -C "$d/opt/keycloak/data/h2" --owner=1000 --group=0 --numeric-owner -cf - . \
  | docker cp -a - openregistry-keycloak:/opt/keycloak/data/h2
docker compose start keycloak
docker compose restart cib7 backend mcp   # cib7 exits when Keycloak is down at its start
```

This restore has not been rehearsed. Accounts made after the cut-over are
not in that copy; they stay in the `keycloak` database and come back with
the next forward deploy. Delete `keycloak-devfile-<stamp>/` once the users
have confirmed they can sign in after the cut-over: it holds every account's
password hash (`export.json` and the H2 file), and nothing reads it after
its `imported` marker exists. Prune old `pg-openregistry_keycloak-*.dump` files for the
same reason.


**Restart the stack** (cases, documents, payments and accounts survive in
Postgres):

```bash
docker compose -f docker-compose.yml -f docker-compose.prod.yml \
    --profile traefik restart
```

A `restart` reruns neither `postgres-setup` nor `keycloak-config` and keeps
each container's environment, so a changed realm file or `.env` value takes
effect only with `up -d`.

**Upgrade after a `git pull`** (rebuilds images, picks up new BPMN /
React / MCP code, applies the realm file):

```bash
docker compose -f docker-compose.yml -f docker-compose.prod.yml \
    --profile traefik up -d --build
```

The images build with `mvn clean package`, so a pull never leaves stale
files in them. A changed `data/<entity>.md` rewrites its file in the domain
registry's V1 baseline, which Flyway does not apply to an existing
database: run `docker compose down -v` (it wipes all data) before `up`.

**View logs for one service:**

```bash
docker compose logs -f cib7        # engine
docker compose logs -f backend     # business microservice (/api, documents, S3)
docker compose logs -f keycloak    # auth
docker compose logs -f mcp         # AI sidecar
docker compose logs -f patchbay    # every outbound integration call (stdout only)
docker compose logs -f traefik     # ingress (router + cert decisions)

# Traefik also writes structured access + diagnostic logs to the host:
tail -F /opt/volumes/traefik/logs/access.log
tail -F /opt/volumes/traefik/logs/traefik.log
```

**Centralised logs.** `cib7`, `backend`, `mcp` and `pdf-renderer`
all ship structured GELF to the in-stack Graylog (Patchbay is the exception:
it logs to stdout, read with `docker compose logs patchbay`), tagged with the service
name, the log level and the Keycloak user id behind the request. Graylog is
published on `127.0.0.1:9900` on the host only, and its GELF inputs are not
published at all — reach the UI over an SSH tunnel, never through Traefik:

```bash
ssh -N -L 9900:127.0.0.1:9900 <user>@<host>
# then open http://localhost:9900 — admin / GRAYLOG_ROOT_PASSWORD
```

Set `GRAYLOG_PASSWORD_SECRET`, `GRAYLOG_ROOT_PASSWORD` and
`GRAYLOG_ROOT_PASSWORD_SHA2` in `.env` before first start (the prod overlay
has no defaults for the first two on purpose). If the UI loads but every
request fails, `GRAYLOG_HTTP_EXTERNAL_URI` does not match the URL in your
address bar. Full detail, including the field contract and troubleshooting,
is in [`logging.md`](logging.md).

**Person registry.** The person registry's API (PostgREST,
[`person-registry/README.md`](../person-registry/README.md)) is published on
the host's loopback only (`127.0.0.1:${PERSON_REGISTRY_PORT:-9910}`) and has
no route through Traefik. It answers only requests with a token naming
`persons_api`; mint a one-hour one on the host and call it over a tunnel:

```bash
ssh -N -L 9910:127.0.0.1:9910 <user>@<host>
token=$(deploy/person-registry-token.sh)     # on the host
# GET / with the token returns the API's Swagger; POST /rpc/find_person finds a person
```

Rotating the signing secret: set a new `PERSON_REGISTRY_JWT_SECRET`, mint
`PERSON_REGISTRY_TOKEN` from it with `--no-expiry`, put both in `.env` and run
`docker compose up -d`, which recreates PostgREST and Patchbay with the pair.
Every older token, the administrators' included, stops working.

**Domain registry.** The domain registry's API (PostgREST,
[`domain-registry/README.md`](../domain-registry/README.md)) is published on
the host's loopback only (`127.0.0.1:${REGISTRY_PORT:-9911}`). Traefik and the
frontend nginx route only `GET /registry/<entity>` to it, as the anonymous
role, for the lists a spec marks public; everything else needs a token naming
`registry_engine`. Mint a one-hour one on the host and call it over a tunnel:

```bash
ssh -N -L 9911:127.0.0.1:9911 <user>@<host>
token=$(deploy/domain-registry-token.sh)     # on the host
# POST /rpc/lookup_vehicles with {"vin": "..."} finds a vehicle; there is no OpenAPI document
```

Rotating its secret works like the person registry's: a new
`REGISTRY_JWT_SECRET`, `REGISTRY_TOKEN` minted from it with `--no-expiry`, both
in `.env`, then `docker compose up -d`, which recreates PostgREST and the engine.

**Patchbay console.** Patchbay's console and admin API are published on the host's loopback only
(`127.0.0.1:${PATCHBAY_HTTP_PORT:-8090}`) and never through Traefik. Reach
them over an SSH tunnel and log in with `PATCHBAY_ADMIN_USER` /
`PATCHBAY_ADMIN_PASSWORD`:

```bash
ssh -N -L 8090:127.0.0.1:8090 <user>@<host>
# then open http://localhost:8090
```

The console is for watching calls, testing an integration and trying a
change. `/config` is a `tmpfs`, so **everything changed in the console is
lost on the next restart**: every start imports the packages from the image
again. A change is kept only by exporting it and unpacking it into git
(`patchbay/packages/`; see
[`patchbay/README.md`](../patchbay/README.md)). The call log
(`PATCHBAY_CALL_LOG`) keeps the last payloads per integration in memory,
which here means names, email addresses, capability links and whole PDFs, so
it is on in the dev compose file and off in the overlay. Patchbay has no
lockout, so use a random admin password of at least 20 characters.

An integration whose connection is configured per instance reads its
variables (`MAPPER_URL_PACK_*`, `MAPPER_HEADER_PACK_*`, `MAPPER_SECRET_PACK_*`)
from a host-local `patchbay-pack.env` in the deploy kit
([`deploy/README.md`](../deploy/README.md)). The kit names none of them,
and no package needs one today, so an instance runs without the file.
Patchbay lists an integration whose variable is missing as broken, and
`deploy.sh`'s smoke test then ends with `FAIL  patchbay integrations: broken
is not empty` and exit 1, with every service already up. `deploy.sh` refuses the file before
touching anything if one of its URLs names a compose service or container
(`http://backend:8085`, `http://openregistry-backend:8085`) or loopback.

**Rotate a TLS certificate.** Replace the files in
`/opt/volumes/traefik/certs/` (keep the filenames pointed at by
`dynamic/tls.yml`, or update `tls.yml` to match). Traefik's file
watcher picks up the change within a few seconds — no `docker compose
restart` needed. Verify the cert in use:

```bash
openssl s_client -connect app.example.com:443 -servername app.example.com </dev/null 2>/dev/null \
  | openssl x509 -noout -subject -dates -fingerprint
```

**Apply a changed realm file.** `keycloak-config` brings the running realm
to `keycloak/openregistry-realm.json` on every `up`: realm settings, roles,
groups, client scopes, clients and their service accounts. It deletes only
what it created itself and never touches another account, so the upgrade
command above is all a realm change needs. Accounts, sessions and the
realm's signing keys stay.

**Add a core language to a running instance.** The realm file lists the
login page's languages (`supportedLocales`, the core's UI languages: `en`,
`ar`, `es`), and the sync applies that list on the next `up -d`, so a
language added there reaches every instance with its next deploy. The login
theme's `messages_<lang>.properties` ships with the image; the SPA offers the
languages of `frontend/public/content/catalog.json` (`languages`, the same
list as `openregistry.languages`).

The login menu offers a language only when the branding ships
`branding/locales/<lang>/brand.json` for it, so adding a language to the
realm does not show it while the branding lacks that file; a browser that
prefers `es` still gets the English page.

**Mailpit inbox.** The base compose keeps Mailpit network-internal —
the UI is only published when the `dev` profile is active
(`docker compose --profile dev up -d mailpit-ui`). For production, omit
the profile and Mailpit stays unreachable from the host. If you need
the inbox visible on a public hostname, add a Traefik label to the
`mailpit-ui` service (or to a new dedicated route) with an `auth`
middleware in front.

## Ingress and container hardening

What the stack does on every deployment, so you know what to check after
changing it (the rules themselves are in [`security.md`](security.md)):

- **Headers.** The frontend and mobile nginx set `Content-Security-Policy`,
  `X-Content-Type-Options`, `X-Frame-Options: DENY`,
  `Referrer-Policy: no-referrer` and `Permissions-Policy` on every response,
  error pages included. The SPA's CSP is generated at container start from
  `KEYCLOAK_URL` and `S3_PUBLIC_URL`, because it must name those two
  origins: if the browser shows a CSP violation for Keycloak or RustFS,
  one of them differs from what the browser actually uses. Proxied JSON
  APIs get `default-src 'none'`; the engine webapps keep their own nonce
  CSP. Traefik adds HSTS and the same headers on every TLS router.
- **Rate limits.** `/api/public/**` is limited to 10 requests/s per client
  IP (burst 20) and `/mcp` to 5/s (burst 20), in nginx when it is the front
  door and in Traefik when Traefik is. Over the limit the answer is `429`.
- **Event stream.** The citizen portal holds `GET /api/notifications/stream`
  open for up to 30 minutes. The ordinary `/api` routes carry it: the response
  sends `X-Accel-Buffering: no`, which turns off nginx's buffering for it, and
  a comment line every 25 seconds stays under nginx's 60 second timeout. Another
  proxy in front must neither buffer it nor close it sooner. A stream takes two
  of nginx's 1024 `worker_connections`, so raise those before raising
  `app.notifications.stream.max-total` (300).
- **Internal paths.** `/api/internal/**` answers `404` at the edge; only
  the engine calls it, over the `app` network with `X-Internal-Token`.
- **The engine is not public.** `/engine-rest` and `/camunda` answer `404`
  at every ingress (citizen, mobile, back office, Traefik), and the engine is
  on no network they share; only the backend and MCP reach it, over `app`.
  `deploy.sh` checks both paths for `404` after every deploy.
- **The back office.** The `backoffice` container is the only door to the
  staff APIs and the only one that adds `X-Backoffice-Ingress`; the backend
  and engine refuse a staff role without it ([`security.md`](security.md) §14).
  Bind `BACKOFFICE_HTTP_PORT` to an interface staff reach on the internal
  network, never a public one, and keep the back office out of Traefik's
  public routes. `curl -H 'X-Backoffice-Ingress: x' https://<public>/api/statistics`
  must answer `404`.
- **Networks.** Each pair of containers that talk shares a network, and no
  other pair does (map in [`architecture.md`](architecture.md#networks)).
  Gotenberg sits on an `internal` network with only `pdf-renderer`, renders
  with JavaScript disabled and with a deny list for internal hosts.
- **Non-root images, pinned versions.** Every image built here runs as a
  non-root user; frontend and mobile listen on 8080 inside the container
  for that reason. Base and third-party images carry exact version tags,
  which Dependabot bumps.

## Production gaps the overlay does not solve

These remain real obstacles between this POC and a system you can
operate in production. They are not "polish" — each one is a decision
you have to make before exposing the stack to real users.

| Gap | What's actually there | What production needs |
|---|---|---|
| **Databases** | One Postgres 17 container on a named volume holds the engine's, the backend's, Keycloak's, the person registry's and the domain registry's databases, with no replication and no TLS between the services and the database (it is reachable only on the internal `db`, `idp-db` and `persons-db` networks). Backups are `pg_dump` files on the same host: taken by `deploy.sh` before every kit deploy, by hand from source (Day-2 operations). | A managed Postgres or a replicated pair with scheduled, tested, off-host backups; TLS to the database once it leaves the host. |
| **Keycloak mode and registration** | `start-dev` on Postgres: accounts persist, but there is no build step, hostname checks are relaxed and Keycloak serves plain HTTP. Anyone can register, with no email verification. Password-reset mail goes through the `KEYCLOAK_SMTP_*` relay (a personal Gmail account on the VM). | `start --optimized` with HTTPS and strict hostname settings; email verification or another check on registration; a transactional mail provider on the organisation's own domain. |
| **Mailpit as mail backend** | The email service tasks call Patchbay's `mail-send` integration, which delivers to Mailpit's JSON endpoint, so no mail reaches a real mailbox. | Point the `mail-send` package in `patchbay/packages/` at your mail provider's API, or have Mailpit relay to a real mail server. The BPMN and templates stay as they are. |
| **Webapps client secrets in YAML defaults** | `application.yaml` has `${KEYCLOAK_*_CLIENT_SECRET:openregistry-*-secret}` defaults that match the dev realm export. Forgetting to set the env var falls back to the dev secret silently. | Remove the defaults, fail-fast on missing env vars, manage secrets via Docker secrets or your platform's secret store. |
| **Bart/Homer demo users** | Seeded by the users file (`keycloak/openregistry-users-0.json`, `deploy/keycloak/` on a host) with username-equals-password. | Remove or disable them before going live. |
| **Curated vehicle registry** | The "Look up vehicle in registry" service task calls the domain registry, which serves the ten-vehicle seed (`/rpc/lookup_vehicles`, and the public list at `/registry/vehicles`, from `data/vehicles.md`) — a stand-in for the real Liiklusregister. | Move the lookup behind a Patchbay integration to the real registry API, with retry / circuit-breaker handling. |
| **Mock payment provider** | Fees are paid through `MockPaymentProvider` (`backend/.../payment/mockprovider`), a demo bank that signs its callback with `PAYMENT_PROVIDER_SECRET`. The merchant side already verifies a signed callback for the server-computed amount. | Replace only the `mockprovider` package with a client for a real provider (implementing `PaymentProvider`) and point the provider's webhook at `POST /api/public/payments/callback` with its own signing secret. |

For the runtime topology these all sit inside, read
[`architecture.md`](architecture.md). For BPMN / engine wiring, see
[`cib7.md`](cib7.md).
