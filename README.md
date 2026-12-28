# OpenRegistry

An open-source platform for e-government registration services, built on the
[CIB seven](https://cibseven.org) 3.0 process engine.

This repository is the public edition of OpenRegistry. The original development
repository became private, so this public repository starts with a single
commit without the earlier history.

Each service is a BPMN process with its DMN decisions, written as a markdown
specification and generated from it. The platform around the engine:

- a **React** portal where applicants start and follow their cases and civil
  servants review them, rendering every human task from its form definition;
- a **business backend**, the only gateway to the engine, for tasks, forms,
  documents (S3 storage), co-signing links and state fee payments;
- a **domain registry** and a **person registry** (PostgREST over Postgres) that
  hold the services' own data;
- **Patchbay**, the integration service through which the engine reaches every
  external system: email, PDF rendering via [Gotenberg](https://gotenberg.dev/),
  outside registries;
- a **Flutter** mobile app for applicants;
- an **MCP** server, so an AI agent can run the same services on behalf of a
  signed-in user;
- **Keycloak** OIDC single sign-on throughout, and structured logging to
  **Graylog**.

> **One repository, every service in it.** The services (vehicle and
> business registration) are files in the modules that read them, listed
> with their formats in [`docs/service-files.md`](docs/service-files.md).
> Each module builds one complete image.

The React SPA and the Keycloak login are branded **OpenRegistry**;
"CIB seven" throughout this repo always refers to the underlying process
engine ([cibseven.org](https://cibseven.org)), not the app.

License: Apache-2.0 (see [`LICENSE`](LICENSE)).

The design it builds on is
[`docs/human-role-react-forms-spec.md`](docs/human-role-react-forms-spec.md);
[Design choices](#design-choices) below records where it differs.

## Live demo

A hosted instance runs at **<https://companylab.ai>** — try it without cloning
anything.

| User | Password | Role | Sees |
|---|---|---|---|
| `bart`  | `bart`  | applicant      | PartA — start & fill applications |
| `homer` | `homer` | civil servant  | PartB, in the back office only |
| `admin` | `admin` | administrator  | back office admin pages (`/assignment`) |

Staff roles work only in the back office, which a deployment keeps off its public
address ([`docs/deployment.md`](docs/deployment.md)). In the portal `homer` is an
applicant too, so run the stack locally to review cases.

Keycloak admin:
<https://keycloak.companylab.ai/admin/> · **demo email inbox** (registration &
notification mail): <https://companylab.ai/mailpit>. The Traefik dashboard is
local-dev only. The table below is the **local `docker compose` equivalent** —
same logins, just swap `localhost:3000` for `companylab.ai`.

> **Shared inbox — don't enter real data.** All mail the processes send
> lands in one shared Mailpit inbox that every signed-in visitor can read.
> Anyone can register, and email addresses are not verified. The SPA shows a demo banner (warning + a "Demo email
> inbox" link) above its header, and the Keycloak registration page
> carries the same warning inline.

## Test logins & consoles

| Console | URL | Login | Password |
|---|---|---|---|
| **Applicant portal** (PartA) | <http://localhost:3000> | `bart` | `bart` |
| **Back office** (PartB, incidents) | <http://127.0.0.1:3002> | `homer` / `admin` | same as username |
| **Mailpit inbox** (process-sent emails) | <http://localhost:9901> (needs `docker compose --profile dev up -d mailpit-ui`) | — | — |
| **Keycloak admin console** (realm / users / clients) | <http://localhost:8180/admin/> | `admin` | `admin` |
| **Traefik dashboard** (inspect ingress routes) | <http://localhost:8081/dashboard/> | — | — |
| **Graylog** (centralised logs from every service) | <http://localhost:9900> (SSH tunnel on a server — see [Centralised logging](#centralised-logging-graylog)) | `admin` | `admin` |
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
  [`deploy/keycloak/openregistry-realm.json`](deploy/keycloak/openregistry-realm.json) plus its
  users,
  [`deploy/keycloak/openregistry-users-0.json`](deploy/keycloak/openregistry-users-0.json).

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

---

## What it does

Two services ship today: **Vehicle Registration** (`vehicleRegistration`)
and **Estonian OÜ Registration** (`businessRegistration`). The vehicle flow end
to end:

```
Vehicle Registration (BPMN + DMN)

  start (initiator = applicant)
    │
    ▼  Submit owner & vehicle details   user task   (applicant — PartA)
    │    names, age, email, ID-document upload, a vehicle picked from the
    │    curated registry, optional co-owners — assignee = ${initiator}
    │  ◀───────────────────────────────────────────────────────────────────┐
    ▼  Attach owner ID document   service task → backend /api/internal     │
    ▼  Co-owner signatures        multi-instance subprocess (email links,  │
    │    public /consent/<purpose>/{token} pages, message correlation)     │
    ▼  Look up vehicle in registry  service task (http-connector)          │
    │    POST {registryBaseUrl}/rpc/lookup_vehicles  (domain registry)     │
    │    → price, vehicleAgeYears, make/model/year/fuelType                │
    ▼  Auto-approval policy       business rule task (DMN)                 │
    │    age + price + vehicleAgeYears → autoDecision                      │
    ▼  Auto-approve? ── gateway ──else──▶ Transport Authority review       │
    │                                      user task (civil servant)       │
    │                                      ⏱ PT2M reminder · Accept /      │
    │                                      Send back ───────────────────────┘
    ▼  Generate + store state-fee invoice PDF  (pdf-renderer → backend S3)
    ▼  Wait for state fee payment   receive task — public /pay/{token} page,
    │    paid only on the provider's signed callback (demo bank)
    ▼  Generate + store registration certificate
    ▼  end — "Vehicle registered"
```

The OÜ flow swaps vehicle semantics for company founding (Articles of
Association upload, co-founder signing via `/consent/founder/{token}`, a flat
€265 fee, B-card extract at the end) — same building blocks throughout. Both
SPAs surface the case's position live: a **case-progress stepper** on every
case view, payment-required alerts in the applicant inbox, and wait-state
labels in the back-office worklist.

## One repository, one image per module

Every service is a markdown spec under
[`docs/business/services/`](docs/business/services/) plus the files
generated from it, which live in the module that reads them: BPMN, DMN,
payload templates and documents in the engine (`cib7/src/main/resources/`),
registries, co-signing, fees and document categories in the backend
(`backend/src/main/resources/`), form definitions and service texts in the
SPA (`frontend/public/content/`), and the branding in
`frontend/public/branding/`. [`docs/service-files.md`](docs/service-files.md)
lists every file, its format and the test that checks it.

Each module builds one complete image, `openregistry-<module>`, tagged with
the commit's short SHA; an instance runs the images of one commit. The
deployment (`deploy/`: hostnames, secrets, Keycloak, certificates) is per
instance. A localized variant of a service is a change to its spec, run
through the builder again.

For the step-by-step workflow see
[Add or modify a service](#add-or-modify-a-service).

## Architecture

```
  React SPA ──OIDC PKCE──▶ Keycloak ◀──Admin REST── cib7 engine service
   │   (keycloak-js)         │ ▲                    (identity provider plugin)
   │                         │ │ OAuth2 code flow
   │   Bearer JWT            │ │ (openregistry-webapps client)
   ▼                         │ │
   │                         │ ▼
   │                  CIB seven 3.0 engine + REST  (no public route; called by
   │                    (cib7/ — Spring Boot,       the backend, MCP and the
   │                     embedded engine, Postgres;  back-office ingress)
   │                     plugins + connectors only, no business endpoints)
   │                            │
   │                            ├──▶  http-connector → backend /api
   │                            │      (document move-pending / server-upload)
   │                            ├──▶  http-connector → domain registry
   │                            │      (PostgREST; vehicle lookup)
   │                            ├──▶  http-connector → Patchbay → Mailpit
   │                            │                       (notifications + PDF attachments)
   │                            └──▶  http-connector → Patchbay → pdf-renderer → Gotenberg
   │                                                   (HTML → PDF, internal)
   ▼
  /api/*  ────────▶  backend business microservice  (backend/ — Spring Boot 4)
                       public confirmations · payments ·
                       documents (JPA metadata + RustFS S3 presigned URLs)
                       tasks, task forms, flow models, form gateway
                       └──▶ /engine-rest  (openregistry-business service account,
                                           or the caller's Bearer)
```

- The browser logs in against **Keycloak** (OIDC, PKCE) and then calls the
  same-origin path `/api/...` (backend) with a Bearer JWT where required. The
  backend is the only public gateway to the engine: no public ingress routes
  `/engine-rest` or `/camunda`, and neither does the internal back-office
  ingress. In Docker, **nginx**/Traefik route the paths;
  in dev, the **Vite** dev server does. No CORS configuration needed.
- The engine validates JWTs (Spring Security OAuth2 Resource Server) and the
  **CIB seven Keycloak Identity Provider Plugin** (`cibseven-keycloak` 2.2.1)
  reads users and groups from Keycloak's Admin REST API. Engine authorization
  is on, so `candidateGroups` on user tasks is enforced.
- The **backend** owns every `/api` endpoint: the public token-link pages
  (owner confirmations, founder signing, state-fee payments) and document storage (presigned RustFS uploads, JPA
  `Document` metadata), and serves the caller's tasks, task forms and flow
  models. It talks to the engine only via `/engine-rest`, as the
  `openregistry-business` Keycloak service account or with the caller's own
  Bearer.
- The **domain registry** (`domain-registry/`, PostgREST) holds the
  registries the services declare, such as the curated vehicle registry. The
  engine calls it directly with its own token; the browser reads only the
  public lists, anonymously, at `/registry/<entity>`.
- The BPMN/DMN files live in the engine module under
  `processes/<service>/` and are deployed on startup as **one named engine
  deployment per service** (`ServiceDeployments.java`), so each service
  versions and rolls back independently.
- The **Look up vehicle in registry** service task calls the domain
  registry's `/rpc/lookup_vehicles` directly via the official
  `http-connector`, with the engine's registry token. The email service
  and PDF tasks use the same connector against Patchbay's `mail-send` and
  `pdf-render` integrations, which reach Mailpit and the `pdf-renderer/`
  service in front of Gotenberg; the PDF tasks then store the result through the backend's
  `/api/internal/documents/server-upload`.
- The **CIB seven webapps** (Cockpit / Tasklist / Admin) are configured
  under `/camunda/*` on the engine, but no ingress routes them. A second `SecurityFilterChain` drives the
  Spring Security OAuth2 Authorization Code flow against the
  `openregistry-webapps` Keycloak client and bridges the OIDC user into the
  engine's `IdentityService` via the cibseven-keycloak plugin's
  `ContainerBasedAuthenticationProvider` recipe.
- Both Java modules keep their state in **Postgres** (one container, a
  database each, schemas owned by Flyway); it survives restarts until
  `docker compose down -v`.
- Every service we write also ships its logs to **Graylog** as structured
  GELF, tagged with the service name, the log level and the Keycloak user id
  behind the request. Graylog is not published on any routable interface —
  see [Centralised logging](#centralised-logging-graylog) and
  [`docs/logging.md`](docs/logging.md).

## Security

The stack follows a written set of mandatory rules,
[`docs/security.md`](docs/security.md), each backed by negative tests. The
table maps the main controls to the
[OWASP Top 10 (2021)](https://owasp.org/Top10/). This is a design mapping,
not a certification. No external penetration test has been done.

| OWASP risk | Controls |
|---|---|
| A01 Broken access control | Least-privilege engine grants: applicants reach only the cases they started, through per-instance grants. Civil servants work only tasks routed to their group. Every document key and case id is checked against the caller. `/api` paths fall into public, internal or JWT classes, and anything unmatched is denied. |
| A02 Cryptographic failures | Co-owner, founder and payment links are HMAC-SHA256 signed and bound to case, party, round and expiry. They are never stored and are compared in constant time. HSTS sits on the TLS routers. |
| A03 Injection | Every form has a variable allowlist (`variable-policy.json`), so clients can't set system variables. Config beans can't be shadowed by process variables. FreeMarker output is escaped with `?json_string`/`?html`, and the MCP tools frame applicant text as untrusted for the LLM. |
| A04 Insecure design | Payment counts only on a provider callback signed with HMAC that matches the server-computed amount; the demo uses a mock bank. Capability links are minted server-side, never in the browser. |
| A05 Security misconfiguration | CSP, `X-Frame-Options`, `nosniff`, `Referrer-Policy`. Rate limits on public endpoints and MCP. Engine-only endpoints return 404 at the edge. `DefaultSecretsGuard` refuses dev-default secrets when `APP_REQUIRE_REAL_SECRETS=true`. |
| A06 Vulnerable components | Pinned images, Dependabot, `npm audit` and Trivy scans. Images are published only after the quality workflow passes. |
| A07 Authentication failures | Keycloak OIDC with PKCE. Tokens are kept in memory. JWT signature, issuer and audience are checked by the engine, the backend and MCP. |
| A08 Integrity failures | Internal calls need `X-API-Key` at Patchbay and `X-Internal-Token` at the backend; the engine attaches each only to its own destination. CI deploys pin the image tag to the commit SHA. |
| A09 Logging and monitoring | Structured GELF logs with the acting user id go to Graylog, which is loopback-only. The engine history records who did what. |
| A10 SSRF | Every connector URL is built on a reserved `patchbayBaseUrl` or `backendBaseUrl` bean, and the engine's checks of the service files refuse any other destination. Separate Docker networks isolate the services, and Gotenberg renders with JavaScript off and internal hosts on a deny list. |

**Code scanning:** besides the dependency, secret and image scans that run on
every push, the [`codeql`](.github/workflows/codeql.yml) workflow runs GitHub
CodeQL static analysis (`security-extended` queries) over the Java, TypeScript
and GitHub Actions code. It runs only when started by hand from the Actions
tab (**codeql** > **Run workflow**), and its findings appear under
**Security** > **Code scanning**.

**Demo exemptions:** the seeded users and passwords, dev-default secrets,
self-signed TLS, Keycloak `start-dev` and Postgres without TLS are accepted for the
demo and listed in `docs/security.md`. Replace them before real use.

## Talk to it from Claude Desktop (or any MCP client)

The same deployment is also reachable as an **MCP server** at
`/mcp`, so an MCP-capable AI assistant (Claude Desktop, Cursor, Codex,
Windsurf, claude.ai web Custom Connectors, …) can drive the deployment
in natural language. The sidecar serving this is at [`mcp/`](mcp/) —
see [`docs/mcp.md`](docs/mcp.md) for the full module guide.

**One-time setup** (per AI client).

Clients that speak the URL form natively (claude.ai web Custom
Connectors, Cursor with `connect_url`, etc.) just need
`http://localhost:3000/mcp` in their connector settings. Claude Desktop
on Windows currently doesn't — it rejects the `{"url":...}` config — so
go through the stdio bridge:

```bash
npm install -g mcp-remote
```

Then in `%APPDATA%\Claude\claude_desktop_config.json`:

```json
{
  "mcpServers": {
    "openregistry": {
      "command": "node",
      "args": [
        "C:\\Users\\<you>\\git\\openregistry\\mcp\\openregistry-bridge.mjs"
      ]
    }
  }
}
```

Fully quit Claude Desktop (tray → Quit) and reopen. The first MCP call
pops a browser to Keycloak — log in as a seeded user (`bart` / `bart`
applicant) **or click "Register"** to
create your own account. The
client now has a valid Bearer and remembers it for the session.

**What you can do, end-to-end.** Sixteen MCP tools cover the applicant
round trip and onboarding without anyone opening the React SPA. Reviewing
cases is not offered over MCP: staff roles work only in the back office.

**Process tools** (forward the caller's Bearer to the engine or the backend):

| Tool | Purpose |
|---|---|
| `list_services` | "What can I do here?" — enumerates `vehicleRegistration` and `businessRegistration`. |
| `describe_service(key)` | Returns the per-service variable schema + LLM training markdown. |
| `start_process(key, variables)` | Validates variables with Ajv, starts a real BPMN instance. |
| `list_my_tasks` | Tasks waiting on the current user (assigned OR claimable via candidate group). |
| `get_form_schema(taskId)` | Schema for a specific task's form. |
| `complete_task(taskId, variables)` | Validates against the task schema, auto-claims if needed, completes. |
| `list_my_processes` | Newest-first list of instances started by the current user, with state. |
| `save_draft(taskId, variables)` | Saves a partial, type-checked draft of a task's form. |
| `upload_document(category, filename, contentType, base64)` | Stages a PDF, JPEG or PNG (up to 10 MB) for a form. |
| `search_cases(query?, service?, status?)` | Keyword search over the caller's case history. |
| `get_my_profile()` | Everything known for autofill in one call. |
| `query_user_history(variableName)` | Most recent value the user has ever entered — the autofill primitive. |

**Identity tools** (Keycloak; never handle a password):

| Tool | Purpose |
|---|---|
| `get_started` | Who is signed in, which services there are and which tools to use next. |
| `get_signup_url` | Returns the hosted Keycloak sign-up URL + steps. Pure URL lookup. |
| `get_password_reset_url` | Returns the hosted Keycloak password-reset URL + steps. Pure URL lookup. |
| `send_account_invitation(username, email, firstName, lastName)` | Creates an invite-pending Keycloak user and emails them a magic link. The invitee sets their own password in Keycloak's form. |

A canonical session as `bart`:

> *"What services are available on the cib7 server?"* → `list_services`
> *"Register a company called Acme — board members Alice Aaver*
> *38501234567 and Bob Bork 49012345678, share capital €5000."* →
> `describe_service('businessRegistration')` then
> `start_process('businessRegistration', {...})` — auto-approved by DMN
> because Bart is an adult and capital ≥ €2500. Approval email lands in
> Mailpit.

A canonical session as a new user:

> *"I'd like to register a new user — username lisa, email lisa@x.com,*
> *first name Lisa, last name Simpson."* → `send_account_invitation`.
> Invitee opens Mailpit, clicks the magic link, sets a password in
> Keycloak's hosted form, and lands in the SPA signed in. The MCP
> service never sees a password — Claude never asks for one.

The MCP sidecar is a **stateless Bearer-proxy** — every tool call
forwards the AI client's Bearer token to the engine or the backend, which
validate issuer + audience + signature, and authorization runs against
the same `IdentityService` the SPA uses. There's no separate user store,
no separate audit trail, no "AI service account." Everything an AI
agent does is attributable to a real Keycloak user.

For the full architecture story (why a sidecar instead of an in-engine
plugin like
[`krixerx/cibseven-mcp-plugin`](https://github.com/krixerx/cibseven-mcp-plugin),
how OAuth2 PKCE-loopback works, how the per-service manifests get
generated from the spec), read [`docs/mcp.md`](docs/mcp.md).

## Project layout

```
openregistry/
├── docker-compose.yml              the local stack: deploy/ plus docker-compose.dev.yml
├── docker-compose.dev.yml          what development changes (builds, ports, dev Traefik)
├── deploy/                         the kit a server runs: compose file, realm, login theme,
│                                   database setup, Graylog input (deploy/README.md)
├── cib7/                           CIB seven 3.0 Spring Boot engine module
│   │                               (engine + plugins + connectors ONLY — no
│   │                               business endpoints; those live in backend/)
│   ├── pom.xml
│   ├── Dockerfile
│   └── src/main/
│       ├── java/com/openregistry/engine/
│       │   ├── EngineApplication.java
│       │   ├── OutboundConfiguration.java    exposes ${patchbayBaseUrl} and ${backendBaseUrl}
│       │   ├── OutboundCredentialsInterceptor.java  X-API-Key / X-Internal-Token by destination
│       │   ├── FrontendConfiguration.java    exposes ${frontendBaseUrl} (email links)
│       │   ├── PdfHelper.java                @Component("pdf") base64↔byte[]
│       │   ├── AuthorizationBootstrap.java   grants /applicant engine perms
│       │   └── keycloak/                     Spring Security + Keycloak identity wiring
│       └── resources/
│           ├── application.yaml
│           ├── processes/<service>/          BPMN + DMN — one engine deployment per folder
│           ├── templates/                    FreeMarker payloads for connectors
│           └── documents/                    PDF and email documents
├── backend/                        Business microservice (Spring Boot 4)
│   │                               Owns every /api/** surface; talks to the
│   │                               engine only via /engine-rest using the
│   │                               openregistry-business Keycloak service account
│   ├── pom.xml
│   ├── Dockerfile
│   └── src/main/
│       ├── java/com/openregistry/backend/
│       │   ├── BackendApplication.java
│       │   ├── engine/                       EngineClient (REST) + OAuth2 client-credentials wiring
│       │   ├── security/                     public / internal-token / JWT chains
│       │   ├── storage/                      S3 client + presigner + bucket bootstrap (RustFS)
│       │   ├── documents/                    Document JPA entity + repository + /api/documents
│       │   ├── consent/                      /api/public/consent/<purpose> (co-signing)
│       │   └── payment/                      /api/public/payments
│       └── resources/                        application.yaml; consent/, payment/,
│                                             documents.json (generated service files)
├── domain-registry/                PostgREST registries: db/migration (V1 baseline + one
│                                   generated V1.<n>__<entity>.sql each), test/run-tests.sh
├── pdf-renderer/                   Node sidecar (JSON-in/JSON-out over Gotenberg)
│   ├── server.js                   ~25 LOC Express wrapper
│   ├── gelf.js                     GELF UDP logger (service / level / no user)
│   ├── package.json
│   └── Dockerfile
├── patchbay/                       Integration service (Patchbay, pinned release)
│   ├── packages/                   integration packages as exported JSON: mail-send, pdf-render
│   ├── README.md                   how a package is changed (console export, never by hand)
│   └── Dockerfile                  zips the packages into /import
├── mcp/                            MCP sidecar — AI-callable surface (see docs/mcp.md)
│   ├── src/
│   │   ├── server.ts               Express + per-request MCP server/transport + 16 tools + LLM instructions
│   │   ├── auth/identity.ts        parses preferred_username for query construction
│   │   ├── auth/verify.ts          jose jwtVerify against Keycloak JWKS at the /mcp door
│   │   ├── engine/client.ts        Bearer-forward fetch wrapper to /engine-rest
│   │   ├── engine/variables.ts     plain JSON → Camunda { value, type } envelope
│   │   ├── keycloak/admin.ts       openregistry-backend service-account token + admin REST wrapper
│   │   ├── logging/gelf.ts         GELF UDP logger (service / level / user_id)
│   │   └── services/manifest.ts    walks /app/services-spec, Ajv-compiles schemas
│   ├── openregistry-bridge.mjs             stdio↔HTTP launcher for Claude Desktop on Windows
│   ├── package.json                @modelcontextprotocol/sdk, express, ajv, jose, tsx
│   ├── tsconfig.json
│   ├── Dockerfile                  node:24-alpine; build context is repo root
│   └── README.md                   quick-start + verify steps + troubleshooting
└── frontend/                       React + TypeScript + Vite app
    ├── public/content/             catalog.json, form definitions, service texts (/content/)
    ├── public/branding/            brand.json, tokens, logos, brand texts (/branding/)
    └── src/
        ├── api/
        │   ├── tasksApi.ts             /api/tasks and /api/services/{key}/model client
        │   ├── incidentsApi.ts        /api/backoffice/incidents client (incidents, job retries)
        │   ├── bpmn.ts                 flow graph and step names from the service model
        │   ├── documentsApi.ts         /api/documents client (uploads, downloads)
        │   └── *Api.ts                 payments / confirmations
        ├── pages/                      role-aware pages
        │   ├── ServicesPage.tsx        PartA — start a service
        │   ├── MyProcessesPage.tsx     PartA — applicant's cases + status
        │   ├── TasksPage.tsx           PartB — back-office task tree
        │   ├── IncidentsPage.tsx       PartB — open incidents + retry
        │   ├── TaskDetailPage.tsx      shared task form host
        │   └── CompletedProcessPage.tsx shared finished-process view
        └── form-renderer/              draws the Camunda form deployed with a task
```

---

## Run with Docker (recommended)

> **Just deploying, not developing?** You don't need this repository or a
> build at all — pre-built images are on Docker Hub. See
> [`deploy/README.md`](deploy/README.md) for the pull-only administrator
> guide (single-machine and TLS setups). To push a deploy to a server from
> GitHub instead of logging in to it, see [`docs/ci-cd.md`](docs/ci-cd.md).

Requires Docker with a recent Compose plugin (tested with v5.5.0).

```bash
docker compose up --build
```

All URLs and credentials are listed in the
[Test logins & consoles](#test-logins--consoles) table above.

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

---

## Add or modify a service

Services are **spec-first**: the spec under `docs/business/services/<service>/`
is the source and the generated files live in the modules. The analyst
owns the markdown; everything else is generated from it. No one hand-edits
BPMN or a form definition.

```
  1) Analyst writes spec        2) Service builder generates              3) Check + test      4) Commit
  docs/business/services/  ─▶  cib7/…/processes/<service>/*.bpmn, *.dmn ─▶  module tests (CI) ─▶  git, one
    <service>/                  cib7/…/templates/*.json.ftl                images on a          atomic
      README.md                 cib7/…/processes/<service>/*.form          test instance        change
      forms/*.md                backend/src/main/resources/ descriptors
      service-tasks/*.md        MCP manifest (build/)
      decisions/*.md (DMN)      README.md ▶ mermaid
```

### 1. Define (analyst — markdown only)

One folder per service under `docs/business/services/<service>/`.
Two starting points:

- **Blank skeleton** — the service-builder skill's `spec-template/`
  ([here](.claude/skills/service-builder/spec-template/)) has empty
  `README.md`, `forms/example-form.md`, `service-tasks/example-task.md`,
  and `decisions/example-decision.md` with placeholder fields and inline
  documentation on every section.
- **Worked example** —   [`vehicle-registration/`](docs/business/services/vehicle-registration/README.md)
  is the canonical filled-in spec. Read it side-by-side with the templates
  to see what good looks like.

The folder is the **single source of truth**; if a fact isn't in the spec,
the builder won't emit anything for it. The spec also carries the service's
tests as examples (decisions, fees, submissions, form behaviour, templates,
flow scenarios), which the module test suites run.

What the spec must cover:

| File | Defines | Becomes |
|---|---|---|
| `README.md` | Flow narrative, mermaid diagram, role/authorization matrix, process variables, state fee, write policy, flow scenarios | BPMN skeleton, fee descriptor, variable policy; the mermaid block is rewritten from the generated BPMN |
| `forms/<form-id>.md` | One file per user task: form id, audience, fields (name / type / required / validation), actions, send-back behaviour, submission and behaviour examples | A Camunda form `cib7/src/main/resources/processes/<service>/<form-id>.form` with its texts, a value schema, the MCP entry; one `<bpmn:userTask camunda:formRef="<form-id>" camunda:formRefBinding="deployment">` |
| `service-tasks/<task-id>.md` | One file per integration: HTTP method + URL, headers, payload template, response mapping, async semantics, examples | One `<bpmn:serviceTask>` with the `http-connector`; its FreeMarker payload under `cib7/src/main/resources/templates/` |
| `decisions/<decision-id>.md` (optional) | DMN inputs, outputs, hit policy, rules table, examples | One `.dmn` file in `cib7/src/main/resources/processes/<service>/`; one `<bpmn:businessRuleTask camunda:decisionRef="...">` |

**Conventions the builder relies on:**

- Form ids and task ids are kebab-case and globally unique (the builder
  refuses duplicates).
- Process variable names are spelled exactly the same in `README.md`,
  every form spec, every service-task spec, and every decision spec —
  `firstName`, not `first_name` in one and `firstname` in another.
- Roles use **slash-less** Keycloak group ids (`applicant`, not `/applicant`)
  in `candidateGroups`; see the project memory on
  [cibseven-keycloak group-path stripping](docs/cib7.md#bpmn-files).
- Large variables (PDFs, images, anything > 4 kB) are declared as `byte[]`
  in the variables table so the engine spills them to `ACT_GE_BYTEARRAY`
  — see [`docs/cib7.md` § Large process variables](docs/cib7.md#large-process-variables-bytes-typed).
- DMN files **must** declare `historyTimeToLive` (CIB seven hard rule).

### 2. Generate (service-builder skill)

Run `/service-builder` on the service. It reads every
markdown file, validates them
against the conventions above, and rewrites the generated files in place:
`cib7/src/main/resources/processes/<service>/` (BPMN, DMN, variable policy,
value schemas, Camunda forms), `cib7/src/main/resources/templates/`,
`frontend/public/content/locales/`,
`backend/src/main/resources/` (registries, co-signing, fees, document
categories), the MCP
manifests under `docs/business/services/<service>/build/`, and the mermaid
block in the service README.

**Modifications work the same way** — edit the markdown, re-run the
builder, and the generated files are rewritten. Never hand-edit generated
files; the next builder run will overwrite the change. A need the formats
cannot express (a new field type, a TSX form, a new bean) is a code change,
not something to work around in the spec.

### 3. Check and test

- **Checks:** the module test suites check formats, security rules and the
  spec's own examples on every pull request (`quality.yml`); the JUnit ones
  are tagged `pack` (`mvn -f cib7/pom.xml test -Dgroups=pack`, and
  `cd frontend && npm test -- --run src/pack`).
- **Run it:** `docker-publish.yml` builds the images of the commit; deploy that commit to a test instance
  (`deploy/`, the Deploy to VM workflow takes the commit as input) and walk
  the happy path and at least one edge case:
  1. **PartA — start the service as `bart`**, fill each user form, watch
     the row in **My cases** advance through each step.
  2. **PartB — pick up the task as `homer`**, exercise every gateway
     branch (approve, send-back, timer-driven side effects, …).
  3. Check the **Mailpit** inbox for the notification emails the flow
     emits.
  4. Check the back office's **Incidents** page for incidents; an
     incident means the engine hit something the spec didn't cover — fix
     the spec, re-run the builder, redeploy.

Locally, `docker compose up --build` runs every service.

### 4. Commit

Commit the spec **and** the generated files in a single atomic change, so
every commit builds and passes the checks. A commit message of the
form `<service>: <what changed in the spec>` keeps `git log` readable from
the analyst's perspective.

---

## UI and styling

The SPA uses its own design system in plain CSS, with **MUI v5** only for the
complex data grid on the Incidents page.

- **Tokens** ([`frontend/src/styles/tokens.css`](frontend/src/styles/tokens.css))
  define every colour of the one light scheme (navy ink on blue-grey paper,
  archive beige, stamp red for danger), the category accents, the fonts
  (Bricolage Grotesque for headings, Source Sans 3 for text, Red Hat Mono for
  case references, Noto Sans Arabic under `lang="ar"`) and radii.
- **Area stylesheets** under `frontend/src/styles/` (base, shell, landing,
  cases, forms, back office, public pages) build on the tokens. Generated
  forms keep the generator's class contract (`field`, `field-input`,
  `form-banner`, `btn btn-primary`), so a restyle never needs a regeneration.
- **Icons** come from [Lucide](https://lucide.dev) via `lucide-react`.
- **MUI** is themed from the tokens in [`frontend/src/theme/mui.ts`](frontend/src/theme/mui.ts)
  and wraps only the [`IncidentsPage`](frontend/src/pages/IncidentsPage.tsx) grid.

TEDI was removed in favour of this system: it was used by one form and one
button, fought the portal's own styling, and has no Arabic microcopy.

## How the form wiring works

Each BPMN user task names a Camunda form deployed with it:

```xml
<bpmn:userTask id="Task_SubmitDetails" name="Submit personal details"
               camunda:formRef="owner-vehicle" camunda:formRefBinding="deployment" />
```

`owner-vehicle.form` (a form-js schema with `openregistry` extensions and its
texts in every language) sits beside the BPMN and is deployed with it, so the
form belongs to the process version. Any portal loads it from
`GET /api/tasks/{id}/form` (the backend reads the engine's deployed form with
the caller's Bearer) and draws it with the schema
renderer (`frontend/src/form-renderer/schema/`); a finished case's form comes from
`GET /api/cases/{id}/last-form`.

This versions forms with the flow. Each deployment of a process carries its
own forms, so a case started on an earlier deployment keeps the forms it
started with, even after a redeploy changes them, while new cases get the new
ones.

**To add a form:** write its spec under `docs/business/services/<service>/forms/`
and run `/service-builder`; it emits the `.form` file, the BPMN user task with
the `camunda:formRef`, the value schema and the policy. No React code is written.

## Service task & the http-connector

The **Look up vehicle in registry** service task uses the official
[`cibseven-connect-http-client`](https://mvnrepository.com/artifact/org.cibseven.connect/cibseven-connect-http-client)
connector — a CIB seven Connect SPI connector that wraps Apache HttpClient 5.
It is wired in two places:

- **Connect plugin** — the CIB seven Spring Boot starter registers
  `ConnectProcessEnginePlugin` so the engine parses `<camunda:connector>`.
  The `cibseven-connect-http-client` dependency declared in `cib7/pom.xml`
  registers the connector itself through the Connect SPI.
- **BPMN** — the service task carries the connector config inline. The
  response body comes back as the `response` variable; Spin (bundled with the
  CIB seven engine) parses it inline. `price` has no fallback, so a missing
  VIN (404) or a refused call becomes an engine incident:

  ```xml
  <camunda:connector>
    <camunda:connectorId>http-connector</camunda:connectorId>
    <camunda:inputOutput>
      <camunda:inputParameter name="url">${registryBaseUrl}/rpc/lookup_vehicles</camunda:inputParameter>
      <camunda:inputParameter name="method">POST</camunda:inputParameter>
      <camunda:inputParameter name="headers">
        <camunda:map>
          <camunda:entry key="Content-Type">application/json</camunda:entry>
          <camunda:entry key="Accept">application/json</camunda:entry>
        </camunda:map>
      </camunda:inputParameter>
      <camunda:inputParameter name="payload">
        <camunda:script scriptFormat="freemarker" resource="templates/look-up-vehicle.json.ftl" />
      </camunda:inputParameter>
      <camunda:outputParameter name="price">${S(response).prop('value').numberValue()}</camunda:outputParameter>
    </camunda:inputOutput>
  </camunda:connector>
  ```

The service task runs `asyncBefore`, so after the first form is confirmed the
job executor runs the connector — the **Auto approval?** DMN task runs next,
and depending on the outcome either the process ends or the **Review
application** task appears a moment later (use the Tasks page **Refresh**
button).

## DMN decision table

The
[`vehicle-auto-approval.dmn`](cib7/src/main/resources/processes/vehicle-registration/vehicle-auto-approval.dmn)
is deployed alongside the BPMN. It has three inputs — `ownerAdult`
(Boolean), `price` (Double) and `vehicleAgeYears` (Integer) — and a single string output `autoDecision`. Hit policy is
`FIRST`: minors and vehicles from €50,000 go to review, an adult's vehicle under
€5,000 that is at least ten years old is approved, and everything else goes to
review.

The Business Rule Task references it inline, bound to the decision version
that shipped in the same service deployment:

```xml
<bpmn:businessRuleTask id="Task_AutoDecide" name="Auto approval?"
                       camunda:decisionRef="vehicle-auto-approval"
                       camunda:decisionRefBinding="deployment"
                       camunda:mapDecisionResult="singleEntry"
                       camunda:resultVariable="autoDecision" />
```

Each service's BPMN + DMN files live in
`cib7/src/main/resources/processes/<service>/` and are deployed as **one
named engine deployment per service** by
[`ServiceDeployments.java`](cib7/src/main/java/com/openregistry/engine/ServiceDeployments.java)
(the starter's single-bundle auto-deploy is off — `camunda.bpm.auto-deployment-enabled: false`
in [`application.yaml`](cib7/src/main/resources/application.yaml)). Editing
one service re-versions only that service; the others are duplicate-filtered
no-ops, and each service versions and rolls back independently.

## Timer boundary event + Mailpit

The **Review application** user task carries a non-interrupting timer
boundary event (`R/PT2M`). Every two minutes while the task is open the
engine job executor fires a parallel branch into a **Send reminder email**
service task — the user task itself stays open and can fire again. The
service task is just the `http-connector` POSTing the platform's neutral
`mail-send` model to Patchbay's `mail-send` integration, which maps it to
Mailpit's `/api/v1/send`. The URL is
`${patchbayBaseUrl}/api/v1/integrations/mail-send`, and the payload comes from
the template `reviewer-reminder-email.json.ftl`:

```ftl
{
  "from": { "email": "process@openregistry.local", "name": "Transpordiamet" },
  "to": [ { "email": "civil-servant@openregistry.local", "name": "Transport Authority officer" } ],
  "subject": "Reminder: vehicle registration awaiting review",
  "text": "${documents.text("vehicle-reviewer-reminder", execution)?json_string}"
}
```

The same integration is used on the send-back path to email the applicant the
rejection reason before looping back. `${patchbayBaseUrl}` is exposed by
[`OutboundConfiguration.java`](cib7/src/main/java/com/openregistry/engine/OutboundConfiguration.java)
as a Spring bean, driven by the `PATCHBAY_URL` env var. The engine never
addresses Mailpit directly: Patchbay holds Mailpit's address and the mapping
(`patchbay/packages/10-core-mail/`), and the engine adds the `X-API-Key`
header Patchbay requires (`OutboundCredentialsInterceptor`). The model is in
[`docs/service-files.md`](docs/service-files.md#integrations-a-service-may-call).

[Mailpit](https://mailpit.axllent.org/) (`axllent/mailpit:latest`) is a tiny
SMTP server + web UI; the inbox at <http://localhost:9901> visualizes every
email the process sends. The default `docker compose up` keeps Mailpit
network-internal — bring the inbox online with `docker compose --profile
dev up -d mailpit-ui`, which spins up a socat sidecar that publishes
:9901 on the host on demand.

## PDF generation (Gotenberg + pdf-renderer)

When the case ends in approval and the applicant provided an email, a
**Generate approval PDF** service task runs before the approval email. It is
yet another `http-connector` call — this time to Patchbay's `pdf-render`
integration at `${patchbayBaseUrl}/api/v1/integrations/pdf-render`, which maps
it to the `pdf-renderer/` sidecar; it takes JSON `{html, filename}`
and returns JSON `{filename, base64}`. The sidecar internally POSTs
`multipart/form-data` to **Gotenberg** (`gotenberg/gotenberg:9`, headless
Chromium) and base64-encodes the binary response — both warts that would
otherwise force the BPMN out of the connector pattern into a custom Java
delegate.

The decoded PDF lands in the `approvalPdfBytes` process variable as a
`byte[]` (not `String`), so the engine spills it into `ACT_GE_BYTEARRAY`
instead of the 4000-char `ACT_HI_VARINST.TEXT_` column. The
`approval-email.json.ftl` template re-encodes to base64 with
`${pdf.encode(approvalPdfBytes)}` when assembling the `mail-send` attachment.
See [`docs/cib7.md` § Large process variables](docs/cib7.md#large-process-variables-bytes-typed)
for the rationale and the corresponding `PdfHelper` bean.

## Cockpit / Tasklist / Admin webapps with Keycloak SSO

The `cibseven-bpm-spring-boot-starter-webapp` dependency mounts the classic
CIB seven webapps at `/camunda/**`. CIB seven's security starter
(`cibseven-bpm-spring-boot-starter-security`) adds a second Spring Security
filter chain that drives an OAuth2 Authorization Code flow against the
`openregistry-webapps` Keycloak client; once the user is logged in,
`ContainerBasedAuthenticationFilter` hands the user to the engine, whose
groups come from the cibseven-keycloak plugin — the same identity model the
`/engine-rest` Bearer-JWT chain uses. Logging out of the webapps ends the
engine session only; the Keycloak session lives on.

URL split — internal vs browser-visible — is handled in
[`application.yaml`](cib7/src/main/resources/application.yaml) by listing
every OAuth2 endpoint explicitly (no `issuer-uri`, which would trigger OIDC
discovery against an URL the engine container can't reach):

```yaml
spring.security.oauth2.client.provider.keycloak:
  authorization-uri: http://localhost:8180/...  # browser
  token-uri:         http://keycloak:8080/...   # backend
  jwk-set-uri:       http://keycloak:8080/...   # backend
  user-info-uri:     http://keycloak:8080/...   # backend
```

No ingress routes `/camunda`, so the webapps are not reachable from a
browser; the configuration is kept for a deployment that adds an internal
route (the `/openregistry-admin` group is the one authorized for them).

## Centralised logging (Graylog)

Every service we write logs twice: to stdout, so `docker compose logs -f
<service>` keeps working, and to **Graylog** as a structured **GELF** message.
Patchbay is the exception and logs to stdout only (`docker compose logs -f
patchbay`).
Each message carries the **service name**, the **log level** (both GELF's
numeric syslog severity and a readable `level_name`), and the **Keycloak user
id** of the person whose request produced it, where there is one. Full detail —
the field contract, the per-runtime wiring, troubleshooting — is in
[`docs/logging.md`](docs/logging.md).

```
cib7          ──GELF/UDP 12201──┐
backend       ──GELF/UDP 12201──┼──▶ graylog ──▶ opensearch       (message store)
mcp           ──GELF/UDP 12201──┤        └─────▶ graylog-mongodb  (config store)
pdf-renderer  ──GELF/UDP 12201──┘
```

### Access is loopback + SSH tunnel, never public

Nothing in the Graylog stack is published on a routable interface. The web UI is
bound to `127.0.0.1:9900` on the host, the GELF inputs are not published at all
(shippers are sibling containers reaching `graylog:12201` over the docker
network), and Traefik has no route to it. On a server:

```bash
ssh -N -L 9900:127.0.0.1:9900 <user>@<host>
```

then open <http://localhost:9900> and log in as `admin` / `admin` (the dev
default; set `GRAYLOG_ROOT_PASSWORD` + `GRAYLOG_ROOT_PASSWORD_SHA2` in `.env`
for anything real). Running the stack on your own laptop needs no tunnel —
<http://localhost:9900> is already the bound address.

Port 9900 rather than Graylog's native 9000 because RustFS already owns host
port 9000 here. If you tunnel to a different local port, set
`GRAYLOG_HTTP_EXTERNAL_URI` to match, or the UI will load and then fail every
request.

### What you get

Searches worth knowing, once you are in:

```
service:cib7 AND level_name:ERROR
user_id:bart
service:mcp AND _tool:start_process
```

`user_id` is deliberately **absent** rather than empty when no user is
attributable: `pdf-renderer` handles machine-to-machine calls,
the backend's `/api/public/**` token links have no session, and engine→backend
calls authenticate with a shared header. For a service-account token the value
is the client id.

### First start

The GELF UDP input is created automatically by a one-shot `curl` sidecar
(`deploy/graylog/provision-inputs.sh`), because Graylog keeps inputs in MongoDB and a
fresh volume has nothing listening on 12201. It is idempotent. If no messages
ever show up, that is the first place to look:

```bash
docker compose logs graylog-init     # echoes every API response
docker compose logs graylog          # cold start takes a couple of minutes
```

The Graylog stack adds roughly 2 GB of memory on top of the rest of the stack
(OpenSearch, Graylog and MongoDB together). `docker compose down -v` wipes the
message store, Graylog's configuration and the provisioned inputs.

**Graylog is not a replacement for the incident list.** A failed connector,
DMN or FreeMarker template still surfaces as an engine incident, on the back
office's Incidents page, with the retryable job attached. Graylog has the
log line; the incident is the thing you can retry.

## REST endpoints used

The SPA calls the backend; the backend calls the engine's `/engine-rest`
with the caller's Bearer:

| SPA call | Purpose | Engine call behind it |
|------|---------|---------|
| `GET  /api/public/services` | List services | `GET /process-definition?latestVersion=true` (service account) |
| `GET  /api/services/{key}/model` | Steps and flows of a service, for the progress timeline | `GET /process-definition/key/{key}/xml` |
| `POST /api/forms/processes/{key}/start` | Start a case | `POST /process-definition/key/{key}/start` |
| `GET  /api/tasks` | List open tasks (`?processInstanceId=` for one case) | `GET /task` |
| `GET  /api/tasks/{id}` | Task details, including `camundaFormRef` | `GET /task/{id}` |
| `GET  /api/tasks/{id}/form` | The task's Camunda form | `GET /task/{id}/deployed-form` |
| `GET  /api/forms/tasks/{id}` | Values for the form | `GET /task/{id}/form-variables` |
| `POST /api/forms/tasks/{id}` | Submit the form | `POST /task/{id}/claim` (if unassigned), `POST /task/{id}/complete` |

The back office's incidents and job retries go through the backend too, at
`/api/backoffice/incidents`.

---

## Design choices

Where OpenRegistry differs from `docs/human-role-react-forms-spec.md`:

| Spec | OpenRegistry | Why |
|------|----------|-----|
| `cib:` BPMN namespace (§5.3) | Standard **`camunda:`** namespace | CIB seven uses `camunda:` — confirmed against the official `cibseven-get-started-spring-boot` example. The spec's §5.3 is inaccurate. |
| BFF between React and engine (D11) | The backend's `/api` is the gateway; the engine has no public route | The back office uses the same gateway; incidents are at `/api/backoffice/incidents`. |
| `camunda:formKey` → React form registry (§6, §8) | `camunda:formRef` → a Camunda form (`.form`) deployed with the process | The form belongs to the process version, and every portal (applicant, back office, MCP) reads the same form from the engine. |
| Form manifest + publish-time validation (§11) | A generated `variable-policy.json` and JSON schema per form | The service generator writes both from the spec; the engine refuses any variable or value a form may not write. |
| Single `json` Spin variable (§10) | Plain typed variables (`firstName`, `objectId`, `price`, `decision`, …) | Each variable is checked on its own against the form's schema; no Spin needed. |
| Separate edit/view form components (§8.2–8.3) | One component per form | The "entry then review" flow already gives one edit form and one read-only review form. |
| IdP groups → candidate groups | **Keycloak groups `/applicant` (assignee via `${initiator}`) and `/civil-servant` (candidateGroup `civil-servant` — slash stripped by the plugin)** | Implemented via `cibseven-keycloak` 2.2.1 with `useGroupPathAsCamundaGroupId: true`. The plugin maps path `/civil-servant` to engine group id `civil-servant`; see [`docs/cib7.md`](docs/cib7.md#bpmn-files). |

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
