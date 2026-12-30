---
name: deployment-conventions
description: Rules for writing, changing or reviewing deployment files: docker-compose*.yml, deploy/ (realm, login theme and Traefik templates included), frontend/nginx.conf and mobile/nginx.conf with their snippets, Dockerfiles and .github/workflows. Use before changing any of them, before a deploy, and when running /review.
---

# Deployment conventions

The rule table for deployment changes. Where a rule is already in `CLAUDE.md` or `docs/security.md`,
the table points there. Rules with a Details section are lessons from a sibling project (roppoc)
that this repository had not recorded yet; D1 and D2 were found missing here and fixed when this skill
was written.

Every rule below comes from a failure that looked healthy: containers up, pipeline green, nothing
logged. Prefer a probe that proves the result to a file that looks right.

Severity: **BLOCKER P1** is a security or data-integrity fault, **BLOCKER P2** a fault that breaks
behaviour, **BLOCKER P3** a quality fault; all three block a commit. **WARNING** needs a stated reason
to skip. **INFO** is advice. `/review` uses these levels.

## Rules

| ID | Severity | Rule | Where |
|---|---|---|---|
| D1 | BLOCKER P2 | `proxy_pass` to a container uses `resolver 127.0.0.11` and a variable, never a literal host | [D1](#d1) |
| D2 | BLOCKER P2 | `index.html` and `env.js` are `no-store`; hashed assets are cacheable; a missing asset is a 404, never the SPA shell | [D2](#d2) |
| D3 | BLOCKER P1 | A `location` with its own `add_header` includes a complete header snippet, because nginx then drops the server's | `frontend/docker/snippets/`; `docs/security.md` §8 |
| D4 | BLOCKER P1 | The CSP allows no inline script; per-deployment origins are written at container start | `frontend/docker/40-runtime-env.sh`; F2 |
| D5 | BLOCKER P1 | `/api/internal/**` answers 404 at every ingress | `docs/security.md` §5, §8 |
| D6 | BLOCKER P1 | The engine sends `X-Internal-Token` only to the backend's `/api/internal/` and `Authorization: Bearer` only on `${registryBaseUrl}/rpc/` and `${documentsBaseUrl}/v1/`, each with its own token; Patchbay requires `X-API-Key`; connector calls follow no redirect | `docs/security.md` §5, §9; `OutboundCredentialsInterceptorTest`, `OutboundRedirectTest` |
| D7 | BLOCKER P1 | A port published by the deploy kit is a configurable binding or profile-gated | [D7](#d7) |
| D8 | BLOCKER P1 | No secret literal in the realm export or compose files; realm placeholders are `${VAR}` | [D8](#d8); `docs/security.md` §12 |
| D9 | BLOCKER P2 | `frontendUrl` and `KC_HOSTNAME` are placeholders; a realm or `.env` change takes effect on the next `up`, not on `restart` | [D9](#d9) |
| D10 | BLOCKER P2 | The realm file is applied on every `up`; the users file is read once | [D10](#d10) |
| D11 | BLOCKER P2 | Brute-force protection on, permanent lockout off; a password policy fits the seeded users | [D11](#d11) |
| D12 | BLOCKER P2 | Compose merges `ports` by concatenation; narrow a binding in the base file, not an overlay | [D12](#d12) |
| D13 | BLOCKER P2 | Containers run as non-root on pinned images | `docs/security.md` §11 |
| D14 | WARNING | A workflow forwards every secret it needs and fails when one is missing | [D14](#d14) |
| D15 | BLOCKER P2 | A test or build that starts reading a path outside its module adds that path to its leg in `.github/ci/paths.json` in the same change | `docs/ci-cd.md`, "CI path filters" |
| D16 | BLOCKER P2 | A realm client whose token calls the Admin REST API has the `kc-admin-api` client scope | [D16](#d16) |
| D17 | BLOCKER P2 | A container that publishes a port has at least one network that is not `internal`; its database sits on a network of its own | [D17](#d17) |
| D18 | BLOCKER P2 | A folder a running container mounts is emptied and refilled, never deleted and created again | [D18](#d18) |

## Details

### D1

**BLOCKER P2.** `proxy_pass` uses a resolver and a variable.

With a literal host, nginx resolves the name once per worker. Recreating `backend`, `cib7`, `mcp` or
`mobile` gives the container a new IP, and every proxied call answers 502 while `docker compose ps`
shows everything up. A literal host also stops nginx from starting while a name does not resolve yet.
The fix, now in both `frontend/nginx.conf` and `mobile/nginx.conf`:

```nginx
resolver 127.0.0.11 valid=10s ipv6=off;
set $backend_upstream http://backend:8085;
location /api/ { proxy_pass $backend_upstream; }
```

The resolver alone does nothing; the variable forces per-request resolution. Do not "simplify" it back.

*From roppoc.*

### D2

**BLOCKER P2.** Caching and the SPA fallback.

`index.html` is the one unhashed file that names the hashed bundles. Without `Cache-Control`, browsers
apply heuristic freshness and keep an old copy after a deploy, asking for bundles the new image no
longer has. Worse, with only `try_files $uri $uri/ /index.html`, a missing `.js` is answered with
`index.html` as a 200; the browser fails to run it as a module and shows the previous build with
nothing logged. `frontend/nginx.conf` now has:

- `location = /index.html` with `no-store` (every SPA route ends there through the fallback, so the
  MCP discovery headers are repeated there);
- `location = /env.js` with `no-store`, because it is written at container start;
- `location ^~ /assets/` with a one-year immutable `Cache-Control` sent only on success, and
  `try_files $uri =404`.

`mobile/nginx.conf` serves a Flutter build whose `main.dart.js` is not hashed; its caching has not been
reviewed against this rule yet.

*From roppoc.*

### D7

**BLOCKER P1.** A published port is a configurable binding or profile-gated.

"Not routed by the ingress" is not "not reachable". In roppoc one `ports:` entry without a bind prefix
put the document store on the public interface of a VM where everything else was loopback. In the
deploy kit, `FRONTEND_HTTP_PORT` and `MOBILE_HTTP_PORT` take an `ip:port` binding, and Mailpit's UI
sits behind the `mail` profile. A new published port in `deploy/docker-compose.yml` follows one of
those two patterns.

*From roppoc.*

### D11

**BLOCKER P2.** Brute-force protection without permanent lockout; a password policy fits the seeded users.

`bruteForceProtected` is on and `permanentLockout` is unset (false). Keep it false: permanent lockout
lets anyone lock a named user out with a few wrong guesses. Before adding a `passwordPolicy`, change
the seeded users' passwords (`bart`/`bart` fails any sensible policy): the import enforces the policy
and Keycloak then refuses to boot.

*From roppoc.*

### D12

**BLOCKER P2.** Compose merges `ports` by concatenation.

An overlay adding `127.0.0.1:3000:8080` leaves the base file's `3000:8080` in place, so the port stays
open on every interface. Express bindings in the base file, with a variable. Where `docker-compose.dev.yml`
must change a list of the kit (`ports`, `networks`, `profiles`), it replaces it with `!override`; check the
result with `docker compose --profile '*' config`.

*From roppoc.*

### D14

**WARNING.** A workflow forwards every secret it needs and fails when one is missing.

A repository secret the deploy workflow never passes to the host gives a green deploy and a broken
feature with no log. The deploy step lists the secrets it forwards and aborts on an empty one, as
`deploy.sh` does for the dev defaults.

*From roppoc.*

### D8

**BLOCKER P1.** No secret literal in the realm export or compose files; realm placeholders are `${VAR}`.

**The realm export holds no secrets, only placeholders.** The three
confidential clients carry `${KEYCLOAK_BACKEND_CLIENT_SECRET}` and friends,
resolved from the environment by Keycloak when it creates the realm and by
`keycloak-config` on every `up`, so `.env` is the single source and the
kit's compose file must pass those variables to both services (`RealmFilesTest`
checks that every `${...}` in the realm file is one of them). An unset one
fails `keycloak-config` with `Cannot resolve variable '<NAME>'`, and `cib7`,
`backend` and `mcp` then do not start. They were literals, which put each value in two files that had to
agree; a mismatch takes the engine down at startup with
`unauthorized_client / Invalid client credentials` from the token endpoint,
naming neither file.

**Realm placeholders are `${VAR}`, never `${env.VAR}`.** Measured on Keycloak
26.1: a client whose secret is `${PROBE_SECRET}` imports as the environment's
value, and one written `${env.PROBE_SECRET}` imports as that literal string,
silently. An unresolved placeholder becomes the credential, so the symptom is
a 401 from the token endpoint rather than any import error. Applies to every
placeholder in the realm file — the client secrets, the clients'
`${PUBLIC_FRONTEND_URL}` redirect URIs and the realm's `${PUBLIC_KEYCLOAK_URL}`
`frontendUrl` alike.

**A Keycloak message key in the realm file is written `$${key}`.** The user
profile's display names (`${username}`, `${cib7PersonalCode}`) look like
placeholders: `keycloak-config` fails the run with `Cannot resolve variable
'username'`. Written `$${username}`, the sync stores `${username}`; Keycloak's
own import keeps `$${username}` literally, so on a fresh realm the labels are
wrong only until `keycloak-config` has run, seconds later on the same `up`
(measured on 26.8). `RealmFilesTest` skips `$${...}` when it checks that
every placeholder is passed. The user profile itself goes in the realm file as
the `declarative-user-profile` component: Keycloak's import refuses the
`userProfile` key that keycloak-config-cli also understands.

### D9

**BLOCKER P2.** `frontendUrl` and `KC_HOSTNAME` are placeholders; a realm or `.env` change takes effect on the next `up`, not on `restart`.

**The realm's `frontendUrl` outranks every `KC_HOSTNAME*` setting.** The
`attributes.frontendUrl` in `deploy/keycloak/openregistry-realm.json` decides every URL
Keycloak writes into a login page for the `openregistry` realm, so it carries the
`${PUBLIC_KEYCLOAK_URL}` placeholder and must never be hardcoded: pinned to
localhost it produced a login form posting to `http://localhost:8180` on a
public deployment whose containers were all configured correctly, with nothing
in any log to say so. Related: Keycloak 26 **ignores** the v1 hostname options
(`KC_HOSTNAME_URL`, `KC_HOSTNAME_STRICT_HTTPS`) after logging `Hostname v1
options ... are still in use`, so the setting is `KC_HOSTNAME`, and the old
spelling looks correct in `docker inspect` while configuring nothing. Both
take effect on the next `docker compose up -d`: `KC_HOSTNAME` because compose
recreates Keycloak when its environment changed, `frontendUrl` because the
realm sync (`keycloak-config`, a one-shot) applies the realm file on every
`up`. A `restart` applies neither, because it keeps the container's
environment and does not run one-shots.

### D10

**BLOCKER P2.** The realm file is applied on every `up`; the users file is read once.

**The realm is two files: the realm file is applied on every `up`, the users
file once.** Keycloak reads one directory:
the core realm `deploy/keycloak/openregistry-realm.json` (settings, roles, the core
groups, clients and their service accounts), then the users
`deploy/keycloak/openregistry-users-0.json`, who may only join core
groups (only those get engine grants; `RealmFilesTest`). Keycloak imports both only when the
realm does not exist (an empty `keycloak` database); on an existing realm it
skips the users file too (measured on 26.1.5). `keycloak-config` brings the
realm to the realm file on every `up`, deleting only what it created itself
and never touching an account other than the file's service accounts, so a
realm change reaches a deployment with its next deploy. A user added to the
users file later does not appear on an existing deployment, and a seeded
password changed at runtime is kept. The login theme
(`deploy/keycloak/themes/openregistry`) reads the branding (`frontend/public/branding/`, on a
server the host's `branding/`), mounted at `login/resources/pack`, at render time: logo, portal texts and brand tokens,
checked like the SPA checks them.

### D16

**BLOCKER P2.** A client that calls the Admin REST API has the `kc-admin-api` client scope.

From Keycloak 26.8 the Admin REST API accepts only tokens whose audience is the realm's admin URL, which the
built-in `kc-admin-api` client scope adds. `openregistry-backend` mints the token for the engine's Keycloak
identity plugin and for `mcp`'s admin lookups, so it lists the scope in `defaultClientScopes`. Without it the
token endpoint still answers, every admin call returns 401, and the engine fails at startup with
`IdentityProviderException: Unable to query users`. The tests mock Keycloak and do not show it.

### D17

**BLOCKER P2.** A container that publishes a port is on at least one network that is not `internal`.

Docker publishes no port of a container whose networks are all `internal`: the container starts, the
`ports:` entry shows in `docker compose config`, and the host port refuses every connection. The person
registry's PostgREST needs its admin port on loopback, so its Patchbay network `persons` is not internal,
while its database network `persons-db` is; the domain registry likewise keeps `registry-public` (the
ingress) not internal and `registry` (the engine) and `registry-db` internal. Give a new service's
database its own internal network, as `idp-db`, `persons-db` and `registry-db` do, rather than joining `db`: a service on `db` could otherwise reach every
other service there.

### D18

**BLOCKER P2.** A folder a running container mounts is emptied and refilled, never deleted.

A bind mount holds the folder itself, not its path. The deploy workflow ran `rm -rf branding` and created
it again; Keycloak, whose settings had not changed, was not recreated and saw an empty folder, so the login
page lost its branding on a green deploy with nothing logged. Use `find <folder> -mindepth 1 -delete`.
