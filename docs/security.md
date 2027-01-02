# Security rules

**When to read this:** before adding or changing an endpoint, an engine
authorization grant, a process variable, a token link, an integration, a
container, or a generated service artifact. These rules are mandatory; a change
that breaks one needs a written reason in this file, not just in a commit.

Contents:

1. [Demo exemptions](#demo-exemptions)
2. [The service files are reviewed code](#the-service-files-are-reviewed-code)
3. [Engine authorization](#1-engine-authorization)
4. [Process variables are untrusted input](#2-process-variables-are-untrusted-input)
5. [Capability links](#3-capability-links)
6. [External facts need proof](#4-external-facts-need-proof)
7. [Backend endpoint classes](#5-backend-endpoint-classes)
8. [Object references need an ownership check](#6-object-references-need-an-ownership-check)
9. [Encoding at every boundary](#7-encoding-at-every-boundary)
10. [Ingress](#8-ingress)
11. [Internal network](#9-internal-network)
12. [MCP and LLM agents](#10-mcp-and-llm-agents)
13. [Containers and supply chain](#11-containers-and-supply-chain)
14. [Secrets](#12-secrets)
15. [Every security rule has a test](#13-every-security-rule-has-a-test)
16. [The back office](#14-the-back-office)

---

## Demo exemptions

This is a demo stack. The following are accepted on purpose and are not
findings:

- The seeded Keycloak users and their passwords (`admin`/`admin`,
  `homer`/`homer`, `bart`/`bart`), the Keycloak bootstrap admin, open
  self-registration without email verification (`verifyEmail` is off, so an
  account's email address is not proven; a password reset goes to whatever
  address the account holds). The realm is persistent (the
  `keycloak` database), so self-registered accounts accumulate until an
  administrator removes them. Brute-force protection is on.
- An account's personal code (`personalCode` in the realm's user profile,
  the `personal_code` claim in the access tokens of `openregistry-frontend`
  and `openregistry-mobile`) is set only by an administrator; the holder can
  see it but not change it, and registration does not ask for it. So a
  self-registered account has no code, and its holder is not linked to cases
  started for them at the desk until an administrator sets one. Only the
  seeded `bart` has a code (`39001010001`). A real deployment sets it from an
  eID identity provider instead. Usernames may hold only lower-case letters,
  digits, `.`, `_` and `-`, so no account can take a `person:<id>` owner id.
- Ownership of cases and documents is the username (the engine's user id and
  the backend's `preferred_username`), not the token's `sub`. An account an
  administrator deletes frees its username, and whoever registers that
  username next inherits its cases and files. Disable an account instead of
  deleting it.
- Development defaults for secrets in the compose files (`:-...-change-me`).
  `DefaultSecretsGuard` warns about them at startup; a real deployment sets
  `APP_REQUIRE_REAL_SECRETS=true`, which turns the warning into a refusal to
  start.
- A public back office. The demo at companylab.ai serves the back office on a
  host name of its own through Traefik, so visitors can try the staff side with
  the seeded `homer` and `admin`. The ingress token then proves only which portal
  a request came through, not an internal network: anyone who knows those
  passwords reads and decides every case and searches and edits the person
  registry. So the demo holds no real data. The citizen portal still refuses the
  staff APIs. A real deployment keeps the back office internal (section 14).
- Self-signed TLS certificates.
- Postgres without TLS between the services and the database; it is reachable
  only on the internal `db`, `idp-db` and `persons-db` networks. The database passwords,
  `KEYCLOAK_DB_PASSWORD` included, have dev defaults like the other secrets
  (the backend's `DefaultSecretsGuard` covers its own; `deploy.sh` refuses
  every `-change-me` default on a public deployment).
- The shared demo inbox. On a TLS deployment, `/mailpit` serves Mailpit
  behind a Keycloak login (`mailpit-auth`, oauth2-proxy), and **any**
  logged-in user reads **every** process mail, including the capability
  links in it (owner confirmations, founder signatures, payment links). This
  knowingly breaks rule 3's "never returned to other parties" so visitors can
  watch the mail flow. The bounds that still hold: anonymous visitors get the
  login page, never the inbox (`deploy.sh` smoke-tests this), and Traefik
  routes neither `DELETE` nor Mailpit's send API, so a visitor cannot empty
  the inbox or plant a fake process mail. Process mail never leaves the
  stack. Keycloak's account mail (password reset) does when `.env` names a
  relay (`KEYCLOAK_SMTP_*`; Gmail on the VM), because a locked-out user
  cannot sign in to read `/mailpit`. A real deployment drops Mailpit for an
  SMTP relay for process mail too.
- The `latest` tag on our own images: the `TAG` default in
  `deploy/docker-compose.yml`. The deploy workflow never uses it (see rule 11).
  A real deployment replaces every `latest` with a pinned version.
- Patchbay, the integration service, logs to stdout only, not to OpenObserve
  (`docs/logging.md`, "What is not shipped"). `docker compose logs patchbay` is its log, with
  json-file rotation.
- OpenObserve has one shared login with full access: its open source edition has
  neither roles nor a Keycloak login. It is reachable on the host's loopback
  address only, and holds usernames and log messages.
- Patchbay's call log is on in the local stack, `docker-compose.dev.yml`
  (`MAPPER_CALL_LOG`). It keeps the last 100 payloads per integration in
  memory, which here means names, email addresses, capability links,
  whole PDFs, and the person integrations' personal codes and third
  parties' contacts, readable by anyone with the console login. The deploy kit
  turns it off by default (`PATCHBAY_CALL_LOG`); a real deployment keeps it
  off.

Everything below applies regardless. In particular, a self-registered user is
an ordinary applicant, so the authorization rules must hold against anyone on
the internet.

## The service files are reviewed code

The service files are data (BPMN, DMN, FreeMarker, JSON), but their BPMN
expressions and templates run inside the engine. **The service files are
reviewed code with the engine's power, not a sandboxed plug-in.** A pull
request that touches `cib7/src/main/resources/{processes,templates,documents}/`
or the other generated files (`docs/service-files.md`) is reviewed like any
other code. The engine holds `INTERNAL_TASK_TOKEN`,
`PATCHBAY_API_KEY`, `LINK_SIGNING_SECRET`, the Keycloak client secrets and
the database login, and an expression that reaches the process environment
or the engine configuration can read them.

What is guaranteed, and by what:

- *At run time, in the engine.* Expressions and templates resolve by name
  only case variables, `execution`, Spin and the reserved beans of
  `ReservedBeansPlugin.RESERVED_NAMES`; no other Spring bean resolves, so
  `${environment.getProperty('INTERNAL_TASK_TOKEN')}` fails with an incident
  (`BeanExposureTest`). Payload templates (`templates/`) refuse
  FreeMarker's `?new` and `?api`, with the settings `DocumentRenderer` already
  uses for `documents/` (`PayloadTemplatesPlugin`,
  `PayloadTemplateHardeningTest`).
- *In the engine's checks of the service files.* `VariablePolicyFilesTest`
  (tagged `pack`) refuses a user task offered to anyone but the applicant or
  a group in `app.business-account.reviewer-groups`. `PackIntegrationTest`
  (tagged `pack`) refuses
  connector URLs other than the offered destinations, connectors that set
  `X-API-Key` or `X-Internal-Token`, and reflection-like expressions in BPMN,
  DMN, templates and documents (`getClass`, `forName`, `processEngine…`,
  `?new`, `?api`, `Execute`, `ObjectConstructor`). That last check is a text
  scan: it catches the honest mistake and the lazy attack, and a determined
  author gets past it (string concatenation, `?interpret`, other paths to the
  same objects). It gates every published image, because
  `docker-publish.yml` builds the images only after the `quality` workflow
  passed, and that runs the engine's tests whenever a file they read changed
  since the last published commit.
- *Not guaranteed.* Through `execution` and Java method calls, a BPMN
  expression can still reach `execution.processEngine.processEngineConfiguration`
  (and its data source) and, by reflection from a string, the process
  environment. An image built without these checks is not protected at
  all. Closing this at run time needs a JUEL resolver that refuses
  reflection types and `processEngine…` navigation; it is a recorded
  follow-up, required before service files come from anyone outside this
  repository's review (design D17 of `replace-esb-with-patchbay`).

What a service cannot do as data (call another destination, set a
credential) is listed in `docs/service-files.md`, "What a service cannot do".

## 1. Engine authorization

- No group gets a wildcard (`"*"`) grant on `TASK`, and no group except
  `openregistry-admin` gets `UPDATE_TASK`, `UPDATE_INSTANCE`, `READ_INSTANCE`,
  `READ_TASK` or `READ_HISTORY` on `PROCESS_DEFINITION:*` unless the role
  really needs to see or change every case. Engine grants only ever add
  access; there is no implicit "own tasks only" filter on top of a wildcard.
- Applicants reach their own case through per-instance grants created for the
  initiator when the process starts (`InitiatorAuthorizationListener`), and
  their own tasks through the engine's default task authorizations for the
  assignee and candidates.
- Civil servants may read every case (it is their job), but may only work
  tasks routed to a group they belong to.
- The one exception is an assisted case (one a civil servant started for a
  person at the desk, `POST /api/backoffice/cases`). Its owner is
  `onBehalfOf`, not the account that started it: `initiator`, the
  per-instance grants and the applicant tasks follow the owner, who is an
  account or, before the person has one, `person:<registry id>`. Its applicant
  tasks get the candidate group `civil-servant` (`AssistedTaskListener`), so a
  civil servant can fill and complete them for the owner, and an assignment
  listener refuses any assignee but `initiator`, because that group's default
  task permission would otherwise let a civil servant take the task. Over
  REST that refusal is a 500, because the engine wraps listener errors
  (`CaseOwnerTest`).
- Service accounts get the least privilege their caller needs; `openregistry-admin`
  membership is for humans running the engine, not for integrations. The
  backend's `openregistry-business` account is the only member of
  `/openregistry-business`. Its grants (`AuthorizationBootstrap`) cover what the
  backend does: read definitions, deployments, cases and incidents, start
  assisted cases, delete drafts, set consent, payment and owner state, assign
  tasks, grant a user READ on one case. Some of those permissions are wider in
  the engine than that use (`UPDATE_INSTANCE`, `AUTHORIZATION CREATE`), so
  `BusinessAccountFilter` allows the group only the calls `EngineClient` makes,
  each only the way the backend makes it: a message carries only the payment
  facts, `sendBackReason` or the co-signing state the case's
  `ConsentPartiesListener` names, and a co-signer's decision travels in the
  message that ends their wait, so it is stored with it or not at all; the one
  variable set on its own is `initiator`; an assisted start sets only the case owner
  variables; `initiator` and a task's assignee are moved only away from a
  `person:` owner; a task is claimed for a reviewer only while it is
  unassigned and only for a member of one of its candidate groups listed in
  `app.business-account.reviewer-groups` (automatic assignment; the engine's
  claim refuses a task someone took meanwhile); and a grant gives one named
  user (never `*`) READ on one running case or case history. A member of the group whose token
  was not issued to the `openregistry-business` client is refused every call
  (`BusinessAccountFilterTest`).
- `AuthorizationBootstrap` is the only place grants are created at startup.
  Every grant there has a test that a user outside the intended scope gets
  403 or an empty result.

## 2. Process variables are untrusted input

- A client (SPA, mobile app, MCP agent) may write only the variables its form
  declares. The allowlist per form ref and per start is generated from the
  spec into `cib7/src/main/resources/processes/<service>/variable-policy.json`
  and enforced by `VariableWritePolicyFilter` on every `/engine-rest` endpoint
  that writes variables: task `complete`, `submit-form` and `resolve`, and
  process `start` and `submit-form` are checked against the allowlist (start
  instructions and the `skip*` flags are refused); `POST
  /task/{id}/localVariables` (the MCP draft) is checked against the task's
  form allowlist. Every other endpoint that writes variables
  (`/process-instance/{id}/variables`, `/task/{id}/variables`,
  `/execution/{id}/localVariables`, `/message`, `/signal`, `/condition`,
  modification, migration, restart, external tasks, ad-hoc subprocess
  activities, CMMN) is closed to everyone outside `openregistry-admin`, except
  the backend's account within the limits of §1;
  `VariableWriteEndpointsTest` finds any the filter misses. A definition
  without a policy file accepts no client variables at all.
- The values are checked too. The service builder generates a JSON Schema
  per form and for the start variables from the spec's Fields table
  (`cib7/src/main/resources/processes/<service>/schemas/<form-id>.json`,
  shared rules such as email and personal code in
  `cib7/src/main/resources/schemas/core-v1.json`). The same filter checks
  completions and starts against it after the name check and answers 400
  with the failed rules, so "age 1 to 130" no longer holds only in the
  browser. A completion or start that writes nothing is checked too, as an
  empty set of values, so a form's required fields cannot be skipped by
  sending `{}` (`VariableWritePolicyFilterTest`). Drafts are not
  value-checked; a form without a schema keeps the name check only.
- System-owned variables (DMN outputs, connector results, payment and consent
  state, anything a gateway depends on that no human decides) are never in an
  allowlist. They are set by the engine, a DMN, a connector response or the
  backend's service account. The names the engine itself writes for every service
  (the co-signing round and party, `paymentReceived`, `paymentReference`,
  `paidAmount`, `certificateDocumentId`, `caseLanguage`, which the engine sets at start from the
  start request's `Accept-Language` and `openregistry.languages`, and the
  assisted-start variables `onBehalfOf`, `assistedBy`, `applicantCode` and
  `personSnapshot`, which only the backend's service account sets) are in `VariablePolicyRegistry.NEVER_WRITABLE` with the
  reserved beans and `initiator`: the engine refuses to start with a policy
  that lists one. A service's own system state (DMN and connector results, the
  co-signing variables its consent descriptors name) is checked by
  `VariablePolicyFilesTest`, one of the engine's checks of the service files. A human decision (`decision`, `medicalResult`,
  ...) is writable only from the reviewer form that owns it, never from an
  applicant form or a start.
- Identity fields (`firstName`, `applicantName`, `applicantEmail`, ...) may be
  in an applicant form's allowlist of a service without a case record, because
  the SPA resubmits the prefilled value; `IdentityValidationListener` rejects any
  value that differs from the validated token, so the allowlist entry cannot
  change them. Both shipped services have a case record and so no identity
  variables: the engine writes the owner's name
  and email into the record at start (the `caseOwner` bean, from Keycloak or the
  assisted case's `personSnapshot`), and the backend's form gateway refuses a
  submit whose identity value differs from the record (400
  `identity_mismatch`, `FormsControllerTest`). Identity values are never
  written by a submit.
- A service with a case record keeps its application out of the engine. Its
  forms are submitted through the backend's `/api/forms/**` (§5): the record
  fields are checked against the form's full schema and written to the domain
  registry with the backend's own token, and the task is completed with the
  caller's Bearer and only the form's engine fields, which the policy and the
  engine-scope schema (`schemas/<form-id>.engine.json`, `"x-scope": "engine"`)
  check again. The engine routes only on facts it reads from the submitted
  record (`facts_<entity>`, asynchronous, after the completion), so a client
  that completes the task directly at `/engine-rest` with a routing value is
  refused by the policy (403), and with `{}` the decision sees the record's
  value. A PDF never enters the engine: the document service creates and keeps
  it, and the case holds its id. The certificate's token is a transient variable
  (`pdf.transientName`), read by the create task in the same transaction and
  written to no table (`CertificateRetryTest`).
- Who completed a task (a registrar's name on a review) is a `completedBy`
  variable of the policy: `CompletedByListener` sets it on
  completion from the signed-in user (`fullName`, `email` or `userId`), after
  the submitted variables, so even the admin's value is replaced. It is in no
  allowlist: `VariablePolicyRegistry` refuses a policy that lists it as
  writable anywhere, so a client that sends it gets 403
  (`VariableWritePolicyFilterTest`, `IdentityFieldRegistryTest`).
- A case number (policy `caseNumber`) is minted by the
  engine at start (`CaseNumberListener`, counter table
  `case_number_counter`) and set as the business key and the variable
  `caseNumber`. `caseNumber` is reserved (`NEVER_WRITABLE`), and a start
  that carries a `businessKey` (any spelling) for such a process is refused
  with 403 for everyone outside the administrator group; an administrator's
  key is replaced by the minted one (`VariableWritePolicyFilterTest`,
  `CaseNumberPolicyTest`).
- Configuration beans used in expressions and templates (`patchbayBaseUrl`,
  `backendBaseUrl`, `documentsBaseUrl`, `frontendBaseUrl`, `pdf`, ...) are registered as reserved
  names that resolve before process variables (`ReservedBeansPlugin`,
  `ReservedBeansPluginTest`). A variable with the same name can never shadow
  them, so a client cannot redirect a connector. They are also the only
  beans that resolve at all (`BeanExposureTest`).

## 3. Capability links

A capability link is a URL that grants an action without a login (co-owner
confirmation, founder signature, payment, reading an invoice).

- Generated on the server, never in the browser. Either at least 128 bits from
  `SecureRandom`, or an HMAC-SHA256 signature over the case id, the party, a
  round counter and an expiry, keyed with a secret only the server holds.
- Bound to one case, one party, one round and an expiry. A resubmission bumps
  the round, which invalidates every earlier link.
- Never stored in raw form anywhere another party can read it: not in a
  process variable, not in a response to anyone except the party it was
  issued to. Status endpoints return other parties' state, never their tokens
  or email addresses.
- Compared in constant time. Unknown, expired and wrong-round tokens all get
  the same 404.

How it is built: the engine's `links` bean (`CapabilityLinks`) signs
`processInstanceId|partyId|purpose|round|expiresAt` with HMAC-SHA256 under
`LINK_SIGNING_SECRET` while rendering the email, and nothing stores the
result. Party ids, the confirmations map and `consentRound` are written by
`ConsentPartiesListener` on the applicant's submit task, which ignores any
token, party id or approval the client sent; the round is the submission
time in milliseconds, so it changes on every resubmission without reading a
value the client could have written. The backend's `CapabilityLinkVerifier`
checks signature, expiry, purpose, process and current round, and the token
alone names the case and party an action applies to. Payment links carry
round 0: they are bound to the case's applicant and expire after 30 days,
and work only while the case waits for the payment: before that, and once it is
paid or over, there is nothing to pay (`PaymentFlowTest`).

An invoice link (`/invoice/<token>`) has the purpose `invoice`, round 0 and 30
days (`LINK_INVOICE_TTL`). It only reads: the service's name, the file's name
and date, and on a second call a download address that works for a minute, so a
mail scanner that opens the link downloads nothing. It keeps working after the
fee is paid and the case has ended, because people need the invoice for their
accounts. It opens only the case's document of the category the service's
payment file names as `invoice`, never one a caller names, and neither a payment nor a
consent token opens it (`InvoiceLinkTest`). `links.consent()` refuses the
purposes `payment` and `invoice` (`CapabilityLinksTest`).

**Exception: the link in a certificate's QR code** (`/verify/<token>`) has no
expiry, no round and no party. It is printed on paper that must stay checkable
for as long as the certificate exists, whoever holds it, so an expiry would end
genuine certificates and a signature would end with a changed
`LINK_SIGNING_SECRET`. What bounds it instead: it grants reading only, of what
the paper itself shows plus a later withdrawal, and names no person; it is 128
random bits made by the domain registry (`issue_certificate`), which answers
them only to the engine; and it is looked up by its SHA-256, so comparing it
leaks nothing through timing. A service maps it through `pdf.transientName`, so
it reaches the document and is never stored in the engine's database. The
register keeps it readable, because a
retried certificate step must print the same link. The access logs of nginx and
Traefik hold the path, and so the token, like that of every capability link.
That is accepted here although the link does not expire, because it opens only
what the public page shows. The backend's own logs never hold it.

The SPA gets a payment link for the signed-in applicant's own case from
`GET /api/cases/{id}/payment-link`, which mints one only for the user who
started the case, and only while the fee is due.

## 4. External facts need proof

A fact that originates outside the system (a payment, a bank transfer, a
signature by a third party) is accepted only from the system that is the
authority for it, with proof: a callback signed with HMAC over the reference,
the amount and the outcome, verified in constant time against the amount the
server computed. A browser call saying "it happened" is never proof. The demo
uses `MockPaymentProvider` as that authority.

The same holds for documents: an issued document is a fact only the engine
can state. Every document category says who may create it
(`documents.json`, `DocumentCategories` in the document service): an upload
is staged and filed only under a `by: applicant` category, and a
`by: system` one is filled only by a PDF the service makes itself. Otherwise a
signed-in applicant could file their own PDF as their case's
`generated-certificate`, which the mobile wallet and the approval signal show as
issued (`UploadsTest`).

How it is built: `POST /api/public/payments/{token}/checkout` only creates a
`PaymentSession` (random session id, amount from `FeeSchedule`, which
computes it from the service's `backend/src/main/resources/payment/` rule; a tiered fee may only
depend on a variable the engine sets, checked by `PackConformanceTest`; status
`PENDING`) and returns the provider's page. The provider reports the outcome
to `POST /api/public/payments/callback` with `X-Provider-Signature`, the hex
HMAC-SHA256 of the raw body (session, reference, amount, currency, status)
under `PAYMENT_PROVIDER_SECRET`. A bad signature is 401; a reference,
amount or currency that differs from the session is 400; a repeated PAID
callback is a no-op. Only a valid PAID callback for a pending session
correlates `PaymentReceived`. Both calls lock the case (`CaseLock`), so parallel
checkouts share one session; they answer 503 `case_busy` when too many cases
are locked, and the callback can be sent again. In production only the `mockprovider` package
is replaced by a real provider's client.

## 5. Backend endpoint classes

Every `/api/**` path belongs to exactly one class, chosen by its prefix:

| Prefix | Who calls it | Authentication |
|---|---|---|
| `/api/public/**` | a citizen following a capability link (co-signing, payment, invoice), anyone checking a certificate, or anonymous read-only reference data (the service list, the citizen API's OpenAPI description and Swagger UI under `/api/public/docs`, [`api.md`](api.md)) | the capability token (rule 3); read-only reference data only if it holds no personal data |
| `/api/internal/**` | the engine, directly | `X-Internal-Token`, which the engine attaches only to its calls to the backend's `/api/internal/`; never routed by the ingress |
| everything else | the SPA, the mobile app, MCP | Keycloak JWT with the `openregistry-rest-api` audience |

The form gateway `/api/forms/**` is in the JWT class. It forwards the caller's
own Bearer to `/engine-rest`, so the engine's grants (§1) decide what the
caller sees, and adds checks of its own: drafting and submitting a task
needs its assignee or one of its candidates, assigned or not (the set the
engine lets complete it), so a civil servant who may read an applicant's task
gets 404 on its draft and submit paths unless it is an assisted case's task,
which has the `civil-servant` candidate group; the
case id it writes is the process instance of the task it checked, never a
value the client sends; reading a case's values needs `canAccessCase` (rule
6). A completion whose answer was lost is recognised from the backend's own
case history (the step whose id is the task id, completed by the caller, and
for a record-backed form the record's `operationId` equal to the task id) and
answered `already_submitted` without a second write; anything else about a
task that is gone is 404. The record is written before the engine step, so a
failed completion leaves a submitted record and an open task, and the retry
completes it (`FormsControllerTest`). Submitting an unassigned task first
claims it for the caller with the caller's Bearer, so the history names who
acted; a refused claim does not stop the submit, the completion decides.

The engine has no public route (rule 8), so the backend serves what the SPA
and MCP read from it, in the JWT class and with the caller's own Bearer: the
caller's open tasks (`GET /api/tasks`, optionally of one case, or with
`workable=true` only those the caller may work on), one task
(`GET /api/tasks/{id}`), a task's deployed form (`GET /api/tasks/{id}/form`)
and a service's flow (`GET /api/services/{key}/model`). The engine's grants
decide what each answers; a task or service the engine refuses (403) or does
not know (404) is 404 `not_found` either way, and an engine outage is 502
`engine_failed`. The flow model is parsed from the BPMN in the backend with
DTDs refused, and carries only steps (id, name, type, enclosing subprocess,
default target) and flows, never expressions, connectors or candidate
groups (`TasksControllerTest`, `ServiceModelControllerTest`,
`ServiceModelTest`).

Inside the JWT class, `/api/statistics/**` additionally requires the
`statistics-viewer` realm role, `/api/review/**` the `civil-servant` or
`openregistry-admin` one, `/api/backoffice/**` the `civil-servant` one and
`/api/admin/**` the `openregistry-admin` one (403 otherwise), all read from `realm_access.roles` by
`RealmRoleAuthorities`. Other JWT endpoints decide access per object (rule 6)
rather than by role. The JWT chain matches `/api/documents/**`,
`/api/cases/**`, `/api/notifications/**`, `/api/review/**`, `/api/statistics/**`,
`/api/backoffice/**` and `/api/admin/**`, among others; the case paths read the backend's case history:

| Path | Who gets what |
|---|---|
| `GET /api/cases`, `GET /api/cases/count` | the cases the caller started, with the username from the token in the query; a reviewer too gets only their own |
| `GET /api/cases/{id}/history` | the record, its steps and data, to its starter and to reviewers; anyone else and an unknown or deleted case get the same 404 |
| `GET /api/cases/search` | keyword search over the caller's own cases, or every case for a reviewer; the scope is part of the query |
| `GET /api/cases/drafts`, `DELETE /api/cases/{id}` | the caller's own drafts; delete only by the starter (rule 6) |
| `GET /api/cases/{id}/last-form`, `GET /api/cases/{id}/payment-link` | as before, after `CaseAccessService` |
| `GET /api/review/cases` | every case, for the reviewer roles only |
| `GET /api/admin/assignment`, `PUT /api/admin/assignment/services/{key}`, `PUT /api/admin/assignment/reviewers/{username}` | automatic reviewer assignment, for `openregistry-admin` only: the per-service switch, each reviewer's availability and maximum, the latest decisions with their reasons; an unknown service is 404, a value out of range 400 (`AssignmentAdminControllerTest`) |

The notification paths answer only for the cases the caller applied for, whatever
roles they hold; the username comes from the token and is part of every query, and
a token that names no user is 403 (`NotificationsControllerTest`,
`ChangeStreamHttpTest`):

| Path | What it does |
|---|---|
| `GET /api/notifications` | what happened on the caller's cases in the last 90 days: kind, case, service, time, read. No ready-made text, nothing from the application, and for a withdrawn certificate neither the reason nor the civil servant. Another person's case as filter is an empty list |
| `POST /api/notifications/read` | marks the caller's own among 1 to 200 ids (400 `bad_request` otherwise); an unknown and a foreign id are ignored alike |
| `GET /api/notifications/stream` | an event stream that carries only the id of a case of the caller's that changed. The token is checked when it opens and travels only in the header, never in the address. The stream may outlive the token but ends after 30 minutes, so an ended session can learn at most that a case its person knows has changed. At most 10 streams a person and 300 in all (503 `too_many_streams`) |

The back-office person paths call the person registry through Patchbay
(`PersonDirectory`, rule 9) for `civil-servant` only (`BackofficePersonsControllerTest`):

| Path | What it does |
|---|---|
| `POST /api/backoffice/persons/search` | the person with the body's personal code, or 404 `person_not_found`; the code travels in the body so it stays out of access logs, and a malformed one is refused (400 `invalid_personal_code`) before the registry is asked |
| `POST /api/backoffice/persons` | creates a person (201), 409 `person_exists` for a known code |
| `PUT /api/backoffice/persons/{id}` | corrects the names and replaces the whole contact list, so a body without `contacts` is refused (400 `invalid_contacts`) |

The back office's incidents page reads and retries engine incidents through
`/api/backoffice/incidents` with the caller's own Bearer, so the engine's
grants decide what a civil servant sees (`IncidentsControllerTest`).
`GET` lists the open incidents without their job ids; `POST
/api/backoffice/incidents/{id}/retry` looks the incident up as the caller and
gives its failed job one more attempt, so a caller never names a job: an
incident they cannot see is 404 `not_found`, one that is no failed job 409
`not_retryable`.

A certificate is checked by anyone and withdrawn by a civil servant
(`CertificateVerificationControllerTest`, `BackofficeCertificateControllerTest`):

| Path | What it does |
|---|---|
| `GET /api/public/certificates/{token}` | the public fields of the certificate with this token: status, service, number, subject, issue date, withdrawal date and rosette seed, never the reason of a withdrawal or who made it; one 404 `not_found` for a malformed and an unknown token (a path with `;` or an encoded `/` or `%` is refused with 400 before any controller, for every path alike); 503 `registry_unavailable` in an outage, which says nothing about validity; `Cache-Control: no-store` |
| `GET /api/backoffice/cases/{id}/certificate` | the case's register entry, without its token; 404 `not_found` when it has none |
| `POST /api/backoffice/cases/{id}/certificate/withdrawal` | withdraws it for good, with the body's `reason` (1 to 500 characters, 400 `invalid_reason`) and the caller's `preferred_username`, never a body field; 403 `own_case` for the person who applied for the case (rule 14); 409 `already_withdrawn`. The case is locked while the register is asked, so 503 `case_busy` when too many are; the applicant's notification is stored only if the register accepts |

The acting user the person registry records is always the caller's
`preferred_username`, never a body field. Only a refusal whose status and
`message` match one of the registry's published codes is passed on; any other
answer (Patchbay's own 404 for a missing integration, a wrong key, a timeout)
is 503 `person_registry_unavailable`, and neither the answer nor the log
carries the remote body. With `PERSONS_WRITES=false` a create or an edit
answers 501 `not_supported` without calling Patchbay.

`POST /api/backoffice/cases` starts a service for a person
(`BackofficeCasesControllerTest`). The body names only `serviceKey` and
`personalCode`; the person is read again from the registry, so no name,
contact or owner from the browser reaches the case, and a person without a
primary email and a primary phone is refused (400 `missing_contacts`, naming
what is missing). The case starts as the `openregistry-business` service
account with `onBehalfOf` (the account linked to the code, else
`person:<id>`), `assistedBy` (the caller's username), `applicantCode` and
`personSnapshot` (the person as read). An unknown or suspended service is 400
`unknown_service`.

A person's assisted cases move to their account on the first request whose
token carries their `personal_code` claim (`AccountLinkFilter`, after Spring
Security). `account_link` records the code with that account; the first
account wins, and a second account with the same code links nothing and logs
an error without the code. The move sets `initiator`, grants the account read
access to the instance and its history, reassigns the open applicant tasks and
sets the case history's owner, once, under a claim in `account_link`, so
parallel requests do not repeat it; a failed run is retried by a request a
minute later. A case the case history records only after the move (its start
was still in the engine's outbox) reopens the link in the same transaction and
is moved right after it, or by the account's next request when that fails
(`AccountLinkingTest`). The claim is trusted because only an administrator, or
in a real deployment an eID provider, sets it (Demo exemptions).

A link is never corrected by itself: it outlives the account attribute. When an
administrator moves a personal code to another account, or deletes an account
that held one, they remove the link in the backend's database as well, and the
next sign-in with the code links again:

```sql
delete from account_link where personal_code = '<code>';
```

Cases already moved stay with the old account; moving them is a manual change
in the engine (`initiator`, grants, task assignee) and in `case_history`.

The engine is the only caller of `/api/internal/**`. Its
`OutboundCredentialsInterceptor` adds `X-Internal-Token` (`INTERNAL_TASK_TOKEN`)
only when a connector's target, parsed and normalised, has the origin of
`backendBaseUrl` and a path under `/api/internal/`, and removes it from every
other request, a header the BPMN set included
(`OutboundCredentialsInterceptorTest`). The backend compares it in constant time
and answers 401 to a missing, empty or wrong token
(`InternalTokenAuthenticationFilterTest`). Patchbay never holds the token
(rule 9); the token stops any container on the networks the backend shares
(`edge`, `app`, and `persons-integration` with Patchbay).

The internal paths, all under `SecurityConfig`'s internal chain:

| Path | What the engine sends |
|---|---|
| `/api/internal/payments/quote/{id}` | the fee quote of a case |
| `/api/internal/case-history/events` | one case's batch of case events for the case history |

The case event ingest takes only what the engine let through its filter: the
case's start and end, its human steps, and the variables its service's
`variable-policy.json` lets a form write plus a fixed list of system facts
(`decision`, `sendBackReason`, `caseNumber`, `paymentReceived`, `caseLanguage`,
`certificateDocumentId`, which makes the "certificate is ready" notification,
and an assisted start's `onBehalfOf`, `assistedBy`, `applicantCode` and
`personSnapshot`, from which it takes the case owner, the operator and the
personal code);
no token, capability link or consent variable. Every refusal or failure is an error
status (400 malformed, 409 sequence gap, 5xx storage), so the engine keeps the
events and sends them again; a 200 means stored. A missing or wrong token
answers 401 and stores nothing (`CaseHistoryIngestControllerTest`). The
ingress does not route it: `frontend/nginx.conf` and `mobile/nginx.conf`
answer `location ^~ /api/internal` with 404, the `backend-api` router in
`docker-compose.dev.yml` and in `deploy/traefik/dynamic/routes.yml.example` excludes
`PathPrefix(/api/internal)`, and the catch-all router sends it to the frontend
nginx, which answers 404 (checked for this path in December 2026).

`SecurityConfig` ends with a deny-all chain, so a new path outside these
prefixes is rejected rather than silently open. Every refusal of a public or
JWT path, the deny-all chain's included, answers the `{code, message}`
envelope, and a 500 never carries the exception text (`ApiErrorEnvelopeTest`). An endpoint that writes data
or returns personal data is never public unless it verifies a capability.

The backend serves no registry: `/api/public/registry/**` and
`/api/internal/registry/**` answer 404 (`ApiEndpointClassesTest.theBackendServesNoRegistry`).

### The domain registry

The registries a service declares (`data/<entity>.md`) live in the domain
registry (`domain-registry/`), PostgREST over `openregistry_registry`, outside
`/api/`. Its classes are roles, not prefixes:

| Role | Who | What it may run |
|---|---|---|
| `registry_anon` | anyone, through the ingress's `GET /registry/<entity>` | `api.list_<entity>()` of a registry whose spec marks the list `public` (rule 5: harmless reference data only) |
| `registry_engine` | the engine, with `REGISTRY_TOKEN` | a registry's list, lookup, upsert and increment; a case record's `get_`, `facts_` and `update_` (owner and engine fields only); `issue_certificate` |
| `registry_backend` | the backend, with `REGISTRY_BACKEND_TOKEN` | a case record's `get_`, `save_draft_`, `submit_` and `delete_draft_`; `verify_certificate`, `get_certificate` and `withdraw_certificate`: never `facts_`, `update_`, `issue_certificate` or a registry's functions |

A case record (`data/<entity>.md` of kind case record) is keyed by the
process instance id. The backend writes the form fields, the engine the owner
and engine fields, and neither role can run the other's writes
(`registry_test.sql`). `facts_` answers only for a submitted record and only
the derived facts the spec lists (party ids, not names; `applicantAdult`, not
the age), so no personal data reaches an engine variable. `submit_` stores an
`operationId` (the task id) and the submit's metadata; `facts_` stamps the
`operationId` it read, and `submit_` then refuses that id (409 `consumed`), so
a late submit of the same task cannot replace the application the engine
routed on; `delete_draft_` refuses a submitted record (409).

The certificate register (`data.certificates`) is split the same way: only the
engine can issue, only the backend can check and withdraw, and the anonymous
role can do none of it, so the ingress's `/registry/` route does not reach it.
Issuing again for a case answers the first entry unchanged, and a withdrawal is
one conditional `UPDATE`, so of two parallel ones the second is refused (409)
and the first one's reason and username stay (`registry_test.sql`,
`run-tests.sh`).

Only a list may be public; a public lookup or a public write is a spec gap
the generator refuses (`DomainRegistrySpecsTest`). Every generated function is
SECURITY DEFINER with an empty `search_path`, has its PUBLIC execute revoked,
and is granted by name; the tables and helpers in the `data` schema are
reachable by no API role. PostgREST serves only the `api` schema, with no
OpenAPI document. A write checks its body in SQL: only declared fields, each
of its type, strings within their length, the key from the parameter
(`invalid_row`, `invalid_key`, 400); an increment is one `UPDATE ... SET f = f
+ by` and returns the new value, so parallel callers get distinct values; a
lookup that finds nothing raises `not_found` (404). All of it is checked
against a live PostgREST by `domain-registry/test/run-tests.sh`: anonymous
lookups, writes, internal lists, the `data` schema and the root document are
refused, a forged or owner-role token too.

The engine's `OutboundCredentialsInterceptor` adds `Authorization: Bearer
<REGISTRY_TOKEN>` only when the target has the origin of `registryBaseUrl` and
a path under `/rpc/`, and removes `Authorization` from every other request, a
header the BPMN set included (`OutboundCredentialsInterceptorTest`,
`OutboundRedirectTest`). The token names `registry_engine` and is signed with
`REGISTRY_JWT_SECRET`; `DefaultSecretsGuard` refuses the committed dev token.
The backend's `RegistryClient` adds its own token (`registry_backend`) the
same way: only to the configured origin's `/rpc/<function>`, never with a
query or user info, and it follows no redirect (`RegistryClientTest`); the
engine's `records` bean reads through the http-connector, so the engine's
rule applies to it (`CaseRecordsTest`).

### The document service

`document-service/` has no public route and no users. Its callers are the
engine and the backend, each with its own secret (`DOCUMENTS_ENGINE_TOKEN`,
`DOCUMENTS_BACKEND_TOKEN`) as `Authorization: Bearer`. The secret decides who
is calling, so a caller named in the body is refused with every other unknown
field, and the service does not start when a secret is empty or both are
equal. The engine may file a staged upload and create a PDF; everything else under `/v1`
is the backend's, and any other path but health is refused
(`CallerAccessTest`, `CallerTokensTest`). It enforces the categories of rule 4
itself: an upload takes only `by: applicant` ones (`UploadsTest`), and a
`by: system` one is filled only by a PDF made from a template of that category
(`DocumentTemplatesTest`).

The engine's `OutboundCredentialsInterceptor` adds the engine's secret only
when the target has the origin of `documentsBaseUrl` and a path under `/v1/`,
and removes a header the BPMN set (`OutboundCredentialsInterceptorTest`,
`OutboundRedirectTest`). A process may call only `/v1/documents` and
`/v1/uploads/file` (`PackIntegrationTest`). A refused call fails its job and
becomes an incident (`CertificateRetryTest`). The engine and the document
service share the network `documents-engine` and nothing else is on it.

A PDF comes only from an approved template (`POST /v1/documents`). The
template's descriptor names its callers and owner types, so the backend cannot
make a certificate. The data is checked against a schema that refuses unknown
fields, HTML included; a refusal names the field and not the value. The
service, not the caller, sets the brand, the portal's address, the QR code and
the rosette. The data and a certificate's token are neither stored nor logged,
and the renderer gets the token only as a finished QR code (`GenerationTest`).

## 6. Object references need an ownership check

Every id or key a caller passes (process instance, document id, S3 key, case
reference) is checked against the caller before use: case access through
`CaseAccessService` (the case history record's starter or a reviewer role; a
deleted draft for nobody; only for an id without a record yet, the running
instance's `initiator` variable, never engine history), storage keys by
prefix (`pending/<user>/`). Unknown and forbidden look the same (404).

A staged upload named in a form belongs to the person who submits it: the
form gateway refuses a draft, a submit or a start whose values name another
user's key, also inside a list (`FormsControllerTest`, `PendingKeysTest`).

The document service does not know who may see a document: the backend checks
the caller before it asks for a record or a link. What the service does check
is that a staged key has exactly the shape `pending/<user>/<uuid>/<file>`,
without `..` or empty segments, and it takes the uploader's name from that key.
An owner id must be usable as one segment of a storage key, and a person is
named only by the person registry's UUID. Storage keys never leave the service
(`StorageKeysTest`, `UploadsTest`, `DocumentsTest`).

Deleting a draft case is the one place an applicant removes engine state.
Applicants hold no DELETE grant, so `DELETE /api/cases/{id}`
(`DraftCaseController`) does it with the service account, and only for the
user who started the case (so reviewers cannot), only while its case history
record is running and none of its user steps is completed (409 otherwise). The
check and the delete run under a lock on the record, which the event ingest
takes too, and the record becomes a tombstone in the same transaction as the
engine delete, so a late event cannot bring the case back. A case the backend
holds no record of yet answers 404: it cannot be proven a draft. Once the
first form is submitted the case is on record and stays.

Applicants cannot read engine deployments, so the form of a case's last
completed user step comes from `GET /api/cases/{id}/last-form`
(`LastFormController`): the step's form ref and the case's process definition
come from the case history record, and the service account reads the form from
that version's deployment only after `canAccessCase` allowed the caller
(starter or reviewer role); everyone else and unknown ids get 404. An open
task's form comes from `GET /api/tasks/{id}/form`, which asks the engine's
deployed-form endpoint with the caller's own Bearer, so the engine checks the
caller's grant on the task.

## 7. Encoding at every boundary

- FreeMarker JSON payloads: every user-supplied value through `?json_string`.
- FreeMarker HTML (PDF and email bodies): every user-supplied value through
  `?html`.
- Connector URLs: a user-supplied value goes into a URL path segment only
  validated (VIN, civil id) and encoded. A connector URL carries no query
  (`PackIntegrationTest`).
- React: no `dangerouslySetInnerHTML` with user data.
- Storage: a file name is reduced to `[A-Za-z0-9._-]` in the key and in the
  download's `Content-Disposition` (`StorageKeysTest`, `S3FileStoreTest`).

## 8. Ingress

- Every response carries `Strict-Transport-Security` (when served over TLS),
  `Content-Security-Policy`, `X-Content-Type-Options: nosniff`,
  `X-Frame-Options: DENY`, and `Referrer-Policy: no-referrer` (capability
  tokens live in URL paths). Keycloak and the Mailpit inbox get `SAMEORIGIN`
  instead: both frame their own pages, and Keycloak's admin console fails
  under `DENY`. The Swagger UI under `/api/public/docs` gets its own CSP
  (`headers-docs.conf`): scripts from the page's origin only, inline style
  attributes, and `connect-src` to Keycloak for the PKCE token exchange.
- `/api/public/**`, `/registry/` and the Keycloak login endpoints are rate limited.
  `/api/public/**` and `/registry/` (10 r/s, burst 20 per IP, one shared
  zone in nginx) and `/mcp` (5 r/s) are limited in nginx and in Traefik. Keycloak is not routed by this stack's ingress
  by default (it is published on its own port), so its login limit exists
  only as the commented `keycloak-login` router in `routes.yml.example`;
  until a deployment routes Keycloak through Traefik, the realm's
  brute-force detection is the only throttle there.
- The ingress routes only the paths the SPA needs. `/api/internal/**` returns
  404 at the edge. Of the domain registry it routes only `GET
  /registry/<entity>`, rewritten to `/rpc/list_<entity>` with the caller's
  `Authorization` and cookies removed, so a request from outside always runs
  as `registry_anon`; any other method is refused and any other `/registry/`
  path 404. nginx also drops the query; Traefik keeps it, which reaches only
  the same public list (PostgREST filters, or a 404 for unknown arguments).
- The engine has no route at any ingress. The citizen, mobile and
  back-office nginx answer `/engine-rest` and `/camunda` with 404, Traefik has
  no router for them (its frontend catch-all answers 404), and the engine is
  on no network an ingress shares. Only the backend calls it, on `app`
  (`EngineNetworkTest`, `e2e/tests/engine-not-public.spec.ts`, the smoke checks in
  `deploy/deploy.sh`).
- The citizen portal's ingresses (frontend and mobile nginx, Traefik) do not
  route the staff APIs (`/api/backoffice`, `/api/review`, `/api/admin`,
  `/api/statistics`) and remove `X-Backoffice-Ingress` from every request;
  only the back-office ingress serves them (rule 14).
- Where these headers are set: the frontend and mobile nginx for everything
  they answer (`frontend/nginx.conf`, `frontend/docker/snippets/`), Traefik's
  `security-headers` / `api-headers` middlewares on every TLS router (HSTS is
  only sent there). nginx adds a CSP to a proxied app only where it sent
  none (the mobile app sends its own).

## 9. Internal network

- Containers that have no reason to talk share no network. The engine
  reaches external systems only through Patchbay (network `integration`,
  engine and Patchbay only), the backend directly over `app`, which
  they already shared, the domain registry over `registry` (engine and
  domain registry only, internal) and the document service over
  `documents-engine` (engine and document service only, internal). No ingress (frontend, mobile or
  back-office nginx, Traefik) shares a network with the engine. The frontend nginx and Traefik reach the
  domain registry over `registry-public` for the public lists; the backend
  reaches it over `registry-backend` (backend and domain registry only,
  internal), for its form gateway and the certificate register; Patchbay has no network to it. The backend calls Patchbay for the `person-*`
  integrations only, over `persons-integration` (backend and Patchbay only,
  internal); see the exception below. Patchbay reaches
  Mailpit (`mail`) and the person registry (`persons`). The map is in `docs/architecture.md` § Networks.
- Keycloak reaches Postgres only over `idp-db`, which it shares with nothing
  but `postgres`; it is not on `db`, where the engine and the backend reach
  their databases.
- The person registry's PostgREST reaches Postgres only over `persons-db`,
  which it shares with nothing but `postgres` and its migration one-shot, and
  is called only by Patchbay, over `persons`. It serves only the `api`
  schema's functions, has no anonymous role (a request without a token is a
  401) and logs in as a role that can do nothing but switch to `persons_api`,
  which may only execute those functions; the tables are not reachable
  through it. Every token names `persons_api` and is signed with
  `PERSON_REGISTRY_JWT_SECRET`: Patchbay's has no expiry
  (`PERSON_REGISTRY_TOKEN`, rotated by rotating the secret), an
  administrator's expires after an hour (`deploy/person-registry-token.sh`).
  Its port is published on `127.0.0.1` only, for an SSH tunnel.
- The domain registry's PostgREST reaches Postgres only over `registry-db`,
  and logs in as `registry_authenticator`, which can only switch to
  `registry_anon`, `registry_engine` or `registry_backend`. Unlike the person registry it has an
  anonymous role, limited to the public list functions (§5, The domain
  registry). Its port is published on `127.0.0.1:9911` only; an
  administrator's token expires after an hour (`deploy/domain-registry-token.sh`).
- Keycloak reaches Mailpit's SMTP only over `idp-mail` (Keycloak and Mailpit,
  internal), not over `mail`, so it shares no network with Patchbay. It meets
  `mailpit-auth` only on `ingress-idp`, which that proxy needs for its OIDC
  login. The rule that the engine calls out only through Patchbay
  does not cover Keycloak: it sends account mail over SMTP to the relay
  `KEYCLOAK_SMTP_HOST` names.
- Patchbay shares no network with Keycloak, Postgres, RustFS, the OpenTelemetry Collector or
  OpenObserve. Its
  console's Test button and an integration can call any host Patchbay
  reaches, so what it cannot reach is the bound. The
  Collector shares a network of its own with each service that logs (`logs-cib7`,
  `logs-backend`, `logs-documents`, `logs-mcp`) and is the only one that reaches
  OpenObserve (`LogStoreTest`).
- A trace holds only the span attributes that the Collector's allowlist names
  (`deploy/openobserve/collector.yaml`). A whole URL would put capability tokens
  (rule 3), case ids and query values into the log store.
- The backend's person calls are a deliberate exception to "the backend
  does not call Patchbay": a civil servant finds and corrects a person before
  any case exists, so the engine cannot make the call, and going through
  Patchbay lets a national registry replace the platform's without a backend
  change. What the old rule protected stays protected: Patchbay holds no
  `X-Internal-Token`, so it cannot call the backend's `/api/internal/` over
  `persons-integration`; `deploy.sh` still refuses a `patchbay-pack.env` URL
  whose host is a compose service or container, so no per-instance connection
  points at the backend or the engine; and the backend's `PersonDirectory`
  adds `X-API-Key` only to Patchbay's `/api/v1/integrations/person-<name>`
  with the configured origin, removes it from every other request and follows
  no redirect (`PersonDirectoryTest`).
- Patchbay requires `X-API-Key` on every integration call (`INBOUND_API_KEY`,
  compared in constant time by Patchbay). The backend sends the same key for
  its person calls. The engine adds it from
  `PATCHBAY_API_KEY` only to calls under Patchbay's `/api/v1/integrations/`
  and removes it everywhere else (`OutboundCredentialsInterceptor`,
  `OutboundCredentialsInterceptorTest`). Connector calls follow no redirect
  and fail on a 3xx, so neither credential follows one to another host
  (`OutboundRedirectTest`); they also fail on a 4xx or 5xx (a 404 passes only to a
  connector with `acceptNotFound`), so a refused call becomes a retry and
  then an incident rather than a silent success (`OutboundRefusalTest`). Caller headers never reach the
  external system. Patchbay's console and `/admin` take its own login
  (`PATCHBAY_ADMIN_USER`/`PATCHBAY_ADMIN_PASSWORD`); in phase 1 they are on
  `127.0.0.1` only (an SSH tunnel on a server).
- Patchbay holds each external system's address and credentials, from the
  environment, never from a package. The packages live in
  `patchbay/packages/`. `/config` is not persisted, so the packages in git
  are the only source of integrations.
- A service's BPMN calls only `${patchbayBaseUrl}/api/v1/integrations/<slug>`
  for a slug declared in `patchbay/packages/`, `${registryBaseUrl}/rpc/<function>`,
  `${documentsBaseUrl}/v1/documents` and `/v1/uploads/file`, and `${backendBaseUrl}`
  with the paths `docs/service-files.md` lists. A URL carries no query, fragment
  or escape, and never names a `person-*` integration, which are reserved
  for the backend (`PackIntegrationTest`).
- The document service calls only its database (`documents-db`), RustFS
  (`storage`) and the document renderer (`documents-render`), and never the engine or the backend. Only the backend reaches
  it, over `documents-backend`, and the engine, over `documents-engine`; the backend does not reach RustFS
  (`NetworkTest` in the document service).
- The document renderer has no auth, so only the document service shares its
  network, which has no route off the host. It runs read-only and without
  capabilities. Its answers and log can hold a piece of a name: only its error
  type is passed on, and its log goes to stdout and not to OpenObserve.

## 10. MCP and LLM agents

- The MCP sidecar validates the token's signature, issuer and audience before
  forwarding it to the backend's `/api`, the only API it calls. It shares no
  network with the engine (`EngineNetworkTest`).
- Every `/mcp` request needs a valid token, the handshake included
  (`mcp/src/auth/requireBearer.ts`). A request without one gets HTTP 401
  before any tool runs, so a new tool or method can never answer anonymously.
- Applicant-written text returned to an LLM is wrapped as untrusted data and
  never placed where it reads as instructions.
- MCP serves applicants only. A staff account's token is issued to another
  client than the back office's, so it acts as the applicant the account also
  is, or is refused when it is none (rule 14).
- Tools that complete a task tell the agent, in the tool description, to show
  the decision to the human and get explicit confirmation before calling.
  Engine authorization (rule 1), not the agent's judgement, decides what the
  call may do.

## 11. Containers and supply chain

- Every image we build runs as a non-root user.
- Base and third-party images are pinned to a version, never `latest`.
  Patchbay is one of them: `patchbay/Dockerfile` builds `openregistry-patchbay`
  FROM `krixerx/patchbay:0.1.0` and runs as Patchbay's own non-root user
  (uid 10001). Exception: our own images in `deploy/docker-compose.yml` default to
  `latest` (`TAG`) for a quick single-machine evaluation; the deploy
  workflow always pins the deployed commit's SHA. That is a demo exemption
  (see above) and goes away in a real deployment.
- No container mounts the Docker socket in the deploy bundle or the prod
  overlay (both run Traefik on the file provider). Only the profile-gated
  dev Traefik in `docker-compose.dev.yml` mounts it, read-only.
- CI scans dependencies and images, and images are published only after the
  quality workflow passes (`docker-publish.yml` calls `quality.yml` and
  requires its `ci-ok` job, then a Trivy image scan of every image before its
  tag is pushed; `security.yml` runs `npm audit` and a Trivy filesystem scan;
  Dependabot proposes updates). The quality workflow runs every check the
  changes since the last successfully published commit can affect, every
  check on a tag, a manual run and weekly, and every check when it cannot
  tell what changed (`docs/ci-cd.md`, "CI path filters"). CodeQL static analysis of our own
  code (`codeql.yml`) is available but runs only when started by hand.

## 12. Secrets

- No secret is committed. Every `.env` file is git-ignored.
- The realm export holds `${VAR}` placeholders only, the mail relay's login
  and password (`KEYCLOAK_SMTP_USER`, `KEYCLOAK_SMTP_PASSWORD`) included
  (`RealmFilesTest`). On the VM the relay password is a Gmail app password in
  the host's `.env`; revoking it in the Google account stops account mail and
  nothing else.
- The `openregistry_keycloak` database dumps (`pg-openregistry_keycloak-*.dump`) and a cut-over's
  `keycloak-devfile-*/` copy hold every account's password hash, and the
  `openregistry_persons` dumps every person's personal code and contacts. `deploy.sh`
  writes them readable by the deploying user only, and they stay on the host.
- `deploy/backup.sh` is the only thing that takes them off it, with the
  documents and `.env`, encrypted by restic with the password in `backup.env`.
  The container that uploads joins no network of the stack.
- Secrets are compared in constant time and never logged. In the document
  service the settings that hold one also print without it
  (`CallerTokensTest`).

## 13. Every security rule has a test

A fix for any rule above lands with a negative test: the wrong user, a forged
token, an unlisted variable or an internal path from outside gets refused.

The tests that hold the outbound boundary and the trust in the service files:

| Rule | Test | What it refuses |
|---|---|---|
| Service files, 2 | `BeanExposureTest` | a deployed BPMN or template naming a bean outside the reserved names |
| Service files | `PayloadTemplateHardeningTest` | a payload template using `?new` or `?api`; no request is sent |
| Service files, 9 | `PackIntegrationTest` | other connector destinations, an integration slug no package declares, credential headers in a connector, reflection-like expressions |
| Service files, 7 | `PackIntegrationTest` (plain path) | any query on a connector URL, a fragment, dot segments and their escaped forms (`%2e`, `%2f`, `%3f`) |
| 2 | `ReservedBeansPluginTest` | a process variable shadowing a reserved bean |
| 5, 9 | `OutboundCredentialsInterceptorTest` | `X-Internal-Token` or `X-API-Key` on any other destination, host-suffix and userinfo tricks, a header the BPMN set |
| 5, 9 | `OutboundCredentialsInterceptorTest` (query) | `X-Internal-Token` on a Patchbay integration URL with a query, and `X-API-Key` on a backend `/api/internal/` URL whose query names Patchbay's path |
| 5, 9 | `OutboundRedirectTest` | a 3xx from the backend or Patchbay pointing at another host; it is not followed, no credential leaves, the call fails |
| 9 | `OutboundRefusalTest` | a 4xx or 5xx from Patchbay on a mail-send, and any status but 404 on a lookup with `acceptNotFound`; the job fails and keeps the process at the task, and the error carries no query |
| 5 | `InternalTokenAuthenticationFilterTest` | a missing, empty, wrong or wrong-length `X-Internal-Token` |
| 5 | `CaseHistoryIngestControllerTest` | a case event batch without the token, with a wrong one or with a user JWT; nothing is stored |
| 5, 6 | `CaseHistoryControllerTest` | the case reads without a token, another applicant's case (same 404 as an unknown id), the reviewers' list for an applicant (403) |
| 6 | `CaseAccessServiceTest` | another user's case from the record or from the runtime fallback, a deleted draft, identity by `sub` instead of the username |
| 5 | `CallerAccessTest` (document service) | any call without a token, with an unknown one or outside a `Bearer` header; the engine on every call but filing an upload; a caller named in the body; an actuator endpoint other than health |
| 5, 12 | `CallerTokensTest` (document service) | starting with an empty secret or the same one for both callers; a secret in the settings' text |
| 4, 6 | `UploadsTest` (document service) | a system category for an upload; a key that is not a staged file's, `..` included; a username that is no single segment; a person named by a username or a personal code; a type or size outside the limits |
| 6 | `DocumentsTest` (document service) | the storage key in an answer; documents of an owner the search did not name |
| 6, 7 | `StorageKeysTest`, `S3FileStoreTest` (document service) | keys of any other shape; a file name that leaves its place or breaks the download header |
| 6 | `FormsControllerTest`, `PendingKeysTest` (backend) | a draft, submit or start naming another user's staged upload, also inside a list |
| 1, 3, 5, 7 | `GenerationTest` (document service) | a PDF from a template for a caller or owner type it is not for; unknown fields, HTML, the brand and the marks from a caller; a value, a token or the renderer's detail in an answer or the log |
| 9 | `NetworkTest` (document service) | any container but the backend, Postgres, RustFS and the OpenTelemetry Collector on a network of the document service; the backend on the storage network |
| 3, 9 | `LogStoreTest` (engine) | a container other than the Collector that reaches OpenObserve, or one that does not log and reaches the Collector; a trace that skips the allowlist; a URL, a browser or a client address on it |
| 9 | `NetworkTest` (document service) | any container but the document service on the renderer's network; that network with a route off the host |
| 6 | `DraftCaseControllerTest` | a draft delete by another applicant or a reviewer, of a submitted case, and a late event bringing a deleted draft back |
| 12 | `DefaultSecretsGuardTest` (engine, backend and document service) | starting with a `-change-me` default when real secrets are required |
| 14 | `BackofficeAccessFilterTest` (engine), `BackofficeAccessTest` (backend) | a staff role with a citizen-portal, MCP or client-less token, or without, with an empty or with a wrong ingress token, counts for nothing; a staff member's own review task cannot be completed from outside; an administrator who is no applicant is refused |
| 14 | `FormsControllerTest`, `ReviewerAssignmentTest` | a civil servant drafting or submitting the review of a case they applied for; automatic assignment of a case to its own applicant |
| 3 | `TransientTokenTest` | a token mapped through `pdf.transientName` in any table of the engine's database |
| 3, 5 | `CertificateVerificationControllerTest` | a malformed token told apart from an unknown one; a withdrawal's reason or civil servant in the public answer; an outage answered as "not in the register"; the token in the backend's logs |
| 5, 6, 14 | `BackofficeCertificateControllerTest` | reading or withdrawing a certificate without a token, as an applicant or administrator, or as a civil servant outside the back office; withdrawing the certificate of one's own case, twice, without a reason, or under another username |
| 5 | `domain-registry/test/run-tests.sh` | issuing with the backend's token, checking or withdrawing with the engine's, any of it without one; the second of two parallel withdrawals |
| 5, 6 | `NotificationsControllerTest` | reading or marking notifications without a token; another person's, listed, counted or marked; a foreign id told apart from an unknown one; a civil servant seeing any but their own, in the back office too; 0 or 201 ids |
| 5, 6 | `ChangeStreamHttpTest`, `ChangeStreamsTest`, `CaseChangeListenerTest` | the event stream without a valid token or a username; another person's case on it; a stream over the limits or past 30 minutes; an event for a change that was rolled back or for a deleted draft |
| 14 | `CaseSearchControllerWebTest` | a civil servant at the citizen portal finds only their own cases |
| 5, 6 | `TasksControllerTest`, `ServiceModelControllerTest` | the task and flow reads without a token, another person's task or form (404, as an unknown one), a malformed id or key, which never reaches the engine |
| 8 | `EngineNetworkTest` | a container on `edge`, MCP included, that shares a network with the engine; only the backend may |
| 8 | `ServiceModelTest` | a BPMN with a DOCTYPE; expressions, connectors and candidate groups in the flow model |
| 8 | `e2e/tests/engine-not-public.spec.ts`, `deploy/deploy.sh` | `/engine-rest` and `/camunda` at the public ingress, also with doubled or encoded slashes; neither the engine nor the SPA shell answers |
| 5, 8 | `OpenApiDocsTest`, `e2e/tests/api-docs.spec.ts` | a staff, internal or mock-provider path in the published description; an operation outside `/api/public/**` without the Keycloak requirement; a CSP violation while Swagger UI signs in and calls the API |
| 14 | `e2e/tests/portal-split.spec.ts` | the staff APIs at the citizen portal, even with a forged ingress header; a civil servant in the citizen portal sees no staff page; an applicant in the back office |

Still proved by hand on the running stack, not by a test: Patchbay's 401
without `X-API-Key`; that Patchbay cannot reach Keycloak (task 8.2
of `replace-esb-with-patchbay`).

## 14. The back office

The back office is a separate portal (the `openregistry-backoffice` image) for the internal network
only. A staff role counts nowhere else: a request from a member of a back-office group or role keeps
that group or role only when both hold.

- **The token was issued to the back office.** Its `azp` is `openregistry-backoffice`, the client
  only the back-office portal uses. A staff member's login at the citizen portal or through MCP
  gets a token for another client.
- **The request came through the back-office ingress.** It carries `X-Backoffice-Ingress` with
  `BACKOFFICE_INGRESS_TOKEN`, which only that ingress adds (`frontend/nginx-backoffice.conf`) and
  every public ingress removes (rule 8). The token is compared in constant time and refused at its
  dev default when real secrets are required (rule 12).

The backend checks the realm roles `civil-servant`, `openregistry-admin` and `statistics-viewer`
(`BackofficeAccessFilter`, after the JWT is validated); the engine checks membership of the groups
`civil-servant` and `openregistry-admin` (its own `BackofficeAccessFilter`, after the caller's
groups are known). Anywhere else each removes them for the request and serves the caller with what
is left, so a staff member who is also in `applicant` (homer, in the demo) applies for services in
the citizen portal and over MCP like any applicant: the staff APIs answer 403 by role, the reviewer
rules in `CaseAccessService` read the granted roles rather than the token, and engine queries see
only the applicant grants. Two engine rights do not hang on a group, so the engine also refuses,
with 403: every call outside the back office by a staff member who is no applicant (the bootstrap
administrator holds personal rights on everything), and a write to a task offered to a back-office
group (its assignee holds a personal right on it). An applicant is never affected.

The backend's form gateway forwards the caller's Bearer to the engine with the ingress token only
for a request the backend itself found came through the back office, so it never lends the proof to
a request that lacked it.

Nobody reviews their own application. A staff member who applied for a case may not act on its
staff tasks: the form gateway refuses a draft or a submission of a task on a case the caller
started unless the task is assigned to them, as an applicant's tasks always are, with 403
`own_case` and a WARN log, and automatic assignment
never picks the case's applicant. Both also count as the applicant the account linked to the
personal code of an assisted case that has not moved yet, and the gateway any account whose token
carries that code (`CaseAccessService.isApplicant`, which only refuses and never gives access). A civil servant who started a case at the desk for someone else
is not its applicant and may handle it. The same rule holds for withdrawing a
certificate (`BackofficeCertificateController`).

What this does not give: the ingress token proves the network path only as well as the internal
network is kept internal. Bind `BACKOFFICE_HTTP_PORT` to an internal interface, never a public
one. The public demo is the one exception (Demo exemptions).
