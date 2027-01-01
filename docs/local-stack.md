# Running the stack locally

Start it, sign in, and find every console. To put the stack on a server, see
[`deploy/README.md`](../deploy/README.md).

## Run with Docker (recommended)

> **Just deploying, not developing?** You don't need this repository or a
> build at all — pre-built images are on Docker Hub. See
> [`deploy/README.md`](../deploy/README.md) for the pull-only administrator
> guide (single-machine and TLS setups). To push a deploy to a server from
> GitHub instead of logging in to it, see [`docs/ci-cd.md`](ci-cd.md).

Requires Docker with a recent Compose plugin (tested with v5.5.0).

```bash
docker compose up --build
```

If the stack still has a Graylog container, add `--remove-orphans` once: it holds port 9900,
which OpenObserve needs.

All URLs and credentials are listed in the
[Test logins & consoles](#test-logins--consoles) table below.

When the SPA loads it redirects to Keycloak's login form. Use `bart` / `bart`
to play the applicant. To play the reviewer, open the back office at
<http://127.0.0.1:3002> as `homer` / `homer`.
Every `/api` call carries the JWT, the backend forwards it to the engine, and the engine enforces
`candidateGroups` / `assignee` against the user's realm roles + group
membership.

As **Bart (PartA):** start a service on the **Services** page, fill the
applicant form, and watch the row appear under **My cases** with a live
status. If the back office sends the case back, reopen the row to see the
reason banner and resubmit.

As **Homer (PartB)**, in the back office: the **Tasks** page lists the cases
and marks the ones waiting for a reviewer. Open one, then
**Accept** (process ends) or **Send back** with a reason (loops to the
applicant).

## Test logins & consoles

| Console | URL | Login | Password |
|---|---|---|---|
| **Applicant portal** (PartA) | <http://localhost:3000> | `bart` | `bart` |
| **Back office** (PartB, incidents) | <http://127.0.0.1:3002> | `homer` / `admin` | same as username |
| **Mailpit inbox** (process-sent emails) | <http://localhost:9901> (needs `docker compose --profile dev up -d mailpit-ui`) | — | — |
| **Keycloak admin console** (realm / users / clients) | <http://localhost:8180/admin/> | `admin` | `admin` |
| **Traefik dashboard** (inspect ingress routes) | <http://localhost:8081/dashboard/> | — | — |
| **OpenObserve** (logs and traces of every service) | <http://localhost:9900> (SSH tunnel on a server, see [Centralised logs](logging.md#access-ssh-tunnel-only)) | `admin@example.com` | `Openobserve-change-me1` |
| **MCP endpoint** (Claude Desktop, Cursor, Codex, …) | <http://localhost:3000/mcp> | OAuth2 PKCE via Keycloak | (browser pops, log in as `bart`) |
| &nbsp;&nbsp;↳ OAuth resource metadata | <http://localhost:3000/.well-known/oauth-protected-resource> | — | — |

Everything public except Keycloak comes in through one ingress on port 3000, the
frontend's nginx. `--profile traefik` adds Traefik on 3003 beside it. The back office has an
ingress of its own on `127.0.0.1:3002`. The engine container's 8080, the MCP
container's 8090, the backend's
8085, and Mailpit's 8025/1025 are not published to the host — they are
reachable only via the path-routed front door (or, for Mailpit's web UI,
the opt-in `dev` profile). Keycloak stays on its own port to avoid moving
the issuer URL stamped into existing JWTs.

Role notes:

- **`bart`** (Bart Simpson) — `/applicant` group, sees PartA on the SPA.
- **`homer`** (Homer Simpson) — `/civil-servant` group, reviews cases in the back office
  (PartB); in the applicant portal Homer is an applicant.
- **`admin`** — `/openregistry-admin` group only, the deployment's administrator
  (back-office admin pages); not used in the applicant flows.
- Engine authorizations for `/applicant` and `/civil-servant` are bootstrapped
  on startup by `cib7/src/main/java/com/openregistry/engine/AuthorizationBootstrap.java`;
  `/openregistry-admin` is handled by the cibseven-keycloak plugin's
  `administratorGroupName` setting (full admin powers).
- Both webapp and SPA logins go through **Keycloak SSO** against the
  `openregistry` realm: the realm
  [`deploy/keycloak/openregistry-realm.json`](../deploy/keycloak/openregistry-realm.json) plus its
  users,
  [`deploy/keycloak/openregistry-users-0.json`](../deploy/keycloak/openregistry-users-0.json).

The SPA has two builds, the applicant portal and the back office. Staff roles
work only in the back office (`docs/security.md` §14):

- **PartA — applicant:** Services + My cases. Bart starts a process, fills
  the applicant form, and watches the status. If a civil servant sends the
  case back, the row's status shows "Sent back for corrections" and Bart can
  reopen the form (with the send-back reason shown as a banner) and resubmit.
- **PartB — back office:** Tasks + Incidents. Homer reviews the submitted
  application, then **Accept** (process ends approved) or **Send back…**
  (writes a reason variable and loops back to the applicant task).

Full realm in `deploy/keycloak/openregistry-realm.json`, the demo users in `deploy/keycloak/openregistry-users-0.json`.

## Run locally (without Docker)

Requires **JDK 25** (the build refuses another JDK; set `JAVA_HOME`) and **Node.js 24**.

**Engine** (terminal 1):

```bash
cd cib7
mvn spring-boot:run
```

**Business backend** (terminal 2):

```bash
cd backend
mvn spring-boot:run
```

**Frontend** (terminal 3):

```bash
cd frontend
npm install
npm run dev
```

Then open <http://localhost:5173>. The Vite dev server proxies `/api` to the
backend on port 8101.

## Notes & limitations

- Keycloak keeps its users in Postgres. The realm file
  (`deploy/keycloak/openregistry-realm.json`) is applied on every `up`; the seeded
  users file only when the realm is first created.
- The vehicle catalog is a ten-entry stand-in declared in the vehicle registration spec
  (`data/vehicles.md`) and served by the domain registry
  (`/registry/vehicles`) — no real Liiklusregister behind it.
- The DMN's `PT2M` timer cycle is a demo value — switch to `PT8H` / `PT1D`
  for anything real, otherwise Mailpit fills up fast.
- Mailpit's storage is non-persistent (no volume mounted); restarting the
  container empties the inbox.
