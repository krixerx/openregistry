# Design

## Context

- The live demo has real records since 2026-12-28, so applied Flyway migrations are frozen and existing documents must survive.
- A push to `main` deploys itself. Every phase below must therefore work on its own.
- A running case keeps its process version, but payload templates (`resource="templates/..."`) and PDF and email documents come from the engine's classpath and have no versions. Changing one changes it for old cases too.
- `server-upload` does two more things besides storing a PDF: it creates the `certificate_issued` notification and announces the change to open pages.
- The certificate's token is transient, and `docs/security.md` rule 3 says it is never stored in the engine and never logged.
- `pdfgenrs` has no authentication, also offers an HTML and an image endpoint, is published for amd64 only, and answers a missing field with a bare 500. Its error `detail` and its log can contain text from the document.

## Goals / Non-Goals

**Goals:** one owner of records and files from the first deployment on; no request path from the document service back to its callers; a renderer that can be replaced.

**Non-Goals:** a general file store; more than one instance of the service; versioned templates.

## Decisions

**D1. Two new modules.** `document-service/` is Java 25 and Spring Boot, because the storage and category code can move over, and the QR code and rosette code can be copied, with their tests and almost unchanged. `document-renderer/` is an image built from `ghcr.io/navikt/pdfgenrs`, pinned by version and digest, plus `templates/` and `fonts/`. Rejected: one image with both, which would tie our release to theirs and need a process supervisor; and PDF code in the backend, which would deepen the dependency between it and the engine.

**D2. Records first, PDFs second.** The issue lists generated PDFs as step 1 and uploads and old records as step 2. This design turns that around. With PDFs first, records would live in two databases for a while and every list, download and check would have to merge them. With records first, the backend switches once.

| Phase | Deployed | Old cases |
|---|---|---|
| A | The service owns records, files, uploads and downloads. The backend forwards to it. | `move-pending` and `server-upload` stay in the backend and forward |
| B | `pdfgenrs`, the new process versions, the invoice link | still use Gotenberg |
| C | Removal of the old path | none left |

**D3. The internal API.** JSON under `/v1`, reachable only on internal networks.

| Call | Engine | Backend | Does |
|---|---|---|---|
| `POST /v1/documents` | yes | yes | creates a PDF from a template |
| `POST /v1/uploads/file` | yes | yes | files a staged upload under an owner |
| `POST /v1/uploads/link`, `/stage` | no | yes | upload link; small upload in the request, for MCP |
| `POST /v1/documents/search`, `GET /v1/documents/{id}` | no | yes | records by owners (up to 1000), one record |
| `POST /v1/documents/{id}/download-link` | no | yes | presigned link, 60 seconds |
| `POST /v1/documents/import`, `/store` | no | yes | phase A only: old records, PDFs of old cases; removed in phase C |

`POST /v1/documents` takes `template`, `language`, `owner {type, id}`, `requestKey` (optional), `requestedBy` (optional) and `data`, and answers `id`. Storage keys never leave the service. The upload scope `process` and `POST /api/documents/{case}/attachments` have no counterpart and are removed from the backend: no client of ours uses them, and they let a file into a case past the form's checks.

**D4. Each caller has its own secret.** `DOCUMENTS_ENGINE_TOKEN` and `DOCUMENTS_BACKEND_TOKEN` go as `Authorization: Bearer`, are compared in constant time and tell the service who is calling. One shared token was rejected, because "only the engine creates a certificate" could then not be enforced. The caller is never read from the body. `requestedBy` is a username the backend vouches for, and is recorded only.

In the engine, `${documentsBaseUrl}` is a new reserved bean and `OutboundCredentialsInterceptor` gets a fourth destination, limited to `/v1/`. `PackIntegrationTest` allows a BPMN only the two engine calls of the table.

**D5. The service trusts the backend on access, and checks the rest itself.** Who may see a case stays with `CaseAccessService`. The service checks the caller, the template, the owner type, the category, sizes and key shapes. It does not know users' rights, and says so in its documentation.

**D6. Who staged an upload is checked when the form is sent.** Today the backend checks a pending key against the case's participants while the engine waits, which needs the call this change removes. Instead the form gateway refuses any value with a `pendingKey` outside `pending/<caller>/`, on submit, on draft save and on start. That is stricter: only the caller's own upload passes, not that of another participant. Only the backend reaches the engine, so no form value can go around it. The service also checks the key's shape, that the file exists and that the category is an applicant's, and records the uploader from the key. The participants' check in `move-pending` stays until phase C, because forms sent before phase A never passed the new one.

**D7. The record.** Table `documents`: `id`, `owner_type`, `owner_id`, `category`, `filename`, `content_type`, `s3_key`, `uploader_user_id`, `template`, `created_by` (engine or backend), `requested_by`, `request_key`, `created_at`. Unique on `(owner_type, owner_id, request_key)`. The request's data is not stored.

| Owner type | `owner_id` | Storage key |
|---|---|---|
| `case` | process instance id | `process/<id>/<uuid>/<file>`, as today |
| `person` | the person registry's id, never the username or the personal code | `person/<id>/<uuid>/<file>` |
| `company` | the registration code | `company/<code>/<uuid>/<file>` |

A username is no owner id, because a person can get an account later. The backend translates the signed-in user to the registry's id.

`request_key` is set like this:

| Document | `request_key` |
|---|---|
| Generated | the category, which is today's rule of one per case and category; a caller that needs several gives its own |
| Upload | the name-based UUID of the pending key, as in today's storage key |
| Imported, made by the system | its `system_category` |
| Imported upload | the UUID segment of its `s3_key`, so a step repeated after the switch finds its document |
| Imported, when another id already has that key | its own id, with a warning in the log |

The last row matters because today's code can hold two records of one file, and because a certificate can get a second id after a rollback. An import never fails on such a row, and never changes a record that exists. The first document wins otherwise: a repeat returns it even when the data differs, because an engine retry may render on another day.

**D8. A template is approved by a descriptor.** `document-service/src/main/resources/documents/<name>.yaml` names the category, callers, owner types, the colour of the marks and the file name in each language. The file name is a pattern over fields of the data, such as `certificate-{plateNumber}.pdf`; the result goes through the same `safeFilename` as uploads. It is not logged, because it can hold a name. `<name>.schema.json` describes the data, with every field listed and unknown ones refused. The service validates before rendering, so a missing field is a 400 naming the field, not the value. HTML is not a field, and markup inside a text prints as text. The descriptors are hand-written with the template, like the PDF documents today. A test in the renderer's build checks that every descriptor has a template in every language and the other way round.

**D9. Templates.** `document-renderer/templates/openregistry/<name>.typ`, with `<name>_<lang>.typ` for other languages and `_layout.typ` shared, imported by absolute path. The service picks the variant, adds `brand` (name in that language, colour, logo) and passes formatted input only where Typst cannot format it. A request without a language uses the default; an unknown one, or a template without that variant, is refused and never falls back. The four PDFs keep their content. The two certificates also keep their second language; the invoices have none.

**D10. The document service draws the QR code and the rosette.** `DocumentMarks`, `RosettePaths` and their tests are copied there and give SVG text, which the template turns into an image. The engine keeps its own until phase C, because old cases draw their certificates with it. `rosette-vectors.json` stays in the frontend, and the tests of all three read it. Drawing them in Typst was rejected: it would be a third copy of the rosette's geometry. The alternative texts come from the template, because PDF/UA needs them.

**D11. The certificate token.** The engine sends the token in the request of the same transaction that issued it, and the service builds the address from its own `PUBLIC_FRONTEND_URL`. The service never logs or stores a request body. The renderer gets only the finished SVG and never the token as text. `docs/security.md` rule 3 names both.

**D12. The backend learns about a certificate from the case events.** The new process versions put the id into `certificateDocumentId`, which joins the engine's `SYSTEM_FACTS` and `VariablePolicyRegistry.NEVER_WRITABLE`, so that no form can ever set it and cause a notification. When the ingest sees it change, it adds `certificate_issued` with the document id as source in the batch's transaction, and the existing `CaseChanged` tells open pages. The outbox sends events after the engine's commit and repeats them until accepted, so the document exists before the notification and none is lost. A callback from the service was rejected, since it would make a new circle. For old cases `server-upload` keeps creating the notification.

**D13. The invoice link.** `links.invoice(execution)` signs a capability link with the new purpose `invoice`, round 0 and 30 days. `GET /api/public/invoices/{token}` answers the service, file name and date, and `POST /api/public/invoices/{token}/download` a link valid for 60 seconds. The page `/invoice/:token` shows a button, so a mail scanner that opens the address downloads nothing. The link names the case, and the backend takes the category from a new key `invoice` in `payment/<service>.yaml`, generated from the README's State fee table (the file's `platform` becomes 4). Unknown, expired and wrong-purpose links get the same 404. Reusing the payment link was rejected: it stops working once the fee is paid, which is when many people want the invoice.

**D14. Errors.** The service answers the renderer's 408 and 503 as 503. Any other render failure is a 502 `render_failed` without detail. Its log holds the template, owner and the renderer's error type. The engine retries and then raises an incident, as today. A character that no font has stops the document, so the image adds Noto fonts for Latin, Cyrillic, Greek, Arabic and Chinese, Japanese and Korean, and a monospace one. The renderer's own log can contain a piece of a name; it goes to stdout only and not to Graylog.

**D15. New names for everything old cases still use.** New steps use new payload template and email document names, so the old files stay untouched until phase C: PDF payloads, `server-upload-*`, `move-pending*`, `approval-email`, `business-approval-email`, and the two email texts that say the invoice is attached. The engine's `documents/pdf/*.ftlh`, `_brand.ftlh`, `DocumentMarks`, `RosettePaths` and `documents.html` stay as well. The pack checks get a list of these legacy files, which phase C empties.

**D16. Networks.** Each pair has its own internal network: `documents-engine`, `documents-backend`, `documents-db`, `documents-render`. RustFS stays on `storage`, now with the document service in the backend's place. The service ships its logs over its own `gelf-documents`, as `docs/security.md` rule 9 asks. The renderer is on `documents-render` only, so nobody else reaches its HTML endpoint and it cannot fetch anything.

**D17. The renderer is replaceable.** Only one class in the service knows `pdfgenrs`. The templates are plain Typst, which the official Typst compiler also reads. Its image has no shell, so it has no compose health check: the service starts without it, answers 503 while it is away, and the engine retries.

**D18. Structure of the service.** Layered: controller, service, repository, in packages by feature under `com.openregistry.documents`: `records`, `uploads`, `templates`, `rendering`, `storage`, `config` and `errors`. Hexagonal, CQRS and event sourcing were rejected: the service is records and files, and D17 already isolates the one part that may be replaced. `document-service/CLAUDE.md` records `style: layered-crud`.

No database transaction is open while a PDF is made or a file is stored. The service looks for an existing record, renders, stores the file and then inserts. If the insert meets the unique constraint, it deletes its own file and returns the record that won.

**D19. Conventions.** The module follows the `spring-boot-template` plugin (1.4.0, `conventions` skill). `CLAUDE.md`, `docs/security.md` and `backend-conventions` win where they differ. `cib7/` and `backend/` do not change because of the plugin.

| Plugin's rule | Here |
|---|---|
| Constructor injection also in tests, no `@Autowired`, no Lombok | followed, with `junit-platform.properties`; the older modules use `@Autowired` in tests and stay so |
| Problem Details for every error | followed, with a `code` field; the backend turns it into its own `{code, message}`, so the public API does not change |
| Virtual threads, graceful shutdown, `@ConfigurationProperties`, `RestClient`, records as DTOs | followed |
| Actuator probes | followed; only health is exposed, without details |
| Testcontainers for integration tests | context tests run on H2 without Docker (B16). One class tests migrations and parallel requests on Postgres with Testcontainers; it is skipped without Docker, and CI fails if it was skipped |
| Jackson 3 only | one class may use Jackson 2 for the JSON schema validator, as in B17 |
| Group id `pl.piomin.services`, version `1.0.0` | `com.openregistry`, `openregistry-document-service`, `0.1.0`, as our other modules |
| Packages by layer | by feature, as in the backend |
| Identity columns for ids | UUIDs, because existing ids must survive the move |
| `@Version`, `PagedModel` | not used: a record never changes, and the search is limited by its owners |
| OpenAPI contract, Kubernetes, CircleCI | not used: an internal API, Docker Compose and GitHub Actions |

A contributor without the plugin finds the same rules in this repository, because task 2.1 writes the ones that differ from `backend-conventions` into it.

**D20. One place for shared files.** `documents.json` moves to `document-service/src/main/resources/`, since the service is now the only one to enforce categories. The engine's and the frontend's checks, `service-builder` and the CI path filters read it there. The branding stays in `frontend/public/branding`; the service's build adds it to the classpath, and its `Dockerfile` fails without it, as the engine's does.

## Risks / Trade-offs

- [`pdfgenrs` is young and has one maintainer organisation] → pinned by digest, used behind one class, templates portable to the Typst compiler (D17).
- [7 of its dependencies state no licence] → checked before the first image is published (task 1.2). An unacceptable one stops phase B, not phase A.
- [Another Java service needs memory] → removing Gotenberg and `pdf-renderer` saves about 2.3 GB of images, but memory may not go down. On 2026-12-29 the VM had 10 GB available, and Gotenberg and `pdf-renderer` used about 500 MB. Measured again in task 5.7.
- [The document service is down] → uploads, downloads and PDF steps fail; engine steps retry. The rest of the portal works, and the backend can restart (migration step 2).
- [Phases B and C may lie weeks apart, because a case can wait for its applicant] → both paths are tested until then; the drain check in the plan decides.
- [Automatic checks do not prove accessibility] → a person reads each document type with a screen reader once (task 4.7).
- [An Arabic name did not extract correctly from the trial's PDF] → settled in task 1.1. The portal hides Arabic today.
- [A forwarded email gives away the invoice] → as with the attachment today, but the link ends after 30 days.

## Migration Plan

1. **Before phase A**, the new secrets go into the VM's `.env`; `deploy.sh` refuses to continue without them.
2. **Phase A.** `postgres-setup` creates the database. A new backend migration adds an empty column `moved_at` to its `documents` table. Before it opens its port, the backend sends the rows without `moved_at` to `/v1/documents/import`, with the same ids and keys, and marks each accepted one. It waits up to a minute for the service, then stops, and the restart policy tries again. Once every row is marked it makes no call, so it also starts while the service is down. Only one backend runs, and the old one has stopped by then, so nothing is written in between. The interruption is that of any deployment.
3. **Phase B.** New cases start on the new process versions.
4. **Phase C** starts when the engine has no running instance of an earlier version of either process. If one remains, the maintainer decides whether to wait or to end it. The backend's `documents` table is dropped by a new migration.

**Rollback.** Phase A: deploy the previous commit, which ignores the new column. Documents filed since then are missing from the old table, but their files and records stay in the service. What is filed during the rollback has no `moved_at` and is copied when phase A is deployed again. Phase B: the same, and cases already on the new version stop with incidents, and invoice links in emails already sent do not open, until the fix is deployed. Phase C: from the backup made before each deployment.
