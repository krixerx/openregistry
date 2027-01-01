# Tasks

Groups 1 to 3 are phase A, 4 and 5 phase B, 6 phase C (design D2). Each phase is pushed, and so deployed, on its own.

Java code for `document-service/` is written with the `spring-boot-template` plugin's `conventions` skill loaded beside `backend-conventions`, within the limits of design D19. Before each push, the plugin's `code-reviewer` reads that module and our `reviewer` the whole change.

## 1. Settle the unknowns first

- [x] 1.1 With `pdfgenrs` at the version to be pinned, prove what the design assumes: an SVG passed as text in the data becomes an image; passages can carry a second language; the added fonts print Chinese and a monospace number; what a missing character answers. Find out why the trial's Arabic name did not extract as entered. Verify each with a small PDF, veraPDF and `pdftotext`, and write the results into the design. Stop and revise it if one fails.
- [x] 1.2 Look up the licence of the 7 dependencies of `pdfgenrs` that state none, and of the fonts to be added. Verify the list names a source for each; ask the maintainer about any that is not a permissive licence.
- [x] 1.3 List every path on which a client's value can reach a process variable or a case record through the backend. Verify that design D6 covers each, or extend it.

## 2. The document service: records and files (phase A)

- [x] 2.1 Create `document-service/` with its build, Spotless, `Dockerfile`, GELF logging, health endpoint, `CLAUDE.md` with the style, and the guard against default secrets (design D18, D19). Add the module to `backend-conventions` with the rules of D19 that differ, and to `CLAUDE.md`, `.claude/rules/engine-backend.md`, `.claude/commands/review.md`, `programmer-backend.md`, `_stack.md`, `_standards.md` and `_testing.md`. Verify `mvn -B -f document-service/pom.xml verify` passes without Docker and the container runs as non-root.
- [x] 2.2 Add the caller authentication of design D4. Verify with tests: no secret and a wrong one 401; the engine refused on every backend-only call; a caller named in the body has no effect.
- [x] 2.3 Add the `documents` table (`V1`), entity and record calls of design D3 and D7. Verify with tests on H2, and with Testcontainers on Postgres for the migration and parallel requests: owner of each type and its storage key, one document for repeated and parallel requests with no file left over, two with different request keys, search over 1000 owners.
- [x] 2.4 Move the storage code, bucket setup, categories, upload link, `stage` and download link from the backend, with their tests, and `documents.json` with its readers (design D20): `PackConformanceTest`, `frontend/src/pack/paths.ts`, `paths.json`, `service-builder`, `service-spec`, `.claude/rules/service-files.md` and `docs/service-files.md`. Verify the limits of the `document-records` spec, and `..` and foreign shapes in keys.
- [x] 2.5 Add `uploads/file`, and `import` and `store` for the backend. Verify with tests: a repeat gives the same document; a system category is refused for an upload; an import keeps id and date and a second one changes nothing; two old rows of one file, and a key that another id has, are both taken in; an upload moved before the switch is found by a repeated step.
- [x] 2.6 Write `document-service/README.md` with the calls, and add the service to `docs/architecture.md`, `docs/logging.md` and `docs/security.md` (§5 to §7, §9, §12, the test table). Verify every rule there names its test.

## 3. The backend and the deployment switch over (phase A)

- [x] 3.1 Add the service's client to the backend and use it in `DocumentsController`, `InternalDocumentsController` and `ConsentController`. Remove the storage client and its credentials, `POST /api/documents/{case}/attachments`, the scope `process` and their unused client code in `documentsApi.ts`. Update `OpenApiDocsTest`, `docs/api.md` and `docs/security.md` rule 6. Verify the other web tests pass with the same answers, and with tests that a service that is down gives 503 and a foreign document 404.
- [x] 3.2 Let `server-upload` and `move-pending` forward, keeping the notification, the case change and the participants' check. Verify with tests: a repeated call after a lost answer gives one document and one notification, also when the notification was missing.
- [x] 3.3 Refuse foreign staged uploads in the form gateway (design D6). Verify with negative tests for submit, draft and start, for a key inside a list, for a form without a descriptor, and with a passing one for an assisted case. Refuse there also a file name over 255 characters or with a control character, which the service refuses for good when the engine files it.
- [x] 3.4 Add `moved_at` in a new migration and copy the unmarked records before the backend's port opens. Verify with tests: ids, dates and uploaders are kept; a second start makes no call; a row added later is copied; the backend does not start while unmarked rows cannot be copied, and starts with the service down when all are marked.
- [x] 3.5 Add the service to both compose files: networks (design D16, `gelf-documents` included), health check, secrets, the hand-written secrets list for local runs in `deploy.sh`, database and role in `01-databases.sh`, the database lists in `deploy.sh` and `backup.sh`, `.env.example`, `deploy/README.md`, `docs/deployment.md`. Verify that a fresh stack and one with existing data both start, that a restored backup holds the new database, and with a test like `EngineNetworkTest` that no ingress reaches the service.
- [x] 3.6 Add the image to `docker-publish.yml`, `security.yml`, `dependabot.yml` and `paths.json`, whose filters include the branding from phase B on, and to `docs/ci-cd.md`. Verify the Postgres test runs in CI and is not skipped, `.github/ci/select.test.mjs` passes and a change in the module selects its checks.
- [x] 3.7 On a local stack that holds documents from before, upload, submit, download and list as `bart`, open a co-signer's document and stage a file over MCP. Verify all work and the old documents are there.
- [x] 3.8 With the maintainer's go-ahead, check the free memory on the VM, add the secrets to the VM's `.env` and push. Verify on companylab.ai that an old document downloads and a new upload is filed.

## 4. PDFs from pdfgenrs (phase B)

- [x] 4.1 Create `document-renderer/`: the pinned base image, Amiri, Noto Sans CJK SC and Noto Sans Mono with their licences, a list of the Rust packages and their licences, `_layout.typ`, and a test script that renders every template in every language with short and long examples. Verify it runs veraPDF for PDF/UA-1 and PDF/A-2a, compares texts with `pdftotext` (Arabic word by word), and fails on a template without a descriptor and the other way round.
- [x] 4.2 Copy the QR code and rosette code and the colour check to the service, and add the branding to its build (design D10, D20). The engine's own stay. Verify the QR code reads back from the finished PDF and the points match the shared file.
- [x] 4.3 Add descriptors, schemas and `POST /v1/documents` (design D3, D8, D14). Verify with tests: a caller who may not use a template 403, an `html` field 400, a missing field named without its value, a wrong owner type, an unknown language, a file name from data with `/`, `"` and line breaks, the renderer's 408, 503 and 500, and that no log line holds data or a token.
- [x] 4.4 Write the vehicle certificate and invoice in Typst, in `en` and `es`. Verify the script of 4.1, one page with two co-owners, and the same facts and amounts as today's PDF from the same data.
- [x] 4.5 Do the same for the B-card extract and the business invoice. Verify as in 4.4.
- [x] 4.6 Create a document for a person through the backend's client with a template that exists only in the tests. Verify that the record names the user and no case.
- [ ] 4.7 Have a person look at all four documents on paper and with a screen reader. Verify reading order and alternative texts; record what was checked.
- [x] 4.8 First make sure the VM's Docker has free address ranges: phase B adds two networks and there is room for one, so widen `default-address-pools` (restarts Docker). Add the renderer to compose and the image list as in 3.5 and 3.6, with a Trivy scan. Add a job for the check of 4.1 to `quality.yml` and to `ci-ok`, selected by `document-renderer/`, the service's descriptors and the branding. Verify that a broken template fails it, and that only the document service can reach it.
- [x] 4.9 Add `document-renderer-conventions` in place of the `pdf-renderer` skill's rules that still apply, and describe templates, descriptors and schemas in `docs/service-files.md` (also its lists of connector destinations and file versions) and `CONTRIBUTING.md`. Verify the documented steps by adding and removing a sample template.

## 5. New process versions and the invoice link (phase B)

- [x] 5.1 Add `${documentsBaseUrl}`, the engine's credential (design D4) and the network `documents-engine` (design D16), which has no use before. Verify with tests: the secret goes only to `/v1/` of that origin, a BPMN cannot set it or call a backend-only path, and a refusal becomes an incident.
- [x] 5.2 Add `certificateDocumentId` to the case facts, to `NEVER_WRITABLE` and to `docs/security.md` rule 5, and create the notification from it (design D12). Verify with tests: one notification for repeated events; one after the backend was down; none for another variable; a form policy that names it is refused; old cases still get exactly one.
- [x] 5.3 Add `links.invoice`, the key `invoice` in the payment file and the two public calls (design D13). Verify with tests: valid, after payment, after the case ended, expired, changed, payment and consent tokens refused, and that `consent()` refuses the purpose `invoice`. Update `docs/security.md` rules 3 and 5 and `docs/api.md`.
- [x] 5.4 Add the page `/invoice/:token` in `en`, `ar` and `es` with the UI text skills. Verify tests for valid, invalid and unavailable, that opening it downloads nothing, and the frontend quality gate.
- [x] 5.5 Teach `service-builder`, `service-spec` and `process-testing` the new steps, and adapt `PackIntegrationTest`, `TemplateExamplesTest`, `FlowScenariosTest`, `TransientOutputs`, `PackDocumentsTest` and `CertificateRetryTest`. Examples check the data against the template's schema. Add the list of legacy files (design D15). Verify each check fails on a wrong example.
- [x] 5.6 Change both service specs and run `/service-builder`: one step that creates each PDF, the filing of uploads, and the invoice email with a link, all under new file names. Verify the pack checks pass, no legacy file has changed, and the token and the PDF are in no engine table.
- [x] 5.7 On a local stack, start one case of each service before the switch and one after it, and take all four to their certificates. Verify documents, emails, notifications and QR codes for both paths, and compare memory with today's.
- [x] 5.8 Update `docs/cib7.md`, `docs/how-it-works.md`, `docs/frontend.md` and `CLAUDE.md`. Run every quality gate and the Playwright suite. Verify all pass, then push with the maintainer's go-ahead and check a new case on companylab.ai.

## 6. Remove the old path (phase C)

- [ ] 6.1 Count the running cases on earlier process versions, on the VM. Verify the count is zero, or that the maintainer has decided about each that remains.
- [ ] 6.2 Remove `pdf-renderer/`, Gotenberg, Patchbay's `pdf-render`, their networks, images, CI entries, skill and rule file, and the variable names on the VM. Verify the stack starts, and that no file outside `openspec/` names them.
- [ ] 6.3 Remove the legacy templates, `documents.html`, the PDF helpers no template uses, and the engine's QR code and rosette copy. Verify the legacy list is empty and the engine's checks pass.
- [ ] 6.4 Remove `server-upload`, `move-pending`, `import`, `store` and the startup copy, and drop the backend's table in a new migration. Verify that the engine no longer calls the backend about documents, and that every document on the VM is still listed.
- [ ] 6.5 Update the docs changed in phase B to the final state and tick the acceptance list of #79. Verify each item against a test or a check named here.

## Workflow follow-up

- Archive `add-certificate-verification` before this change is archived.
