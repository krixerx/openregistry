# CIB seven engine module (`cib7/`)

**When to read this:** before editing anything under `cib7/`; when changing
the BPMN, the engine config, the connector wiring, or `pom.xml`; when
investigating a startup failure or a service-task execution issue.

This module is the embedded CIB seven 3.0 process engine + REST API — and
deliberately nothing else: engine, plugins, connectors, security wiring, and
the BPMN/DMN/FreeMarker resources. Every business REST endpoint (`/api/**` —
public confirmation/payment links, documents) lives in the separate
`backend/` microservice, and the registries live in the domain registry
(`domain-registry/`, PostgREST); the engine reaches both via the
http-connector like any other REST service.

**Contents**
1. [Stack](#stack)
2. [File layout](#file-layout)
3. [Spring Boot wiring](#spring-boot-wiring)
4. [Engine configuration (`application.yaml`)](#engine-configuration-applicationyaml)
5. [BPMN files](#bpmn-files)
    - [Large process variables (bytes-typed)](#large-process-variables-bytes-typed)
6. [Connect plugin and connector](#connect-plugin-and-connector)
7. [Authentication and authorization](#authentication-and-authorization)
8. [Maven and JDK](#maven-and-jdk)
9. [Run, build, package](#run-build-package)
10. [Conventions](#conventions)

---

## Stack

| | |
|---|---|
| Language | Java 25 (JDK 25 enforced by the build, `eclipse-temurin:25` in the image) |
| Framework | Spring Boot 4 (Spring Framework 7, Spring Security 7) |
| Process engine | CIB seven 3.0 (Camunda 7 fork) via `cibseven-bpm-spring-boot-starter-webapp` and `-rest`, on Spring Boot 4 (REST API + Cockpit/Tasklist/Admin) |
| Database | Postgres (`postgres` profile) in docker-compose, in-memory H2 in tests and `mvn spring-boot:run`; schema by Flyway (`db/V1__Baseline.java`) |
| Connectors | `cibseven-engine-plugin-connect` + `cibseven-connect-http-client` (official `http-connector`) |
| Template engine | `cibseven-template-engines-freemarker` — renders connector payloads from `templates/*.ftl` |
| DMN | Bundled with the engine; each service's `.dmn` files deploy in the same per-service deployment as its BPMN (`decisionRefBinding="deployment"`) |
| PDF generation | The document service ([`document-service/`](../document-service/README.md)) makes and keeps them. Only cases on earlier process versions use [Gotenberg](https://gotenberg.dev/) (headless Chromium) fronted by a tiny [`pdf-renderer/`](../pdf-renderer/) Node sidecar that does JSON-in / JSON-out so the http-connector can call it like any other REST endpoint; every page is A4 |
| Webapp SSO | `spring-boot-starter-oauth2-client` + `ContainerBasedAuthenticationFilter` (cibseven-keycloak plugin recipe) |
| Build | Maven, `spring-boot-maven-plugin` |

## File layout

```
cib7/
├── pom.xml
├── Dockerfile
└── src/main/
    ├── java/com/openregistry/engine/
    │   ├── EngineApplication.java        — @SpringBootApplication entry point
    │   ├── AuthorizationBootstrap.java    — the group-level engine grants (applicant, civil-servant)
    │   ├── ServiceDeployments.java        — one engine deployment per service folder
    │   ├── OutboundConfiguration.java     — exposes ${patchbayBaseUrl}, ${backendBaseUrl}, ${registryBaseUrl} and ${documentsBaseUrl}, the four outbound addresses
    │   ├── OutboundCredentialsInterceptor.java — X-API-Key to Patchbay, X-Internal-Token to the backend's /api/internal/, the registry token to /rpc/, the documents token to /v1/, nothing elsewhere
    │   ├── FrontendConfiguration.java     — exposes ${frontendBaseUrl} (links in emails)
    │   ├── PayloadTemplatesPlugin.java    — refuses ?new and ?api in payload templates
    │   ├── PdfHelper.java                 — @Component("pdf") — base64 ↔ byte[] bridge
    │   ├── ReservedBeansPlugin.java       — only the reserved beans reach expressions, and they win over same-named variables
    │   ├── authorization/                 — InitiatorAuthorizationListener + plugin: per-case grants for the initiator
    │   ├── casehistory/                   — reports case events to the backend through an outbox
    │   ├── casenumber/                    — sets the case number at process start
    │   ├── consent/                       — ConsentPartiesListener: resets the co-signing round on submit
    │   ├── db/                            — the Flyway baseline of the engine's schema
    │   ├── documents/                     — @Component("documents"): renders email texts, and the PDFs of cases on earlier process versions
    │   ├── identity/                      — fills and checks the variables that come from the user's account
    │   ├── keycloak/                      — users and groups from Keycloak; closes the REST paths the starter leaves open
    │   ├── language/                      — CaseLanguageListener: sets caseLanguage at process start
    │   ├── links/                         — @Component("links"): signs the links in emails
    │   ├── logging/                       — MdcUserFilter: user_id on every log line
    │   ├── owner/                         — CaseOwner, CaseOwnerPlugin, AssistedTaskListener: the owner and civil-servant access of an assisted case
    │   ├── policy/                        — the access filters on /engine-rest: who may call, and which variables and values a form may write
    │   ├── records/                       — @Component("records"): the case record for templates
    │   └── secrets/                       — DefaultSecretsGuard: refuses the -change-me secrets when real ones are required
    └── resources/
        ├── application.yaml               — engine + OAuth2 client config
        └── schemas/core-v1.json           — shared value rules for the services' form schemas

cib7/src/main/resources/                        — the services' engine files (generated from the specs,
                                         except the hand-designed documents)
    ├── processes/<service>/               — one engine deployment per folder (ServiceDeployments.java)
    │   ├── <service>.bpmn, *.dmn
    │   ├── variable-policy.json           — which variables clients may write (generated, see below)
    │   └── schemas/<form-id>.json         — which values they may hold (generated, see below)
    ├── templates/*.json.ftl               — FreeMarker payloads for the http-connector: Mailpit
    │                                        emails, document requests, registry calls
    └── documents/                         — hand-designed documents, rendered by the `documents` bean
        ├── _brand.ftlh, pdf/*.ftlh        — PDFs, only for cases on earlier process versions
        └── email/*.ftl                    — email bodies (plain text) and the shared _footer.ftl

frontend/public/branding/                      — on the classpath as branding/: portal name, primary
                                             colour and logo for the documents (also the SPA's brand)
```

Most of this runs inside the engine or guards it. `documents/` is the exception: it is
here because payload templates call it directly, not because rendering is engine work.

When adding new engine-side logic (delegate beans, listeners, engine plugins),
follow Spring Boot conventions (a `@Component` / `@Configuration` class under
`com.openregistry.engine`). New `@RestController`s do **not** belong here — business
endpoints go in `backend/`.

## Spring Boot wiring

### `EngineApplication.java`

A bare `@SpringBootApplication`. The CIB seven starter embeds the engine and
exposes `/engine-rest`. No additional configuration is needed here.

### `OutboundCredentialsInterceptor.java`

The CIB seven Spring Boot starter registers the Connect and Spin engine
plugins by itself whenever they are on the classpath
(`CamundaBpmPluginConfiguration`), so there is no configuration class for
them. `OutboundCredentialsInterceptor` is a small engine plugin of its own: in
`postInit`, after Connect has loaded the http-connector, it adds itself as a
request interceptor. For every request it first removes `X-API-Key`,
`X-Internal-Token` and `Authorization`, whatever the BPMN set, then compares
the parsed target (scheme, host, effective port, path with dot segments
removed) with the four configured addresses (`credentialFor`, which the case event client reuses):

| Target | Header added | Value from |
|---|---|---|
| `${patchbayBaseUrl}` origin, path under `/api/v1/integrations/` | `X-API-Key` | `app.patchbay.api-key` (`PATCHBAY_API_KEY`), equal to Patchbay's `INBOUND_API_KEY` |
| `${backendBaseUrl}` origin, path under `/api/internal/` | `X-Internal-Token` | `app.backend.internal-token` (`INTERNAL_TASK_TOKEN`), which the backend checks |
| `${registryBaseUrl}` origin, path under `/rpc/` | `Authorization: Bearer <token>` | `app.registry.token` (`REGISTRY_TOKEN`), a `registry_engine` token signed with the domain registry's `REGISTRY_JWT_SECRET` |
| `${documentsBaseUrl}` origin, path under `/v1/` | `Authorization: Bearer <secret>` | `app.documents.token` (`DOCUMENTS_ENGINE_TOKEN`), the engine's secret at the document service |
| anything else, the backend's `/api/public/**` included | none | |

Origins are compared as parsed values, never by string prefix, so
`http://backend:8085.evil/` and `http://backend:8085@evil/` match nothing.
The secrets live in one place in the engine and no BPMN or template sees
them; `OutboundCredentialsInterceptorTest` covers each case.

The header is chosen on the first request only, and HttpClient 5 copies a
request's headers onto a redirect it follows: with the stock client a GET to
`/api/internal/` answered by a 302 to another host took `X-Internal-Token`
along (POSTs were not followed, their body is not repeatable). So the same
`postInit` gives the http-connector a client built with
`disableRedirectHandling()`, which a connector's `redirectsEnabled` option
cannot turn back on, and the interceptor fails any 3xx answer. This holds
for every connector call, not only credentialed ones: the engine talks only
to Patchbay, the backend, the domain registry and the document service, none of them redirects, and an unfollowed 3xx would
otherwise reach the process as a normal answer. A 3xx therefore surfaces as
an engine incident; `OutboundRedirectTest` covers it.

For the same reason the interceptor fails any answer of 400 or above. The
stock http-connector returns a 4xx or 5xx to the process as an ordinary
response, so a mail-send that Patchbay refused or could not deliver would
complete the task and the email would be lost without a trace. A failed call
fails its job instead: the engine retries it from the last async boundary and
then raises an incident. A registry read whose "not found" is a flag sets the
connector input `acceptNotFound` to `true`, which lets a 404, and only a 404,
reach the process as an answer. The error names the method, origin and path,
never the query, which can carry a personal code; `OutboundRefusalTest`
covers it.

`secrets/DefaultSecretsGuard` refuses to start the engine while one of
its secrets (the four above, `BACKOFFICE_INGRESS_TOKEN`, `LINK_SIGNING_SECRET`,
`WEBCLIENT_JWT_SECRET`, `ENGINE_DB_PASSWORD` and its two Keycloak client secrets)
is still its dev default and the `prod` profile or
`APP_REQUIRE_REAL_SECRETS=true` is set; otherwise it logs a warning.

Another engine plugin (e.g. an LDAP identity provider) is just another
`ProcessEnginePlugin` bean; the starter picks it up.

### `OutboundConfiguration.java` / `FrontendConfiguration.java`

Each exposes a Spring `String` bean driven by an env var. Expressions and
templates reach a bean by name only when it is in
`ReservedBeansPlugin.RESERVED_NAMES` (see below):

| Bean | Env var | Used by BPMN as |
|---|---|---|
| `patchbayBaseUrl` | `PATCHBAY_URL` (default `http://localhost:8103`) | `${patchbayBaseUrl}/api/v1/integrations/<slug>` for every external system: `mail-send`. Patchbay holds each system's address, mapping and secrets |
| `backendBaseUrl` | `BACKEND_URL` (default `http://localhost:8101`) | `${backendBaseUrl}/api/...` for the backend paths a service may call (`/api/internal/**`, `/api/public/**`) |
| `registryBaseUrl` | `REGISTRY_URL` (default `http://localhost:9911`) | `${registryBaseUrl}/rpc/<op>_<entity>` for the domain registry functions generated from a service's `data/<entity>.md` (`lookup_vehicles`) |
| `documentsBaseUrl` | `DOCUMENTS_URL` (default `http://localhost:8104`) | `${documentsBaseUrl}/v1/documents` to create a PDF, `${documentsBaseUrl}/v1/uploads/file` to file a staged upload |
| `frontendBaseUrl` | `FRONTEND_BASE_URL` | links embedded in confirmation, payment and invoice emails |

The engine reaches external systems only through Patchbay integrations, the
backend only at its own address, and the domain registry and the document
service directly; it calls nothing else.

Defaults target `localhost` ports for `mvn spring-boot:run`; docker-compose
overrides them to docker-network aliases (`mailpit`, `pdf-renderer`,
`backend`).

### `PdfHelper.java`

`@Component("pdf")`: `decode(String)` → `byte[]` and `encode(byte[])` →
`String` bridge base64 ↔ raw bytes for the BPMN, where JUEL/FreeMarker have no
built-in base64. `transientBytes(String)` and `transientName(String)` give the
same bytes, and a file name, as transient typed values: a connector output
mapped through them is read by the store and mail tasks of the same
transaction (no async boundary between them) and is never written to
`ACT_RU_VARIABLE`, `ACT_HI_VARINST` or `ACT_HI_DETAIL` (`TransientPdfTest`).
`transientName` carries the certificate's token; the rest serves cases on earlier
process versions, whose PDFs passed through the engine.
See [§ Large process variables](#large-process-variables-bytes-typed) for the
persisted pattern.

### `records/CaseRecords.java` and `identity/OwnerIdentity.java`

`@Component("records")`: `records.get(execution)` answers the calling case's
record from the domain registry (`get_<entity>`, the entity from the
service's `variable-policy.json` `record`), as plain maps and lists. It takes
the execution, never a key, so a template reads only its own case; the call
goes through the http-connector, so `OutboundCredentialsInterceptor` adds the
registry token. A missing record or a registry failure throws, which makes
the task an incident rather than a document without its application.
Documents see the same record as `record`, read on first use (`LazyRecord`).

`@Component("caseOwner")`: `caseOwner.of(execution)` answers the case owner's
`givenName`, `familyName` and `email` (keys left out when unknown), from
`personSnapshot` in an assisted case and from the owner's Keycloak account
otherwise. The generated start task of a record-backed service writes them
into the record. The name is not `owner` because vehicle-registration uses
`owner` as a multi-instance element variable, and a reserved bean would
shadow it.

### `documents/DocumentRenderer.java`

`@Component("documents")`. Payload templates call
`${documents.text("<name>", execution)?json_string}` for an email body, the
document `documents/email/<name>.ftl`. `documents.html`, `documents/pdf/`,
`_brand.ftlh` and `marks` below serve only cases on earlier process versions
([Files of earlier process versions](service-files.md#files-of-earlier-process-versions)). It exists because the engine's FreeMarker
script engine builds its `Configuration` with no template loader (checked in
the 2.2.0 and 3.0.0 jars), so a payload template cannot `<#include>` or `<#import>`;
every document used to repeat its layout and the brand inside its payload.
The bean's own configuration loads from the classpath, so documents share
`_brand.ftlh` and `_footer.ftl`.

A document sees the case's variables (`execution.getVariables()`, loop
variables included), then `frontendBaseUrl`, `links`, `execution`, `brand`
and `marks`, which win over variables of the same name. `.ftlh` escapes every
value for HTML (no `?html` needed or allowed); `?new` and `?api` are off;
the locale is `en_US` with number format `computer`, so a year prints as
2017, not 2,017. A name outside lowercase-kebab is refused. A subject
document (`email/<name>-subject.ftl`, called with `documents.text`) comes
back collapsed to one line, because a mail header must not end in the
file's newline and an applicant-written name with a line break in it must
not add a header of its own.

Documents follow the case language. The bean renders `<name>_<lang>.ftl(h)`
for the case's `caseLanguage` and the base file for `en`; a case without the
variable, or with a value not in `openregistry.languages`, renders in the
default language (the list's first). A
missing variant fails the render ("Document pdf/x.ftlh has no es variant:
pdf/x_es.ftlh is missing"), which is an engine incident; a partial
(`_brand.ftlh`, `_footer.ftl`) may stay one shared file and falls back to it.
The pick is a custom `TemplateLookupStrategy` keyed on the language as
FreeMarker's custom lookup condition, so the locale stays `en_US` and
amounts print the same in every language. A document sees the language it
is rendered in as `caseLanguage` (for `<html lang>` and `dir`), and
`brand.name` in that language. `PackDocumentsTest` (tagged `pack`) checks
that the variants exist.

`documents/DocumentBrand.java` reads `branding/` once: the portal name per
language (`locales/<lang>/brand.json`, else the English one), the light `primary` colour (hex only, since it lands in a `<style>`
block) and the light logo as a data URI, because Gotenberg renders the HTML
with no base URL. Missing or invalid values fall back to built-in defaults.

`documents/DocumentMarks.java` is `marks`: the QR code (`com.google.zxing:core`,
error correction M) and the case's rosette of a certificate, both as inline SVG.
It returns FreeMarker markup output, so `.ftlh` does not escape it, and builds
the SVG only from numbers and a checked `#rrggbb` colour. A certificate places
them with the macro `verification` of `_brand.ftlh`, 30 mm wide each, next to
the portal's address, the certificate number and the issue date.
`RosettePaths.java` repeats the geometry of the portal's `rosettePaths.ts`; the
tests of both modules read `frontend/src/components/rosette-vectors.json`, so
the paper and the page draw the same shape. The certificate's token reaches a
document as a transient variable (`pdf.transientName`), read in the transaction
that issued it and never stored (`TransientTokenDocumentTest`).

**The PDF layout.** `documents/_brand.ftlh` holds the page skeleton, the house
style and the brand bar. A document imports it and wraps its body:

```ftl
<#import "/_brand.ftlh" as b>
<@b.page title="Vehicle Registration Certificate" accent="#003c7a"> … </@b.page>
```

`accent` is the colour of the issuing authority, by default the brand's primary
colour. `issuedThrough` is the text before the portal name in the brand bar; a
`_<lang>` variant passes it translated. The body may use the classes `border`,
`header` (with `rule`), `org`, `meta`, `code`, `lead`, `party-list`, `muted`,
`amount-due`, `stamp`, `ref` and `footer`.

A certificate ends with the block that lets anyone check it. Its texts have no
defaults, so a variant cannot print those of another language by mistake:

```ftl
<@b.verification token=certificateToken number=certificateNumber
  issuedOn=certificateIssuedOn seed=execution.processInstanceId colour="#16294a"
  heading="Check this certificate"
  instruction="Scan the code, then compare the details on the page with this paper."
  addressLabel="The page opens at" numberLabel="Certificate number"
  issuedOnLabel="Issued on" />
```

`seed` is the case number, or the process instance id when there is none, and
`colour` is the colour of the service's category. No text may call the rosette
proof. A document in two languages names the second one with `also="es"` on
`page`, passes `alsoIssuedThrough`, prints `<@b.also "…" />` after each text
(`inline=true` within a line) and gives `verification` its five texts as the
hash `also`.

### `AuthorizationBootstrap.java`

Runs once after `ApplicationReadyEvent` and is the only place group-level
engine grants are created ([security.md rule 1](security.md#1-engine-authorization)).
With `camunda.bpm.authorization.enabled: true`, a new group has no
permissions by default, and the engine hides what a caller can't read (empty
arrays, or a 500 "no matching process definition") rather than returning 403.

Engine grants only ever **add** access. There is no implicit "assignee only"
filter on top of a wildcard, so a `TASK:*` or `PROCESS_DEFINITION:*
READ_INSTANCE` grant to `applicant` would show every applicant every other
applicant's case. The grants are therefore limited to what a role may do on
every case:

| Group | Resource | Permissions |
|---|---|---|
| `applicant` | `PROCESS_DEFINITION *` | READ, CREATE_INSTANCE |
| `applicant` | `PROCESS_INSTANCE *` | CREATE (checked by `start`; opens no existing instance) |
| `civil-servant` | `PROCESS_DEFINITION *` | READ, READ_INSTANCE, READ_HISTORY, READ_TASK, RETRY_JOB |

Everything else comes from per-resource grants created while a case runs:

- **The applicant's own case**: `InitiatorAuthorizationListener` (see below)
  grants the user who started the instance `PROCESS_INSTANCE:<id> READ` and
  `HISTORIC_PROCESS_INSTANCE:<id> READ`, and `TASK:<id> READ` on every user
  task of that instance (so "My processes" can show "under review").
- **Working a task**: the engine's default task authorizations. The assignee,
  candidate users and candidate groups of a task get `READ` + `UPDATE`
  (`defaultUserPermissionNameForTask`) on that one task, and, because
  `enableHistoricInstancePermissions` is on, `HISTORIC_TASK READ` too. So
  Bart can complete the task assigned to `${initiator}`, and only members of
  `civil-servant` can claim, assign or complete a task with
  `candidateGroups="civil-servant"`. No group has `UPDATE_TASK`, so a civil
  servant cannot complete an applicant's task and vice versa.
- **Retrying jobs**: `RETRY_JOB` is the narrowest permission
  `PUT /job/{id}/retries` accepts. The engine also accepts `UPDATE_INSTANCE`,
  which would additionally allow variable changes and instance modification.

The bootstrap converges on every start: a missing grant is created, a grant
with different permissions is rewritten, and the `TASK:*` group grants of
earlier versions are deleted. The `openregistry-admin` group is handled separately by
the `cibseven-keycloak` plugin's `administratorGroupName: openregistry-admin`.
`AuthorizationModelTest` holds the negative tests (another applicant, the
wrong group, a civil servant on an applicant task).

> **Gotcha** — the cibseven-keycloak plugin exposes engine group IDs
> **without** the leading slash of the Keycloak group path, even when
> `useGroupPathAsCamundaGroupId: true` is set (the path `/applicant`
> becomes the engine group id `applicant`). The bootstrap and every
> BPMN `candidateGroups` attribute must use this slash-less form to
> match; the realm export still uses the canonical paths
> (`/applicant`, `/civil-servant`, `/openregistry-admin`).

### `authorization/InitiatorAuthorizationListener.java`

Registered on every process and user task by `InitiatorAuthorizationPlugin`
(a pre-BPMN parse listener, so generated BPMN needs no markup). At process
start it reads the authenticated user from the command context and creates the
two per-instance user grants above; at user-task creation it gives every user
holding a `PROCESS_INSTANCE` grant on that instance `TASK:<id> READ` (read
only; working the task still needs the default assignee/candidate grant).
Grants are written through the authorization manager with checks suspended,
because the applicant has no right to create authorizations. No authenticated
user (job executor, a start without a Bearer) means no grant; a case started by
a service account gives that account read access to it.

With `enableHistoricInstancePermissions`, the engine's history queries
(`/history/process-instance`, `/activity-instance`, `/task`,
`/variable-instance`, `/detail`, `/incident`, `/job-log`) accept
`HISTORIC_PROCESS_INSTANCE READ` as an alternative to `PROCESS_DEFINITION
READ_HISTORY`. No client reads engine history any more (the SPA, mobile and
MCP read the backend's case history), so this grant now only scopes engine
history queries made with an applicant's own token.

### `owner/` (the case owner of an assisted start)

A civil servant starts a service for a person through the backend
(`POST /api/backoffice/cases`), which starts it as its service account with
`onBehalfOf`, `assistedBy`, `applicantCode` and `personSnapshot`
(`docs/service-files.md`, "Assisted start variables").

- `CaseOwner` names the owner: `onBehalfOf` when set, else the authenticated
  user. A `person:<id>` owner is a person without an account yet; the engine
  takes it as an assignee and a grant's user id.
- `CaseOwnerPlugin` sets `initiator` to `onBehalfOf` at start, before the
  per-case grants, and `InitiatorAuthorizationListener` grants the owner, not
  the service account.
- `identity/SnapshotIdentity` gives `IdentityPopulationListener` and
  `IdentityValidationListener` the person from `personSnapshot`, so an
  assisted case's name and email never come from a Keycloak profile. An
  unreadable snapshot leaves them empty and logs a warning with the case id.
- `AssistedTaskListener`, on every `${initiator}` task: on create it adds the
  candidate group `civil-servant`; on assignment it refuses any assignee but
  `initiator`. Wired by `IdentityBpmnParseListener`.

When the person later signs in with their personal code, the backend moves the
case to their account through `/engine-rest`: `initiator`, read grants and the
open applicant tasks (`docs/security.md` §5).

### `ReservedBeansPlugin.java`

Configuration beans used in BPMN expressions and FreeMarker templates
(`patchbayBaseUrl`, `backendBaseUrl`, `registryBaseUrl`, `documentsBaseUrl`, `frontendBaseUrl`, `pdf`, `links`,
`documents`, `records`, `caseOwner`, listed once in `ReservedBeansPlugin.RESERVED_NAMES`) are the only
Spring beans expressions and templates can reach, and they resolve before
process variables of the same name.

Out of the box the Spring engine resolves every bean of the application
context by name, so a connector input could read
`${environment.getProperty('INTERNAL_TASK_TOKEN')}`; `BeanExposureTest` showed
it did on CIB seven 2.2. The plugin sets the engine's `beans` map to the
reserved names (looked up lazily), which makes the Spring expression manager
use that map instead of the application context and keeps the Spring
configuration from adding its application-context script resolver. Stock JUEL
also asks the variable scope before any bean, so a variable called
`backendBaseUrl` would otherwise redirect that case's connectors.

The limit is on lookup by bean name only. A JUEL expression can still call
methods, so `${execution.processEngine...}` or reflection from a string
literal reaches engine internals and the environment. The services' BPMN and
templates are therefore reviewed code with the engine's power (design D17 of
`replace-esb-with-patchbay`): the engine's checks of the service files
(`PackConformanceTest`) refuse such expressions, and
FreeMarker's `?new` and `?api` are refused at run time (see
`PayloadTemplatesPlugin.java` below).
The plugin swaps in a `SpringExpressionManager` subclass whose resolver chain
starts with a reserved-name resolver, and appends a matching resolver to the
script bindings (where the last resolver that knows a key wins). Add a name
there whenever a new bean is referenced from BPMN or a template;
`ReservedBeansPluginTest` checks both paths for shadowing and
`BeanExposureTest` that other beans do not resolve.

An inline FreeMarker script whose text starts with `${` is evaluated as a JUEL
expression first (the engine's dynamic-script rule), so a test that means to
exercise FreeMarker starts its script with a FreeMarker comment.

### `PayloadTemplatesPlugin.java`

Payload templates (`camunda:script scriptFormat="freemarker"`, inline or
`resource=`) run with the settings `DocumentRenderer` uses: `?new` resolves no
class (`TemplateClassResolver.ALLOWS_NOTHING_RESOLVER`) and `?api` is off. With
FreeMarker's defaults, which the stock engine uses, `?new` instantiates any
`TemplateModel` class, `freemarker.template.utility.ObjectConstructor`
included, and from there any Java class.

The stock `cibseven-template-engines-freemarker` 2.2 engine exposes no setting
for this: its `Configuration` is a protected field that
`FreeMarkerScriptEngine.initConfiguration()` creates on first use
(`VERSION_2_3_29`, everything else default), shared by `eval` and `compile`.
The plugin's `postInit` registers a factory subclass on the engine's
`ScriptEngineManager` under every name of the stock factory (`freemarker`,
`Freemarker`, `FreeMarker`); a registered name wins over the factory found on
the classpath, and no script engine has been looked up or cached yet at that
point. Its engine subclass sets the restricted `Configuration` in its
constructor, still at `VERSION_2_3_29`, so nothing else about a rendered
payload changes. `PayloadTemplateHardeningTest` deploys an http-connector
whose `resource=` template uses `?new` or `?api` and checks that it fails
before sending anything, against a control template that does send.

### `language/CaseLanguageListener.java` (the case language)

Every case has one language, `caseLanguage`, set once when the process
starts. `IdentityBpmnParseListener` adds `CaseLanguageListener` to the start
of every parsed process. It reads the start request's `Accept-Language`
(a REST start runs start listeners on the request thread, so
`RequestContextHolder` holds the request) and takes the first preferred
language of `openregistry.languages` (`[en, es]`),
matched on the primary subtag: `es-CO, en;q=0.5` is `es`, `ar` is `en`. A
missing, empty, `*` or malformed header, and a start with no request
(message, timer, a job), give the default, the list's first language. A
value already present that is in the list is kept, so a
called process can receive its parent's language; only an administrator can
send one in a start body.

`caseLanguage` is in `VariablePolicyRegistry.NEVER_WRITABLE`: no policy may
list it, so a client start or task completion carrying it gets the filter's
403 (`docs/security.md` rule 2). The SPA sends its UI language as
`Accept-Language` on the case start, which the backend passes to the engine,
and the MCP sidecar sends the
`language` argument of `start_process` (or `*`). The documents render in it
(see [`DocumentRenderer`](#documentsdocumentrendererjava)).

### `policy/VariableWritePolicyFilter.java`

Engine authorization decides whether a user may complete a task or start a
process, not which variables come with the call. This filter enforces
[security rule 2](security.md#2-process-variables-are-untrusted-input): a
client writes only the variables its form declares.

- **Policy files.** Each `processes/<service>/variable-policy.json` names a
  `processDefinitionKey`, a `start` list and a `forms` map (form id, the key
  of a user task's `camunda:formRef`, to the variables that form may write; a
  task with a bare `camunda:formKey` gets no allowlist). They are
  generated by `/service-builder` from the spec's "Variable write policy"
  section, sit next to the BPMN, and are ignored by `ServiceDeployments`.
  `VariablePolicyRegistry` loads them at startup
  (`app.variable-policy.locations`, default
  `classpath*:processes/*/variable-policy.json`) and refuses to start on a
  malformed file, a duplicate key, or a reserved name (`initiator`,
  `ReservedBeansPlugin.RESERVED_NAMES`).
- **Checked endpoints.** `POST /task/{id}/complete|submit-form|resolve` against
  the task's form; `POST /process-definition/{id}|key/{key}[/tenant-id/{t}]/start|submit-form`
  against `start` (start instructions and `skipCustomListeners` /
  `skipIoMappings` are refused); `POST /task/{id}/localVariables`, which the
  MCP `save_draft` tool uses, against the task's form.
- **Value schemas.** After the name check, completions and starts are checked,
  also when they write nothing (as an empty set of values, so `required`
  holds), against `processes/<service>/schemas/<form-id>.json` (and
  `start.json`), JSON Schema 2020-12 documents that name their process and
  form in `x-process` / `x-form` and are generated from the spec's Fields
  table (SKILL.md step 9a). `FormSchemaRegistry` loads them
  (`app.form-schemas.locations`, default
  `classpath*:processes/*/schemas/*.json`) with the shared definitions from
  `schemas/core-v1.json` in the jar, never fetches a remote `$ref`, and
  refuses to start on a file without the two names, a duplicate or a schema
  that does not compile. A `Json` variable is checked as its parsed value,
  every other type as sent, so a list sent as a `String` fails its array
  rule. A failure answers 400 `invalid value for form '<id>': <rules>`.
  Drafts (`localVariables`) are not value-checked, and a form without a
  schema keeps the name check only.
- **Closed endpoints.** Every other engine endpoint that writes variables
  answers 403 for non-admins: task, process-instance and execution
  variables, `/message`, `/signal`, `/condition`, process-instance
  modification, `/modification`, `/migration` execute, restart, external task
  completion, ad-hoc subprocess activities, CMMN. `VariableWriteEndpointsTest`
  finds them in the engine's REST classes, so an upgrade that adds one fails
  until the filter covers it.
- **Who bypasses it.** Members of `openregistry-admin`
  (`plugin.identity.keycloak.administratorGroupName`), and the backend's
  `service-account-openregistry-business` for the calls `BusinessAccountFilter`
  has already checked (consent and payment variables, messages, claiming a
  review task for a reviewer).
- **Failing closed.** A definition without a policy, a form without an entry,
  or a task the caller cannot see accepts no variables; the registry logs the
  missing key once. The path is decoded and stripped of `/engine/{name}` and
  trailing slashes before matching, and a body that is not a JSON object gets
  400.
- **Ordering.** A servlet filter on `/engine-rest/*`
  (`VariableWritePolicyConfig`) one step after the security starter's engine
  authentication filter, so the engine's `IdentityService` already holds the
  user and groups.
- **Response.** 403 with `{"type":"VariablePolicyViolation","message":"variable
  'x' is not writable from form 'y'"}`; the task stays open.

Tests: `VariableWritePolicyFilterTest` (end to end through the real security
chain, with a locally signed JWT) and `VariablePolicyFilesTest` (every
form ref in every BPMN has an entry, no system-owned or engine-set name is
listed, decisions only on reviewer forms, and each policy equals its MCP
manifest plus the documented SPA-only fields).

## Engine configuration (`application.yaml`)

```yaml
server:
  port: 8100

camunda.bpm:
  auto-deployment-enabled: false
  database:
    schema-update: false
  generic-properties:
    properties:
      history-cleanup-strategy: removalTimeBased
      history-removal-time-strategy: end
      history-cleanup-batch-window-start-time: "00:00"
      history-cleanup-batch-window-end-time: "23:59"
```

| Key | Why |
|---|---|
| `server.port: 8100` | For a run outside Docker. The image sets `SERVER_PORT=8080`, the port other containers and `routes.yml` use |
| `camunda.bpm.auto-deployment-enabled: false` | The starter's auto-deploy would bundle every BPMN/DMN into one `SpringAutoDeployment` — a single versioning/rollback unit for ALL services. `ServiceDeployments.java` replaces it (see below) |
| `camunda.bpm.database.schema-update: false` | Flyway creates and upgrades the `ACT_*` tables (`V1__Baseline` runs the jar's create scripts); the engine only checks the schema version. `true` would never apply an upgrade script |
| `history-cleanup-*`, `history-removal-time-strategy` | Engine history retention, below |
| `spring.flyway.locations: classpath:db/migration/engine` | Keeps SQL migrations, if any are added, apart from the Java migration beans |
| `postgres` profile: `spring.datasource.*` | `ENGINE_DB_URL` / `ENGINE_DB_USER` / `ENGINE_DB_PASSWORD`; without the profile Boot provisions in-memory H2 |

**Engine history retention.** Every process and decision declares
`historyTimeToLive="P1D"` (the `service-builder` default; `PackConformanceTest`
refuses another value). With the removal-time strategy `end`, an ended case's
engine history is due one day after it ends, and the engine's own history
cleanup job removes it; the batch window covers the whole day, so it runs
around the clock. A running case has no removal time and keeps its history.
The engine's history therefore holds running cases and those ended in the last day; the
record of every case is the backend's case history (below), and nothing in
the backend, the SPA, mobile or MCP reads engine history. `HistoryCleanupTest`
runs a cleanup against an ended and a running case. A TTL is fixed when a
definition is deployed and a removal time when a case ends, so cases of an
older definition version, or ended before a TTL change, keep the values they
were given.

## Per-service deployments (`ServiceDeployments.java`)

`com.openregistry.engine.ServiceDeployments` scans `classpath*:processes/*/` at
startup. The service files are ordinary resources of the module
(`src/main/resources/`), so the jar, the tests and `mvn spring-boot:run`
all have them on the classpath; the pom adds `frontend/public/branding` as
`branding/`. The FreeMarker templates (BPMN `resource="templates/..."`) and
the `variable-policy.json` files load from the classpath the same way.

The scan creates **one named engine deployment per service folder**
(deployment name = folder name = the spec folder name under
`docs/business/services/`), with `enableDuplicateFiltering(false)` so a
re-deploy of an unchanged service is a no-op and an edit re-versions only
that service, always with **all** of its files. The argument is
`deployChangedOnly`: with `true` a changed BPMN would be deployed alone,
and its business rule tasks (decisions bound by deployment) would fail with
"no decision definition deployed". On a persistent database that happened
once; `ServiceDeployments` therefore also redeploys a service whole when the
latest deployment of that name lacks one of its files
(`ServiceDeploymentsRedeployTest`). Benefits over the single-bundle starter
deploy:

- independent versioning per service (no cross-service version bumps),
- independent rollback/delete (deployment delete cascades per
  service, not across the whole catalog),
- `camunda:decisionRefBinding="deployment"` on business rule tasks now
  resolves each process's DMNs from the same service deployment — an
  in-flight process version never silently picks up a newer decision
  table.

It runs in `@PostConstruct`, before the HTTP port opens, so
`/engine-rest` never serves a window with missing definitions.

### Hidden services (`HIDDEN_SERVICES`)

A deployment can leave services out: `HIDDEN_SERVICES` (bound as
`openregistry.hidden-services`) is a comma-separated list of service folder
names, for example `business-registration,vehicle-registration`. Empty by
default. At start the engine does not deploy a hidden folder and deletes
every deployment named after it or holding one of its process or decision
keys, cascading to its cases and their history, with custom listeners and
IO mappings skipped. Nothing of the service is left in the engine, so no
list (Services page, worklist, history, statistics, files, mobile app)
shows it, and a start answers 404.

The start stops, before anything is deleted, when a name matches no folder
or a matched deployment also holds a key of a visible service
(`ServiceDeploymentsHiddenTest`). Clearing the setting deploys the service
again, without the deleted cases. The MCP sidecar reads the same variable
(`docs/mcp.md`).

## Case events (`casehistory/`)

The engine reports every case and human-task change to the backend's case
history (`POST ${backendBaseUrl}/api/internal/case-history/events`), so the
backend keeps a record of each case after the engine has cleaned up its own
history. The wire contract is in
`openspec/changes/archive/2026-12-19-backend-case-history/handoffs.md` ("Case event contract"; `case-named` is not in it and is described below).

**Capture.** `CaseHistoryPlugin` adds `CaseHistoryEventHandler` to the
engine's custom history event handlers, next to the default database
handler. It sees every history event the engine produces, on every path, and
maps them:

| History event | Case event |
|---|---|
| process start of the top-level instance | `case-started` (service key, definition id, starter, business key) |
| process end of the top-level instance | `case-ended`: `completed` with the end event when the state is `COMPLETED`, otherwise `cancelled` with the delete reason |
| task create | `step-opened`, kind `user`, with the form ref and first candidate group read from the deployed BPMN model |
| task update that follows an assignee identity link in the same command | `step-assigned` (assignee `null` after an unclaim) |
| task complete with reason `completed` | `step-completed`, outcome = the last `decision` written in the same command, `completedBy` = the authenticated user (a civil servant filling an owner's task differs from the assignee) |
| task complete or delete with any other reason | `step-cancelled` |
| `receiveTask` activity start / end | `step-opened` kind `wait` / `step-completed`, or `step-cancelled` when the activity was cancelled |
| process-scope variable create or update of an allowed name | `data-changed` with the value as JSON |

`CaseHistoryPlugin` also adds `CaseNameListener` as a start listener to every
process. When a top-level case starts, it resolves the owner's given and family
name with the `caseOwner` bean (the assisted case's `personSnapshot`, otherwise
the owner's Keycloak account) and writes `case-named` with the name in `name`.
It does this for every service, needs nothing in a spec, and sets no variable.
The name is resolved once, at the start. A failed lookup is logged and leaves
the case unnamed; it never stops the start.

Events of a called sub-process carry the top-level case's id and use its
sequence; the sub-process's own start and end produce nothing.

What CIB seven 3.0.0 emits at history level `full`, checked with an engine
test that logged every event of a start, completions, a claim, a
reassignment, an unclaim, a message, a called sub-process and deletions:

- The `initiator` variable's create event comes before the process start
  event; every other start variable comes after it. So the sequence is
  opened only by `case-started`, and an event for a case without an open
  sequence is dropped (it never restarts a case at 1).
- A delete, also with `skipCustomListeners=true`, emits the open task as a
  task `complete` event whose delete reason is the given reason (`deleted`
  when none), task state `Deleted`; then the activity end with `canceled`;
  then the process end with state `INTERNALLY_TERMINATED` (or
  `EXTERNALLY_TERMINATED`) and no end activity. A completion has reason
  `completed`. No separate task `delete` event was seen; it is mapped the
  same way if it comes.
- The assignee identity link comes before the task's create event, and a
  task `update` event follows every create and every assignee change without
  saying what changed. Hence the rule above.
- A completion writing the same `decision` value again still emits a variable
  update event, so a repeated review gets its outcome.
- Values by serializer: `string`, `boolean`, `integer`/`long`/`short`,
  `double` and `date` from their columns; `json` (form JSON),
  `spin://application/json` and `bytes` (B11) carry JSON bytes and are parsed;
  `file` carries only its file name; anything else (Java-serialized, XML) is
  dropped.

A later drop of the history level must keep the process, task, activity,
variable and identity link events these rows depend on.

**Allowed data** (`CaseDataAllowlist`). A variable is carried only when its
name is in the case's service `variable-policy.json` (start or any form), is
shown read-only by one of the service's forms (a `text` component with an
`openregistry.name`, such as the vehicle review's `price`, so an ended case's
page can still show it), or is one of the system facts `decision`,
`sendBackReason`, `caseNumber`, `paymentReceived`, `caseLanguage`. Everything else, capability-link state,
consent state, payment references and configuration names included, never
reaches the outbox. `CaseDataAllowlistTest` checks the list against both
services.

**Outbox.** The handler inserts into `or_case_event_outbox` with a
`JdbcTemplate` on the engine's `DataSource`, so the row joins the engine
command's Spring transaction and rolls back with it. The per-case sequence is
a row in `or_case_event_seq`, incremented in the same transaction (its row
lock orders parallel branches, and a rollback leaves no gap), and deleted with
the case's `case-ended`. Both tables are in `V1__Baseline`; they are not
`ACT_HI_*` tables, so history cleanup never touches them.

**Delivery** (`CaseEventDispatcher`, `CaseEventClient`). One thread runs a
round every second and once after each command that wrote events commits. A
round takes the cases with pending events, oldest first, skipping those
backing off or parked, and posts each case's events in sequence order, at
most 100 events a round. On Postgres the rows are claimed with
`FOR UPDATE SKIP LOCKED`, so two engine nodes never send the same rows.

| Backend answer | Dispatcher |
|---|---|
| 200 | deletes the posted rows |
| 409 with `expectedSeq` the outbox still holds | deletes the rows below it and resends from there |
| 409 with `expectedSeq` below every row held | parks the case until restart and logs an ERROR naming it (the backend lost confirmed events) |
| anything else, or unreachable | keeps the rows; that case backs off 1 s, doubling to 1 min, others keep flowing |

A WARN line reports the pending count and the oldest event's age when it is
over a minute. The client follows no redirect, has a 5 s connect and 15 s
read timeout, and adds credentials through
`OutboundCredentialsInterceptor.credentialFor`, the connector's own rule:
`X-Internal-Token` only on the backend's `/api/internal/`.

| Property | Default |
|---|---|
| `app.case-history.dispatch.enabled` (`CASE_HISTORY_DISPATCH_ENABLED`) | `true`; `false` in the `test` profile, so no context test posts events |
| `app.case-history.dispatch.interval` | `PT1S` |
| `app.case-history.dispatch.initial-backoff` / `max-backoff` | `PT1S` / `PT1M` |
| `app.case-history.dispatch.batch-size` | `100` |

## BPMN files

**Location.** `cib7/src/main/resources/processes/<service>/`, one folder
per service; the folder name becomes the engine deployment name. A
service's DMN files live in the same folder (required by the
`deployment` decision binding).

**Repo convention: one file per process** (one top-level `<bpmn:process>`).
The engine does not enforce this — a single file can technically hold
multiple processes — but we keep it one-to-one so the file name matches
the process and diffs stay small.

**Editing.** Use the Camunda Modeler (it understands the `camunda:` namespace
and DI). Hand-editing the XML is fine for small changes; keep the
`<bpmndi:BPMNDiagram>` in sync so the diagram still opens.

**Namespace.** Use the `camunda:` namespace
(`xmlns:camunda="http://camunda.org/schema/1.0/bpmn"`), not `cib:` — CIB seven
2.2 uses `camunda:` exactly like Camunda 7. The spec's §5.3 is inaccurate on
this point; see the deviations table in
[`how-it-works.md`](how-it-works.md#design-choices).

**User task → Camunda form.** A user task names its form by
`camunda:formRef="<form-id>" camunda:formRefBinding="deployment"`, and
`<form-id>.form` sits in the same service folder, so it is deployed with the
BPMN and a case keeps the form of the version it started on. The engine serves
it at `GET /engine-rest/task/{id}/deployed-form` to a caller with a grant on
the task; browsers reach it through the backend's `GET /api/tasks/{id}/form`,
which forwards the caller's Bearer. The engine does not check that the file exists; the checks of the
service files do (`PackConformanceTest`). See
[`frontend.md` — Schema-driven forms](frontend.md#schema-driven-forms).

**Task gating — `assignee` / `candidateGroups`.** The applicant task in
each BPMN carries `camunda:assignee="${initiator}"` so it
goes only to the user who started the case; the review task carries
`camunda:candidateGroups="civil-servant"` so it goes to the back-office
group. Engine authorization is on (`camunda.bpm.authorization.enabled:
true`), so the engine refuses `claim`/`complete` from any other user.

**No leading slash on engine group ids.** Although the Keycloak group
*path* is `/civil-servant`, the cibseven-keycloak plugin maps that to the
engine group id `civil-servant` (slash stripped) even with
`useGroupPathAsCamundaGroupId: true`. `candidateGroups` and any
authorization grant for this group must use the slash-less form to match
what `IdentityService.createGroupQuery().groupMember(user).list()`
actually returns. The Keycloak realm export keeps the canonical
paths (`/applicant`, `/civil-servant`, `/openregistry-admin`).

See [Authentication and authorization](#authentication-and-authorization).

**Variables.** Plain typed variables (`pendingIdDocument: Json`, `price: Double`,
`decision: String`, …), not a single `json` Spin variable; a record-backed
form's application fields go to its case record instead.
The variable name + type form part of the form contract.

**Reference process — `vehicle-registration.bpmn`** (the OÜ flow in
`business-registration.bpmn` has the same shape with founder semantics). The
application lives in the case record `vehicle-applications` (the OÜ flow's in
`business-applications`): `Task_RecordOwner` writes the owner into the record
at start, the form is submitted through the backend's `/api/forms`,
`Task_LoadApplicationFacts` (async) reads the routing facts back,
`Task_RecordFee` and `Task_RecordOutcome` write the fee and the outcome, and
the document service makes and keeps the PDFs:

```
StartEvent_1 (camunda:initiator="initiator")
  → Task_RecordOwner              serviceTask      domain registry /rpc/update_vehicle_applications
                                                    (synchronous, caseOwner bean)
  → Task_SubmitDetails            userTask         formRef="owner-vehicle"
                                                    camunda:assignee="${initiator}"
                                                    (also re-entered on send-back)
  → Task_LoadApplicationFacts     serviceTask      asyncBefore, /rpc/facts_vehicle_applications
  → Task_AttachIdDocument         serviceTask      http-connector → document service /v1/uploads/file
  → SubProcess_OwnerConfirmations multi-instance   one branch per co-owner: signing email +
                                                    ReceiveTask_OwnerConfirmation (message
                                                    correlation from the public confirm page)
  → Task_WaitSendToProcess        receiveTask      "owner submits to process" message
  → Task_GetPrice                 serviceTask      asyncBefore, http-connector →
                                                    domain registry /rpc/lookup_vehicles
  → Task_AutoDecide               businessRuleTask decisionRef="vehicle-auto-approval"
                                                    → autoDecision (singleEntry)
  → Gateway_AutoApproval          exclusiveGateway
       autoDecision == "approve"  → (skips review)
       default                    → Task_Review
  → Task_Review                   userTask         formRef="vehicle-review"
                                                    camunda:candidateGroups="civil-servant"
       ┊ boundary timer R/PT2M (non-interrupting)
       ▼ Task_SendReminderEmail (http-connector → Mailpit) → EndEvent_ReminderSent
  → Gateway_Decision              exclusiveGateway
       decision == "approve"  → invoice + payment path below
       default (sendback)     → Task_SendBackEmail → Task_SubmitDetails (loop)
  → Task_QuoteFee → Task_RecordFee                 fee quote, stored in the record
  → Task_GeneratePdf              serviceTask      asyncBefore, fee invoice: document service
                                                    /v1/documents → invoiceDocumentId
  → Task_SendApprovalEmail        serviceTask      asyncBefore, email with the /invoice and /pay links
  → Task_WaitForPayment           receiveTask      "PaymentReceived" message —
                                                    correlated by the backend's payment
                                                    callback, only for a provider-signed
                                                    PAID callback for the charged amount
  → Task_IssueCertificate         serviceTask      asyncBefore, entry in the certificate register
  → Task_GenerateCertificatePdf   serviceTask      document service /v1/documents → certificateDocumentId;
                                                    same transaction: the link's token is transient
  → Task_RecordOutcome            serviceTask      asyncBefore, outcome into the record
  → Gateway_CertificateEmail      exclusiveGateway
       applicantHasEmail      → Task_SendCertificateEmail (asyncBefore, certificate email)
       default                → EndEvent_Approved
  → EndEvent_Approved  "Vehicle registered"
```

Key process variables:
- `initiator` — login of the case owner: the applicant who started it, or in
  an assisted case `onBehalfOf` (written at start so the applicant task can be
  reassigned on every loop).
- `pendingIdDocument` (Json) and `sendBackReason` — the only variables the
  applicant task writes; age, VIN, co-owners, name and email go to the case
  record.
- `ownerAdult`, `objectId` (VIN), `applicantHasEmail` and `additionalOwners`
  (Json `[{partyId}]`) — the facts `Task_LoadApplicationFacts` reads from the
  record after every submission.
- `consentRound` and the reset `ownerConfirmations` / `rejectedByOwner` /
  `sentToProcess` — written by `ConsentPartiesListener`, a complete
  listener on `Task_SubmitDetails` (same on `Task_SubmitBusinessDetails`
  for founders), with `partiesFromRecord` because the registry assigns the
  party ids. Approvals and the round are server-owned
  ([security rule 3](security.md#3-capability-links)).
- `price`, `vehicleAgeYears`, `vehicleMake/Model/Year/FuelType` — written by
  `Task_GetPrice` via Spin expressions on the `http-connector` response.
- `ownerConfirmations` (Json, keyed by party id), `rejectedByOwner`,
  `sentToProcess` — then updated by the backend's public owner-confirmation
  endpoints via `/engine-rest`; the multi-instance receive task correlates
  on its local `partyId`.
- `autoDecision` — written by `Task_AutoDecide`, mapped from the
  `vehicle-auto-approval` DMN's single output (`"approve"` or `"review"`).
- `decision` — written by the review task (`"approve"` or `"sendback"`).
- `sendBackReason` — set by the review form when sending back; cleared by
  the applicant form on resubmit so the next review cycle starts clean.
- `paymentReceived`, `paymentReference`, `paidAmount` — set by the
  backend's signed payment callback via message correlation.

**Capability links (`links` bean).** `CapabilityLinks` mints the tokens the
email templates put into public links:
`links.consent(execution, purpose, partyId)` for a co-signing purpose
declared in `backend/src/main/resources/consent/` (`owner`, `founder`; `payment`
and `invoice` are reserved), `links.payment(execution)` and `links.invoice(execution)`. A token is `base64url(payload).base64url(hmac)`
over `processInstanceId|partyId|purpose|round|expiresAt`, HMAC-SHA256 keyed
with `LINK_SIGNING_SECRET` (`app.links.secret`; expiry `app.links.consent-ttl`
P14D, `app.links.payment-ttl` and `app.links.invoice-ttl` P30D). Consent tokens carry the case's
`consentRound`; payment and invoice tokens round 0. Nothing is stored, and the backend's
`CapabilityLinkVerifier` checks the same format (both modules pin a shared
test vector). `links` is a reserved name in `ReservedBeansPlugin`.

**DMN — `vehicle-auto-approval.dmn`.** Hit policy `FIRST`. Inputs `ownerAdult`,
`price`, and `vehicleAgeYears`; one output (`autoDecision`). (The OÜ flow's
`business-auto-approval.dmn` adds `applicantResidency`.) Mapped into the
process via
`camunda:resultVariable="autoDecision"` + `camunda:mapDecisionResult="singleEntry"`
on the business rule task — `singleEntry` extracts the single value of the
single-row result; if no rule matches you get `null`, which falls through to
the gateway's default branch and routes to the human reviewer.

### Large process variables (bytes-typed)

CIB seven on H2 and Postgres alike stores String/Text-typed variables inline in
`ACT_RU_VARIABLE.TEXT_` and `ACT_HI_VARINST.TEXT_`, both
`VARCHAR(4000)`. Any String above 4000 chars throws
`JdbcBatchUpdateException: Value too long for column "TEXT_"` during the
history flush. Only `bytes` / `file` / `object` typed variables spill to
`ACT_GE_BYTEARRAY`, which is uncapped.

A PDF therefore stays in the document service and the case holds its id. On
earlier process versions, which carried the PDF, `Task_GeneratePdf` decodes the
base64 response into a `byte[]`:

```xml
<camunda:outputParameter name="approvalPdfBytes">${pdf.decode(S(response).prop('base64').stringValue())}</camunda:outputParameter>
```

A `byte[]` returned from JUEL is auto-typed as `BytesValue` and the engine
writes the payload to `ACT_GE_BYTEARRAY` with only a reference in
`BYTEARRAY_ID_`.

Apply the same pattern to any payload above ~3 kB — large JSON snapshots,
signed documents, OCR scans, etc.

## Connect plugin and connector

The Connect plugin (registered by the CIB seven Spring Boot starter) lets the
engine parse `<camunda:connector>` extension elements. The
[`cibseven-connect-http-client`](https://mvnrepository.com/artifact/org.cibseven.connect/cibseven-connect-http-client)
dependency in `cib7/pom.xml` brings the official `http-connector` — a Connect
SPI implementation wrapping Apache HttpClient 5 — onto the classpath, where
the Connect plugin auto-discovers it.

Input parameters: `method`, `url`, `headers` (a `<camunda:map>`), `payload`,
`contentType`, and our own `acceptNotFound` (see `OutboundCredentialsInterceptor.java` above: any
answer of 300 or above fails the call unless it is a 404 to a connector with
`acceptNotFound` `true`). Output parameters: `statusCode`, `headers`, `response`
(the raw body as a String).

It is wired inline inside every integration service task across the two
BPMNs: registry lookup (`Task_GetPrice`), filing uploads
(`Task_AttachIdDocument` / `Task_AttachAoaDocument` → document service
`/v1/uploads/file`), creating PDFs (→ document service `/v1/documents`) and
email sends (Patchbay `mail-send`). For `Task_GetPrice` the response body is parsed with Spin
(bundled with the CIB seven engine). `price` has no fallback: the engine fails any
answer of 300 or above, so a missing VIN (404), a refused token or an outage
becomes an incident, and a 2xx answer without `value` fails that mapping;
the other fields keep per-property fallbacks:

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
    <!-- + vehicleMake / vehicleModel / vehicleYear / vehicleFuelType / vehicleAgeYears -->
  </camunda:inputOutput>
</camunda:connector>
```

The `asyncBefore="true"` flag means the service task runs in the job executor:
after the previous user task is completed, the call happens on a background
thread; the next user task appears a moment later. The Tasks page **Refresh**
button is the polling mechanism.

The email service tasks reuse the same connector. The target URL is
`${patchbayBaseUrl}/api/v1/integrations/mail-send` (`PATCHBAY_URL`,
`http://patchbay:8080` inside docker-compose), and the payload is the
platform's neutral `mail-send` model (`from`, `to[]`, `subject`, `text`,
`attachments[]`, docs/service-files.md). Patchbay maps it to Mailpit's
`/api/v1/send`; there is no SMTP traffic involved.

`Task_GeneratePdf` follows the same pattern, posting `{template, owner,
language, data}` to `${documentsBaseUrl}/v1/documents`. The document service
renders the template, stores the PDF and answers with its `id`; a repeated
request answers with the same document. The request and its data are in
[`document-service/README.md`](../document-service/README.md#creating-a-pdf).

Cases on earlier process versions still post `{html, filename}` to Patchbay's
`pdf-render`, which maps to the [`pdf-renderer/`](../pdf-renderer/) sidecar.
pdf-renderer is a 20-line Express app that hides two warts Gotenberg
exposes: it accepts JSON (Gotenberg requires multipart/form-data) and
returns base64 inside JSON (Gotenberg returns raw binary, which the
http-connector mangles when it surfaces the response as a Java `String`).

The non-interrupting timer boundary event on `Task_Review`
(`cancelActivity="false"`, `R/PT2M`) is what schedules the reminder branch.
"Non-interrupting" means the user task stays open and the timer can fire
again on its next cycle. The job executor must be running for the timer to
fire — it is, by default, in the Spring Boot starter.

## Authentication and authorization

End-to-end Keycloak: every `/engine-rest/*` request must carry a valid Bearer
JWT issued by Keycloak, and the engine enforces `candidateGroups` based on the
caller's Keycloak group membership.

### Pieces, by role

| Role | Implementation | Where |
|---|---|---|
| OIDC identity provider | Keycloak (realm `openregistry`) | `deploy/keycloak/openregistry-realm.json`, compose service |
| Identity Provider Plugin | `org.cibseven.community.keycloak:cibseven-keycloak:2.2.1` | declared in `pom.xml`; activated by `KeycloakIdentityProvider.java` |
| JWT validation | `cibseven-bpm-spring-boot-starter-security`'s engine-rest chain (OAuth2 resource server); Boot builds the decoder from `spring.security.oauth2.resourceserver.jwt.*` | `pom.xml`, `application.yaml` |
| Audience pin | `audiences: [openregistry-rest-api]` (rejects tokens without it in `aud`, or with no `aud` at all) | `application.yaml` |
| Engine user | `principal-claim-name: preferred_username`: the token's login name, not its UUID `sub`; a token without it gets 401 | `application.yaml` |
| Engine identity binding | The starter's `ProcessEngineAuthenticationFilter` with `OAuth2AuthenticationProvider` (sets `IdentityService.setAuthentication` per request, groups looked up through the Keycloak plugin) | security starter |
| Closed engine paths | The engine's own anonymous whitelist (`/engine`, `/identity/verify`, `/setup/*`, ...), which the starter's chain skips, is denied | `keycloak/EngineRestSecurityConfig.java` |
| Variable allowlist | `VariableWritePolicyFilter` (per-form and per-start variable allowlist; other variable writes admin-only) | `policy/VariableWritePolicyFilter.java`, `processes/*/variable-policy.json` |
| Engine authorization | `camunda.bpm.authorization.enabled: true` | `application.yaml` |
| Admin group → engine admin | `administratorGroupName: openregistry-admin` on the identity plugin | `application.yaml` |
| Group grants | `AuthorizationBootstrap`: `applicant` may list and start services (`ProcessDefinition:*` READ, CREATE_INSTANCE; `ProcessInstance:*` CREATE); `civil-servant` may read every case and retry jobs (`ProcessDefinition:*` READ, READ_INSTANCE, READ_HISTORY, READ_TASK, RETRY_JOB). No `Task:*` and no `UPDATE_TASK` | `AuthorizationBootstrap.java` |
| Initiator's own case | Per-instance user grants (`ProcessInstance`, `HistoricProcessInstance` READ; READ on each user task) created at process start / task creation | `authorization/InitiatorAuthorizationListener.java` |
| Working a task | Engine default task authorizations: assignee and candidate users/groups get READ + UPDATE (and HISTORIC_TASK READ) on that one task | engine, `defaultUserPermissionNameForTask` |
| BPMN gating | `camunda:assignee="${initiator}"` on the applicant task, `camunda:candidateGroups="civil-servant"` on the review task | all BPMNs |

Spring Security comes from CIB seven's own security starter
(`cibseven-bpm-spring-boot-starter-security`), configured only through
`application.yaml`: the `/engine-rest` resource server and the webapps'
OAuth2 login. Its token-based identity provider is switched off
(`camunda.bpm.oauth2.identity-provider.enabled: false`), so the Keycloak
plugin (`KeycloakIdentityProvider`) stays the engine's identity provider and
the engine can list users and groups. The engine REST API takes no anonymous
call; the landing page's service list comes from the backend's
`/api/public/services`.

The custom authorization code is `AuthorizationBootstrap` (group grants, with
wildcard resource ids so new services need no Java change) and
`InitiatorAuthorizationListener` (per-case grants); see
[§ `AuthorizationBootstrap.java`](#authorizationbootstrapjava) for the full
model. Engine grants only add access, so the per-task gate is the absence of
any wildcard task grant: the BPMN's `assignee` / `candidateGroups` decide who
gets the default task authorization. Admin (`openregistry-admin`) is covered by the
plugin's `administratorGroupName` config. The backend's
`service-account-openregistry-business` is not an administrator: it is the only
member of `/openregistry-business`, whose grants cover the engine calls the backend
makes, and `BusinessAccountFilter` allows that group only those calls, only with a
token issued to the `openregistry-business` client (`BusinessAccountFilterTest`).

### Configuration surface (`application.yaml`)

| Block | Purpose |
|---|---|
| `spring.security.oauth2.resourceserver.jwt.{jwk-set-uri,issuer-uri,audiences}` | Boot's JWT decoder for `/engine-rest`. Keys come from the internal `jwk-set-uri`; with it set, `issuer-uri` is only string-compared with `iss`, so there is no OIDC discovery against a URL the engine container can't reach. `audiences` pins `openregistry-rest-api` (`KEYCLOAK_REST_AUDIENCE`). |
| `spring.security.oauth2.resourceserver.jwt.principal-claim-name` | Token claim that names the engine user (`preferred_username`) |
| `app.keycloak.user-name-attribute` | Token claim that names the log's `user_id` (the same claim) |
| `camunda.bpm.oauth2.identity-provider.enabled: false` | Keeps the Keycloak plugin as the identity provider instead of the security starter's token-only one |
| `plugin.identity.keycloak.*` | All Keycloak Admin REST API config — issuer URL, admin URL, client credentials, `useUsernameAsCamundaUserId`, `useGroupPathAsCamundaGroupId` |
| `camunda.bpm.authorization.enabled: true` | Required for candidateGroups to be enforced |
| `camunda.bpm.generic-properties.properties.enable-historic-instance-permissions: true` | History queries accept per-instance `HISTORIC_PROCESS_INSTANCE` / `HISTORIC_TASK` grants, which is how applicants read their own history |
| `camunda.bpm.generic-properties.properties.default-user-permission-name-for-task: UPDATE` | Permission the assignee/candidates get on a task besides READ (the default, set explicitly) |
| `app.patchbay.api-key` (`PATCHBAY_API_KEY`) | Value of `X-API-Key` on calls to Patchbay's `/api/v1/integrations/` |
| `app.backend.internal-token` (`INTERNAL_TASK_TOKEN`) | Value of `X-Internal-Token` on calls to the backend's `/api/internal/` |
| `camunda.bpm.admin-user.id: admin` | Bootstraps admin authorizations on the dedicated `admin` user (in `/openregistry-admin`) so the engine doesn't 403 the very first call. Was `homer` before — split out so the admin role is separate from the civil-servant role. |
| `plugin.identity.keycloak.administratorGroupName: openregistry-admin` | Grants engine admin authorizations to everyone in the `/openregistry-admin` Keycloak group on every startup |

All Keycloak URLs are env-driven (`KEYCLOAK_URL`, `KEYCLOAK_ISSUER_URL`,
`KEYCLOAK_REALM`, `KEYCLOAK_BACKEND_CLIENT_ID`,
`KEYCLOAK_BACKEND_CLIENT_SECRET`, `KEYCLOAK_REST_AUDIENCE`) with localhost
defaults that work for `mvn spring-boot:run` against a
`docker compose up keycloak`. Inside Docker, `KEYCLOAK_URL` is the internal
docker-network URL (`http://keycloak:8080`) while `KEYCLOAK_ISSUER_URL` is
the public URL the browser uses (`http://localhost:8180`); see
[architecture.md § Deployment topology](architecture.md#deployment-topology)
for the rationale.

### Mental model: who's calling?

The engine has three concepts of "who" for a given REST call:

1. **HTTP-layer principal** — `JwtAuthenticationToken` populated by
   spring-security after JWT validation. Identifies the bearer of the token.
2. **Engine identity** — `IdentityService.setAuthentication(userId, groups)`
   set by the security starter's engine authentication filter before the handler runs and cleared
   after. This is what `taskService.complete()` checks against candidate
   groups, what `task.assignee = "${currentUser()}"` resolves to, and what
   ends up in history.
3. **Looked-up identity** — when the engine needs full user/group records
   (Cockpit listings, candidate-group membership), the plugin queries
   Keycloak's Admin REST API live and exposes the results through
   `IdentityService.createUserQuery()` / `createGroupQuery()`.

The chain only works end to end if **all three** are wired. Removing any one
of: the resource-server filter chain, the authentication filter, the identity
provider plugin, or `authorization.enabled`, breaks the model — usually
silently.

## Maven and JDK

### JDK 25

CIB seven 3.0 + Spring Boot 4 build and run on **JDK 25**, the newest Java
CIB seven 3.0 supports (17, 21 and 25; the minimum is 17). The poms refuse any
other JDK, so set `JAVA_HOME` to a JDK 25 before running Maven. The Docker
build uses an `eclipse-temurin:25` base image so it does not depend on the host
JDK.

### Dependencies

All dependencies are resolved from Maven Central. `cibseven-connect-http-client`
brings `httpclient5` transitively, so there is no explicit pin needed. There
is no project-local Maven repository — everything in `cib7/pom.xml` is a plain
`<dependency>`.

## Run, build, package

```bash
cd cib7

# Run from source — auto-deploys the BPMN on startup
mvn spring-boot:run

# Package (single jar)
mvn package
java -jar target/openregistry-engine-0.1.0.jar

# Docker
docker build -t openregistry-cib7 cib7/
# …or just:  docker compose up --build
```

The engine listens on `http://localhost:8100/engine-rest` and the
CIB seven webapps (Cockpit / Tasklist / Admin) on
`http://localhost:8100/camunda` when run standalone (`mvn spring-boot:run`
or the bare jar). Under `docker compose up` the engine publishes no port and
no ingress routes it: `/engine-rest` and `/camunda` answer 404 on the
citizen, mobile and back-office ingresses. Only the backend calls it,
over the `app` network; the webapps are reachable only on a standalone run. `server.forward-headers-strategy: framework` honors
X-Forwarded-* so the OAuth2 redirect URI the engine generates uses the
host the request came through. The webapp starter
(`cibseven-bpm-spring-boot-starter-webapp`) transitively brings the REST
starter.

### Webapp SSO

Webapp auth is the security starter's, switched on by the registered OAuth2
client (`spring.security.oauth2.client.registration.keycloak`): a second
`SecurityFilterChain` (order 2) for `/camunda/**`, `/oauth2/**`, `/login` and
`/logout` with Authorization Code login, a filter that refreshes the access
token, and `ContainerBasedAuthenticationFilter` with
`OAuth2AuthenticationProvider`, which hands the user to the engine (groups
from the Keycloak plugin).

Logout is local: `/logout` ends the engine's session, not the Keycloak one,
so the next visit signs in again without a password while the Keycloak
session lives. The starter's SSO logout (`camunda.bpm.oauth2.sso-logout`)
stays off because it needs Keycloak's `end_session_endpoint`, which Spring
only learns through OIDC discovery (see below).

The Keycloak side is the `openregistry-webapps` client in
`deploy/keycloak/openregistry-realm.json` (confidential, standard flow,
`http://localhost:3000/login/oauth2/code/keycloak` redirect URI —
behind the Traefik ingress, same origin as the SPA).

The OAuth2 client config in `application.yaml` deliberately **omits**
`spring.security.oauth2.client.provider.keycloak.issuer-uri` and lists every
endpoint explicitly — the same internal-vs-browser URL split as for the
resource server's JWKS. Setting `issuer-uri` would trigger OIDC discovery
against the browser-visible URL at startup, which the engine container
can't reach inside docker-compose.

## Conventions

- **Style.** Google Java Style Guide; match the existing two classes for
  Javadoc tone and import ordering.
- **Package.** Everything under `com.openregistry.engine`. Add sub-packages when there's
  a real reason (e.g. `com.openregistry.engine.delegate` once delegate beans appear).
- **Configuration over Java code.** Prefer `application.yaml` for engine
  config; reach for a `@Bean` only when YAML cannot express it (the Connect
  plugin is the canonical example).
- **No comments restating what code does.** The existing classes use Javadoc
  on the class level to explain *why* the class exists; keep that pattern.
