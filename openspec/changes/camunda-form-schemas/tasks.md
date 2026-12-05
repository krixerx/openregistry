# Tasks

## 1. Spike: form-js and Modeler

- [x] 1.1 Hand-write `owner-vehicle.form` and `business-details.form` (row tables, tabs, print document) in a scratch folder per the design's mapping table, open them in the current Camunda Modeler set to Camunda 7, save, and diff; record in design.md which `schemaVersion` and execution platform fields open without a warning, whether `group` and `dynamiclist` are accepted for Camunda 7, whether `openregistry` properties and `openregistry:` types survive a save, and whether `validate.validationType: "email"` exists. Verified by the recorded diff.
- [x] 1.2 On a local stack, deploy a scratch process with one user task and the `business-details.form` from 1.1 through `POST /engine-rest/deployment/create` as `admin`; confirm the engine's strict form parsing accepts the extensions, that `GET /engine-rest/task/{id}/deployed-form` returns the form to the assignee and refuses an applicant without a grant, and that the Flyway baseline created `ACT_RE_CAMFORMDEF`. Verified by the responses and `\d act_re_camformdef` in psql; delete the scratch deployment afterwards.

## 2. Format and generator

- [x] 2.1 Specify the `.form` format (form-js base, `openregistry` extensions, `openregistry.texts`) in `docs/service-files.md`, replacing form definition v1 and the per-form locale files; verify every v1 property in `definition.ts` has a row.
- [x] 2.2 Update `.claude/skills/service-builder` (output table, step 7, § 8.0, remove § 8 and the registry step, remove `Renderer: tsx`) and `.claude/skills/service-spec` to emit `processes/<service>/<form-id>.form` and `camunda:formRef` with `formRefBinding="deployment"`; verify by a dry run on `vehicle-registration` that lists the new outputs and none of the removed ones.
- [x] 2.3 Update `process-artifacts` P1 (form ref instead of form key) and `frontend-conventions` F6 (form texts live in the `.form` file); verify the CLAUDE.md gotcha lines still point to the right rule ids.

## 3. Engine

- [x] 3.1 Add `*.form` to `ServiceDeployments`' resource filter and extend its test so a service folder's `.form` files land in the service deployment; verify `mvn -f cib7/pom.xml test -Dtest=ServiceDeployments*`.
- [x] 3.2 Key `VariablePolicy`, `VariableWritePolicyFilter`, `FormSchemaRegistry` and `IdentityBpmnParseListener` by the task's form ref key, remove the `react:` prefix handling, and make the filter refuse every client write on a task with no form ref or no policy entry; add negative tests for a variable outside the policy, a task without a form ref and a form ref without a policy entry. Verify with `mvn -B -f cib7/pom.xml verify`.

## 4. Services regenerated

- [x] 4.1 Run `/service-builder` for `vehicle-registration` and `business-registration`; commit the `.form` files, the BPMN with form refs, the regenerated mermaid blocks, and the removal of `frontend/public/content/forms/` and the per-form locale files. Verify no `formKey` and no `react:` remains with `grep -rn "react:\|formKey" cib7/src/main/resources/processes`.
- [x] 4.2 Move the pack-tagged form checks to the `.form` files (id equals file name, every form ref has a file, no `formKey`, every text key in every declared language, no undeclared language, every rule has its engine `if`, every upload category in `documents.json`, no `conditional.hide`), with a failing fixture for each; verify `mvn -f cib7/pom.xml test -Dgroups=pack` and `cd frontend && npm test -- --run src/pack`.

## 5. Backend

- [x] 5.1 Add `GET /api/cases/{processInstanceId}/last-form` returning the `.form` of the case's most recently completed user task, from the case's own process definition's deployment (design decision 5), to its starter and to civil servants, 404 for anyone else and for unknown ids; tests for the starter on a finished and on a running case, a civil servant, another applicant (negative), an unknown id and no token (negative). Verify `mvn -B -f backend/pom.xml verify`.
- [x] 5.2 Document the endpoint in `docs/architecture.md`'s `/api` classes and check it against `docs/security.md` rules 5 and 6; verify by the reviewer persona or `/review` on the backend diff.

## 6. Frontend

- [x] 6.1 Replace the v1 parser in `frontend/src/forms/schema/definition.ts` with a `.form` parser that builds the same in-memory model; port the parser tests to `.form` fixtures and keep every renderer test green. Verify `cd frontend && npm run typecheck && npm test -- --run src/forms`.
- [x] 6.2 Register `openregistry.texts[lang]` as the form's i18next namespace on load and draw the form without English fallback in Spanish; verify with a test that renders a Spanish form from a `.form` fixture and finds no English text.
- [x] 6.3 Load an open task's form from `/engine-rest/task/{id}/deployed-form` in `TaskDetailView` and a finished case's from `/api/cases/{id}/last-form` in `ProcessHistoryView`; drop `resolve.ts`, `registry.ts`, `parseFormId` and the `formKey` parts of `api/bpmn.ts`; render "No form definition found" when no form exists (404) and the load error otherwise. Verify the full gate `npm run format:check && npm run lint && npm run typecheck && npm test -- --run && npm run build`.
- [x] 6.4 Drop form namespaces from `catalog.json` generation and from `frontend/src/pack/catalog.ts`'s loading, and update `backend/src/test/java/com/openregistry/backend/RepoPaths.java` and `.github/ci/paths.json` for the moved files; verify `mvn -f backend/pom.xml test -Dgroups=pack` and `cd frontend && npm test -- --run src/pack`.
- [x] 6.5 Update `docs/frontend.md` (form loading, texts, removed escape hatch); verify its file tree matches `frontend/src/forms`.

## 7. MCP

- [x] 7.1 Replace `stripFormKeyPrefix` and `findServiceByFormKey` with the task's `camundaFormRef.key`, rename the manifests' `formKey` field to `formId` (manifest generator in the service-builder skill, `manifest.ts`, regenerated `mcp-service.json` and `services.json`), and update `docs/mcp.md`; verify `cd mcp && npm run format:check && npm run lint && npm run typecheck && npm test -- --run`.

## 8. Docs and integration

- [x] 8.1 Update `docs/cib7.md` (form refs, `.form` deployment, policy keyed by form ref), `CLAUDE.md` (generated-file list, gotchas) and `docs/human-role-react-forms-spec.md` (mark superseded or update); also `README.md`, `docs/architecture.md`, `docs/service-files.md`, `docs/README.md`, `.claude/skills/mobile-conventions` and `mobile/README.md` where they name form files; verify `grep -rn "react:\|content/forms" --exclude-dir=node_modules --exclude-dir=openspec .` returns nothing outdated.
- [ ] 8.2 Run `docker compose down -v && docker compose up --build`, complete both services end to end as `bart` and `homer` in English and Spanish, open a finished case's history, and run the Playwright suite against the local stack; verify every journey passes and Cockpit shows no incident.

## Workflow follow-up

- Run the `reviewer` persona or `/review` before committing.
- Archive the change with `openspec-archive-change` once every task is done and `handoffs.md` has no open entry.
