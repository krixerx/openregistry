# Proposal

## Why

Only the applicant can start a case today, in the citizen portal. Some people cannot or prefer not to do that themselves and come to a service desk, where an operator should start the service for them and fill in the forms (issue #31). The forms are already Camunda forms deployed with each service, so the back-office can render the same forms the citizen portal does. What is missing is a record of the person the operator serves. Keycloak only knows people who have registered, and only by their login. A service desk needs the person's own record: their contacts, which change over time and include secondary contacts such as a home phone, a relative or a representative, and the possibility to create a record for someone who has none yet. Many countries keep that record in a national population registry; this platform needs its own until it is integrated with one, and the backend should not grow a country-specific data model to hold it.

## What Changes

- A new **person registry**: a PostgREST container serving its own database, with the person data model (personal code, name, contacts with type and role, a change log) in SQL migrations in the repository, so a country adapts the model by changing SQL, not Java. It is on an internal network only: no ingress route, and administrators reach it through an SSH tunnel to a loopback port, like Graylog and the Patchbay console.
- **Patchbay sits between the platform and the registry.** A new Patchbay integration package (find, create, update contacts) maps the platform's neutral person model to the PostgREST API. A country with a national registry swaps that package for one that calls the national registry; nothing else changes. The backend calls Patchbay for this integration over a network the two share, a deliberate exception to two rules of `security.md` §9 ("the backend does not call Patchbay", "Patchbay shares no network with the backend").
- A civil servant can **find a person by personal code, create a missing person, and correct or add contacts** (mobile, home phone, email; the person themselves, a relative, a representative) in the back-office, and every change records who made it.
- A civil servant can **start a service for a person**: pick the service, find the person, check that there is a primary email and phone, and start the case. The case keeps a copy of the person's name and contacts as they were at start.
- An assisted case **belongs to the person**, identified by personal code, not to the operator. When the person's account carries a verified personal code and has signed in since, the case is theirs at once; otherwise it becomes theirs the first time they sign in with that code. A person without an account still gets the approval email and pays through its link.
- In an assisted case, **the operator or the applicant may fill in every applicant form**, whichever acts first. In a case the applicant started themselves nothing changes.
- The back-office worklist **marks assisted cases** and shows the person's contacts on an assisted case sent back for corrections, so the operator can call the person or a secondary contact.
- An account can carry a **verified personal code**, set by an administrator (later by an eID login), never typed by the account holder.
- **Not in this change**: integrating a real national registry, a representative acting on the person's behalf in the portal (they are a contact only), services that start only in the back-office, assisted starts over MCP or the mobile app, paying the fee at the desk, moving the existing vehicle registry to PostgREST (issue #30 covers it).

## Capabilities

### New Capabilities

- `person-registry`: the record of a person and their contacts, who may read and change it, the change log, how the platform reaches it (only through Patchbay) and how it is kept off every public network.
- `assisted-cases`: starting a service for a person from the back-office: the required contacts, who owns an assisted case before and after the person has an account, who may fill in its applicant forms, and how the back-office sees an assisted case waiting for the person.

### Modified Capabilities

- `user-accounts`: an account can carry a verified personal code that only an administrator or a trusted login sets, and the person's cases follow it.

## Impact

- **New module `person-registry/`**: SQL migrations (schema, API views and functions, roles' grants), the PostgREST configuration, and an image `openregistry-person-registry` that runs the migrations; the official PostgREST image, pinned, serves the API.
- **postgres/**: a new database `openregistry_persons` with an owner role and the PostgREST authenticator and API roles, in both copies of `01-databases.sh`.
- **patchbay/**: a new package `30-person-registry` (exported from the console), with the PostgREST address and token from the environment.
- **cib7/**: the case owner comes from the start variables the backend sets for an assisted case; identity prefill and the identity check read the person snapshot; applicant tasks of assisted cases get the `civil-servant` candidate group; the case history event names the owner and the operator.
- **backend/**: a `PersonDirectory` client over Patchbay; back-office person and start endpoints; linking a signed-in account's verified personal code to the person's cases; `CaseHistory` records the person and the operator.
- **frontend/**: back-office pages to find, create and correct a person and to start a case; worklist marks and contacts.
- **keycloak/ and deploy/keycloak/**: a `personalCode` user attribute editable by administrators only, a token claim for it, a username pattern that keeps platform ids distinct.
- **docker-compose.yml, deploy/**: two new services, a new internal network, the loopback port, new secrets, the persons database in the deploy backup.
- **Docs and rules**: `CLAUDE.md` and `docs/architecture.md` (the new container and the backend's Patchbay exception), `docs/security.md`, `docs/deployment.md`, `docs/cib7.md`, `docs/frontend.md`, `docs/service-files.md`, `patchbay-conventions`, `deployment-conventions`.
- **Depends on** the in-flight `backend-case-history` change.
