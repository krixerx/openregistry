# document-service

Owns the documents: their records (its own database), their files (RustFS) and which categories an
applicant may upload. The engine and the backend call it; it calls neither. Whether a user may see a
document is the backend's decision, made before it asks for a link.

It is not in the compose files yet and nothing calls it: the backend still serves documents itself
(`openspec/changes/add-document-service`, task group 3).

## The calls

JSON under `/v1`, with the caller's own secret as `Authorization: Bearer`. The secret says who calls;
a caller named in the body is refused, as is any other unknown field.

| Call | Engine | Backend | Does |
|---|---|---|---|
| `POST /v1/uploads/link` | no | yes | `{userId, filename, contentType, size}` → `{pendingKey, url, headers, expiresIn}`; the link takes only this type and size, for 5 minutes |
| `POST /v1/uploads/stage` | no | yes | `{userId, filename, contentType, category, base64}` → `{pendingKey, filename, contentType}`; for MCP, which cannot reach the storage address |
| `POST /v1/uploads/file` | yes | yes | `{owner, pendingKey, category, filename, contentType}` → `{id}`; files a staged upload under an owner |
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

## Errors

Problem Details (`application/problem+json`) with a stable `code`. The text names fields, never their
values.

| Status | `code` |
|---|---|
| 400 | `bad_request` |
| 401 | `unauthorized`: no known secret |
| 403 | `forbidden`: this caller may not use this call |
| 404 | `not_found` |
| 503 | `storage_unavailable` |
| 500 | `internal_error` |

## Settings

| Variable | For |
|---|---|
| `DOCUMENTS_ENGINE_TOKEN`, `DOCUMENTS_BACKEND_TOKEN` | the callers' secrets; the service does not start when one is empty or both are equal |
| `DOCUMENTS_DB_URL`, `DOCUMENTS_DB_USER`, `DOCUMENTS_DB_PASSWORD` | the database, in the `postgres` profile |
| `S3_ENDPOINT`, `S3_PUBLIC_ENDPOINT`, `S3_BUCKET`, `S3_ACCESS_KEY`, `S3_SECRET_KEY`, `S3_REGION` | RustFS; links name the public endpoint |
| `FRONTEND_BASE_URL`, `BACKOFFICE_BASE_URL` | the origins that may upload and download |
| `GRAYLOG_HOST`, `GRAYLOG_GELF_UDP_PORT`, `LOG_SERVICE_NAME` | logs, in the `graylog` profile |

## Running and testing

```bash
cd document-service && mvn spring-boot:run          # on :8104, with an in-memory H2
mvn -B -f document-service/pom.xml verify           # from the repo root
```

The tests need no Docker, except `PostgresTest`, which proves the migrations and parallel requests on
Postgres and is skipped without it. In CI `PostgresRunsInCiTest` fails when Docker is missing. With
Podman on Windows set `DOCKER_HOST=npipe:////./pipe/podman-machine-default` and
`TESTCONTAINERS_RYUK_DISABLED=true`.
