# person-registry

The person registry: one record per person the platform serves, found by personal code, with
names, contacts and a change log. Its data model is the SQL in `db/migration`; the official
PostgREST image serves it as an HTTP API (`docker-compose.yml`, service `person-registry`). The
platform reaches it only through Patchbay's person integration, so a deployment with a national
population registry replaces that integration and leaves this module unused.

## The model

Schema `registry`, private: no API role can read it.

| Table | Holds |
|---|---|
| `person` | `personal_code` (unique, exactly 11 upper-case letters or digits), `given_name`, `family_name` |
| `contact` | per person, in order: `kind` (`mobile`, `phone`, `email`), `value`, `relation` (`self`, `relative`, `representative`, `other`), `name` (required unless `self`), `is_primary` (at most one per kind) |
| `change_log` | every write: person, time, `acting_user`, action, the whole person before and after; kept when a contact is removed |

## The API

Schema `api`, the only one PostgREST serves. Three functions, one per Patchbay integration, each
called as `POST /rpc/<function>` with a JSON body whose keys are the parameter names
(`find_person`, which changes nothing, also answers `GET` with a query; Patchbay uses `POST`, so the
code stays out of URLs):

| Function | Does |
|---|---|
| `find_person(personal_code)` | the person with their contacts |
| `create_person(personal_code, given_name, family_name, contacts, acting_user)` | a new person with their contacts |
| `update_person(person_id, given_name, family_name, contacts, acting_user)` | corrects the names and replaces the whole contact list |

Each returns the person as `find_person` does. A refused call answers with a status and a JSON
body whose `message` is a fixed code: `person_not_found` (404), `person_exists` (409),
`invalid_personal_code`, `invalid_name`, `invalid_contacts`, `invalid_contact`,
`two_primary_contacts`, `acting_user_required` (400). A personal code is trimmed and upper-cased
before it is checked. The functions run as their owner (`SECURITY DEFINER`, empty
`search_path`), so the API role needs nothing but `EXECUTE` on them.

The comment on each function is its description in PostgREST's Swagger 2.0 document, which
`GET /` returns to a caller with a token. That document is the contract the Patchbay
integration is mapped from: change a function's parameters and the integration needs a new
import and a republish.

## Roles and tokens

`deploy/postgres/init/01-databases.sh` creates the database `openregistry_persons` and three roles:
`persons` owns it and runs the migrations; `persons_authenticator` is PostgREST's login and can
do nothing but switch to `persons_api`; `persons_api` may only execute the three functions.
PostgREST has no anonymous role, so every request needs a token naming `persons_api`, signed with
`PERSON_REGISTRY_JWT_SECRET`. `deploy/person-registry-token.sh` mints one: valid for an hour for
an administrator, or without expiry (`--no-expiry`) for `PERSON_REGISTRY_TOKEN`, which Patchbay
sends.

Reaching it as an administrator, on a server:

```bash
ssh -N -L 9910:127.0.0.1:9910 <user>@<host>
token=$(./person-registry-token.sh)          # on the server, in the deploy folder
curl -s -X POST -H "Authorization: Bearer $token" -H 'Content-Type: application/json' \
  -d '{"personal_code":"39001010001"}' http://127.0.0.1:9910/rpc/find_person
```

## Changing the model

Edit `db/migration`, then run the checks:

```bash
sh person-registry/test/run-tests.sh
```

It migrates a throwaway Postgres with this module's image and runs `test/registry_test.sql`; CI
runs it when this folder or `deploy/postgres/init/` changes. The image `openregistry-person-registry`
is the pinned Flyway image with the SQL baked in; the `person-registry-migrate` one-shot runs it
before PostgREST starts. The seeded person matches the seeded applicant `bart` (personal code
`39001010001`).
