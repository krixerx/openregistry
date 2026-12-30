# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## What this is

OpenRegistry (POC): a CIB seven 3.0 process engine that runs
BPMN e-government services, a React SPA that renders each human task, a business
backend, a document service, an integration service (Patchbay), a person registry and a domain registry (both PostgREST), a Flutter applicant app
and an MCP sidecar. Auth is
Keycloak OIDC throughout; the same deployment is also driveable over MCP.

One repository, no packs: every service (`vehicleRegistration` and
`businessRegistration`, in `en` and `es`) is a set of
files in the module that reads it, listed with their formats in
`docs/service-files.md`. Each module builds one complete image. (Services
lived in a separate pack repository, then in `packs/`, until November 2026.)

Business services are **spec-first**: the markdown under
`docs/business/services/<service>/` is the source of truth, and BPMN, DMN,
FreeMarker templates, form definitions and the MCP manifests are generated from
it by the `/service-builder` skill. See "Changing a service" below.

## Commands

Full stack (the normal way to test anything end to end):

```bash
docker compose up --build            # SPA + ingress on http://localhost:3000
docker compose --profile dev up -d mailpit-ui    # Mailpit inbox on :9901 (opt-in)
docker compose --profile traefik up -d traefik   # Traefik ingress on :3003 (off by default)
docker compose logs -f patchbay      # watch every outbound integration call
# Patchbay console (loopback only): http://127.0.0.1:8103, admin / PATCHBAY_ADMIN_PASSWORD
```

Logins: `bart`/`bart` (applicant, PartA), `homer`/`homer` (civil servant, PartB),
`admin`/`admin` (administrator). Keycloak stays on `:8180`.

Per-module dev loops:

```bash
cd cib7 && mvn spring-boot:run        # engine on :8100 (auto-deploys BPMN/DMN)
cd backend && mvn spring-boot:run     # business API on :8101
cd frontend && npm install && npm run dev   # Vite on :5173, proxies /api
cd mcp && npm run dev                 # MCP sidecar
cd document-service && mvn spring-boot:run   # documents on :8104
```

Quality gates (the full set of `.github/workflows/quality.yml`; CI runs only the
jobs a change's files select and reports one result, `ci-ok`, see `docs/ci-cd.md`;
run from the repo root so `.mvn/jvm.config` applies, google-java-format needs its
`--add-exports` flags):

```bash
mvn -B -f cib7/pom.xml verify         # spotless:check + tests
mvn -B -f backend/pom.xml verify
mvn -B -f document-service/pom.xml verify
sh document-renderer/test/run-tests.sh   # every PDF through the real renderer; needs Docker
mvn -f cib7/pom.xml spotless:apply    # reformat to Google Java Style
cd frontend && npm run format:check && npm run lint && npm run typecheck && npm test -- --run && npm run build
cd mcp && npm run format:check && npm run lint && npm run typecheck && npm test -- --run
```

Single tests:

```bash
mvn -f cib7/pom.xml test -Dtest=DecisionExamplesTest
cd frontend && npm test -- --run src/api/bpmn.test.ts
```

End-to-end (Playwright, against the public VM by default; see `e2e/README.md`):

```bash
cd e2e && npm install && npx playwright install chromium && npm test
```

`npm run typecheck` is the cheapest correctness check after a TypeScript change.
Node 24 for `frontend` (npm 10 crashes resolving vitest 4's peers, so write
locks with npm 11), Node 24 for `mcp`, JDK 25 for the Java
modules (enforced: the poms refuse another JDK, so point `JAVA_HOME` at a JDK 25).

Only the checks of the service files (tagged `pack`):

```bash
mvn -f cib7/pom.xml test -Dgroups=pack && mvn -f backend/pom.xml test -Dgroups=pack
cd frontend && npm test -- --run src/pack
```

Regenerate a service's flow diagram after touching its BPMN:

```bash
cd scripts && npm install
node bpmn-to-mermaid.mjs ../cib7/src/main/resources/processes/<service>/<service>.bpmn \
  --out ../docs/business/services/<service>/README.md
# rewrites the block between the bpmn-diagram:start / :end markers in place
```

## Architecture

```
browser ──OIDC PKCE──▶ Keycloak (:8180, realm openregistry)
   │
   ├─ /                → frontend/ (React SPA, citizen build; nginx in Docker, Vite in dev)
   │                       (the back-office build is its own ingress, internal network only, :3002)
   ├─ /mobile          → mobile/ (Flutter web applicant app)
   ├─ /api/*           → backend/ (Spring Boot 4 business microservice, Postgres), the only gateway to the engine
   ├─ GET /registry/<entity> → domain-registry/ (PostgREST list_<entity>, anonymous, public lists only)
   └─ /mcp             → mcp/ (stateless Bearer-proxy MCP sidecar, 16 tools)

cib7/ (Spring Boot 4 + CIB seven 3.0 engine, Postgres) has no public route: /engine-rest and
/camunda answer 404 at every ingress, the back office's included. Only the backend
(network `app`) reaches it.

cib7 engine ─┬─ X-API-Key ──▶ patchbay/ (Patchbay: mail-send, pdf-render)
             │                  ├─▶ mailpit  (notification emails)
             │                  ├─▶ pdf-renderer/ ──▶ gotenberg (HTML → PDF)
             │                  └─▶ person-registry/ (PostgREST, /rpc/<function>, persons_api token)
             ├─ X-Internal-Token on /api/internal/ ──▶ backend (payments, case index)
             ├─ Bearer secret on /v1/ ──▶ document-service/ (create a PDF, file an upload)
             └─ Bearer registry_engine on /rpc/ ──▶ domain-registry/ (PostgREST, registries, case records)
backend ─┬─ X-API-Key, person-* only ──▶ patchbay ──▶ person-registry/
         ├─ Bearer secret on /v1/ ──▶ document-service/ ──▶ RustFS, its own database, document-renderer/ (Typst → PDF)
         └─ Bearer registry_backend on /rpc/ ──▶ domain-registry/ (case records: draft, submit)

cib7 · backend · document-service · mcp · pdf-renderer ──GELF 12201──▶ graylog (+ opensearch, mongodb)
patchbay ──stdout──▶ docker compose logs patchbay
```

Module responsibilities are strict and worth preserving:

- **`cib7/` is the engine plus plugins, and no business endpoints.** It
  holds Keycloak identity wiring, the variable policy filter and the Connect
  http-connector config in Java, and the services' BPMN/DMN, variable
  policies, FreeMarker connector payloads and hand-designed PDF and email
  documents in `src/main/resources/{processes,templates,documents}`. The
  branding (`frontend/public/branding`) is added to its classpath as
  `branding/` by the pom. Every module's `<module>/Dockerfile` builds one
  complete image (`openregistry-<module>`), from the repository root where it
  needs another module's files.
- **`backend/` owns every `/api/**` surface**: public token-link pages
  (co-signing at `/api/public/consent/<purpose>` from
  `src/main/resources/consent/<purpose>.yaml`, payments), the anonymous service list
  (`/api/public/services`), the caller's tasks, task forms and a service's flow model
  (`/api/tasks/**`, `/api/services/{key}/model`) and
  documents (who may see one; the document service holds them), and the generic form gateway
  `/api/forms/**`, which knows no service: from the generated descriptor
  `src/main/resources/forms/<service>.yaml` it writes a form's record fields to the
  case record in the domain registry (role `registry_backend`, network `registry-backend`)
  and completes the task with the caller's own Bearer. It stores no domain data. It reaches
  the engine only through `/engine-rest`, as the `openregistry-business` service account or,
  in the form gateway, with the caller's Bearer, and calls
  Patchbay only for the `person-*` integrations (`PersonDirectory`, over
  `persons-integration`; the exception is in `docs/security.md` §9).
- **`document-service/` owns document records, files and categories, and makes every PDF.** The
  engine creates PDFs and files uploads there, the backend does the rest, each with its own
  secret, and it calls neither (`document-service/README.md`).
- **The engine reaches external systems only through Patchbay integrations,
  the backend only at its own address, and the platform's own domain data and documents
  directly in the domain registry and the document service; it calls nothing else.** Mailpit, the
  pdf-renderer and the person registry count as external; the domain registry
  does not, so no Patchbay sits in front of it. `OutboundConfiguration` exposes
  `${patchbayBaseUrl}` (`PATCHBAY_URL`, `http://patchbay:8080`),
  `${backendBaseUrl}` (`BACKEND_URL`), `${registryBaseUrl}` (`REGISTRY_URL`,
  `http://domain-registry:3000`) and `${documentsBaseUrl}` (`DOCUMENTS_URL`,
  `http://document-service:8086`) to BPMN; `OutboundCredentialsInterceptor`
  strips every credential header a BPMN sets, then adds `X-API-Key` only on
  `/api/v1/integrations/`, `X-Internal-Token` only on the backend's
  `/api/internal/`, `Authorization: Bearer <REGISTRY_TOKEN>` only on the
  domain registry's `/rpc/` and `Bearer <DOCUMENTS_ENGINE_TOKEN>` only on the document service's `/v1/`. Patchbay (`patchbay/`) holds each external
  system's address; its integrations are packages in git, imported at every
  start (`/config` is a tmpfs, so console changes are lost on restart). A new
  integration is a new package, not a new config class in the engine.
- **Logs go to Graylog, not just stdout.** The five services we write (cib7,
  backend, document-service, mcp, pdf-renderer) ship structured GELF to `graylog:12201`; see
  `docs/logging.md`. Patchbay and `document-renderer` log to stdout only. Graylog
  is bound to `127.0.0.1:9900` on the host (SSH tunnel to reach it on a server)
  and its GELF input is unpublished; Patchbay's console is on `127.0.0.1:8103`
  the same way. The field contract is `service`, `level` + `level_name`, and
  `user_id` where a Keycloak user is attributable.
- **`mcp/` forwards the caller's own Bearer** to the backend's `/api` and shares no network with the engine. There is no AI
  service account, so everything an agent does is attributable to a real
  Keycloak user. Its per-service schemas come from the generated
  `docs/business/services/*/build/mcp-service.json` and the aggregated
  `docs/business/services/build/services.json`.

The SPA always calls same-origin paths (`/api/...`), so there
is no CORS config on either Java service. The only cross-origin browser call is
document upload/download straight to RustFS with presigned URLs.

All three Java modules, Keycloak and the two registries keep their state in **Postgres** (one `postgres`
container, a login role each (`cib7`, `backend`, `documents`, `keycloak`, `persons`, `registry`) owning a database
with the `openregistry_` prefix (`openregistry_cib7` and so on),
created if missing by `deploy/postgres/init/01-databases.sh` on a fresh volume and by
the `postgres-setup` one-shot on every `up`; volume `postgres-data`). Flyway
owns the three Java schemas, Keycloak its own: the engine's `ACT_*` tables
through `V1__Baseline`, which runs the CIB seven jar's own create
scripts, and the other two through `db/migration/V*__*.sql`, with Hibernate
only validating. Tests and `mvn spring-boot:run` use in-memory H2 through the
same migrations. The person registry is SQL only: its model and API functions are
`person-registry/db/migration`, applied by a Flyway one-shot and served by PostgREST on
loopback `:9910` for administrators (token from `deploy/person-registry-token.sh`); its checks
are `sh person-registry/test/run-tests.sh`. The domain registry (`domain-registry/`,
`openregistry_registry`) works the same way: a hand-written `V1__baseline.sql` plus one
generated `V1.<n>__<entity>.sql` per registry, PostgREST on loopback `:9911` (token from
`deploy/domain-registry-token.sh`), an anonymous role that may run only the public list
functions, and checks in `sh domain-registry/test/run-tests.sh`. `docker compose down -v` wipes the data.

## Images and deployment

**Images.** Every push to `main` publishes `openregistry-<module>`
(`frontend`, `backoffice`, `mobile`, `engine`, `backend`, `document-service`, `document-renderer`, `mcp`, `pdf-renderer`,
`patchbay`, `person-registry`, `domain-registry`), tagged with the commit's short SHA (`docker-publish.yml`). An
image whose scan failed is not pushed, so a commit with a red publish run
cannot be deployed.

**Deployment.** `deploy/` is one kit for any number of instances: `.env`
names the images (`IMAGE_PREFIX`) and the deployed commit (`TAG`), and the
official Keycloak image mounts `deploy/keycloak/` (realm, users, theme) and
the branding the Deploy to VM workflow copies from `frontend/public/branding`
into the host's `branding/`. The workflow runs after every green build of a push to
`main`, or by hand for a commit (`ref`), and ships its kit (`docs/ci-cd.md`), so an applied
Flyway migration is never edited. Smoke tests in `deploy.sh`
must not name a service.

## Changing a service

Edit the markdown spec under `docs/business/services/<service>/`
(`README.md`, `forms/*.md`, `service-tasks/*.md`, `decisions/*.md`), run
the `/service-builder` skill, and commit spec and generated output as one
atomic change. The checks tagged `pack` (above) include the specs' service
examples. Never hand-edit generated files.

Generated from the spec:

- `cib7/src/main/resources/processes/<service>/*.bpmn` and `*.dmn`
- `cib7/src/main/resources/templates/<task>.json.ftl`
- `cib7/src/main/resources/processes/<service>/variable-policy.json` and
  `schemas/<form-id>.json` (which variables a client may write, and their values), with
  `schemas/<form-id>.engine.json` for a form whose application goes to a case record
- `backend/src/main/resources/forms/<service>.yaml`, the form descriptor of a service with a
  case record
- `domain-registry/db/migration/V1.<n>__<entity>.sql` (table, seed, `api` functions and
  grants) from `data/<entity>.md`
- `backend/src/main/resources/consent/<purpose>.yaml` from `consent.md`
- `backend/src/main/resources/payment/<service>.yaml` from the README's State fee
- `document-service/src/main/resources/documents.json` and the `documents.*` catalog texts from the READMEs' Documents sections
- `cib7/src/main/resources/processes/<service>/<form-id>.form` (the Camunda
  form with its texts in every language, deployed with the BPMN), and the
  service's other texts in `frontend/public/content/locales/<lang>/` and `catalog.json`
- `docs/business/services/<service>/build/mcp-service.json` and `mcp-training.md`,
  plus the aggregated `docs/business/services/build/services.json`
- the mermaid block between the `bpmn-diagram:start` / `bpmn-diagram:end` markers
  in the service README

If a spec is missing a required field, stop and ask rather than guessing.

## Security rules (mandatory)

`docs/security.md` holds the full rules and the list of accepted demo
exemptions (seeded users and passwords, dev-default secrets, self-signed TLS).
Read it before touching auth, endpoints, variables, links, integrations or
containers. `docs/secure-coding.md` holds the security team's general secure
coding rules (OWASP-based, per language and framework); follow them in all code
you write or change. The short form of the project rules:

- **Staff roles work only in the back office.** The backend and engine honour a
  back-office role only with a token issued to `openregistry-backoffice` and the
  `X-Backoffice-Ingress` token only the internal ingress adds; elsewhere staff act
  as the applicant they also are (`docs/security.md` §14).
- **No wildcard engine grants for applicants.** Grants only add access; there
  is no implicit "own tasks" filter. Applicants reach their own case through
  per-instance grants for the initiator and per-task assignee/candidate grants.
- **Process variables from clients are untrusted.** A form writes only the
  variables in its generated `variable-policy.json`, and only values its
  generated `schemas/<form-id>.json` accepts (shared rules in
  `cib7/src/main/resources/schemas/core-v1.json`); system-owned variables
  (decisions, payment, consent, identity) are set server-side only, and
  config beans resolve before variables.
- **Capability links are minted server-side**, bound to case, party, round and
  expiry, never stored raw where another party can read them, never returned
  to other parties.
- **External facts need proof.** Payment counts only on a signed provider
  callback, never on a browser call.
- **Every `/api` path is in one class:** `/api/public/**` (capability or
  harmless reference data), `/api/internal/**` (X-Internal-Token, never
  routed by the ingress), everything else JWT. Unmatched paths are denied.
- **Check ownership of every id or key** a caller passes.
- **Encode at every boundary:** `?json_string`, `?html`, encoded URL segments.
- **Ingress sends security headers and rate-limits public paths.** Containers
  run as non-root on pinned images; internal services share a network only
  when they must talk.
- **Every security fix lands with a negative test.**

## Contracts and gotchas that bite

Lessons that apply to one area live in its skill in `.claude/skills/`, each with a rule table and the full story behind every rule: `backend-conventions` (B), `frontend-conventions` (F), `deployment-conventions` (D), `process-artifacts` (P), `patchbay-conventions` (PB), `mcp-conventions` (MCP), `mobile-conventions` (MOB), `pdf-renderer-conventions` (PDF) and `document-renderer-conventions` (DR). A new lesson goes into the skill with one line here, so this file stays small: it is loaded into every session and every agent. `.claude/rules/` points each module at its skill when its files are touched.

- A user task's `camunda:formRef` must name a `.form` in its own service folder; the engine does not check it, the pack checks do. See `process-artifacts` P1.
- One engine deployment per service folder; its DMNs live there too. See `process-artifacts` P2.
- Group ids have no leading slash (`civil-servant`). See `process-artifacts` P3.
- A payload template cannot `<#include>`; call the `documents` bean. A new PDF is a document service template. See `process-artifacts` P4.
- A file in `cib7/src/test/resources/legacy-cases/files.txt` serves running cases: never change or reuse it. See `process-artifacts` P4.
- DMN files declare `historyTimeToLive`, and the namespace is `camunda:`. See `process-artifacts` P5, P6.
- An inline FreeMarker script starting with `${` is evaluated as JUEL first; start it with a FreeMarker comment. See `process-artifacts` P7.
- Every document needs a `<name>_<lang>` variant per language other than `en`; a missing one is an incident. See `process-artifacts` P8.
- Service tasks call out through the http-connector, never an external task: no worker exists, so the case would wait forever. See `process-artifacts` P10.
- A PDF template prints a value from the data with `entered(..)`, or Spanish pages double its hyphens. See `document-renderer-conventions` DR4.
- Variables over ~4 kB must be `byte[]`. See `backend-conventions` B11.
- A CIB seven upgrade or an entity change needs a Flyway migration. See `backend-conventions` B10.
- The `graylog` profile turns GELF on; `MdcUserFilter` stays at order `-99`. See `backend-conventions` B21.
- The realm's `frontendUrl` outranks every `KC_HOSTNAME*` setting, and the v1 hostname options are ignored. See `deployment-conventions` D9.
- The realm file is applied by `keycloak-config` on every `up`, the users file only when the realm is created. See `deployment-conventions` D10.
- The realm export holds only placeholders, written `${VAR}`, never `${env.VAR}`. See `deployment-conventions` D8.
- A client calling the Keycloak Admin REST API needs the `kc-admin-api` client scope (Keycloak 26.8+). See `deployment-conventions` D16.
- A folder a running container mounts is emptied, never deleted and created again. See `deployment-conventions` D18.
- nginx upstreams are variables, and `index.html` is never cached. See `deployment-conventions` D1, D2.
- Form texts live in the `.form` file, other service texts in `frontend/public/content/locales`, in every language of `catalog.json`; core texts live in `frontend/src/i18n/locales`, in `en`, `ar` and `es`. See `frontend-conventions` F6.
- Styling is plain CSS on tokens, with no component library. See `frontend-conventions` F4.
- **Incidents are the debugger.** Connector, DMN and FreeMarker failures surface as
  engine incidents, shown on the back office's Incidents page and in the engine's
  logs in Graylog (Cockpit has no route); an incident usually means the spec did
  not cover a case.

## Team

The roles are subagents in `.claude/agents/`, built in the teambuilder format; `_team.md` lists them and `_stack.md`, `_standards.md` and `_testing.md` are the shared context they read. `.claude/skills/` holds the rules, and each persona preloads only the ones it needs through `skills:` in its frontmatter. Sonnet runs the roles that work inside strong rule tables (designer, frontend, tester); Opus runs the rest.

## Spec-first workflow (OpenSpec)

Services are specified in `docs/business/services/` (see "Changing a service"). A new service and non-trivial **core** work go through an OpenSpec change (`CONTRIBUTING.md` draws the line): propose, specs, apply, archive, driven by the `openspec-*` skills (`.claude/skills/openspec*/`, generated by `openspec update`, never hand-edited; `openspec` is the entry point). `openspec/specs/` records current behaviour as changes archive into it. Route to personas:

- `openspec-explore` → `analyst`
- `openspec-propose` → `architect`
- `openspec-apply-change` → infer from pending tasks: design → `designer`; service spec or generated artifacts → `process-modeller`; implementation → `programmer-<variant>`; testing → `tester`
- Before commit → `reviewer` or `/review`

## Agent handoffs

Agents do not talk to each other: the session that runs them carries what one leaves for the next, and whatever exists only in a final report is gone when that session ends. So a handoff is written down.

- **Anything another agent needs goes in `openspec/changes/<change>/handoffs.md`**: an integration package specification, the scenarios a test must cover, a question for the analyst. The first agent with something to hand over creates the file. With no OpenSpec change, it goes in the final report under *For others*.
- **One entry per handoff, newest last:**

  ```markdown
  ## <short title>

  - From: process-modeller
  - To: programmer-backend
  - Status: open
  - Task: 2.3 in tasks.md

  What the other agent needs, complete enough to act on without this conversation.
  ```

- **Before starting, an agent reads the open entries addressed to it.** When it has finished one it sets `Status: done`; a question it cannot answer stays open with a line saying why. Nobody deletes an entry. A change with an open entry is not ready for `openspec-archive-change`.
- **Every agent ends its run with this report:**

  ```markdown
  Done: what was finished, by task number where there is one
  Changed: files
  Verified: commands run and their result, or "not verified" and why
  For others: handoff entries written, or the handoff itself with no change
  Blocked: open questions, or "nothing"
  ```

## Review rules

The rules a change is checked against live in the conventions skills in
`.claude/skills/`, one per module. Each is a table of rule IDs and severities; where a rule is already written
down here or in `docs/security.md` the table points there, and the rest carry
their reasoning in the skill. `/review` checks staged changes against
them and ends with BLOCKED, ALLOWED WITH WARNINGS or PASSED.

`CONTRIBUTING.md` is the pull request policy: what is a service change, what
is a core change that needs an accepted OpenSpec change first, and what every
pull request must meet before it is merged.

## Conventions

- Java follows the Google Java Style Guide (enforced by Spotless during `verify`);
  TypeScript and React follow the Google TypeScript Style Guide. Match surrounding
  code.
- Java code lives under `com.openregistry.engine` and `com.openregistry.backend`. Prefer
  `application.yaml` over a `@Bean`; the Connect plugin is the canonical exception.
- Function components only, local state with hooks, no state library. Errors render
  as text (`<p className="form-error">`), no toasts or modals.
- Comments: a short header on every class, doc comments only on corner-case methods,
  nothing restating the code. The full rule is `.claude/rules/code-comments.md`.
- Update the doc in the same change as the code it describes. `docs/README.md` maps
  which doc answers what: `architecture.md` (topology, request flow, ports),
  `cib7.md` (engine, BPMN, connector, Keycloak), `frontend.md` (pages, forms, REST
  client, auth), `deployment.md`, `mcp.md`.
