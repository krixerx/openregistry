# Architecture

**When to read this:** before changing anything that crosses the
React ↔ engine ↔ external-API boundary; when adding a new component, port,
or deployment unit; when debugging "who calls whom" questions.

**Contents**
1. [System overview](#system-overview)
2. [Components](#components)
3. [Request flow — happy path](#request-flow--happy-path)
4. [Ports, URLs, and proxying](#ports-urls-and-proxying)
5. [Deployment topology](#deployment-topology)
6. [Data persistence](#data-persistence)
7. [Security posture (POC)](#security-posture-poc)
8. [Known trade-offs vs. the spec](#known-trade-offs-vs-the-spec)

---

## System overview

**Repo shape: one repository.** This repository holds the CIB seven
engine module (`cib7/`), the business microservice (`backend/`), the
document service (`document-service/`), the
frontend (`frontend/`), the mobile app (`mobile/`), the MCP sidecar
(`mcp/`), the Patchbay image and packages (`patchbay/`), the Keycloak realm
and login theme (`deploy/keycloak/`), Docker orchestration and the docs, so one
change can cross the React ↔ engine boundary atomically. Each module builds
one complete image, `openregistry-<module>`. The services are files in the
module that reads them (BPMN and documents in `cib7/`, registries, consent
and fees in `backend/`, form definitions and texts in `frontend/public/content/`),
listed with their formats in [`service-files.md`](service-files.md).

**Module split.** `cib7/` is a *clean engine*: CIB seven 3.0 + plugins +
connectors + BPMN/DMN/FreeMarker resources, no business endpoints. Every
`/api/**` surface (public owner-confirmation / founder-signature / payment
links, documents) lives in `backend/`,
a separate Spring Boot 4 microservice that reaches the engine exclusively
over `/engine-rest`, with the `openregistry-business` Keycloak service account
or the caller's own Bearer. The engine has no public route: browsers reach it
only through the backend's `/api`, and the back office's ingress answers
`/engine-rest` with 404 as well.

**Domain data.** The platform's own domain data (the registries a service
declares, and the case records that hold an application such as
business-registration's) lives in the domain registry (`domain-registry/`):
PostgREST over its own database, with SQL generated from each
`data/<entity>.md`. The backend stores none of it. Its generic form gateway
(`/api/forms/**`) writes a submitted form's record fields there with its own
role (`registry_backend`, network `registry-backend`) before it completes the
task with the caller's Bearer, so the application never becomes an engine
variable; the engine reads only derived facts back, and its documents read
the record through the `records` bean.

**Outbound rule.** The engine reaches external systems only through Patchbay
integrations, the backend only at its own address, and the domain registry
directly; it calls nothing else. "External" means anything that is not one of
our own core services: Mailpit, the pdf-renderer and the person registry
count as external, because they are the stand-ins for systems a real
deployment swaps out. The domain registry is our own, so no Patchbay sits in
front of it.

```
  Browser (React SPA) ──OIDC login──▶ Keycloak
   │  (PKCE)
   │  Bearer JWT
   │                 CIB seven 3.0 engine + REST API     (cib7/, Postgres; no public route,
   │                     │                                 called by backend, mcp, back-office ingress)
   │                     │
   │                     ├─ ${patchbayBaseUrl}/api/v1/integrations/<slug>  (X-API-Key)
   │                     │     ▼
   │                     │  patchbay — integration service (Patchbay, packages from git)
   │                     │     ├──▶ mail-send:  Mailpit /api/v1/send   (email + attachments)
   │                     │     ├──▶ pdf-render: pdf-renderer /render ──▶ Gotenberg
   │                     │     └──▶ person registry: PostgREST /rpc/<function> (persons_api token)
   │                     │            └──▶ Postgres openregistry_persons (model in person-registry/)
   │                     │
   │                     ├─ ${documentsBaseUrl}/v1/...   (create a PDF, file an upload;
   │                     │     Bearer secret on /v1/ only) ──▶ document service
   │                     │
   │                     ├─ ${backendBaseUrl}/api/...   (fee quote,
   │                     │     case events for the case history;
   │                     │     the engine adds X-Internal-Token on /api/internal/ only)
   │                     │
   │                     └─ ${registryBaseUrl}/rpc/<op>_<entity>   (vehicle lookup, case
   │                           record update_/facts_/get_; Bearer on /rpc/ only)
   │                                ▼
   │                           domain registry: PostgREST ──▶ Postgres openregistry_registry
   │                                (model in domain-registry/)
   │
   ├─ GET /registry/<entity> ─▶ domain registry, as registry_anon (public lists only:
   │                            the vehicle dropdown; token and query dropped)
   │
   └─ /api/... ───────▶  backend — business microservice  (backend/, Spring Boot 4)
                          │  public confirmations / payments,
                          │  documents (who may see one; the document service
                          │  keeps them),
                          │  case history (JPA; one record per case from the
                          │  engine's case events; every case list, case page,
                          │  access check and statistic reads it)
                          │  form gateway /api/forms, tasks /api/tasks and flow
                          │  models /api/services/{key}/model (caller's Bearer)
                          ├──▶ /engine-rest  (openregistry-business service account,
                          │                   or the caller's Bearer for the above)
                          ├──▶ domain registry /rpc/ (registry_backend: case records,
                          │                              certificates)
                          └──▶ document service /v1 (document-service/, Bearer secret)
                                 ├──▶ Postgres openregistry_documents
                                 └──▶ RustFS (S3)   ◀── browser presigned PUT/GET

                       mcp sidecar ◀── Claude Desktop / Cursor / Codex
                       (Bearer-proxy → backend /api, the caller's own token)

  cib7 · backend · document-service · mcp · pdf-renderer ──GELF 12201──▶ graylog
                                                     (loopback-only UI,
                                                      SSH tunnel to reach it)
  patchbay ──stdout──▶ docker compose logs patchbay  (console on loopback :8103)
```

The runtime pieces:

- **Keycloak** — OAuth2 / OIDC identity provider. Hosts the login form, issues
  JWT access tokens to the SPA, and exposes its Admin REST API to the backend's
  identity provider plugin.
- **React SPA** — single-page app, talks to Keycloak directly for login (via
  `keycloak-js`, PKCE), then to the same-origin paths `/api/...` (backend:
  Bearer for tasks, forms, documents and the back office's incidents, public
  for token-link pages) and `/registry/<entity>` (the domain
  registry's public lists, such as the vehicle dropdown, anonymous).
- **Engine service (`cib7/`)** — Spring Boot 4 app embedding the CIB seven
  3.0 process engine, exposing `/engine-rest` on internal networks only (no
  ingress routes it or the `/camunda` webapps). Auto-deploys every BPMN/DMN on the classpath at startup. Validates
  JWTs as an OAuth2 resource server and bridges the authenticated user into
  the engine's `IdentityService` per request. Contains no business REST
  endpoints — only engine, plugins, connectors, and process resources.
- **Business microservice (`backend/`)** — Spring Boot 4 app owning every
  `/api/**` surface: the public token-link endpoints
  (`/api/public/consent/<purpose>` for co-owner confirmation and co-founder
  signature, configured per purpose by `backend/src/main/resources/consent/<purpose>.yaml`,
  `/api/public/payments`), the anonymous service list
  (`/api/public/services`, read from the engine), `/api/documents` (checks who may
  upload or see a document, then asks the document service for the presigned
  link), the case history read API (`/api/cases`,
  `/api/cases/count`, `/api/cases/{id}/history`, `/api/cases/search`,
  `/api/cases/drafts`, and every case for reviewers at `/api/review/cases`),
  `/api/cases/{id}/last-form` (the Camunda form of a case's last completed
  user step, for the read-only case view; an open task's form comes from
  `/api/tasks/{id}/form`), the caller's open tasks (`/api/tasks`), a
  service's flow model for the progress timeline (`/api/services/{key}/model`), statistics, the back-office person
  screens (`/api/backoffice/persons`: civil-servant search, create and
  correct, through Patchbay's `person-*` integrations), the assisted start
  (`/api/backoffice/cases`, a case started for a person who stays its owner,
  moved to their account when they first sign in with their personal code),
  automatic reviewer assignment (`/api/admin/assignment`: per service an
  administrator turns it on; each new unassigned review task is then claimed
  for the available reviewer expected to finish it soonest, never the case's own
  applicant, by open tasks and pace over the last 14 days from the case
  history, and the decision is
  recorded with its reason; `ReviewerAssignment`), and the engine-only
  `/api/internal/**` endpoints (document filing, case history events). Talks to the engine only over `/engine-rest`, authenticated
  with the `openregistry-business` Keycloak service account (client_credentials; the
  service account is in `/openregistry-business`, whose engine grants and
  `BusinessAccountFilter` allow only the calls the backend makes).
- **Document service (`document-service/`)**: Spring Boot 4, an internal API
  that owns the document records, their files in RustFS and the document
  categories. The backend calls it with its own secret, for itself and for the
  engine's document tasks (`/api/internal/documents/**`); it calls neither
  ([README](../document-service/README.md)). It can also make a PDF from an
  approved template with `document-renderer` (`pdfgenrs` and our Typst
  templates); no process uses that yet. At its start the backend copies
  the document records it still holds from before the service existed, and does
  not start until they are copied (`OldRecordsMove`).
- **RustFS** — S3-compatible object storage for applicant uploads and
  engine-generated PDFs. The document service mints presigned PUT/GET URLs so the
  browser moves bytes directly; port `9000` stays host-published because S3
  signature v4 hashes the host header.
- **Mailpit** — local SMTP+HTTP test server. Notifications (reminder,
  send-back, approval) reach its `/api/v1/send` endpoint through Patchbay's
  `mail-send` integration; the inbox at `:9901` renders them with attachments.
- **Integration service (`patchbay`)** — [Patchbay](../patchbay/README.md), a
  pinned upstream release plus the packages `mail-send` and `pdf-render`,
  kept in git as unpacked console exports and imported at
  every start. The engine calls an integration by slug at
  `${patchbayBaseUrl}/api/v1/integrations/<slug>` with `X-API-Key`; Patchbay
  maps the platform's neutral payload to the external system's API and back
  and holds the system's address. `/config` is a `tmpfs`, so the console
  (loopback only, HTTP Basic) is for watching calls, testing and trying a
  change: a change is kept only by exporting it into git, and is lost on the
  next restart otherwise. A new integration is a new package under
  `patchbay/packages/`. Patchbay logs to stdout only, not to
  Graylog.
- **PDF stack**, only for cases on earlier process versions (the document service makes all other PDFs): two collaborating sidecars: **Gotenberg** (headless
  Chromium) handles the actual rendering, and **pdf-renderer** (a 20-line
  Node sidecar) sits in front of it to give the engine a JSON-in / JSON-out
  REST API. Without pdf-renderer the http-connector would have to build
  multipart bodies and handle binary responses, which would force a custom
  Java delegate.
- **MCP sidecar** — a standalone Node + TypeScript microservice that
  exposes the deployment as an AI-callable surface via the
  [Model Context Protocol](https://modelcontextprotocol.io). Claude
  Desktop (or any MCP-capable client) connects via `/mcp`, completes
  OAuth2 PKCE-loopback against Keycloak, and drives the deployment through
  **sixteen tools**: twelve process tools (`list_services`, `describe_service`,
  `start_process`, `list_my_tasks`, `get_form_schema`, `complete_task`,
  `save_draft`, `upload_document`, `search_cases`, `list_my_processes`,
  `get_my_profile`, `query_user_history`) plus four onboarding tools
  (`get_started`, `get_signup_url`, `get_password_reset_url`, `send_account_invitation`)
  for onboarding and password reset without ever asking the LLM to handle
  credentials. The sidecar is a **Bearer-proxy** in front of the backend's `/api`
  — it forwards the caller's token unchanged on every process call. It
  verifies the JWT signature against Keycloak's JWKS at the door so stale
  tokens surface as HTTP 401 (the signal mcp-remote needs to re-run OAuth);
  it never holds refresh tokens server-side and never persists per-user
  state. The engine remains the authoritative security boundary.
  Per-service variable schemas come from
  `docs/business/services/<svc>/build/mcp-service.json` generated by
  `/service-builder`. Full module guide: [`mcp.md`](mcp.md).

## Components

| Component | Tech | Where | Purpose |
|---|---|---|---|
| React SPA | React 18 + TypeScript + Vite + React Router 7 | `frontend/` | Services / Tasks / TaskDetail pages, the renderer for the Camunda forms deployed with each process |
| SPA auth client | `keycloak-js` | `frontend/src/auth/` | OIDC PKCE login + token refresh; gates every route |
| Ingress (servers; `--profile traefik` locally) | Traefik 3 | `deploy/docker-compose.yml` (`traefik` service) | Single public front door (`:443` on a server, `:3003` locally); path-routes `/api` → backend; `/mcp`, `/.well-known/oauth-protected-resource` → mcp; everything else → frontend. No route reaches the engine (`/engine-rest` and `/camunda` answer 404 from the frontend catch-all). The engine, backend, MCP, frontend, and Mailpit are network-internal; only Traefik, Keycloak, and RustFS publish host ports. |
| HTTP server (prod) | nginx | `frontend/nginx.conf` | Serves the built SPA: `index.html` and `env.js` `no-store`, hashed `/assets/` cacheable for a year and a 404 when missing, everything else falls back to `index.html`. In single-machine mode it also proxies the same-origin paths (`/api`, `/mcp`, `/mobile`) and answers `/engine-rest` and `/camunda` with 404; upstreams are variables resolved per request through Docker's DNS, so a recreated container is found again. Behind Traefik those paths are routed directly. |
| Dev server | Vite | `frontend/vite.config.ts` | Serves SPA in dev, proxies `/api` to `localhost:8101`, the only gateway to the engine. (Vite-dev does not use Traefik.) |
| Engine app | Spring Boot 4, CIB seven 3.0 starters | `cib7/` | Embedded engine + REST API; no business endpoints |
| Business microservice | Spring Boot 4 (webmvc + data-jpa + security) | `backend/` | All `/api/**`: public confirmation/payment links, documents (who may see one; the document service keeps them), case history (JPA `CaseHistory` and `CaseHistoryStep`, one record per case from the engine's case events; the case lists, case pages, access checks, statistics and the keyword search behind the `search_cases` MCP tool read it); engine access via `/engine-rest` with the `openregistry-business` service account |
| Document service | Spring Boot 4 (webmvc + data-jpa + security) | `document-service/` | Internal `/v1` API: uploads, document records by owner (case, person or company), download links. Called by the backend |
| Object storage | RustFS (S3-compatible) | compose service | Applicant uploads + generated PDFs under `process/{piId}/…`; presigned URLs minted by the document service |
| Process engine | CIB seven 3.0 (Camunda 7 fork) | starter dep | Executes BPMN, exposes `/engine-rest` |
| Connect plugin | `cibseven-engine-plugin-connect` | registered by the CIB seven Spring Boot starter | Enables `<camunda:connector>` service tasks |
| Connector | `cibseven-connect-http-client` (official `http-connector`) | declared in `cib7/pom.xml` | HTTP request via Apache HttpClient 5; response body parsed inline with Spin. Every call targets `${patchbayBaseUrl}/api/v1/integrations/<slug>` or `${backendBaseUrl}/api/...`; `OutboundCredentialsInterceptor` adds `X-API-Key` or `X-Internal-Token` by destination and strips both everywhere else |
| Integration service | Patchbay (`krixerx/patchbay`, pinned) | `patchbay/` (Dockerfile, `packages/`) | Maps the platform's `mail-send` and `pdf-render` payloads to Mailpit and the pdf-renderer, and the backend's `person-*` calls to the person registry |
| Identity provider plugin | `cibseven-keycloak` 2.2.1 | wired in `com/openregistry/engine/keycloak/KeycloakIdentityProvider.java` | `ReadOnlyIdentityProvider`: engine reads users/groups from Keycloak |
| REST API and webapp security | `cibseven-bpm-spring-boot-starter-security` (OAuth2 resource server and client) | `cib7/pom.xml`, `application.yaml`; `keycloak/EngineRestSecurityConfig.java` closes the engine's anonymous whitelist | Validates Bearer JWTs on `/engine-rest` and pushes the user into `IdentityService` per request; Authorization Code login for `/camunda` |
| Engine authorization bootstrap | `com/openregistry/engine/AuthorizationBootstrap.java` | local | The only group-level engine grants: applicants list and start services, civil servants read every case and retry jobs. Per-case access comes from `authorization/InitiatorAuthorizationListener.java` and the engine's default task authorizations (admins are handled by the plugin's `administratorGroupName`) |
| Identity provider | Keycloak 26 | `deploy/keycloak/openregistry-realm.json` + compose services `keycloak` and `keycloak-config` | OIDC; state in the `keycloak` database; realm `openregistry`, applied from the realm file on every `up`, seeded once with two users: `bart` / `bart` (applicant — PartA) and `homer` / `homer` (civil servant + admin — PartB) |
| Database | PostgreSQL 17 | `postgres` compose service, `postgres` Spring profile, Flyway | Engine (database `openregistry_cib7`), backend (database `openregistry_backend`), Keycloak (database `openregistry_keycloak`) and person registry (database `openregistry_persons`) state on the `postgres-data` volume, created by `postgres-setup`; in-memory H2 in the Java modules' tests |
| Email sink | Mailpit | compose service | Captures every notification + attachment the process sends; UI at `:9901` |
| PDF generator | Gotenberg 9 (headless Chromium) | compose service | Internal only, for cases on earlier process versions: converts HTML → PDF over multipart REST |
| PDF adapter | `pdf-renderer/` (Node + Express, 20 LOC) | local module, compose service | JSON-in / JSON-out facade over Gotenberg so the http-connector stays plain HTTP + JSON |
| MCP sidecar | `mcp/` (Node + TypeScript + Express + `@modelcontextprotocol/sdk` + `jose`) | local module, compose service | Streamable HTTP MCP transport at `/mcp`; OAuth2 PKCE-loopback against Keycloak; JOSE jwtVerify at the door; Bearer-forwards to `/engine-rest`; Ajv-validates inputs against per-service manifests; uses `openregistry-backend` service account for invitation emails |
| Per-service MCP manifests | `docs/business/services/<svc>/build/mcp-service.json` (generated) | `/service-builder` skill | Variable schemas + audience metadata; loaded by the MCP sidecar at startup |
| Aggregated MCP index | `docs/business/services/build/services.json` (generated) | `/service-builder` skill | Top-level catalog of MCP-callable services |
| Centralised logging | Graylog 7.1 + OpenSearch 2.19 + MongoDB 7 | `deploy/docker-compose.yml` (`graylog`, `opensearch`, `graylog-mongodb`, `graylog-init`) | GELF sink for every service we write. Each message carries `service`, `level` + `level_name`, and `user_id` where a Keycloak user is attributable. Web UI bound to `127.0.0.1:9900` only (SSH tunnel); GELF inputs unpublished. Inputs are provisioned by the one-shot `graylog-init` curl sidecar. See [`logging.md`](logging.md) |
| Log shippers | `logback-gelf` (cib7, backend, document-service) · hand-rolled GELF UDP module (mcp, pdf-renderer) | `*/logback-spring.xml`, `mcp/src/logging/gelf.ts`, `pdf-renderer/gelf.js` | Two mechanisms because the runtimes differ; one field contract. JVM services carry `user_id` from the SLF4J MDC, populated by `MdcUserFilter` after Spring Security's chain. Patchbay logs to stdout only (json-file rotation) |
| Container orchestration | Docker Compose | `deploy/docker-compose.yml`, with `docker-compose.dev.yml` on top for the local stack | Application services: `traefik`, `keycloak`, `keycloak-config` (one-shot), `postgres`, `postgres-setup` (one-shot), `cib7`, `document-service`, `document-renderer`, `backend`, `frontend`, `mobile`, `mailpit` (+ `mailpit-ui` in the `dev` profile), `gotenberg`, `pdf-renderer`, `rustfs`, `mcp`, `patchbay`, `person-registry-migrate` (one-shot), `person-registry`. Observability: `graylog`, `opensearch`, `graylog-mongodb`, `graylog-init` |

Detailed file-level wiring lives in [`frontend.md`](frontend.md) and
[`cib7.md`](cib7.md).

## Request flow — happy path

A single "Vehicle Registration" process instance:

```
1. User opens Services page (anonymous)
     SPA → GET /api/public/services          (backend reads the engine as openregistry-business)
2. User picks "Vehicle Registration", clicks Start
     SPA → POST /api/forms/processes/vehicleRegistration/start   (backend starts it with the caller's Bearer)
     SPA → GET  /api/tasks?processInstanceId={id}    (find first task; backend asks the engine with the caller's Bearer)
     SPA navigates to /tasks/{taskId}
3. TaskDetail loads the task + values and the Camunda form deployed with it
     SPA → GET /api/tasks/{taskId}                 (camundaFormRef.key "owner-vehicle")
     SPA → GET /api/forms/tasks/{taskId}           (form variables, plus record fields for a record-backed form)
     SPA → GET /api/tasks/{taskId}/form            (owner-vehicle.form, with its texts)
4. The form fetches the vehicle dropdown (browser → domain registry, anonymous)
     SPA → GET /registry/vehicles        (ingress → PostgREST /rpc/list_vehicles)
   and stages the ID upload
     SPA → POST /api/documents/upload-url → backend → document service (presigned link)
     SPA → PUT direct to RustFS
5. User submits → SPA submits the typed variables through the form gateway
     SPA → POST /api/forms/tasks/{taskId}
     Backend → (record-backed forms only) POST {registry}/rpc/submit_<entity>, then
     Backend → POST /engine-rest/task/{taskId}/claim      (only when unassigned)
     Backend → POST /engine-rest/task/{taskId}/complete   (caller's Bearer, engine fields only)
     ↓
6. Engine reads the application's facts, promotes the staged upload and looks the vehicle up (job executor)
     Engine → POST {registryBaseUrl}/rpc/facts_vehicle_applications   (ownerAdult, objectId, applicantHasEmail, co-owner party ids)
     Engine → POST {documentsBaseUrl}/v1/uploads/file   (engine adds its documents token)
     Engine → POST {registryBaseUrl}/rpc/lookup_vehicles {"vin": ...}   (engine adds its registry token)
     Spin reads value/age inline; engine writes `price`, `vehicleAgeYears`
     ↓
7. DMN auto-approval policy decides: auto-approve, or create the
   "Transport Authority review" user task (candidateGroup civil-servant)
     Reviewer approves → {decision: "approve"} — or sends back to step 3
     ↓
8. Engine has the state-fee invoice PDF made and emails its link (/invoice/{token}) and the pay link
     Engine → POST {documentsBaseUrl}/v1/documents   (the document service renders and stores it)
   then parks on "Wait for state fee payment" (receive task)
     Payer → public /pay/{token} page → POST /api/public/payments/{token}/checkout
           → payment provider (demo: MockPaymentProvider, /mock-bank/{sessionId})
     Provider → signed POST /api/public/payments/callback (HMAC, amount checked)
     Backend correlates PaymentReceived via /engine-rest/message
     ↓
9. Engine records the certificate in the certificate register, has its PDF made,
   process ends (Approved)
     Engine → {registryBaseUrl}/rpc/issue_certificate, then {documentsBaseUrl}/v1/documents as above
```

The full REST surface used by the SPA is listed in
[`frontend.md`](frontend.md#camunda-rest-endpoints-used).

### Case events, engine to backend

The backend keeps its own record of every case, so nothing has to read the
engine's history once a case has ended. The engine reports each case and
human-task change (case started, step opened, assigned, completed or
cancelled, an allowed variable changed, case ended) as a numbered event per
case, written to an outbox in its own transaction and posted in order:

```
Engine → POST {backendBaseUrl}/api/internal/case-history/events   (X-Internal-Token)
         {"processInstanceId": "<root case>", "events": [{"seq": n, "type": ..., ...}]}
Backend  locks the case_history row (or inserts it), skips seq <= last_seq,
         applies the rest in one transaction, answers 200 {accepted, lastSeq}
         409 {code: sequence_gap, expectedSeq}  a seq was skipped, nothing applied
         400                                    malformed batch
         5xx                                    storage failure; the engine retries
```

The record is two tables, `case_history` (one row per top-level case: service
key, definition, starter, the applicant's name from the `case-named` event,
language, status `running`, `completed`,
`cancelled` or `deleted`, the reached end event, start and end times, the
last applied `seq` and the case data) and `case_history_step` (one row per
user task or receive task instance, keyed by the engine's id, in order of
first appearance, with its status, assignee, times and the `decision` it
ended with). The case data is one JSON object stored as `text`, the same type
on Postgres and H2. A deleted draft stays as a `deleted` row without steps,
data or name, so a late event for it changes nothing. The ingest is never routed by
the ingress (see [Deliberately not published](#deliberately-not-published)).

Every reader takes cases from this record, never from `/engine-rest/history`:

```
SPA, mobile, MCP ──Bearer──▶ GET /api/cases?page&size        own cases, newest first (max size 200)
                             GET /api/cases/count            {"count": n}
                             GET /api/cases/{id}/history     record + steps + data, 404 if not yours
                             GET /api/cases/search           keyword search, scope in the query
                             GET /api/review/cases           every case; civil-servant or
                                                             openregistry-admin, else 403
backend ─────────────────▶ CaseAccessService, last form, drafts, staged uploads,
                             statistics: the same tables
```

`CaseAccessService` decides every case check from the record: reviewers may
see any case, everyone else the cases they started, nobody a deleted draft.
Only for an id it holds no record of yet (a case started a moment ago) does it
ask the engine's runtime, `/process-instance/{id}` and its `initiator`
variable. A draft is a running record with no completed user step; its delete
locks the record, tombstones it and deletes the running instance in one
transaction. Statistics read the records of the period and take only open
incidents from the runtime `/incident`. A backend test fails the build when a
main source file names `/history/`.

### Notifications and live updates, backend to portal

Four events on a case become a **notification** for its applicant, recorded in
the backend's `notifications` table in the same transaction as the fact:

| Kind | Recorded by | When |
|---|---|---|
| `certificate_issued` | the case event ingest | the case sets `certificateDocumentId`; for a case on an earlier process version, `POST /api/internal/documents/server-upload` files the `generated-certificate` |
| `sent_back` | the case event ingest | a user step opens for the case's applicant while the case data has a `sendBackReason` |
| `payment_due` | the case event ingest | the wait step `Task_WaitForPayment` opens |
| `certificate_withdrawn` | the back office's withdrawal | the register accepted it |

A row names the case, not the reader: whoever is `case_history.started_by` now
sees it, so an assisted case brings its notifications to the account. The case,
the kind and the source (document or step id) are unique, so a repeated event is
one notification. A `sent_back` or `payment_due` is read once its step ends. The
list leaves out rows older than 90 days, and a nightly job (03:30) deletes them.

While an applicant has the citizen portal in view, the page also holds an open
event stream, which says only *that* a case changed:

```
SPA ──Bearer──▶ GET  /api/notifications/stream    event: changed, data: <processInstanceId>
                GET  /api/notifications           what happened: kind, case, time, read; unread count
                POST /api/notifications/read      {"ids": [...]} → {"unread": n}
```

The ingest, the server upload and the withdrawal publish `CaseChanged`; after the
commit `CaseChangeListener` looks up the applicant and `ChangeStreams` writes to
their streams, each on its own thread, so a slow page delays nobody. A lost event
does no harm, because the page reads the state over REST each time a stream opens.

- A comment line every 25 seconds keeps proxies from closing a stream; the
  backend ends each one after 30 minutes, the session's idle time.
- A person holds at most 10 streams (an eleventh ends the oldest), the instance
  300; above that the answer is 503 `too_many_streams`. The limits are
  `app.notifications.stream` in the backend's `application.yaml`.
- **One backend instance only.** The open streams are held in memory, so with
  several instances a page would hear only of changes its own instance stored,
  and otherwise catch up at the next page change. Postgres `LISTEN/NOTIFY` is
  the likely next step.

## Ports, URLs, and proxying

| Environment | SPA origin | Engine + backend | Keycloak | How `/engine-rest` reaches the engine |
|---|---|---|---|---|
| Docker (`docker compose up`) | `http://localhost:3000` (the frontend nginx, container port 8080; with `--profile traefik` also Traefik on `http://localhost:3003`); back office `http://127.0.0.1:3002` | network-internal (nginx, or Traefik, routes `/api` to `backend:8085`, except `/api/internal/**` and the staff APIs, which answer 404; `/engine-rest` and `/camunda` answer 404) | `http://localhost:8180` (exposed) | only from the backend over `app`; every ingress answers `/engine-rest` with 404 |
| Local dev | `http://localhost:5173` (Vite) | `http://localhost:8100` (`mvn spring-boot:run`) | `http://localhost:8180` (run Keycloak separately or via `docker compose up keycloak`) | only from the backend, at `http://localhost:8100`; Vite proxies `/api` to the backend |

The SPA **always uses same-origin paths**: `/api/...`. That removes CORS from all engine and backend traffic: no
`Access-Control-*` config on either Java service. (One browser call still
crosses origins: document uploads/downloads go directly to RustFS on
`localhost:9000` with presigned URLs; the document service's `BucketBootstrap`
sets the bucket's CORS policy to the SPA origin for exactly that.)

Patchbay is not routed by any ingress. In Docker the engine reaches it at
`http://patchbay:8080` and its console is on `http://127.0.0.1:8103`
(`PATCHBAY_HTTP_PORT`); an engine run with `mvn spring-boot:run` defaults to
`PATCHBAY_URL=http://localhost:8103` and `BACKEND_URL=http://localhost:8101`,
so it reaches the compose Patchbay through that loopback binding.

### Host ports

| Range | What |
|---|---|
| 30xx, web apps | 3000 public portal, 3001 mobile app, 3002 back office, 3003 Traefik (local, `--profile traefik`; sign in to Swagger UI on 3000, its login returns there) |
| 81xx, services | 8100 engine, 8101 backend and 8102 MCP when run outside Docker, 8103 Patchbay console, 8104 document service when run outside Docker, 8180 Keycloak |
| 9xxx, data and tools | 9000 RustFS, 9900 Graylog, 9901 Mailpit, 9910 person registry, 9911 domain registry |

A new host port goes in its range. The ports inside the containers are separate and do not
change with these, because a server's own `routes.yml` names them.

### Deliberately not published

| Surface | Why | How to reach it |
|---|---|---|
| Graylog web UI | central log store; holds user ids and message content | published on `127.0.0.1:9900` only — `ssh -N -L 9900:127.0.0.1:9900 <user>@<host>` |
| Graylog GELF inputs (`12201` UDP) | shippers are sibling containers | docker networks only (one `gelf-<shipper>` network each, see [Networks](#networks)), no host port |
| Document service API | every document's record and links | the backend over `documents-backend` with `DOCUMENTS_BACKEND_TOKEN`, the engine over `documents-engine` with `DOCUMENTS_ENGINE_TOKEN` (create a PDF and file an upload only) |
| Backend `/api/internal/**` | engine-only endpoints, called by the engine with `X-Internal-Token` | the `app` network, token checked in constant time; nginx and Traefik answer 404 |
| Patchbay console and admin API | HTTP Basic, no lockout; the Test button calls any host Patchbay reaches | published on `127.0.0.1:8103` only (`PATCHBAY_HTTP_PORT`) — `ssh -N -L 8103:127.0.0.1:8103 <user>@<host>` |
| Domain registry API (PostgREST) | the platform's registries; only public lists are routed (`GET /registry/<entity>`, anonymous) | the engine over `registry` with `REGISTRY_TOKEN`, the backend over `registry-backend` with `REGISTRY_BACKEND_TOKEN` (case records and the certificate register only); administrators on `127.0.0.1:9911` only (`REGISTRY_PORT`), with a one-hour token from `deploy/domain-registry-token.sh` |
| Person registry API (PostgREST) | every person's personal code, names and contacts | Patchbay over `persons`; administrators on `127.0.0.1:9910` only (`PERSON_REGISTRY_PORT`): `ssh -N -L 9910:127.0.0.1:9910 <user>@<host>`, with a one-hour token from `deploy/person-registry-token.sh`; no request without a token |
| Patchbay integration API, Gotenberg, pdf-renderer, Mailpit API | integration plumbing | only from the services that call each (Patchbay: the engine and the backend), see [Networks](#networks) |
| Mailpit web UI | unauthenticated inbox | opt-in `dev` compose profile |
| Mailpit at `/mailpit` (deploy bundle, `tls` profile) | shared demo inbox: any logged-in user reads every mail | `mailpit-auth` (oauth2-proxy, Keycloak client `openregistry-mailpit`); `DELETE` and the send API unrouted; a demo exemption in `docs/security.md` |
| Traefik dashboard | auth-free | `127.0.0.1:8081` only |

## Deployment topology

`deploy/docker-compose.yml` defines the whole stack: a server runs it as it is, with
published images. The root `docker-compose.yml` includes it and puts
`docker-compose.dev.yml` on top, which builds the images from source and changes
a few ports, networks and restart rules. The local stack reads both
`.env` in the root and `deploy/.env`, if they exist; the root file wins where
both set a variable. Port variables take the kit's `ip:port` form: a bare port
publishes on every interface.

The application services are listed below, plus the
`dev`-profile `mailpit-ui` sidecar and the four-container Graylog group:

- **keycloak** — the official Keycloak image in production mode
  (`start --import-realm`, one node), with its state in the `keycloak` database on the shared Postgres
  (`KC_DB=postgres`, network `idp-db`), so a recreate changes no account.
  Sends account mail (password reset) to the server the `KEYCLOAK_SMTP_*`
  variables name: Mailpit over `idp-mail` when they are unset, a real relay
  (Gmail on the VM) when `.env` sets them; its other networks reach the
  internet.
  Mounts `deploy/keycloak/openregistry-realm.json` and `deploy/keycloak/openregistry-users-0.json`,
  which it imports only when the realm does not exist yet (an empty
  database); on every later start it skips both. Publishes port `8180`
  mapped to container port `8080`. `KC_HOSTNAME` (from `PUBLIC_KEYCLOAK_URL`)
  pins a single canonical issuer URL.
- **keycloak-config**: one-shot `adorsys/keycloak-config-cli`, run on every
  `up` once Keycloak is healthy. Applies the realm file to the running realm
  (settings, roles, groups, client scopes, clients and their service
  accounts), resolving its `${VAR}` placeholders from its environment; it
  deletes only what it created itself and does not manage users. `cib7`,
  `backend` and `mcp` start only after it succeeded, so a realm the services
  cannot use stops the stack instead of starting it half-configured.
- **postgres-setup**: one-shot on the `postgres` image, run on every `up`
  once Postgres accepts TCP connections. Runs
  `deploy/postgres/init/01-databases.sh`, which creates any missing role and
  database of `cib7`, `backend`, `documents`, `keycloak`, `persons` and `registry` (databases prefixed
  `openregistry_`) and changes nothing that
  exists, so a volume made before a database was added gets it without a
  wipe. Keycloak waits for it.
- **cib7** — built from `cib7/Dockerfile` with the repository root as
  context (the build copies `frontend/public/branding` onto the classpath as
  `branding/`). CI publishes every module's image as `openregistry-<module>`
  (this one as `openregistry-engine`), and a deployment runs those
  (`deploy/`, [`ci-cd.md`](ci-cd.md)).
  Network-internal on port `8080` (reached through Traefik / the frontend
  nginx). Reaches Keycloak over the docker network at `http://keycloak:8080`
  (internal), while the browser uses `http://localhost:8180` (external) —
  see the "issuer-URL split" note below. Depends on `postgres` and `keycloak`
  (healthy) and `patchbay` (healthy). Reads `PATCHBAY_URL=http://patchbay:8080`
  `BACKEND_URL=http://backend:8085`, `REGISTRY_URL` and `DOCUMENTS_URL` (exposed to BPMN as
  `${patchbayBaseUrl}`, `${backendBaseUrl}`, `${registryBaseUrl}` and
  `${documentsBaseUrl}`): email goes through Patchbay, the fee quote and the
  case events to the backend, PDFs and uploads to the document service. It holds `PATCHBAY_API_KEY` (sent as `X-API-Key` to
  `/api/v1/integrations/` only) and `INTERNAL_TASK_TOKEN` (sent as
  `X-Internal-Token` to `/api/internal/` only), `REGISTRY_TOKEN` and
  `DOCUMENTS_ENGINE_TOKEN`, and knows no external
  system's address.
- **backend** — built from `backend/Dockerfile`. Network-internal on port
  `8085`; Traefik (and the frontend nginx fallback) route `/api` to it.
  Owns the `/api/**` business surface; depends on `keycloak` (healthy),
  `document-service` and `cib7` (both started: everything but
  documents works without the document service). Authenticates its
  `/engine-rest` calls with the `openregistry-business` service account and shares
  `INTERNAL_TASK_TOKEN` with the engine, which sends the `X-Internal-Token`
  header on the BPMN-called `/api/internal/**` endpoints.
- **document-service**: built from `document-service/Dockerfile`.
  Network-internal on port `8086`, with no route at any ingress. Depends on
  `postgres-setup` (completed) and `rustfs` (healthy).
- **document-renderer**: built from `document-renderer/Dockerfile`
  (`pdfgenrs` with our templates and fonts). Port `8080` on
  `documents-render` alone, read-only, no health check because the image has
  no shell; the document service starts without it.
- **rustfs** — S3-compatible object storage, host-published on `:9000` (the
  browser hits it directly with presigned URLs; S3 signature v4 hashes the
  host header, so it stays off the proxy). Bucket, CORS, and a 24h
  `pending/` lifecycle rule are bootstrapped by the document service on startup.
- **frontend** — built from `frontend/Dockerfile` (multi-stage: Vite
  build → `nginx-unprivileged`, uid 101); the build output includes
  `public/content/` and `public/branding/`, served at `/content/` and
  `/branding/`. Publishes port `3000` mapped to container
  port `8080`. Sets the security headers and the `/api/public` and `/mcp`
  rate limits; its CSP is generated at start from `KEYCLOAK_URL` and
  `S3_PUBLIC_URL`. `depends_on: cib7` (start ordering only — nginx does not
  wait for the engine to be healthy). **backoffice** is the same Dockerfile
  with `PORTAL=backoffice` (`openregistry-backoffice`): the back-office build
  behind `frontend/nginx-backoffice.conf`, on `${BACKOFFICE_HTTP_PORT:-127.0.0.1:3002}`,
  which adds `X-Backoffice-Ingress` and routes no `/mcp`, `/mobile` or engine
  webapps; the citizen ingresses do not route the staff APIs
  ([`security.md`](security.md) §14). **mobile** is the same shape on
  `3001` → `8080` (`mobile/Dockerfile`, which copies
  `frontend/public/branding` to `/mobile/branding/` and the service texts to
  `/mobile/content/locales/`; its start script also fills the page title and
  install manifest from the branding).
- **mailpit** — `axllent/mailpit:v1.31.3`. Network-internal: web UI and send
  API on `8025`, SMTP on `1025` (Keycloak's account mail over `idp-mail`;
  Patchbay's `mail-send` uses the HTTP API). The UI is published on `:9901` only through the `dev`-profile
  `mailpit-ui` socat sidecar.
- **gotenberg** — `gotenberg/gotenberg:9.12.0`. Headless Chromium wrapped in
  a REST API. Internal only (no host port mapping) on an `internal` network
  shared with pdf-renderer alone; renders with JavaScript disabled and a
  `--chromium-deny-list` covering `file://` outside its work dir, private
  and loopback IPs and every single-label (compose service) hostname.
- **pdf-renderer** — built from `pdf-renderer/Dockerfile` (Node 24 +
  Express). Internal only on port 8088. JSON-in / JSON-out adapter in
  front of Gotenberg. Hides Gotenberg's multipart input format and binary
  output from the http-connector, which only handles plain
  `application/json` cleanly. Called by Patchbay's `pdf-render`.
- **patchbay** — built from `patchbay/Dockerfile`: the pinned Patchbay
  release plus the packages under `patchbay/packages/` (CI publishes it as
  `openregistry-patchbay`). Runs as uid 10001. Integration API on `8080`,
  for the engine on `integration`; console and
  admin API published on
  `${PATCHBAY_HTTP_PORT:-127.0.0.1:8103}`. `/config` is a `tmpfs`
  (`/config:uid=10001`), so every start imports the packages into an empty
  folder: each integration goes live with the version its package holds, and
  a console change is gone after a restart. Connection addresses come from
  `MAPPER_URL_MAILPIT` and `MAPPER_URL_PDF_RENDERER` (a pack connection would
  come per instance from the deploy kit's `patchbay-pack.env`), the inbound key from
  `PATCHBAY_API_KEY`, the console login from `PATCHBAY_ADMIN_USER` /
  `PATCHBAY_ADMIN_PASSWORD`; the call log is on locally and off in the deploy
  kit. Its health check is the readiness endpoint, which the engine waits
  for. Logs to stdout with json-file rotation:
  `docker compose logs -f patchbay`.
- **person-registry-migrate**: one-shot, built from `person-registry/Dockerfile`
  (the pinned Flyway image plus `person-registry/db/migration`; CI publishes it
  as `openregistry-person-registry`). Applies the person registry's data model
  to `openregistry_persons` as its owner `persons` after `postgres-setup`, then
  exits.
- **person-registry**: the official PostgREST image, pinned by version and
  digest, read-only root, uid 1000. Serves only the functions of the `api`
  schema (`PGRST_DB_SCHEMAS=api`), logging in as `persons_authenticator` and
  switching to `persons_api`, the role every token must name; there is no
  anonymous role, so a request without a valid token gets 401. `GET /` with a
  token returns its Swagger 2.0 description. Called by Patchbay over `persons`;
  port 3000 is published on `${PERSON_REGISTRY_PORT:-127.0.0.1:9910}`.
  Starts after `person-registry-migrate`. Logs to stdout with json-file
  rotation. The model, the API and the tests are described in
  [`person-registry/README.md`](../person-registry/README.md).
- **mcp** — built from `mcp/Dockerfile` with the repository root as
  context: it copies `docs/business/services` (the specs and MCP manifests),
  `cib7/src/main/resources/processes` (the form schemas) and the engine's
  `core-v1.json`. Node 24 +
  TypeScript + Express + `@modelcontextprotocol/sdk` + `jose`. Internal
  only on port 8090; exposed publicly via nginx at `/mcp` and the
  OAuth resource metadata at `/.well-known/oauth-protected-resource`.
  Depends on `keycloak` (healthy) and `backend` (started). Env-driven
  (`MCP_RESOURCE_URL`, `MCP_APPLICANT_PORTAL_URL`, `MCP_MAILPIT_URL`,
  `KEYCLOAK_ISSUER_URL`, `KEYCLOAK_INTERNAL_URL`, `KEYCLOAK_REALM`,
  `KEYCLOAK_ADMIN_CLIENT_ID`, `KEYCLOAK_ADMIN_CLIENT_SECRET`,
  `BUSINESS_URL`, `SERVICES_SPEC_DIR`) so the same image works in dev and
  CI without
  rebuilds.
- **graylog / opensearch / graylog-mongodb / graylog-init** — the centralised
  log store. `graylog` publishes its web UI on `127.0.0.1:9900` only
  (Graylog's native 9000 is taken by RustFS on the host) and keeps its GELF
  UDP input on port 12201 **unpublished**, because every shipper is a
  sibling container. OpenSearch is wired directly via
  `GRAYLOG_ELASTICSEARCH_HOSTS` with `GRAYLOG_SKIP_PREFLIGHT_CHECKS=true`, so
  no Data Node and no interactive preflight UI stands between
  `docker compose up` and a working stack. `graylog-init` is a one-shot
  `curlimages/curl` sidecar that creates the input through the REST API —
  Graylog keeps inputs in MongoDB, so a fresh volume would otherwise have
  nothing listening. Unlike every other service here these four use **named
  volumes** (`graylog-data`, `graylog-opensearch-data`,
  `graylog-mongodb-data`, `graylog-mongodb-config`): OpenSearch and MongoDB run
  non-root and are strict about data-directory ownership, which host bind
  mounts get wrong on Windows and macOS. Details in [`logging.md`](logging.md).

### Networks

Containers share a network only when one of them calls the other
(`docs/security.md` rule 9). The map is at the end of `deploy/docker-compose.yml`; the
networks have explicit names (`openregistry-<name>`), so
`docker network inspect openregistry-integration` lists who is on one.

| Network | Members | Carries |
|---|---|---|
| `edge` | traefik, frontend, backoffice, mobile, backend, mcp | ingress (Traefik or the frontend/mobile/back-office nginx) to the services it routes; mcp → backend |
| `app` | cib7, backend, keycloak, keycloak-config | backend ↔ cib7, both → `keycloak:8080` (JWKS, tokens, admin API); keycloak-config → Keycloak's admin API |
| `idp-mcp` (internal) | mcp, keycloak | the sidecar's JWKS and admin API calls; no route off the host |
| `db` (internal) | postgres, cib7, backend, postgres-setup | the engine's and the backend's databases; postgres-setup creating missing ones |
| `idp-db` (internal) | postgres, keycloak | Keycloak's database; no route off the host |
| `persons-db` (internal) | postgres, person-registry, person-registry-migrate | the person registry's database; no route off the host, and nothing on `db` reaches PostgREST |
| `registry-db` (internal) | postgres, domain-registry, domain-registry-migrate | the domain registry's database; no route off the host |
| `registry` (internal) | cib7, domain-registry | the engine calling the domain registry's `/rpc/` with its token; no route off the host |
| `registry-backend` (internal) | backend, domain-registry | the backend writing case records, and checking and withdrawing certificates, with `REGISTRY_BACKEND_TOKEN`; no route off the host |
| `registry-public` | frontend, traefik, domain-registry | the ingress's public lists (`GET /registry/<entity>`); not internal, because Docker publishes no port of a container whose networks are all internal |
| `persons` | patchbay, person-registry | Patchbay's person integrations calling PostgREST; not internal, because Docker publishes no port of a container whose networks are all internal |
| `idp-mail` (internal) | keycloak, mailpit | Keycloak's account mail (password reset) to Mailpit's SMTP while no relay is set; no route off the host |
| `documents-backend` (internal) | backend, document-service | the backend's document calls, with `DOCUMENTS_BACKEND_TOKEN`; no route off the host |
| `documents-engine` (internal) | cib7, document-service | the engine creating PDFs and filing uploads, with `DOCUMENTS_ENGINE_TOKEN`; no route off the host |
| `documents-db` (internal) | postgres, document-service | the document service's database; no route off the host |
| `documents-render` (internal) | document-service, document-renderer | PDF rendering; no route off the host |
| `storage` | document-service, rustfs | the document service's S3 client |
| `integration` | cib7, patchbay | the engine calling Patchbay integrations |
| `persons-integration` (internal) | backend, patchbay | the backend calling the `person-*` integrations only; no route off the host |
| `mail` | patchbay, mailpit, mailpit-ui (and mailpit-auth in `deploy/`) | outbound email |
| `pdf` | patchbay, pdf-renderer | PDF rendering requests |
| `render` (internal) | pdf-renderer, gotenberg | HTML → PDF; no route off the host |
| `gelf-cib7`, `gelf-backend`, `gelf-documents`, `gelf-pdf`, `gelf-mcp` | each shipper with graylog | GELF from cib7, backend, document-service, pdf-renderer and mcp |
| `logstore` (internal) | graylog, opensearch, graylog-mongodb, graylog-init | Graylog's own stores and its input provisioning |
| `ingress-idp`, `ingress-s3` (`deploy/`) | traefik + keycloak / rustfs | only used when `routes.yml` routes the Keycloak or S3 hostname |

The engine calls the backend over `app`, which they already share. Graylog
joins one `gelf-<shipper>` network per shipper rather than every shipper
joining one log network, because a shared log network would connect every
shipper to every other one. Patchbay shares no network with Keycloak,
Postgres, RustFS or Graylog: the console's Test button and an integration
can call any host Patchbay reaches, and Graylog's API listens on all of
Graylog's networks. It shares `integration` with the engine, whose endpoints
there need a JWT or the webapp login, and `persons-integration` with the
backend, whose `/api/internal/` needs a token Patchbay does not hold
(`docs/security.md` rule 9).
Two consequences to keep in mind:
adding a call between two services means putting both on a common network
here, and the two dozen or so bridge networks take a visible share of Docker's
default address pool (`could not find an available, non-overlapping IPv4
address pool` means prune unused networks or widen `default-address-pools`).

Keycloak stays reachable by its compose name for every service that validates
tokens, on `app` or, for MCP, on `idp-mcp`. No container needs the public issuer URL: the `iss` claim is
a string compare against `KEYCLOAK_ISSUER_URL` (see the issuer-URL split
below).

The engine, the backend, the document service and Keycloak keep their state in
one Postgres container, in separate databases with separate login roles, on the
`postgres-data` volume (see Data persistence below). Keycloak reaches it over
`idp-db` and the document service over `documents-db` rather than `db`, so
neither shares a network it has no reason to use. RustFS bind-mounts `./.data/rustfs` in
dev so uploaded bytes survive.

**Issuer-URL split.** Keycloak issues JWTs with an `iss` claim matching its
`KC_HOSTNAME`, pinned here to `http://localhost:8180` — the URL the
browser uses. The backend, sitting in a docker container, can't reach
`localhost:8180` (that resolves to the backend itself). The standard
production pattern is to use two URLs:

| Role | URL | Used by |
|---|---|---|
| Public (`iss` claim, browser login redirects) | `http://localhost:8180` | Browser (`keycloak-js`), the engine's and backend's `iss` validators |
| Internal (server-to-server) | `http://keycloak:8080` | Engine's identity provider plugin (Admin REST), JWKS fetches and the backend's token endpoint |

The engine and the backend both build their JWT decoder from Spring Boot
properties (`spring.security.oauth2.resourceserver.jwt.*`): keys from
`jwk-set-uri` (internal URL), and the `iss` claim compared with `issuer-uri`
(the public URL; a plain string compare, no HTTP call, because `jwk-set-uri`
is set too). The
plugin's Admin REST calls also use the internal URL. Tokens minted by the
same Keycloak carry `iss=localhost:8180` regardless of which interface a
service talks to. If you change the Keycloak hostname for production, change
`PUBLIC_KEYCLOAK_URL` (Keycloak's `KC_HOSTNAME` and the realm's `frontendUrl`), `KEYCLOAK_ISSUER_URL` (engine + backend, public
URL), `KEYCLOAK_URL` (engine + backend, internal URL), and
`frontend/src/auth/keycloak.ts` together.

## Data persistence

- **One Postgres container, six databases.** `postgres` (17, alpine) holds
  `openregistry_cib7` for the engine, `openregistry_backend` for the business
  service, `openregistry_documents` for the document service, `openregistry_keycloak` for Keycloak (every account, its credentials
  and groups, and the realm's configuration), `openregistry_persons` for the
  person registry and `openregistry_registry` for the domain registry, each owned by its own login role that cannot connect to
  the others' databases. The persons database has two more roles:
  `persons_authenticator`, PostgREST's login, which can do nothing but switch
  to `persons_api`, which may only execute the `api` functions. `deploy/postgres/init/01-databases.sh` creates any missing
  role and database: on the first start of an empty `postgres-data` volume,
  and again on every `up` through `postgres-setup`. It never alters an
  existing role, so a changed password needs `ALTER ROLE`. The passwords
  come from `.env` (`ENGINE_DB_PASSWORD`, `BACKEND_DB_PASSWORD`,
  `KEYCLOAK_DB_PASSWORD`, `PERSONS_DB_PASSWORD`, `PERSONS_AUTHENTICATOR_PASSWORD`,
  `REGISTRY_DB_PASSWORD`, `REGISTRY_AUTHENTICATOR_PASSWORD`,
  `POSTGRES_PASSWORD`). The container sits only on internal networks: `db`,
  shared with `cib7`, `backend` and `postgres-setup`; `idp-db`, shared with
  `keycloak`; `persons-db`, shared with the person registry; and
  `registry-db`, shared with the domain registry.
- **Spring profile `postgres`** (set by docker-compose next to `graylog`)
  switches each service from Boot's in-memory H2 to its database. Without it,
  as in tests and `mvn spring-boot:run`, both modules run in-memory H2 through
  the same migrations.
- **Flyway owns both schemas.** The engine's `ACT_*` tables come from
  `com.openregistry.engine.db.V1__Baseline`, which runs the create scripts the CIB
  seven jar ships for the detected database; `camunda.bpm.database.schema-update`
  is `false`, so the engine only checks the version. A CIB seven upgrade adds a
  migration that runs the jar's `db/upgrade` scripts. The backend's tables come
  from `backend/src/main/resources/db/migration/V*__*.sql`, and Hibernate only
  validates them (`ddl-auto: validate`).
- **What survives.** Process instances, tasks, history, deployments, document
  metadata, payment sessions, case history and every Keycloak account survive
  restarts, image updates and recreated containers. Deployments are re-checked at startup by duplicate filtering, so an
  unchanged service is not re-versioned. `docker compose down -v` wipes
  everything. Backups: see `docs/deployment.md`, Day-2 operations.

## Domain registry

Registries a service needs (reference data, lookups and writes the engine
makes) are declared in files, not written as code. The spec's
`docs/business/services/<service>/data/<entity>.md` becomes, through the
service builder, one SQL file `domain-registry/db/migration/V1.<n>__<entity>.sql`
in the domain registry's Flyway baseline: the table `data.<name>` with its
seed, and the `api` functions its operations name (`list_<name>`,
`lookup_<name>`, `upsert_<name>`, `increment_<name>`), each with its grants.
`<name>` is the entity id with `-` as `_`. The file is rewritten in place,
so a changed registry needs a fresh database (`docker compose down -v`).

- PostgREST serves only the `api` schema, logs in as `registry_authenticator`
  and runs each request as `registry_anon` (no token) or `registry_engine`
  (the engine's token). The functions are `SECURITY DEFINER` with an empty
  `search_path`; the `data` schema is reachable by no API role, and there is
  no OpenAPI document.
- A list returns at most 1,000 rows, ordered as the spec says; derived fields
  (`ageYears`) are computed in SQL when read. A lookup that finds nothing
  answers 404 `not_found`; a write checks its body against the declared fields
  in SQL (`data.check_row`) and answers 400 on anything else.
- Only a list may be public. The ingress maps `GET /registry/<entity>` to
  `/rpc/list_<entity>` without the caller's token, so the anonymous role
  decides; every other function needs the engine's token
  (`docs/security.md` §5).
- The certificate register (`data.certificates`) is the one hand-written table,
  in `V1__baseline.sql`, because it serves every service. The engine records
  each certificate there before its PDF is stored (`issue_certificate`); the
  backend answers the public page `/verify/<token>` from it and withdraws an
  entry for a civil servant. The random token in the QR code has no expiry,
  so `docker compose down -v` ends every printed certificate: its link then
  answers that it is not in the register.
- Checks: `DomainRegistrySpecsTest` (cib7, tagged `pack`) compares each file
  with its spec; `domain-registry/test/run-tests.sh` runs the SQL and a live
  PostgREST, the anonymous refusals included.

## Co-signing (consent)

Parties other than the applicant (co-owners, co-founders) confirm or sign
through capability links in their email. The engine side was already
generic: `ConsentPartiesListener` takes the variable names from the BPMN and
`CapabilityLinks` mints the tokens. The backend side is now generic too. The
spec's `docs/business/services/<service>/consent.md` becomes, through the
service builder, `backend/src/main/resources/consent/<purpose>.yaml`;
`ConsentCatalog` loads it (closed set: variable and message names, wording,
details of type `string`, `number` or `names`, documents by id variable and
category), and `ConsentController` serves every purpose at
`/api/public/consent/<purpose>/<token>` (`/status`, sign, `/send`,
`/documents/<name>/download-url`) on top of `ConsentFlow`. A token works only
for the purpose it was minted for; an unknown purpose answers exactly like an
unknown link; a `names` detail reduces people to display names, so personal
codes never reach the unauthenticated page.

## Languages

The SPA's own texts exist in `en`, `ar` and `es`. The languages the
services are offered in are `openregistry.languages` in the cib7 and backend
`application.yaml` (`[en, es]` today, first entry the default) and
`languages` in `frontend/public/content/catalog.json`, the same list in the
same order; `LanguagesAgreeTest` fails when they disagree
(`docs/service-files.md`). The SPA restricts its language switch to the
catalog's list before the first render, so Arabic is hidden in the portal. The SPA sends its language as `Accept-Language` on
the case start (`POST /api/forms/processes/{key}/start`), which the backend
passes to the engine, and the MCP sidecar sends `start_process`'s `language`
argument the same way. At start the engine turns that header into the case's
`caseLanguage`, a system-owned variable no client may write. The case's PDFs
and emails render in it from `<name>_<lang>` document variants. The
Keycloak realm lists all three SPA languages; the Flutter app and the
Camunda webapps stay English.

## Security posture

End-to-end Keycloak authentication, authorization, and a single seeded user:

- **Login.** The SPA boots inside `<AuthProvider>` which calls
  `keycloak.init({ onLoad: 'login-required', pkceMethod: 'S256' })`. Anonymous
  users are redirected to Keycloak's login form. There is no unauthenticated
  view of the app.
- **Token attachment.** Every authenticated `/api/*` request carries
  `Authorization: Bearer <jwt>`.
  `keycloak-js` refreshes the access token if it expires within 30 seconds.
- **JWT validation.** CIB seven's security starter
  (`cibseven-bpm-spring-boot-starter-security`) makes `/engine-rest` an
  OAuth2 resource server against Keycloak's JWKS; signature, expiry, issuer,
  and the `openregistry-rest-api` audience are all checked. Anonymous calls get 401;
  the engine's own anonymous whitelist (`/identity/verify` and friends) is
  denied (`EngineRestSecurityConfig`). The landing page's public service list
  comes from the backend (`/api/public/services`).
- **Engine identity binding.** The starter's engine authentication filter
  takes the user from `preferred_username` (`principal-claim-name`), looks up
  their groups via the identity provider plugin, and calls
  `IdentityService.setAuthentication` on the request thread, clearing it
  afterwards.
- **Authorization.** `camunda.bpm.authorization.enabled: true`. The applicant
  task in each BPMN is `camunda:assignee="${initiator}"`
  (only the applicant who started the case can complete it on the initial
  submit and on any send-back loop); the review task is
  `camunda:candidateGroups="civil-servant"` (only members of the
  back-office group can claim/complete it). Engine grants only add access,
  so no group holds a wildcard task grant: `AuthorizationBootstrap` lets
  applicants list and start services and lets civil servants read every case
  and retry jobs, and nothing more. An applicant reaches their own case
  through per-instance grants `InitiatorAuthorizationListener` creates when
  they start it (with `enableHistoricInstancePermissions` on, these also
  cover the case history), and works a task only through the engine's
  default authorization for its assignee or candidate group. Another
  applicant gets empty results or 403 for the same ids; a civil servant
  cannot complete an applicant's task. `admin` is in `/openregistry-admin` (engine
  admin via the `cibseven-keycloak` plugin's `administratorGroupName`);
  Homer is an ordinary `/civil-servant`. Engine
  group ids in candidateGroups / authorization grants are the *slash-less*
  form (`applicant`, `civil-servant`, `openregistry-admin`) — the cibseven-keycloak
  plugin strips the leading slash from the Keycloak group path even with
  `useGroupPathAsCamundaGroupId: true`. See
  [`cib7.md` § BPMN files](cib7.md#bpmn-files) for the full note.
- **Reserved expression names.** `patchbayBaseUrl`, `backendBaseUrl`, `documentsBaseUrl`,
  `frontendBaseUrl`, `pdf`, `links` and `documents` resolve to their Spring
  beans before any process variable of the same name, in JUEL and in
  FreeMarker (`ReservedBeansPlugin`), so a client cannot redirect a case's
  connectors by writing a variable.
- **Engine credentials by destination.** `OutboundCredentialsInterceptor`
  compares each http-connector request's parsed origin and normalized path:
  `X-API-Key` (`PATCHBAY_API_KEY`) only on `${patchbayBaseUrl}/api/v1/integrations/`,
  `X-Internal-Token` (`INTERNAL_TASK_TOKEN`) only on
  `${backendBaseUrl}/api/internal/`, `Authorization` only on
  `${registryBaseUrl}/rpc/` and `${documentsBaseUrl}/v1/`, and all removed everywhere else, a
  header the BPMN set included. Patchbay refuses an integration call without
  the key.
- **`/api/**` trust levels (backend).** One Spring Security chain per
  endpoint class ([`security.md` rule 5](security.md#5-backend-endpoint-classes)):
  `/api/public/**` is unauthenticated by design (the capability token in the
  URL is the credential, or the data is read-only reference data with no
  personal data, like the vehicle catalog). Capability tokens are
  HMAC-signed by the engine's `links` bean (`CapabilityLinks`) into the
  email links, keyed with `LINK_SIGNING_SECRET`, and never stored; the
  backend's `CapabilityLinkVerifier` checks signature, expiry, purpose and
  the case's current consent round, and every failure is one 404
  ([rule 3](security.md#3-capability-links)). The one public endpoint without
  a capability token, `POST /api/public/payments/callback`, accepts only a
  body signed with `PAYMENT_PROVIDER_SECRET` for the amount the server
  charged ([rule 4](security.md#4-external-facts-need-proof)); `/api/internal/**` holds every
  endpoint only the engine calls and accepts only the shared
  `X-Internal-Token` header, which the engine sends on that prefix only
  (the ingress never routes it);
  `/api/documents/**`, `/api/cases/**`, `/api/review/**`,
  `/api/statistics/**`, `/api/backoffice/**` (civil-servant role) and `/api/admin/**`
  (openregistry-admin role) are a JWT resource server
  validating the same issuer + `openregistry-rest-api` audience as the engine. A
  final deny-all chain refuses any other path. Storage keys a client hands
  in are accepted only under its own `pending/<user>/` prefix, checked when the form is sent; the engine then
  has the document service file the upload. For cases on earlier process versions `move-pending` only moves keys
  under the pending prefix of the case initiator, of the civil servant who
  started an assisted case, or of a user who completed one of the case's
  tasks. `move-pending` names the moved file after its pending key, so a
  retried job finds the document its first attempt filed instead of failing
  on the pending upload it already deleted.
- **The backend is the only gateway to the engine.** No ingress, the back
  office's included, routes `/engine-rest` or `/camunda`, and the engine
  shares no network with them (`docs/security.md` rule 8). The audit record is the backend's case history
  (who completed each step) and the services' logs in Graylog; the engine's
  own history and operation log cover only running cases and those ended in
  the last day.
- **No HTTPS.** Compose serves plain HTTP on `:3000` and `:8180` —
  fine for local dev, not for the network. Production deploys need TLS in
  front of Keycloak and the SPA/backend.

See the [Authentication and authorization](cib7.md#authentication-and-authorization)
section of `cib7.md` for the engine wiring detail and
[Authentication](frontend.md#authentication) in `frontend.md` for the SPA
side.

## Known trade-offs vs. the spec

The full deviations table lives in
[`how-it-works.md`](how-it-works.md#design-choices) — read it there. The
two with architectural impact (rather than just developer ergonomics) are
**no form-manifest validation at publish time**, and **plain typed variables instead of a single `json` Spin
variable**. Anything beyond that — auth, `cib:` vs `camunda:` namespace,
edit/view form split — is in that table.
