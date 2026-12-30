# document-service

Owns the documents: their records (its own database), their files (RustFS) and which categories an
applicant may upload. The engine has it make PDFs and file uploads, the backend does the rest; it calls neither. Whether a user may see a
document is the backend's decision, made before it asks for a link.

## The calls

JSON under `/v1`, with the caller's own secret as `Authorization: Bearer`. The secret says who calls;
a caller named in the body is refused, as is any other unknown field.

| Call | Engine | Backend | Does |
|---|---|---|---|
| `POST /v1/uploads/link` | no | yes | `{userId, filename, contentType, size}` → `{pendingKey, url, headers, expiresIn}`; the link takes only this type and size, for 5 minutes |
| `POST /v1/uploads/stage` | no | yes | `{userId, filename, contentType, category, base64}` → `{pendingKey, filename, contentType}`; for MCP, which cannot reach the storage address |
| `POST /v1/uploads/file` | yes | yes | `{owner, pendingKey, category, filename, contentType}` → `{id}`; files a staged upload under an owner |
| `POST /v1/documents` | yes | yes | creates a PDF from a template, see [below](#creating-a-pdf) |
| `GET /v1/documents/{id}` | no | yes | one record |
| `POST /v1/documents/search` | no | yes | `{owners: [...]}`, 1 to 1000 → `{documents: [...]}`, oldest first |
| `POST /v1/documents/{id}/download-link` | no | yes | `{url, expiresIn}`, valid for 60 seconds |
| `POST /v1/documents/import` | no | yes | takes over one of the backend's old records with its id and date; removed in phase C |
| `POST /v1/documents/store` | no | yes | files the PDF of a case on an old process version; removed in phase C |
| `GET /actuator/health/**` | open | open | the status only |

`owner` is `{type, id}`: `case` with the process instance id, `person` with the person registry's id
(a UUID, never a username or a personal code) or `company` with the registration code.

A call that files a document answers 201 for a new one and 200 with the same id when it is repeated,
also when the repeats run in parallel. Storage keys are never returned.

Uploads are PDF, JPEG or PNG, up to 10 MB. The categories are in
`src/main/resources/documents.json`, generated from the service specs.

## Creating a PDF

`POST /v1/documents` takes `{template, language, owner, requestKey, requestedBy, data}` and answers
`{id}`. The service checks the request, adds the brand, the QR code and the rosette, has
[document-renderer](../document-renderer/README.md) make the PDF and files it.

- `template` names a descriptor in `src/main/resources/documents/`, which says who may use it, for
  which owners and what the file is called. `data` must fit the schema beside it. HTML is not accepted
  anywhere, and markup in a value prints as text. Format of both files: `docs/service-files.md`.
- Without a `language` the document is in English. A language the template lacks is refused.
- An owner has one document for each `requestKey`; without one the key is the template's category. A
  repeat returns the first document, even when the data differs. A document made from another template
  is not returned but refused with 409, so two templates with the same category need keys of their own
  if one owner is to have both.
- `requestedBy` is the signed-in user the backend vouches for; it is recorded only.

The data is neither stored nor logged. A certificate's token is needed for the QR code only and does
not reach the renderer as text.

## Errors

Problem Details (`application/problem+json`) with a stable `code`. The text names fields, never their
values.

| Status | `code` |
|---|---|
| 400 | `bad_request` |
| 401 | `unauthorized`: no known secret |
| 403 | `forbidden`: this caller may not use this call |
| 404 | `not_found` |
| 409 | `request_key_taken`: the owner has a document from another template under this request key |
| 503 | `storage_unavailable`, `renderer_unavailable`: try again |
| 502 | `render_failed`: the renderer refused this document, for example because no font has a character; the log has its error type |
| 500 | `internal_error` |

## Settings

| Variable | For |
|---|---|
| `DOCUMENTS_ENGINE_TOKEN`, `DOCUMENTS_BACKEND_TOKEN` | the callers' secrets; the service does not start when one is empty or both are equal |
| `DOCUMENTS_DB_URL`, `DOCUMENTS_DB_USER`, `DOCUMENTS_DB_PASSWORD` | the database, in the `postgres` profile |
| `S3_ENDPOINT`, `S3_PUBLIC_ENDPOINT`, `S3_BUCKET`, `S3_ACCESS_KEY`, `S3_SECRET_KEY`, `S3_REGION` | RustFS; links name the public endpoint |
| `FRONTEND_BASE_URL`, `BACKOFFICE_BASE_URL` | the origins that may upload and download; the first is also the address in a certificate's QR code |
| `RENDERER_URL` | document-renderer; the service starts and answers everything else without it |
| `GRAYLOG_HOST`, `GRAYLOG_GELF_UDP_PORT`, `LOG_SERVICE_NAME` | logs, in the `graylog` profile |

## Running and testing

```bash
cd document-service && mvn spring-boot:run          # on :8104, with an in-memory H2
mvn -B -f document-service/pom.xml verify           # from the repo root
```

The finished PDFs are checked by `document-renderer/test/run-tests.sh`, which runs this module's tests
tagged `renderer`; an ordinary build leaves them out.

The other tests need no Docker, except `PostgresTest`, which proves the migrations and parallel requests on
Postgres and is skipped without it. In CI `PostgresRunsInCiTest` fails when Docker is missing. With
Podman on Windows set `DOCKER_HOST=npipe:////./pipe/podman-machine-default` and
`TESTCONTAINERS_RYUK_DISABLED=true`.
