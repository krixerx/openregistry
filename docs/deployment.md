# Operating a deployment

**When to read this:** when you run the stack on a server: backups, upgrades,
the realm, the internal consoles, and what is missing for production.
[`deploy/README.md`](../deploy/README.md) says how to install it from the
deploy kit, and [`ci-cd.md`](ci-cd.md) how the Deploy to VM workflow does it.
Run the commands here in the kit's folder on the host. `--profile tls` is for a
host whose Traefik serves HTTPS; leave it out on a single machine.

**Contents**
1. [Public addresses](#public-addresses)
2. [Day-2 operations](#day-2-operations)
3. [Ingress and container hardening](#ingress-and-container-hardening)
4. [Production gaps](#production-gaps)

---

## Public addresses

**Keycloak.** Moving Keycloak to
another address means setting `PUBLIC_KEYCLOAK_URL` in `.env` and running
`up -d`, which writes the new `frontendUrl` into the realm (the sync) and
gives every service the new issuer; tokens issued under the old URL are then
refused, so users and MCP clients sign in again. Accounts are not affected.

**Changing the portal's address.** Every certificate printed so far carries a
QR code with the address the portal had then (`PUBLIC_FRONTEND_URL`). An address
that is no longer used must keep redirecting `/verify/` to the new one, path
included, for as long as those certificates are in use; otherwise their QR
codes stop working.

**A proxy in front of Traefik.** `/mcp` streams Server-Sent Events, so a cloud
load balancer or another proxy needs long read timeouts and no response
buffering there, or MCP clients see a stalled stream.

## Day-2 operations

**Back up and restore the databases.** All six live in the `postgres`
container: `openregistry_cib7` (cases), `openregistry_backend`
(payments, case cards), `openregistry_documents` (document records), `openregistry_keycloak` (every account, its
password hash and groups), `openregistry_persons` (the person registry) and
`openregistry_registry` (the registries, every submitted application and the
register that says which certificates are valid). Back
them up together, so document rows never point at process instances the
engine no longer has and cases never name an account that is gone. The
`keycloak` dump holds every password hash, so keep it readable by you only.
The `openregistry_persons` and `openregistry_registry` dumps hold personal data,
so treat them the same way. `deploy.sh` takes these six dumps
before every deploy ([`deploy/README.md`](../deploy/README.md)); by hand:

```bash
(umask 077
 for db in openregistry_cib7 openregistry_backend openregistry_documents openregistry_keycloak openregistry_persons openregistry_registry; do
   docker exec openregistry-postgres pg_dump -U postgres -Fc "$db" > "$db.dump"
 done)
```

Restore into empty databases, because `pg_restore --clean` drops only what
the dump contains and would leave tables a newer Keycloak or a later
migration added. `postgres-setup` creates the dropped databases again with
their owners and grants:

```bash
compose="docker compose --profile tls"
$compose stop cib7 backend document-service mcp keycloak person-registry domain-registry
dbs="openregistry_cib7 openregistry_backend openregistry_documents openregistry_keycloak openregistry_persons openregistry_registry"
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

A backup from before the document service has no `openregistry_documents` dump,
so its `pg_restore` line fails. That is expected: the backend copies the
document records from its own database at the next start. `backup.sh fetch` and
`verify` end with an error on such a backup, so run `backup.sh run` right after the first
deploy with the document service.

Uploaded files live in RustFS, not in Postgres; back up its volume at the
same time.

**Off-host backups.** The dumps `deploy.sh` takes stay on the host and are lost
with it. `backup.sh` sends all six databases, the documents and the host's own
settings (`.env`, `patchbay-pack.env`, `routes.yml`, `tls.yml`) to a
[restic](https://restic.net) repository, encrypted before they leave. It is off
until you give it a destination:

```bash
cp backup.env.example backup.env && chmod 600 backup.env   # then fill it in
./backup.sh run       # the first run creates the repository
./backup.sh verify    # restores the latest backup into a throwaway Postgres
```

Keep `RESTIC_PASSWORD` somewhere other than this host: without it no backup
opens. Schedule both in the deploying user's crontab, for example:

```
15 2 * * * /opt/openregistry/deploy/backup.sh run >> /opt/openregistry/backup.log 2>&1
15 4 * * 0 /opt/openregistry/deploy/backup.sh verify >> /opt/openregistry/backup.log 2>&1
```

It keeps 7 daily, 5 weekly and 12 monthly backups. `deploy.sh` warns when
`backup.env` is missing or the last backup is over 26 hours old; nothing else
raises an alarm, so read the log or let cron mail you. The credentials in
`backup.env` can delete backups, because old ones are pruned; if the storage
supports object lock or versioning, turn it on so a break-in on this host cannot
erase them.

To restore after losing the host, install the kit and `backup.env` on the new
one and fetch the latest backup:

```bash
./backup.sh fetch /root/restore     # an empty folder, as root to keep file owners
cd /root/restore/backup             # databases/  documents/  host/
```

Put the files of `host/` back in the kit first (the `.yml` files belong in
`traefik/dynamic/`), because the databases and links depend on the secrets in
`.env`. Start the stack once with `docker compose up -d`, which creates the
databases and the volumes. Then restore the dumps of `databases/` as above, and the documents while
RustFS is stopped:

```bash
docker compose stop rustfs
docker run --rm -v <project>_rustfs-data:/data -v "$PWD/documents":/from:ro alpine:3.24 \
  sh -c 'find /data -mindepth 1 -delete && cp -a /from/. /data/'
docker compose start rustfs
```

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
docker compose --profile tls restart
```

A `restart` reruns neither `postgres-setup` nor `keycloak-config` and keeps
each container's environment, so a changed realm file or `.env` value takes
effect only with `up -d`.

**A changed registry seed.** A changed `data/<entity>.md` rewrites its file in
the domain registry's V1 baseline, which Flyway does not apply to an existing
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
tail -F traefik/logs/access.log
tail -F traefik/logs/traefik.log
```

**Centralised logs.** `cib7`, `backend`, `document-service`, `mcp` and `pdf-renderer`
all ship structured GELF to the in-stack Graylog (Patchbay and
`document-renderer` log to stdout, read with `docker compose logs <service>`), tagged with the service
name, the log level and the Keycloak user id behind the request. Graylog is
published on `127.0.0.1:9900` on the host only, and its GELF inputs are not
published at all — reach the UI over an SSH tunnel, never through Traefik:

```bash
ssh -N -L 9900:127.0.0.1:9900 <user>@<host>
# then open http://localhost:9900 — admin / GRAYLOG_ROOT_PASSWORD
```

Set `GRAYLOG_PASSWORD_SECRET`, `GRAYLOG_ROOT_PASSWORD` and
`GRAYLOG_ROOT_PASSWORD_SHA2` in `.env` before first start (the kit
falls back to published dev defaults). If the UI loads but every
request fails, `GRAYLOG_HTTP_EXTERNAL_URI` does not match the URL in your
address bar. Full detail, including the field contract and troubleshooting,
is in [`logging.md`](logging.md).

**Person registry.** The person registry's API (PostgREST,
[`person-registry/README.md`](../person-registry/README.md)) is published on
the host's loopback only (`${PERSON_REGISTRY_PORT:-127.0.0.1:9910}`) and has
no route through Traefik. It answers only requests with a token naming
`persons_api`; mint a one-hour one on the host and call it over a tunnel:

```bash
ssh -N -L 9910:127.0.0.1:9910 <user>@<host>
token=$(./person-registry-token.sh)     # on the host
# GET / with the token returns the API's Swagger; POST /rpc/find_person finds a person
```

Rotating the signing secret: set a new `PERSON_REGISTRY_JWT_SECRET`, mint
`PERSON_REGISTRY_TOKEN` from it with `--no-expiry`, put both in `.env` and run
`docker compose up -d`, which recreates PostgREST and Patchbay with the pair.
Every older token, the administrators' included, stops working.

**Domain registry.** The domain registry's API (PostgREST,
[`domain-registry/README.md`](../domain-registry/README.md)) is published on
the host's loopback only (`${REGISTRY_PORT:-127.0.0.1:9911}`). Traefik and the
frontend nginx route only `GET /registry/<entity>` to it, as the anonymous
role, for the lists a spec marks public; everything else needs a token naming
`registry_engine`. Mint a one-hour one on the host and call it over a tunnel:

```bash
ssh -N -L 9911:127.0.0.1:9911 <user>@<host>
token=$(./domain-registry-token.sh)     # on the host
# POST /rpc/lookup_vehicles with {"vin": "..."} finds a vehicle; there is no OpenAPI document
```

Rotating its secret works like the person registry's: a new
`REGISTRY_JWT_SECRET`, `REGISTRY_TOKEN` minted from it with `--no-expiry`, both
in `.env`, then `docker compose up -d`, which recreates PostgREST and the engine.

**Patchbay console.** Patchbay's console and admin API are published on the host's loopback only
(`${PATCHBAY_HTTP_PORT:-127.0.0.1:8103}`) and never through Traefik. Reach
them over an SSH tunnel and log in with `PATCHBAY_ADMIN_USER` /
`PATCHBAY_ADMIN_PASSWORD`:

```bash
ssh -N -L 8103:127.0.0.1:8103 <user>@<host>
# then open http://localhost:8103
```

The console is for watching calls, testing an integration and trying a
change. `/config` is a `tmpfs`, so **everything changed in the console is
lost on the next restart**: every start imports the packages from the image
again. A change is kept only by exporting it and unpacking it into git
(`patchbay/packages/`; see
[`patchbay/README.md`](../patchbay/README.md)). The call log
(`PATCHBAY_CALL_LOG`) keeps the last payloads per integration in memory,
which here means names, email addresses, capability links and whole PDFs, so
it is on in the dev compose file and off in the kit. Patchbay has no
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
`traefik/certs/` (keep the filenames pointed at by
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
what it created itself and never touches another account, so the next
deploy is all a realm change needs. Accounts, sessions and the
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

**Mailpit inbox.** Mailpit is on the internal networks only. On a single machine
`docker compose --profile mail up -d mailpit-ui` publishes it; on a TLS host
`mailpit-auth` serves it at `/mailpit` behind a Keycloak login
([`security.md`](security.md#demo-exemptions)).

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
  on no network they share; only the backend reaches it, over `app`.
  `deploy.sh` checks both paths for `404` after every deploy.
- **The back office.** The `backoffice` container is the only door to the
  staff APIs and the only one that adds `X-Backoffice-Ingress`; the backend
  and engine refuse a staff role without it ([`security.md`](security.md) §14).
  Bind `BACKOFFICE_HTTP_PORT` to an interface staff reach on the internal
  network, never a public one, and keep the back office out of Traefik's
  public routes, except on a demo without real data (Demo exemptions in
  [`security.md`](security.md)). `curl -H 'X-Backoffice-Ingress: x' https://<public>/api/statistics`
  must answer `404`.
- **Networks.** Each pair of containers that talk shares a network, and no
  other pair does (map in [`architecture.md`](architecture.md#networks)).
  Gotenberg sits on an `internal` network with only `pdf-renderer`, renders
  with JavaScript disabled and with a deny list for internal hosts.
- **Non-root images, pinned versions.** Every image built here runs as a
  non-root user; frontend and mobile listen on 8080 inside the container
  for that reason. Base and third-party images carry exact version tags,
  which Dependabot bumps.

## Production gaps

These remain real obstacles between this POC and a system you can
operate in production. They are not "polish" — each one is a decision
you have to make before exposing the stack to real users.

| Gap | What's actually there | What production needs |
|---|---|---|
| **Databases** | One Postgres 17 container on a named volume holds the engine's, the backend's, the document service's, Keycloak's, the person registry's and the domain registry's databases, with no replication and no TLS between the services and the database (it is reachable only on the internal `db`, `idp-db`, `documents-db`, `persons-db` and `registry-db` networks). `backup.sh` sends encrypted backups off the host, but only once `backup.env` and a schedule exist; a crash loses what came after the last one. | Set up `backup.sh` ([Day-2 operations](#day-2-operations)). If losing up to a day of cases is not acceptable, a managed Postgres or a replicated pair, with TLS to the database once it leaves the host. |
| **Accounts and registration** | Anyone can register, with no email verification, and personal codes are set by an administrator. Password-reset mail goes through the `KEYCLOAK_SMTP_*` relay (a personal Gmail account on the VM). | An eID identity provider; email verification or another check on registration; a transactional mail provider on the organisation's own domain. |
| **Keycloak's TLS** | Keycloak runs in production mode on Postgres, one node, and speaks plain HTTP behind the TLS ingress. | Nothing more on one host. Across hosts, TLS to Keycloak too, and `KC_CACHE` back to its clustered default for more than one node. |
| **Mailpit as mail backend** | The email service tasks call Patchbay's `mail-send` integration, which delivers to Mailpit's JSON endpoint, so no mail reaches a real mailbox. | Point the `mail-send` package in `patchbay/packages/` at your mail provider's API, or have Mailpit relay to a real mail server. The BPMN and templates stay as they are. |
| **Secrets in `.env`** | `application.yaml` and the compose file carry dev defaults. The engine, the backend and the document service refuse to start on them in the deploy kit, and `deploy.sh` refuses a public deployment with any of them. The real values sit in a plain `.env` on the host. | A secret store, if your organisation requires one. |
| **Bart/Homer demo users** | Seeded by the users file (`keycloak/openregistry-users-0.json`) with username-equals-password. | Remove or disable them before going live. |
| **Curated vehicle registry** | The "Look up vehicle in registry" service task calls the domain registry, which serves the ten-vehicle seed (`/rpc/lookup_vehicles`, and the public list at `/registry/vehicles`, from `data/vehicles.md`) — a stand-in for the real Liiklusregister. | Move the lookup behind a Patchbay integration to the real registry API, with retry / circuit-breaker handling. |
| **Mock payment provider** | Fees are paid through `MockPaymentProvider` (`backend/.../payment/mockprovider`), a demo bank that signs its callback with `PAYMENT_PROVIDER_SECRET`. The merchant side already verifies a signed callback for the server-computed amount. | Replace only the `mockprovider` package with a client for a real provider (implementing `PaymentProvider`) and point the provider's webhook at `POST /api/public/payments/callback` with its own signing secret. |

For the runtime topology these all sit inside, read
[`architecture.md`](architecture.md). For BPMN / engine wiring, see
[`cib7.md`](cib7.md).
