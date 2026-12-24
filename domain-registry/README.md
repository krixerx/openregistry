# domain-registry

The domain registry: the platform's own registers, one table per entity a service declares in
`docs/business/services/<service>/data/<entity>.md` (today the registry `vehicles` and the case
records `business-applications` and `vehicle-applications`), and the register of every certificate
issued. Its data model is the SQL in
`db/migration`; the official PostgREST image serves it as an HTTP API (`docker-compose.yml`,
service `domain-registry`). Unlike the person registry, which stands in for an external national
registry and is reached only through Patchbay, this data is ours: the engine calls it directly,
the backend's form gateway writes case records to it, and the ingress routes the public lists to
it.

## The model

Schema `data`, private: no API role can read it. `V1__baseline.sql` creates the schemas and the
shared checks, and the certificate register; every entity is a generated `V1.<n>__<entity>.sql` (the `service-builder` skill,
step 9b) holding its table, seed rows and API functions. All of them together are the V1
baseline: a changed spec rewrites its file, so a changed registry needs a fresh database
(`docker compose down -v`), never an upgrade migration.

## The API

Schema `api`, the only one PostgREST serves. Per entity (its id with `-` turned into `_`, so
`test-books` is `test_books`), one function per operation its spec declares, each answering JSON
with the spec's camelCase field names and the derived fields computed when read:

| Function | Call | Does |
|---|---|---|
| `list_<entity>()` | `GET` or `POST /rpc/list_<entity>` | every row, in the spec's list order, at most 1000, as a JSON array |
| `lookup_<entity>(<key>)` | `POST /rpc/lookup_<entity>` with `{"<key>": ...}` | one row; `404 not_found` when no row has the key |
| `upsert_<entity>(<key>, row)` | `POST /rpc/upsert_<entity>` with `{"<key>": ..., "row": {...}}` | inserts the row or changes only the fields sent; answers the stored row |
| `increment_<entity>(<key>, by)` | `POST /rpc/increment_<entity>` with `{"<key>": ..., "by": 1..1000}` | adds `by` to the declared integer field in one statement and answers the row |

A case record (a data spec whose `**Kind:**` is `case record of <process>`) holds one case's
application, keyed by `case_id`, the process instance id. Its functions are fixed:

| Function | Role | Does |
|---|---|---|
| `get_<entity>(case_id)` | backend, engine | the row with its `draft`, `status` and submit metadata; `404 not_found` when none |
| `save_draft_<entity>(case_id, row)` | backend | stores the form fields in `draft`, creating a draft row; a submitted row keeps its values |
| `submit_<entity>(case_id, operation_id, meta, row)` | backend | checks the required fields, gives list parties their `partyId`, replaces every form field, sets `status` `submitted`, clears `draft` |
| `delete_draft_<entity>(case_id)` | backend | deletes a draft row; `409 submitted` for a submitted one |
| `facts_<entity>(case_id)` | engine | the derived facts the spec lists, only for a submitted row, never the personal data they come from |
| `update_<entity>(case_id, row)` | engine | writes the owner and engine fields only, creating the row at start |

The certificate register, `data.certificates`, is hand-written, because it belongs to no single
service. It holds one entry per case: the number, the service, what the certificate was issued
for, the issue date and whether it is `valid` or `withdrawn`. It names no applicant, owner or
founder; the only account in it is the civil servant's who withdrew a certificate.

| Function | Role | Does |
|---|---|---|
| `issue_certificate(case_id, row)` | engine | `row` is `serviceKey`, `number`, `subject` and `rosetteSeed`; answers `token`, `number` and `issuedOn`. A case that has an entry gets it back unchanged, so a retried step prints the same link |
| `verify_certificate(token)` | backend | what the public page shows: `status`, `serviceKey`, `number`, `subject`, `issuedOn`, `withdrawnOn`, `rosetteSeed`; `404 not_found` |
| `get_certificate(case_id)` | backend | `number`, `subject`, `issuedOn`, `status`, `withdrawnAt`, `withdrawnBy`, `withdrawnReason`, never the token; `404 not_found` |
| `withdraw_certificate(case_id, by, reason)` | backend | marks it withdrawn, for good, and answers as `get_certificate`; `404 not_found`, `409 withdrawn` when it already is |

`issuedOn` and `withdrawnOn` are dates in the database's time zone, UTC in the shipped stack, so shortly
after midnight local time they show the previous day. The certificate and the public page print the
same `issuedOn`; the back office shows `withdrawnAt` in the reader's own zone.

The token is 128 random bits in 22 characters. It opens the certificate's public page for as long
as the entry exists, and it is looked up by its SHA-256. The register is the only proof that a
certificate is genuine, so losing it ends every printed certificate: after
`docker compose down -v` their links answer that no such certificate is in the register.

A refused call answers with a status and a JSON body whose `message` is a fixed code:
`not_found` (404), `submitted`, `consumed`, `withdrawn` (409), `invalid_row`, `invalid_key`,
`invalid_meta`, `invalid_increment`, `invalid_reason` (400). The functions run as
their owner (`SECURITY DEFINER`, empty `search_path`), so the API roles need nothing but
`EXECUTE` on them, and every generated file revokes the `EXECUTE` that PostgreSQL gives `PUBLIC`.

## Roles and tokens

`deploy/postgres/init/01-databases.sh` creates the database `openregistry_registry` and five roles:
`registry` owns it and runs the migrations; `registry_authenticator` is PostgREST's login and
can do nothing but switch roles; `registry_anon` is the role of a request without a token and may
execute only the lists a spec marks `public`; `registry_engine` may execute a registry's functions
a case record's `get_`, `facts_` and `update_`, and `issue_certificate`, and is the role of the token the engine sends
(`REGISTRY_TOKEN`, signed with `REGISTRY_JWT_SECRET`); `registry_backend` may execute only a case
record's `get_`, `save_draft_`, `submit_` and `delete_draft_` and the certificate register's
`verify_`, `get_` and `withdraw_certificate`, and is the role of the backend's
token (`REGISTRY_BACKEND_TOKEN`), which it uses over the internal network `registry-backend`.
The OpenAPI document is off (`PGRST_OPENAPI_MODE=disabled`), so `GET /` answers 404 to everyone.

The ingress routes only `GET /registry/<entity>` to `/rpc/list_<entity>`, without the caller's
`Authorization` header, so from outside only the anonymous lists exist.
`deploy/domain-registry-token.sh` mints an engine token, or with `--role backend` a backend one:
valid for an hour for an administrator, or without expiry (`--no-expiry`) for `REGISTRY_TOKEN`
and `REGISTRY_BACKEND_TOKEN`.

Reaching it as an administrator, on a server:

```bash
ssh -N -L 9911:127.0.0.1:9911 <user>@<host>
token=$(./domain-registry-token.sh)          # on the server, in the deploy folder
curl -s -X POST -H "Authorization: Bearer $token" -H 'Content-Type: application/json' \
  -d '{"vin":"WP0AB2A91KS123456"}' http://127.0.0.1:9911/rpc/lookup_vehicles
```

## Changing the model

Change the data spec and run `/service-builder`, which rewrites the entity's file; the baseline
itself is hand-written. Then run the checks:

```bash
sh domain-registry/test/run-tests.sh
```

It migrates a throwaway Postgres with this module's image, applies `test/fixtures/test-books.sql`
(a registry with every operation) and `test/fixtures/test-cases.sql` (a case record), both written
as the skill generates them, runs `test/registry_test.sql`, and then starts PostgREST and checks its answers over
HTTP, the anonymous refusals included; CI runs it when this folder or `deploy/postgres/init/` changes.
The pack check `DomainRegistrySpecsTest` (cib7) compares each generated file with its data spec,
and runs with the cib7 checks when a spec or this folder's SQL changes. The image `openregistry-domain-registry` is the pinned Flyway image with
the SQL baked in; the `domain-registry-migrate` one-shot runs it before PostgREST starts.
