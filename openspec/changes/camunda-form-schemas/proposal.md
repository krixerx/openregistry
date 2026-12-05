# Proposal

## Why

Every user task's form is a JSON definition (`frontend/public/content/forms/<id>.json`, format v1) shipped inside the SPA image, with its texts in `frontend/public/content/locales`. The process only names the form (`camunda:formKey="react:<id>"`), so any second portal (a public applicant portal next to a back-office portal, or the Flutter app) has to carry its own copy of every form and its texts, and a form can drift from the process version a running case was started on. Moving the form schema into the process deployment makes the form part of the process flow: one definition, versioned with the BPMN, served by the engine to whichever client opens the task.

## What Changes

- Each user task form becomes a Camunda Forms file (`<form-id>.form`, form-js schema) deployed in the same engine deployment as its BPMN and DMNs, and the user task references it with `camunda:formRef="<form-id>"` and `camunda:formRefBinding="deployment"`. **BREAKING**: `camunda:formKey="react:<id>"` and the `react:` prefix are removed.
- The form schema uses form-js components and properties where form-js has them (`textfield`, `number`, `select`, `radio`, `checkbox`, `textarea`, `datetime`, `dynamiclist`, `group`, `text`, `validate`, `conditional`, `layout`), and carries the features form-js lacks (registry sources, file upload to RustFS, identity fields, contacts, row tables, print document, summary, notices, actions, cross-field rules) as namespaced extension properties or custom component types. **BREAKING**: form definition format v1 is retired.
- A form's texts in every declared language travel inside its `.form` file, so a client gets form and texts in one response under the grant it already has on the task.
- Clients read the form from the engine: an open task through `GET /engine-rest/task/{id}/deployed-form`; a case's last completed form (the read-only history view) through a new JWT-protected backend endpoint that checks the caller may see that case. **BREAKING**: `frontend/public/content/forms/` and the per-form locale files are removed.
- The engine's variable write policy, the identity parse listener and the MCP sidecar key forms by the form ref instead of the `formKey`; a task with neither a known form ref nor a policy entry refuses every client write.
- `/service-builder` generates `.form` files from `forms/*.md`; the markdown spec stays the source of truth. The `Renderer: tsx` escape hatch and `frontend/src/forms/registry.ts` are removed.

Non-goals: splitting the SPA into separate applicant and back-office portals, sharing renderer code between apps, and a form renderer for the Flutter app. This change makes those possible without repeating forms; it does not build them.

Assumption: no compatibility for cases started on `react:` form keys. The deployment is set up from scratch, so running cases on the old forms are not migrated.

## Capabilities

### New Capabilities

- `process-forms`: where a user task's form lives, how it is referenced from the process, how clients obtain it (open task and finished case), and how the engine keys write policy by it.

### Modified Capabilities

- `pack-languages`: "Pack texts exist in every declared language" now covers form texts carried inside `.form` files instead of per-form locale namespaces, and its scenarios name the current files.

## Impact

- **cib7**: `ServiceDeployments` deploys `*.form` with the BPMN and DMNs; `VariablePolicy`, `VariableWritePolicyFilter`, `IdentityBpmnParseListener` and `FormSchemaRegistry` key forms by the form ref; generated BPMN, new generated `processes/<service>/<form-id>.form`; pack-tagged tests.
- **backend**: one new endpoint returning the form of a case's last completed user task, with an ownership check and negative tests.
- **frontend**: the schema renderer (`frontend/src/forms/schema/`, about 8,000 lines with tests) reads the form-js schema with extensions; `TaskDetailView` and `ProcessHistoryView` load forms from the engine and backend; form texts are registered from the form into i18next; `resolve.ts`, `registry.ts` and `public/content/forms/` go.
- **mcp**: `server.ts` uses the form ref key instead of the stripped `react:` form key; the manifests' `formKey` field becomes `formId`.
- **Catalog**: form namespaces leave `catalog.json`; `frontend/src/pack/catalog.ts`, `backend` `RepoPaths` and `.github/ci/paths.json` follow.
- **Tooling and docs**: `.claude/skills/service-builder`, `process-artifacts` (P1), `frontend-conventions` (F6), `docs/service-files.md`, `docs/frontend.md`, `docs/cib7.md`, `docs/mcp.md`, `CLAUDE.md`.
- **Dependencies**: none required; `@bpmn-io/form-js` is not added for rendering. Camunda Modeler becomes a viewer for the generated forms if the spike in the design confirms it keeps the extensions.
