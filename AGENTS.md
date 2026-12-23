# AGENTS.md: OpenRegistry (openregistry)

OpenRegistry runs BPMN e-government services on a CIB seven 3.0 process engine, with a React SPA for each human task, a business backend, an integration service (Patchbay), a Flutter applicant app and an MCP sidecar. Auth is Keycloak OIDC throughout. `CLAUDE.md` is the full guide; this file is the short version for other coding agents.

## Quick start

```bash
docker compose up --build                        # full stack on http://localhost:3000
docker compose --profile dev up -d mailpit-ui    # Mailpit inbox on :8025 (opt-in)
```

**Logins:** `bart`/`bart` (applicant, PartA), `homer`/`homer` (civil servant, PartB) and `admin`/`admin` (administrator), both in the back office at `http://127.0.0.1:3002`. Keycloak is on `:8180`.

Per-module dev loop:
```bash
cd cib7 && mvn spring-boot:run       # engine :8080
cd backend && mvn spring-boot:run    # API :8085
cd frontend && npm run dev           # Vite :5173, proxies /api
cd mcp && npm run dev                # MCP sidecar
```

## Quality gates

Run from the repo root so `.mvn/jvm.config` applies. JDK 25 (the poms refuse another), Node 24 with npm 11.
```bash
mvn -B -f cib7/pom.xml verify          # spotless:check + tests
mvn -B -f backend/pom.xml verify
cd frontend && npm run format:check && npm run lint && npm run typecheck && npm test -- --run && npm run build
cd mcp && npm run format:check && npm run lint && npm run typecheck && npm test -- --run
```

Single test:
```bash
mvn -f cib7/pom.xml test -Dtest=DecisionExamplesTest
cd frontend && npm test -- --run src/api/bpmn.test.ts
```

Checks of the service files only: `mvn -f cib7/pom.xml test -Dgroups=pack && mvn -f backend/pom.xml test -Dgroups=pack`, and `cd frontend && npm test -- --run src/pack`. End-to-end: `e2e/README.md`.

## Architecture essentials

- **`cib7/`**: the engine and plugins, no business endpoints. The services' BPMN, DMN, variable policies, FreeMarker payloads and PDF/email documents live in `src/main/resources/{processes,templates,documents}`.
- **`backend/`**: owns every `/api/**` path (tasks, forms, public token links, documents, payments). The only gateway to the engine, which it reaches through `/engine-rest` as the `openregistry-business` service account or with the caller's Bearer.
- **`domain-registry/`**, **`person-registry/`**: PostgREST over Postgres. The services' own data and case records live in the domain registry, not in the backend or in engine variables.
- **`patchbay/`**: the integration service. The engine reaches external systems (mail, PDF) only through Patchbay integrations, and the backend only at its own address. A new integration is a new package under `patchbay/packages/`.
- **`mcp/`**: stateless Bearer proxy that forwards the caller's own token to the engine and the backend. No AI service account.
- **No packs.** Every service (`vehicleRegistration` and `businessRegistration`, in `en` and `es`) is a set of files in the modules that read them; `docs/service-files.md` lists them.
- **Postgres**: one container, databases `openregistry_cib7`, `_backend`, `_keycloak`, `_persons` and `_registry`. Flyway owns the two Java schemas. `docker compose down -v` wipes everything.

## Changing a service

Services are spec-first. The markdown under `docs/business/services/<service>/` is the source of truth; BPMN, DMN, templates, form definitions, registries and MCP manifests are generated from it by the `/service-builder` skill. Commit spec and generated output together. **Never hand-edit generated files.** If a spec lacks a required field, ask rather than guess.

## Gotchas that bite

- **Group ids have no leading slash.** Keycloak's path is `/civil-servant`, the engine group is `civil-servant`.
- **Variables over ~4 kB must be `byte[]`.** String variables are stored in a `VARCHAR(4000)` column; `PdfHelper` spills PDFs to `ACT_GE_BYTEARRAY`.
- **One engine deployment per `processes/<service>/` folder**, and its DMNs live there too.
- **DMN files declare `historyTimeToLive`, and the namespace is `camunda:`**, not `cib:`.
- **A wrong form id shows up only on the task page**, as "No form definition found".
- **The realm's `frontendUrl` outranks every `KC_HOSTNAME*` setting**, and realm placeholders are `${VAR}`, never `${env.VAR}` (Keycloak imports the latter as a literal).
- **The realm file is applied by `keycloak-config` on every `up`**; the users file only when the realm is created. `keycloak/` and `deploy/keycloak/` copies stay identical.
- **A CIB seven upgrade or an entity change needs a Flyway migration.**
- **The `graylog` Spring profile turns GELF on**; `MdcUserFilter` stays at servlet order `-99`.
- **Incidents are the debugger.** Connector, DMN and FreeMarker failures surface on the back office's Incidents page; Cockpit has no route.

Per-module rule tables with the reasoning behind each rule are the conventions skills in `.claude/skills/`.

## Security

`docs/security.md` holds the full rules and the accepted demo exemptions. Read it before touching auth, endpoints, variables, links, integrations or containers. Short form:
- No wildcard engine grants for applicants.
- Process variables from clients are untrusted: a form writes only what its generated variable policy and schema allow (`VariableWritePolicyFilter`).
- Capability links are minted server-side, signed, bound to case, party, round and expiry, never stored raw.
- Every `/api` path is in one class: public, internal or JWT. Unmatched paths are denied.
- Every security fix lands with a negative test.

## Other instruction sources

- **`CLAUDE.md`**: architecture, commands, deployment and gotchas in full.
- **`CONTRIBUTING.md`**: the pull request policy. A core change needs an accepted OpenSpec change before the implementation.
- **`docs/`**: `architecture.md`, `cib7.md`, `frontend.md`, `deployment.md`, `mcp.md`, `security.md`, `logging.md`, `service-files.md`.
