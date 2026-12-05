# Design

## Context

See proposal.md for why. The current state that shapes the approach:

- Four user tasks exist (`owner-vehicle`, `vehicle-review`, `business-details`, `review-business-registration`), all `camunda:formKey="react:<id>"`, all drawn by the schema renderer in `frontend/src/forms/schema/` from `frontend/public/content/forms/<id>.json` (format v1, typed in `definition.ts`). No `Renderer: tsx` form exists; `registry.ts` is empty.
- Form texts are i18next namespaces loaded from `frontend/public/content/locales/<lang>/<form>.json`.
- `ServiceDeployments` makes one deployment per `processes/<service>/` folder but picks up only `*.bpmn` and `*.dmn` (`ServiceDeployments.java:101`).
- CIB seven 3.0 supports Camunda Forms. Checked in `cibseven-engine-3.0.0.jar` and `cibseven-engine-rest-core-3.0.0.jar`: `Task` has `getCamundaFormRef()` and the REST `TaskDto` a `camundaFormRef` field; `TaskResource` serves `/deployed-form`; `CamundaFormDefinitionDeployer` deploys resources ending in `form` and reads the JSON `id` as the form key (strict parsing on by default); `AbstractGetDeployedFormCmd` checks the caller's authorization on the task, then reads the form resource with authorization off, resolving `camunda:formRef` with `deployment`, `latest` or `version` binding.
- `formKey` is read today by `VariablePolicy` / `VariableWritePolicyFilter` (`Task::getFormKey`), `IdentityBpmnParseListener`, `FormSchemaRegistry`, MCP `server.ts` (`stripFormKeyPrefix`, `findServiceByFormKey`) and the manifests, `frontend/src/api/bpmn.ts`, `TaskDetailView` and `ProcessHistoryView`. A task with only a form ref returns a null `formKey` and a non-null `camundaFormRef`.
- `ProcessHistoryView` draws a case's last completed form read-only, for finished cases and for running cases waiting with someone else. It finds the form key in the BPMN XML of the latest definition with the case's key. No task of the caller exists then, so `deployed-form` cannot serve it, and applicants have no READ grant on deployments.
- The backend's `openregistry-business` service account is in the `openregistry-admin` group (`keycloak/openregistry-realm.json`), the engine's administrator group, so it can read deployment resources without a new grant.
- The backend already resolves a historic case's starter (`EngineClient.getHistoricStartUserId`).

## Goals / Non-Goals

**Goals:**
- The `.form` file is the only form definition; the engine deployment is its only home.
- Every client and the engine identify a form by one key: the form ref key, which is the form id.
- No loss of any v1 feature, and no change in what a user sees.
- No new engine grant for applicants.

**Non-Goals:**
- Using `@bpmn-io/form-js` as the renderer. It lacks the registry sources, uploads, identity fields, row tables, print document and i18n the services rely on, and would replace a tested renderer.
- Editing forms in Camunda Modeler. The markdown spec stays the source; Modeler is at most a viewer.
- Start forms. No service has one; `schemas/start.json` stays as it is.

## Decisions

### 1. `camunda:formRef` with `deployment` binding, not a `camunda-forms:` form key

User tasks get `camunda:formRef="<form-id>" camunda:formRefBinding="deployment"`. The `deployment` binding matches the DMN rule (`decisionRefBinding="deployment"`) so a case keeps its form version. A `camunda:formKey="camunda-forms:deployment:<id>.form"` would have kept `getFormKey()` non-null and saved touching the consumers, but it ties the key to a file name and is the older of the two mechanisms. Every consumer reads the form id through one helper per module (engine: `Task.getCamundaFormRef().getKey()`; frontend and MCP: the REST task's `camundaFormRef.key`), so the switch happens in one place each. The MCP manifests rename their `formKey` field to `formId`, since the value is no longer a form key.

### 2. Write policy fails closed on a missing form

`VariableWritePolicyFilter` today skips value checks when `formKey` is null. With form refs a null `formKey` is the normal case, so the filter keys by the form ref and refuses every client-written variable when the task has no form ref or the policy has no entry for it. This lands with negative tests (security rule: every security fix lands with a negative test).

### 3. Schema: form-js base plus `openregistry` extensions

The `.form` file is a form-js schema with `id` (the form id, which the engine's deployer reads), `type: "default"`, `components`, `schemaVersion: 19` (what form-js 2.2.2 writes), `exporter` and `executionPlatform: "Camunda Platform"` / `executionPlatformVersion: "7.24.0"`. form-js ignores the two platform fields; they tell Modeler which engine the form targets. Only built-in form-js component types are used: the spike (task 1.1) showed that importing any other type, such as `openregistry:file`, fails the whole file with `form field of type <openregistry:file> not supported`. Each v1 element maps as follows:

| v1 element | In the `.form` file |
|---|---|
| `text`, `textarea`, `number`, `select`, `radio`, `checkbox` field | form-js `textfield`, `textarea`, `number`, `select`, `radio`, `checkbox`, with `key` (the variable), `label`, `description` (hint) and `defaultValue` |
| `requiredMessage` | `validate.required: true`, the message in `openregistry.requiredMessage` |
| `number` `min` / `max` | `validate.min` / `validate.max` |
| `email` field | `textfield` with `validate.validationType: "email"` (present in form-js 2.2.2) |
| `radio` options | `values: [{ value, label, hint }]` |
| `select` | `select` with `valuesKey: "<key>Options"`, so Modeler shows runtime options; the registry `source`, `sourceWhen` and cascade in `openregistry.source` |
| `date`, `time` field | `datetime` with `subtype` and `dateLabel` / `timeLabel` |
| `file` | `filepicker` with `key`, `label` and `accept`; category, size, labels and the earlier upload in `openregistry.file` |
| `contacts` | `dynamiclist` (`path` = variable, `defaultRepetitions: 0`) holding a name and an email `textfield` for viewing; contact rules in `openregistry.contacts` |
| `rows` table | `dynamiclist` (`path`, `defaultRepetitions` = `minRows`) with one component per column; table options in `openregistry.table`, column options in each column component's `openregistry` |
| `display` field | `text` component whose `text` is the label key; the variable and format in `openregistry` |
| layout sections and tabs | one `group` per section holding its fields; section options (`when`, `titleWhen`, `lines`) in the group's `openregistry`, the layout type in the top-level `openregistry.layout` |
| `when`, `identity`, `placeholder`, `suffix`, `fixedLength`, `defaultWhen`, `labelWhen`, `disabledWhen`, `requiredWhenListed`, `revealedBy`, messages | `openregistry` on the component |
| summary, notices, `actions`, `rules`, `intro`, `banner`, `resubmittedWhen`, `printDocument`, `markRequired`, `hints`, `noticeStyle`, `actionsWhenComplete`, `completeness`, `process` | top-level `openregistry` object, unchanged |
| texts | top-level `openregistry.texts: { <lang>: <the namespace's nested keys> }` |

The generator writes the defaults the form-js editor would add (`showOutline`, `defaultRepetitions`, `valuesKey`), so opening and saving a generated form in the editor changes nothing. Spike result (form-js editor and viewer 2.2.2 in jsdom, the library Camunda Modeler embeds): all four current forms import with no warning in both, and a save returns the file unchanged, `openregistry` properties included. The Modeler desktop app itself was not run.

Alternatives: keeping v1 inside the `.form` file (smallest change, but not a Camunda Forms schema and not viewable in Modeler), or pure form-js (loses features; rejected under Non-Goals). The user chose form-js plus extensions.

Show conditions are not written as form-js `conditional.hide`. Nothing would read the FEEL: the renderer evaluates `When`, and adding FEEL would need either a FEEL engine in every client or a When-to-FEEL translator plus a check that both agree. The cost is that Modeler shows every field unconditionally, which is acceptable for a viewer.

The renderer keeps its components and behaviour. A new reader turns a `.form` into the in-memory model (`FormDefinition`) that `parseDefinition` validates today, so the existing renderer and model tests keep proving behaviour, and new tests prove the `.form` reading. Format v1 stops being a file format; it remains the renderer's internal model.

### 4. Texts inside the `.form` file

Texts for every declared language sit in `openregistry.texts`. A separate per-language resource in the deployment would only be readable through `/deployment/{id}/resources`, which needs deployment READ that applicants lack; inside the form the texts come back with it under the task grant. On load the renderer registers `openregistry.texts[lang]` with i18next as a namespace named after the form id (`addResourceBundle`), so components keep calling `t(key)` as today. Form-js has no translation mechanism of its own (none found in its docs), so labels in components are text keys, and Modeler shows the keys.

### 5. A case's last completed form through a backend endpoint

`GET /api/cases/{processInstanceId}/last-form` (JWT class, next to the existing `/api/cases/search` and `/api/cases/drafts`) returns the `.form` of the case's most recently completed user task, for running and finished cases. The backend allows the case's starter (`getHistoricStartUserId`) and members of the civil-servant group, which are the callers who reach `ProcessHistoryView` today, and answers 404 for everyone else and for unknown cases alike. As `openregistry-business` it reads the case's historic tasks (completed, newest `endTime` first), takes the last one's `taskDefinitionKey` and `processDefinitionId`, finds that user task's `camunda:formRef` in the definition's BPMN XML, and returns the `<form-ref>.form` resource of the definition's deployment. Using the case's own definition, not the latest by key, also fixes the history view showing a newer version's form. Alternatives: a READ grant on each service deployment for all applicants (not a wildcard, but widens what every applicant can list and read) or an engine REST extension (cib7 holds no business endpoints). Open tasks keep using the engine's own `GET /engine-rest/task/{id}/deployed-form`, so a future portal needs nothing from this backend to draw an open task.

### 6. Generation and checks

`/service-builder` emits `cib7/src/main/resources/processes/<service>/<form-id>.form` from `forms/<form-id>.md` and the form ref in the BPMN; it stops emitting `frontend/public/content/forms/`, per-form locale files and `registry.ts`. The `Renderer: tsx` escape hatch is removed from the skill and the spec format. `ServiceDeployments` adds `*.form` to its resource filter. Form namespaces leave `catalog.json`'s `namespaces`, which then lists only `catalog`, `names` and other non-form namespaces; the mobile app reads only `catalog.json` texts and is otherwise untouched. The pack-tagged checks move from the frontend's form JSON to the `.form` files: id equals file name, every BPMN form ref has a file, every text key exists in every declared language, every `rules` entry has its engine `if`, and every upload category exists in `documents.json`.

## Risks / Trade-offs

- [The Modeler desktop app may lint Camunda 7 forms differently from the form-js library the spike ran] → Modeler is a viewer and the spec is the source; the docs say "view only, never save", and a Modeler warning changes nothing the engine or the portal reads.
- [A newer form-js may change the defaults it writes] → the generator pins `schemaVersion: 19`; a later version that rewrites a file on save is harmless because generated files are never saved back.
- [The policy filter change could lock out a legitimate write] → negative and positive tests per form, plus the flow scenarios in the pack checks.
- [The renderer change is large (about 8,000 lines including tests)] → the parser is replaced behind the existing model, so the drawing code and its tests stay; the change is proven by the existing renderer tests and the Playwright journeys.
- [Forms grow by the texts of every language] → four forms in two languages; acceptable, and one request per task instead of two.

## Migration Plan

One atomic change per the maintainer's from-scratch setup: regenerate both services, ship engine, backend, frontend and MCP together, start from a wiped volume (`docker compose down -v`). Cases on `react:` form keys are not migrated. Rollback is redeploying the previous commit's images on a wiped volume.
