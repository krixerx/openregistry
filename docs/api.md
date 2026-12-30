# Citizen API

**When to read this:** you build a citizen portal or another client on top of an OpenRegistry
deployment, or you change an endpoint a citizen portal uses.

- [What is published](#what-is-published)
- [Signing in](#signing-in)
- [Errors](#errors)
- [Changing the API](#changing-the-api)

## What is published

The backend's `/api` is the only way into a deployment; the engine has no public route
([`security.md`](security.md) §8). The endpoints the citizen portal uses are described as
OpenAPI 3.1 and served by the backend itself (springdoc-openapi), so the description always
matches the running code:

| What | Path |
|---|---|
| OpenAPI description (JSON) | `/api/public/docs/openapi.json` |
| Swagger UI | `/api/public/docs/index.html` (redirects to `/api/public/docs/swagger-ui/index.html`) |

Both are anonymous. They cover listing the services, starting a case, reading and filling in the
applicant's tasks, the applicant's own cases and their history, notifications, documents, payments, co-signing
links and checking a certificate. Staff, internal and administration paths (`/api/backoffice`, `/api/review`, `/api/admin`,
`/api/statistics`, `/api/internal`, `/api/cases/search`), the portal's event stream
(`/api/notifications/stream`), the payment provider's callback and the
mock payment provider are not in the description; the citizen ingress does not route the first five
at all.

Which paths are described is set by `springdoc.paths-to-match` in
`backend/src/main/resources/application.yaml`. The texts, tags, schemas and security are
annotations on the controllers and `com.openregistry.backend.docs.OpenApiConfig`; shapes the code
builds as maps are documented by the records in `ApiShapes`.

A form's fields are not fixed by the API: `GET /api/tasks/{taskId}/form` returns the task's Camunda
form, and `POST /api/forms/tasks/{taskId}` accepts the variables that form and its schema allow
(`{ "variables": { "<name>": { "value": ..., "type": "String" } } }`).

`GET /api/public/certificates/{token}` tells anyone who holds a certificate whether it is valid,
with the details to compare with the paper. The token is the last part of the address in the
certificate's QR code (`/verify/<token>`) and does not expire. A withdrawn certificate is a 200 with
`status` `withdrawn`; 404 means that the register has no such certificate; 503
`registry_unavailable` means that the check was not possible, and a client must not read it as
either. Do not cache the answer.

`GET /api/public/invoices/{token}` tells what an invoice link from an email (`/invoice/<token>`)
opens: the service, the file's name and its date. `POST /api/public/invoices/{token}/download`
returns an address of the PDF that works for a minute; it is a separate call so that a mail scanner
which opens the link downloads nothing. The link works for 30 days, also after the fee is paid. A
token that is unknown, changed or expired is a 404 `unknown_link`.

`GET /api/notifications` lists what happened on the caller's cases in the last 90 days, newest
first: `certificate_issued`, `sent_back`, `payment_due` or `certificate_withdrawn`. It carries no
text, so a client words each `kind` itself and must expect a new one. `processInstanceId` and
`unread=true` narrow the list; `total` counts what they match, `unread` always all the caller's
unread ones. `POST /api/notifications/read` marks the ids a person has seen, at most 200 at a time,
and ignores unknown ones. A notification that asks for something (`sent_back`, `payment_due`) also
becomes read when it is done.

## Signing in

There are two security classes:

- **`/api/public/**`** needs no sign-in. A capability token in the path (payment, invoice and co-signing
  links, a certificate's QR code) is the credential, or the data is harmless reference data (the service list).
- **Everything else** needs a Keycloak access token as `Authorization: Bearer <token>`, for the
  person the portal acts for. The token's issuer is the deployment's public Keycloak URL with
  realm `openregistry`, and its audience must contain `openregistry-rest-api`.

A portal signs people in with the OpenID Connect authorization code flow with PKCE (S256), as a
public client. The description's `keycloak` security scheme names the authorization and token
URLs. Swagger UI's **Authorize** button uses the public client `openregistry-api-docs`
(`deploy/keycloak/openregistry-realm.json`), whose only redirect URI is Swagger UI's
`oauth2-redirect.html`. A third-party portal gets its own public client in the realm, with its own
redirect URIs and the `openregistry-claims` and `openregistry-rest-api-audience` default client
scopes.

A token works only for what its person may do. The engine's grants decide which tasks and cases
they see; staff roles count only through the back office (`security.md` §14), so through this API
a civil servant acts as the applicant they also are.

## Errors

Every refusal answers `{ "code": "...", "message": "..." }`. The `code` is stable and meant for
programs (a portal shows its own text for it); the `message` is English for people and may change.
An id the caller may not see answers 404 `not_found`, exactly as an id that does not exist. An
engine that cannot be reached answers 502 `engine_failed`.

## Changing the API

- A new citizen endpoint needs its path in `springdoc.paths-to-match`, its annotations, and the
  pinned path set in `OpenApiDocsTest`, which also fails on a staff or internal path.
- Swagger UI is served with its own Content-Security-Policy, written at container start by
  `frontend/docker/40-runtime-env.sh` (`headers-docs.conf`): scripts from the page's origin only,
  and `connect-src` to Keycloak for the token exchange.
- `e2e/tests/api-docs.spec.ts` signs in through Swagger UI and calls `/api/tasks`.
