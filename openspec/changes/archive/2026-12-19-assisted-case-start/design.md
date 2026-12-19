# Design

## Context

- A case's owner is today whoever is authenticated when `POST /engine-rest/process-definition/key/<key>/start` runs. Three start listeners read that user: `InitiatorAuthorizationListener` (per-instance READ grants), `IdentityPopulationListener` (name and email from Keycloak) and `CaseLanguageListener`. The start event's `camunda:initiator` writes it to `initiator`; applicant forms are user tasks with `camunda:assignee="${initiator}"`. `CaseHistoryEventHandler` sends the engine's start user to the backend as `startedBy`, which `CaseAccessService` uses for every ownership check.
- `AuthorizationBootstrap` gives `civil-servant` no `UPDATE_TASK` or `TASK:*`, so a civil servant cannot complete applicant forms. `IdentityValidationListener` re-derives identity fields from the caller's Keycloak profile on completion.
- The backend reaches the engine as `openregistry-business`, a member of the administrator group, which `VariableWritePolicyFilter` lets write system-owned variables; nobody else can.
- Patchbay holds every external system's address and credentials; packages are console exports (PB1), imported on every start (PB4). Only the engine calls it today.
- One `postgres` container holds one database per service, each owned by its own login role, created by `postgres/init/01-databases.sh` and the `postgres-setup` one-shot. Graylog and the Patchbay console are bound to `127.0.0.1` and reached through an SSH tunnel.
- The backend's registry module serves registries the services declare, read-mostly, written only by the engine. It does not fit a platform registry that civil servants edit, so the person registry does not reuse it.

## Goals / Non-Goals

**Goals:**
- The person data model lives in SQL in the repository and can be changed per deployment without touching Java.
- The national-registry integration later is a new Patchbay package and configuration, nothing else.
- One notion of "case owner" that the listeners, the case history and the ownership checks agree on.

**Non-Goals:**
- A national-registry package, or eID login to Keycloak.
- A representative acting for the person in the portal.
- Moving the vehicle registry to PostgREST (issue #30).

## Decisions

### 1. PostgREST over its own database, with the model in SQL migrations

A new module `person-registry/` holds `db/migration/V1__baseline.sql` and the PostgREST settings. The database `openregistry_persons` has three roles, created in `01-databases.sh` (both copies): `persons` owns the schema and runs migrations; `persons_authenticator` is PostgREST's login role, `NOINHERIT`, able only to switch to `persons_api`; `persons_api` may use only the `api` schema. Tables (`person`, `contact`, `change_log`) live in a private `registry` schema; PostgREST exposes only `api` (`db-schemas=api`), which holds only functions: `find_person(personal_code)`, `create_person(...)` and `update_person(person_id, given_name, family_name, contacts, acting_user)`, one per Patchbay integration, because an integration maps to exactly one operation and an edit must be one transaction with one change-log row. The order of work follows from this: the data model and the `api` functions come first; PostgREST then serves a Swagger 2.0 description of them at `/` (only what `persons_api` may call, with the functions' `COMMENT ON` texts as descriptions); that file is imported into Patchbay as the person integration's contract, and only then are the integrations mapped. A change to a function's parameters is therefore a new Swagger, a re-import and a republish of the integration.

Functions, not table endpoints: each write is one transaction with its change-log row; the personal code travels in a body, never in a URL; and Patchbay can call them as they are. A Patchbay integration maps one call to one operation, a JSON body for POST, and has no value transforms yet (its TODO-T1), so it cannot build PostgREST's filter syntax (`?personal_code=eq.<code>`, `PATCH ...?id=eq.<id>`), while `POST /rpc/<function>` with a JSON body is the same shape as `mail-send`'s call to Mailpit. An error a function raises with a PostgREST status reaches the backend with that status and body, because Patchbay passes remote errors through unchanged.

PostgREST runs without an anonymous role, so a request without a valid JWT is refused. Its JWT secret is an environment variable; Patchbay holds a long-lived token for `persons_api` signed with it, as a `MAPPER_HEADER_*` value (PB3).

Migrations run from a one-shot service with an image `openregistry-person-registry`, built from the pinned official Flyway image with the SQL baked in, so the deploy kit ships it like every other module image. PostgREST waits for it to finish. The official PostgREST image is pinned by version and digest.

Alternatives: tables in the backend's database behind JPA (rejected: the model would be Java and country changes would be backend changes); the backend's registry module (rejected: see Context); Flyway inside PostgREST's container (rejected: PostgREST's image has no migration tool, and a one-shot keeps the API container read-only).

### 2. Networks and access

PostgREST is on a new network `persons` with Patchbay only, and reaches Postgres over its own internal network `persons-db` (as Keycloak does over `idp-db`), so nothing on `db` can call it. `persons` cannot be internal, or Docker would not publish the admin port. The backend reaches Patchbay over another new network, `persons-integration` (decision 3), with `PATCHBAY_URL` and `PATCHBAY_API_KEY` in its environment. It has no ingress route. Its port is published on `127.0.0.1:${PERSON_REGISTRY_PORT:-9910}` for administrators through an SSH tunnel; they use a token minted with the JWT secret by a small script in `deploy/` (`person-registry-token.sh`, `persons_api` role, one-hour expiry). PostgREST logs to stdout, like Patchbay.

### 3. Patchbay person integration, called by the backend

A package `30-person-registry` offers `person-find`, `person-create`, `person-update` with a neutral model (`personalCode`, `givenName`, `familyName`, `contacts[]` of `kind`, `value`, `relation`, `name`, `primary`, and `actingUser` on writes) and maps them to the PostgREST functions as `POST /rpc/<function>` calls, with PostgREST's own OpenAPI description as the contract, the way `mail-send` maps to Mailpit's. The acting user travels as a body field and a function parameter, because Patchbay passes no caller header to the external system (`security.md` §9). Each integration authenticates with `auth: bearer` and its own `MAPPER_SECRET_PERSON_<SLUG>`, all three set from `PERSON_REGISTRY_TOKEN`: Patchbay sends a connection header only when the connection declares it, and packages carry no connections. PostgREST's Swagger describes no RPC response and `contacts` only as `jsonb`, but Patchbay maps by name and does not check links against the contract, so both directions map (checked in task 2.1). Patchbay cannot answer a fixed error without calling a system, so a registry that accepts no writes is declared to the backend instead: its package ships only `person-find`, and the deployment sets the backend property `PERSONS_WRITES=false`, after which the backend answers a create or an edit with 501 `not_supported` without calling Patchbay, and the UI shows it as a refused change. The call log keeps request and response bodies, personal codes and third parties' contacts included, when `MAPPER_CALL_LOG` is on (dev only); the stdout line per call carries none.

The backend gets a `PersonDirectory` client over these integrations. Patchbay has one inbound key (`INBOUND_API_KEY`), so the backend sends the same key the engine does, added only for `/api/v1/integrations/person-*` URLs; a separate key per consumer is left to Patchbay.

**This breaks two rules of `security.md` §9 on purpose**: "the backend does not call Patchbay" and "Patchbay shares no network with the backend". The backend and Patchbay get a new network `persons-integration`, shared by nothing else. What the old rule protected stays protected: Patchbay holds no `X-Internal-Token`, so it cannot call the backend's `/api/internal/`, `deploy.sh` still refuses a per-instance URL naming a compose service, and the `person-*` slugs are the only ones the backend calls. `security.md`, `CLAUDE.md`, `docs/architecture.md` and `patchbay-conventions` state the exception.

Alternatives: the engine does the lookups (rejected: the lookup and the edits happen before a case exists, and cib7 has no business endpoints); the backend calls PostgREST directly (rejected: then a national registry would be a backend change, which is what the registry is meant to avoid).

### 4. Back-office endpoints

All under `/api/backoffice/` for the `civil-servant` realm role, in `SecurityConfig`'s JWT chain:
`POST /persons/search` with the personal code in the body (never in a URL, so it stays out of access logs); `POST /persons`; `PUT /persons/{id}`; `POST /cases` with the service key and the personal code (`person-find` looks a person up by code only). The start re-reads the person through Patchbay rather than trusting contact data from the browser, checks the primary email and phone, and starts the process as `openregistry-business`.

### 5. Case owner: a linked account, or a platform id for the person

The backend keeps `account_link(personal_code, username)`, written whenever a request carries a JWT whose `personal_code` claim is set (design 6), and only from that claim. At an assisted start the backend sets these system-owned start variables:

- `onBehalfOf`: the linked username, or `person:<person id>` when no account is linked;
- `assistedBy`: the operator's username from the JWT;
- `applicantCode`: the personal code;
- `personSnapshot`: the name and contacts at start, as JSON (well under the 4 kB limit of B11).

In the engine, a helper resolves the case owner as `onBehalfOf` when set at start, else the authenticated user. A start listener, registered first, rewrites `initiator` to the owner, and the grant and identity start listeners use the owner. `CaseLanguageListener` keeps reading the start request's `Accept-Language`, which the backend passes on from the operator's browser, so an assisted case takes the language the desk works in. `person:` ids cannot collide with a username because the realm's username pattern excludes `:` (user-accounts spec). Task 5.1 first checks that the engine accepts `person:<uuid>` as a task assignee and as an authorization's user id; if it refuses `:`, the prefix becomes one the engine allows and the username pattern excludes. The grants for a `person:` id are inert until linked.

The link is known only once the account has signed in with the claim, so a case started for a person whose account has not signed in since its code was set starts as `person:<id>` and is linked at that first sign-in, like a person without an account.

**Linking on sign-in.** When a JWT with a `personal_code` claim reaches the backend and the link is new, the backend finds the person's cases whose owner is `person:<id>` (case history, by `applicantCode`) and, as `openregistry-business`, sets `initiator` to the username, creates the user's READ grants on the instance and its history, reassigns open applicant tasks, and updates the case history's `startedBy`. It runs once per new link and is idempotent. A case the case history records only after that run (its events were still in the engine's outbox) is moved when it is recorded; if that move fails, the link is reopened and the account's next request moves it. A failed run is retried by a request after a minute, not on every request. When a second account arrives with a code already linked to another username, nothing is linked, the existing link stays, and the backend logs an error for an administrator: a code on two accounts is an administration mistake, not something to resolve automatically.

**Payment.** The state fee link reaches the person in the approval email, which goes to the email in the case (the snapshot's primary email, design 7), and `/pay/{token}` needs no login, so a person without an account can pay. `GET /api/cases/{id}/payment-link` stays limited to the case owner's account, and the operator gets no pay link.

Alternatives: always require an account (rejected: desk applicants may never register); the personal code itself as the engine user id (rejected: a self-chosen username could equal a code).

### 6. Keycloak: verified personal code only

The realm's declarative user profile gains `personalCode`, viewable by `user` and `admin`, editable by `admin` only, not shown at registration, with the registry's pattern `^[A-Z0-9]{11}$`. A user-attribute protocol mapper puts it in the access token as `personal_code` for the `openregistry-frontend` and `openregistry-mobile` clients. The username attribute gets a pattern validator `^[a-z0-9._-]+$`. Seeded `bart` gets a personal code; the seeded registry baseline has a matching person. A later eID identity provider sets the attribute through its mapper.

### 7. Identity from the snapshot

For a case with `personSnapshot`, `IdentityPopulationListener` resolves the service's identity sources (`givenName`, `familyName`, `fullName`, `email`) from the snapshot instead of Keycloak, and `IdentityValidationListener` checks submissions against the same snapshot. A self-started case keeps using the caller's Keycloak profile.

### 8. Civil servants get a candidate grant on applicant tasks of assisted cases only

A create-event task listener, wired by `IdentityBpmnParseListener` on every `${initiator}` task, adds the candidate group `civil-servant` when the case has `assistedBy`. The engine's default group authorization gives members READ and UPDATE on that one task; the assignee stays the owner. No group-level grant changes.

### 9. Back-office UI

Civil-servant routes `/persons` (search, create, edit contacts with kind, relation, name and primary) and `/start` (service picker from the public service list, person search, the contacts summary with a link to fix missing ones, start button opening the first task in `TaskDetailPage`). The worklist shows an "assisted" mark and, for assisted cases in `corrections`, the contacts from the case's snapshot.

## Risks / Trade-offs

- [The person registry holds personal data on a new container] → No ingress route, no anonymous role, internal network shared with Patchbay only, loopback admin port, change log of every write, persons database in the deploy backup. Negative tests for the ingress and the missing token.
- [A long-lived Patchbay token for PostgREST] → It names `persons_api`, which can call the `api` functions only; rotating it is changing the secret and the token together, documented in `docs/deployment.md`.
- [The acting user is asserted by the backend] → PostgREST trusts it because only Patchbay reaches PostgREST and only the backend calls the person integrations. The engine holds the same Patchbay key and could call `person-*` too; `PackIntegrationTest` refuses a BPMN that names a `person-*` slug.
- [Patchbay keeps request bodies in its console or logs] → Checked in task 2.1; if it does, the persons data reaches Patchbay's call log, which is loopback-only and lost on restart (`/config` is a tmpfs), and `security.md` says so.
- [The backend and Patchbay now share a network] → See decision 3; Patchbay still holds no internal token.
- [Adding a candidate group at runtime might not create the group authorization] → Checked first in task 5.4; the fallback creates the per-task group grant through the authorization manager, as `InitiatorAuthorizationListener` already does for users.
- [Completing a task assigned to someone else] → The engine checks UPDATE, not the assignee; verified in the same test.
- [Linking reassigns tasks the operator may be filling in] → The operator's open form stays usable through the candidate group; whoever submits first completes it.
- [Staged uploads by the operator] → `InternalDocumentsController` files the staged upload of the civil servant who started an assisted case, or of whoever completed one of its steps (the step records `completedBy`, the authenticated user, beside the assignee); a negative test covers a self-started case.
- [Self-registered accounts have no personal code] → They cannot be linked until an administrator sets one; the demo seeds Bart. Recorded in `security.md` as a demo limitation until eID login.

## Migration Plan

Fresh volumes, as for `backend-case-history` (`docker compose down -v`); `01-databases.sh` also creates the persons database on an existing volume through `postgres-setup`. New secrets: `PERSONS_DB_PASSWORD`, `PERSONS_AUTHENTICATOR_PASSWORD`, `PERSON_REGISTRY_JWT_SECRET`, `PERSON_REGISTRY_TOKEN`, in `deploy/.env.example`; `deploy.sh` refuses their dev defaults on a public host. The deploy backup adds `openregistry_persons`. Rollback is reverting the commit; the extra database is left unused.

## Resolved decisions

- The backend calling Patchbay over `persons-integration` (decision 3) is accepted, rather than exposing Patchbay to the browser with its own Keycloak sign-in: Patchbay has one inbound key and no per-integration rights, so a public Patchbay would also expose `mail-send` and `pdf-render`.
- A personal code is exactly 11 characters, upper-case letters `A`-`Z` and digits (`^[A-Z0-9]{11}$`), so an Estonian code fits; input is trimmed and upper-cased before it is checked. No checksum: a country's own rule comes with its national-registry integration.
- One `update_person` replaces `update_names` and `put_contacts` (task 2.1 found that a Patchbay integration maps to one operation; two calls could half-apply an edit).
- A registry that accepts no writes is a backend setting (`PERSONS_WRITES=false`), not an answer from Patchbay, which cannot return a fixed error; an outage is then never read as "not supported".
