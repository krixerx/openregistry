# How the parts work

The mechanisms behind a service, shown on Vehicle Registration. The topology is
in [`architecture.md`](architecture.md).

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
[`vehicle-auto-approval.dmn`](../cib7/src/main/resources/processes/vehicle-registration/vehicle-auto-approval.dmn)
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
[`ServiceDeployments.java`](../cib7/src/main/java/com/openregistry/engine/ServiceDeployments.java)
(the starter's single-bundle auto-deploy is off — `camunda.bpm.auto-deployment-enabled: false`
in [`application.yaml`](../cib7/src/main/resources/application.yaml)). Editing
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
[`OutboundConfiguration.java`](../cib7/src/main/java/com/openregistry/engine/OutboundConfiguration.java)
as a Spring bean, driven by the `PATCHBAY_URL` env var. The engine never
addresses Mailpit directly: Patchbay holds Mailpit's address and the mapping
(`patchbay/packages/10-core-mail/`), and the engine adds the `X-API-Key`
header Patchbay requires (`OutboundCredentialsInterceptor`). The model is in
[`docs/service-files.md`](service-files.md#integrations-a-service-may-call).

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
See [`docs/cib7.md` § Large process variables](cib7.md#large-process-variables-bytes-typed)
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
[`application.yaml`](../cib7/src/main/resources/application.yaml) by listing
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

## UI and styling

The SPA uses its own design system in plain CSS, with **MUI v5** only for the
complex data grid on the Incidents page.

- **Tokens** ([`frontend/src/styles/tokens.css`](../frontend/src/styles/tokens.css))
  define every colour of the one light scheme (navy ink on blue-grey paper,
  archive beige, stamp red for danger), the category accents, the fonts
  (Bricolage Grotesque for headings, Source Sans 3 for text, Red Hat Mono for
  case references, Noto Sans Arabic under `lang="ar"`) and radii.
- **Area stylesheets** under `frontend/src/styles/` (base, shell, landing,
  cases, forms, back office, public pages) build on the tokens. Generated
  forms keep the generator's class contract (`field`, `field-input`,
  `form-banner`, `btn btn-primary`), so a restyle never needs a regeneration.
- **Icons** come from [Lucide](https://lucide.dev) via `lucide-react`.
- **MUI** is themed from the tokens in [`frontend/src/theme/mui.ts`](../frontend/src/theme/mui.ts)
  and wraps only the [`IncidentsPage`](../frontend/src/pages/IncidentsPage.tsx) grid.

TEDI was removed in favour of this system: it was used by one form and one
button, fought the portal's own styling, and has no Arabic microcopy.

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
│       └── resources/                        application.yaml; consent/, payment/
│                                             (generated service files)
├── document-service/               Spring Boot: document records and files; documents.json (generated)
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
| IdP groups → candidate groups | **Keycloak groups `/applicant` (assignee via `${initiator}`) and `/civil-servant` (candidateGroup `civil-servant` — slash stripped by the plugin)** | Implemented via `cibseven-keycloak` 2.2.1 with `useGroupPathAsCamundaGroupId: true`. The plugin maps path `/civil-servant` to engine group id `civil-servant`; see [`docs/cib7.md`](cib7.md#bpmn-files). |
