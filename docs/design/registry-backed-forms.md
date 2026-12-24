# Registry-backed forms (#49, phases 2 and 3)

**Status:** implemented for business-registration (phase 2 of #49) and vehicle-registration (phase 3), whose case record is `vehicle-applications`. The tables below describe phase 2; vehicle-registration changed the same way, with the facts `ownerAdult`, `objectId`, `applicantHasEmail` and `additionalOwners`.

The application a business-registration applicant submits moves out of engine variables into a case record in the domain registry. The backend becomes a generic form gateway that knows process keys, task ids and generated descriptors, and nothing about companies. The engine holds only the record's key (its own process instance id), routing facts it reads from the record, correlation keys and payment references.

## 1. Decisions in short

| # | Decision | Rejected alternative, and why |
|---|---|---|
| D1 | The record is keyed by the case's **process instance id** (`caseId`). The engine mints it, so no variable binds case to record and no client can point a case at someone else's record. | A backend-minted `applicationId` passed as a start variable: the engine cannot tell a backend start from a direct `/engine-rest` start with the caller's token, so the id would be client-writable and forgeable. |
| D2 | The backend starts and completes **with the caller's own Bearer**, as MCP does. Engine authorization, `initiator`, `completedBy`, the per-instance grants and the variable policy all keep working unchanged. | Completing as `openregistry-business`: `BusinessAccountFilter` allows no completion, it would need `UPDATE_TASK` on every case, and the engine would attribute every step to the service account. |
| D3 | **The engine reads its routing facts from the record.** A generated connector right after a record-backed user task calls `facts_<entity>(caseId)` and maps the answer to variables. The client's completion carries no domain values, so facts and record cannot disagree. | The backend copying routing facts into the completion (the brief's wording): a client can bypass the backend, complete over `/engine-rest` with facts that differ from the record (for example `shareCapital` 1,000,000 against a record of 100), and the DMN decides on the forged value. Closing that would need a gateway secret on every forwarded call. |
| D4 | **Opening a service starts the case at once, with no form data.** From then on the process id is the record key. The application form is the first user task, and confirming it writes the record (section 3.5). business-registration has no start fields, and a start form with record fields is a spec gap that the generator refuses. | Writing the record on start: there is no case id before the start, so either the record or the case would exist alone after a partial failure. |
| D5 | **Drafts go to the record's `draft` column**, not to task-local variables, which land in `ACT_HI_VARINST` as well. | Drafts in the backend's own database: domain data would live outside the domain registry. |
| D6 | **Identity is resolved by the engine and written to the record, never to a variable.** A generated connector at the start event writes the owner's given name, family name and email from a new reserved bean `caseOwner` (named so because vehicle-registration uses `owner` as a variable; Keycloak, or `personSnapshot` in an assisted case, reusing `SnapshotIdentity`). | The backend resolving identity: access tokens carry only `preferred_username`, roles and `personal_code` (`openregistry-claims`), so the backend would need a new Keycloak admin path, and it does not know the assisted case's person. |
| D7 | **Templates read the record at render time.** Documents get it as `record`, and payload templates through `records.get(execution)`. Nothing is copied into variables. | Copying the fields back into variables before each mail or PDF puts them back in history. |
| D8 | **Field names are shared** between the form, the record and the descriptor (camelCase), so the backend maps nothing. | A per-field mapping table: it is generic, but it is configuration nobody needs while the names already agree. |
| D9 | **No document bytes are persisted.** A generated PDF is a transient value from its connector to the store task and the mail, all in one transaction (section 5.1). | Keeping the bytes as variables until stored: they land in `ACT_HI_VARINST`, and the B-card carries the application's data. |

## 2. The application record

### 2.1 Data spec

The data spec is the new file `docs/business/services/business-registration/data/business-applications.md`. The format gains a **case record** kind, a `list` type, a **Written by** column and a **Facts** table. All four are additions to `docs/service-files.md` and to step 9b of the service-builder skill.

```markdown
**Entity:** `business-applications`
**Kind:** case record of `businessRegistration` (key `caseId`, the process instance id)

## Fields
| Field | Type | Required | Written by | Notes |
| `companyName` | string, max 200 | yes | form `business-details` | |
| `shareCapital` | number | yes | form `business-details` | |
| `boardMembers` | list, max 20, of `firstName` string 100, `lastName` string 100, `personalCode` string 11 | yes | form `business-details` | |
| `applicantAge` | integer | yes | form `business-details` | |
| `applicantResidency` | string, max 20 | no | form `business-details` | |
| `additionalFounders` | list, max 20, of `name` string 200, `email` string 254; parties | no | form `business-details` | each row gets `partyId` p1, p2, … by position when submitted |
| `applicantFirstName` | string, max 100 | no | owner given name | |
| `applicantLastName` | string, max 100 | no | owner family name | |
| `applicantEmail` | string, max 254 | no | owner email | |
| `feeAmount` | number | no | engine | after `Task_QuoteFee` |
| `feeCurrency` | string, max 3 | no | engine | |
| `feeVersion` | string, max 40 | no | engine | the payment rule's version |
| `outcome` | string, max 20 | no | engine | `approved` at the end event |

## Facts
| Fact | Rule | Type |
| `shareCapital` | = `shareCapital` | number |
| `applicantAdult` | `applicantAge` at least 18 | boolean |
| `applicantResidency` | = `applicantResidency`, default `citizen` | string |
| `applicantHasEmail` | `applicantEmail` is an email | boolean |
| `additionalFounders` | party ids of `additionalFounders` | list |
```

Every case record also has these fixed columns. The generator adds them, and no spec declares them. The backend writes them on submit:

- `caseId`: the key, at most 64 characters.
- `status`: `draft` or `submitted`.
- `operationId`: the task id of the last submit.
- `factsOperationId`: the `operationId` whose facts the engine last read (section 4, "Operation id").
- `processDefinitionKey`, `processDefinitionVersion` and `formId`: what the application was submitted under.
- `submittedBy` and `submittedAt`.
- `draft`: jsonb.
- `createdAt` and `updatedAt`.

The process definition version comes from the task's `processDefinitionId`. The fee version and amount are written by the engine, so a later change to the fee does not rewrite history. That needs a `version` row in the README's State fee table. The generated `payment/<service>.yaml` carries it, and `/api/internal/payments/quote/{id}` returns it beside `amount` and `currency`.

**Fact rules:** a closed set, defined in `docs/service-files.md`:

- `= <field>`, optionally with a `default <literal>`.
- `count of <list>`.
- `<field> is an email`.
- `party ids of <list>`, which answers `[{"partyId":"p1"}, …]`.
- `<field> at least <n>`.

A fact never returns a name, an email, a code or an age.

### 2.2 Registry operations and grants

For a case record, the generator writes these functions instead of list, lookup, upsert and increment:

| Function | Does | Granted to |
|---|---|---|
| `api.get_<name>(case_id)` | The submitted fields, the fixed columns and `draft`. 404 `not_found` when there is no row. | `registry_backend`, `registry_engine` |
| `api.save_draft_<name>(case_id, "row")` | Checks the types and lengths of the fields sent (required fields are not enforced) and stores them as `draft`. Accepts only form-written fields. | `registry_backend` |
| `api.submit_<name>(case_id, operation_id, meta, "row")` | Checks the full row against the form-written fields, assigns party ids, sets `status` to `submitted` and the metadata, and clears `draft`. Inserts the row when it is missing. Answers the row; 409 `consumed` when `facts_` has already read this operation id. | `registry_backend` |
| `api.delete_draft_<name>(case_id)` | Deletes the row while `status` is `draft`; 409 `submitted` otherwise. | `registry_backend` |
| `api.facts_<name>(case_id)` | Marks the submission consumed (`facts_operation_id` set to `operation_id`) and answers the declared facts of the **submitted** values only, in one statement. 404 when there is no row or nothing has been submitted. | `registry_engine` |
| `api.update_<name>(case_id, "row")` | Inserts or updates only the fields written by **owner** or **engine**. | `registry_engine` |

Neither role can write the other's fields: the backend cannot set an outcome, and the engine cannot change the application. `registry_anon` gets nothing, and a `public` access on a case record is a spec gap the generator refuses.

`data.check_row` (in the hand-written `V1__baseline.sql`) gains the `list` type: `{"type":"list","maxItems":n,"items":{<fields>}}`. Each element must be an object, checked recursively by the same rules. A list is stored as a `jsonb` column.

### 2.3 Row access

The registry trusts its callers' tokens. The backend proves ownership before every registry call and never takes the case id from the client on a write. Being able to see a task is not enough: civil servants hold `READ_TASK` on every definition (`AuthorizationBootstrap.grantCivilServant`), so they can see every applicant's task.

- **Writes (draft, submit):** `GET /engine-rest/task/{id}` with the caller's Bearer (an unknown task is 404), then the caller must be the task's **assignee**, or a **candidate** of it, assigned or not (`task/count?candidateUser=&includeAssignedTasks=true`), which is the set the engine itself lets complete the task. An assisted case's applicant task is assigned to the owner and has the `civil-servant` candidate group, so "a candidate of an unassigned task" would have shut the civil servant out; a consequence is that a civil servant may submit a colleague's assigned review, which the engine already allowed directly. Anyone else gets the same 404. The task's `processInstanceId` becomes `caseId`. Applicant tasks are assigned to `initiator`, so a civil servant can write an applicant's record only on an assisted case, whose applicant tasks have the candidate group `civil-servant`, as today.
- **Reads (task values, case values):** `CaseAccessService.canAccessCase(caseId)`, which allows the starter or a reviewer role, as `last-form` does. For the task path, this runs after the task lookup has resolved `caseId`.

The registry outside an open applicant task is frozen for the applicant. Draft and submit need an open task of a record-backed form held by the caller, so during review nothing can change what the reviewer and the templates read.

Rejected: per-user registry tokens with row-level security. The backend would mint them with a secret it already holds, and reviewers need every row, so it adds code without adding a boundary.

## 3. The generic form API

### 3.1 Paths

All five paths are in the JWT class and under one new prefix, `/api/forms/**`. That prefix is added to `SecurityConfig`'s JWT chain and to the table in security.md §5.

| Path | Does |
|---|---|
| `GET /api/forms/tasks/{taskId}` | The values to render the task's form: the task's form variables (`/task/{id}/form-variables` with the caller's Bearer), merged with the fields the descriptor says the form reads from the record (`draft` when present, else the submitted values), and `{"draft": true\|false}`. |
| `PUT /api/forms/tasks/{taskId}/draft` | Saves a draft. The body is checked against the form schema with missing fields allowed. Record fields go to `save_draft_<name>`. For a form that is not record-backed, the body goes to `/task/{id}/localVariables` as today. |
| `POST /api/forms/tasks/{taskId}` | Submits (section 3.2). |
| `POST /api/forms/processes/{processKey}/start` | Starts the process with the caller's Bearer and `Accept-Language` (section 3.5). Since phase 3 no service sends start fields. |
| `GET /api/forms/cases/{caseId}?form=<formId>` | The read-only values of a closed or running case: the case history's data merged with the record fields that form reads. The caller must pass `canAccessCase`. |

A form that no descriptor lists (vehicle-registration in phase 2) passes straight through: its fields are all engine fields. So the SPA and MCP use one path for every service, and phase 3 changes only descriptors.

### 3.2 Submit (task)

1. Read the task with the caller's Bearer and apply the write precondition in section 2.3 (the assignee, or a candidate of the task whether it is assigned or not): 404 otherwise. An engine that cannot be reached for this lookup or the candidate check answers 502 `engine_failed`. Take `formRef`, `processDefinitionId` and `processInstanceId`. If the task is gone, see section 4.
2. Validate the whole body against the form's full schema `schemas/<form-id>.json`. Answer 400 with the failed rules, in the same shape the engine uses.
3. Identity fields (written by **owner**) may be sent, as the SPA resubmits prefilled values. If one differs from the record, answer 400 `identity_mismatch`. They are never written. This is the check `IdentityValidationListener` makes today.
4. Call `submit_<name>(caseId, operationId = taskId, meta, record fields)`. If the registry fails, answer 503 `registry_unavailable`; nothing has reached the engine. If the engine has already read this task's submission (`facts_` consumed it), the registry refuses with 409 `consumed` and the backend answers 409 `submission_closed` without completing anything (section 4).
5. `POST /engine-rest/task/{id}/complete` with the caller's Bearer and only the descriptor's engine fields. The engine still applies its allowlist and its engine-scope schema.

The review form is the same call: its descriptor has engine fields only (`decision`, `sendBackReason`), and it reads the record fields its Summary shows.

The send-back loop needs nothing extra. The form reopens with the submitted values (or the newer draft), and the next submit overwrites them under the new task id.

### 3.3 Descriptor

The service-builder generates one file per service, `backend/src/main/resources/forms/<service>.yaml`, from `forms/*.md` and the data spec:

```yaml
# Generated from docs/business/services/business-registration. Do not hand-edit.
platform: 1
process: businessRegistration
record: business-applications          # omitted when the service has no case record
start: { engine: [] }
forms:
  business-details:
    record:   [companyName, shareCapital, boardMembers, applicantAge, applicantResidency, additionalFounders]
    identity: [applicantFirstName, applicantLastName, applicantEmail]
    engine:   [pendingAoaDocument, sendBackReason]
    reads:    [companyName, shareCapital, boardMembers, applicantAge, applicantResidency, additionalFounders,
               applicantFirstName, applicantLastName, applicantEmail]
  review-business-registration:
    engine:   [decision, sendBackReason]
    reads:    [companyName, shareCapital, boardMembers, applicantFirstName, applicantLastName, applicantAge, applicantResidency]
```

The generator derives each list as follows:

- **`record`:** the Fields rows whose Default reads `data.<f>` and whose field the data spec marks as written by that form.
- **`identity`:** the fields written by **owner** that the form shows.
- **`engine`:** every other field in the form's Actions `complete-with`.
- **`reads`:** the record and identity fields of the form, plus those in its Summary.

`ConsentCatalog`-style checks at startup refuse three things: a field in two lists, a record field the data spec does not declare, and an engine field that is not in the engine's policy.

**Schemas.**

- `schemas/<form-id>.json` stays the **full** value schema. MCP, the backend and `SubmissionExamplesTest` use it.
- For a record-backed form, the generator also writes `schemas/<form-id>.engine.json`, marked `"x-scope": "engine"`, with only the engine fields. `FormSchemaRegistry` uses that one for its check, so a completion with only engine fields passes `required`.
- `variable-policy.json` shrinks to the engine fields: `business-details` keeps `pendingAoaDocument` and `sendBackReason`, `start` becomes `[]`, and the `identity` section goes.
- The backend gets the files the same way MCP's Dockerfile does. The backend pom adds `cib7/src/main/resources/processes/*/schemas/` and `schemas/core-v1.json` to its classpath, the backend Dockerfile copies them, and `.github/ci/paths.json` adds `cib7/src/main/resources/processes/` and `cib7/src/main/resources/schemas/` to the backend leg (D15).
- The backend adds `com.networknt:json-schema-validator`, the same version as cib7.

### 3.4 Clients

- **SPA:**
  - `TaskDetailView` loads values from `GET /api/forms/tasks/{id}` instead of `getTaskVariables`, and completes through `POST /api/forms/tasks/{id}`. It still sets the assignee first, as today.
  - `SchemaForm`'s draft saving calls the `PUT` path.
  - `ProcessHistoryView` reads `GET /api/forms/cases/{id}?form=`.
  - `ServicesPage` starts through the start path.
  - The form renderer does not change: it still gets a flat `data` map.
  - A new `frontend/src/api/formsApi.ts` replaces the four calls in `camundaClient.ts`.
  - `ConsentPage.tsx` does not change, because the consent status keeps its `details` keys.
- **MCP:**
  - `start_process`, `complete_task` (after its existing claim step) and `save_draft` call the backend paths through `businessRequest` with the caller's Bearer.
  - Local validation stays against the full schema.
  - `query_user_history`, `get_my_profile` and `search_cases` keep reading `/api/cases`. They no longer find the moved fields.
- **Mobile:** unaffected. It reads `/api/public/services`, `/api/cases` and documents, and submits no forms.

### 3.5 Starting a case

- **SPA:** when the user opens a service, `ServicesPage` calls the start path with `{}` and then opens the first task, as it does today. That task is `business-details`, and confirming it is the submit in section 3.2.
- **Assisted start:** `POST /api/backoffice/cases` is unchanged. The backend starts the case as its service account with the owner variables. `Task_RecordApplicant` writes the person's identity into the record from `personSnapshot`, through the `caseOwner` bean. The civil servant then fills in `business-details` as a candidate (section 2.3).
- **MCP:** `start_process` takes no variables for business-registration and answers with the first task's id. The agent then calls `complete_task` with the form values, as the README's flow scenario already does.
- **Mobile:** it starts no cases, so nothing changes.
- **Drafts:** a case that was started but not submitted is a draft, as today. `/api/cases/drafts` lists it, because no user step is completed. Its record has no row, or only a `draft` row after `PUT .../draft`. `DELETE /api/cases/{id}` also deletes that row through `delete_draft_<name>(case_id)`, which refuses a row whose `status` is `submitted`. The row is deleted before the engine instance, so a failed registry call leaves the case in place to retry.
- **Phase 3 (done):** vehicle-registration's start variables went the same way. `age` and `objectId` are record fields of the owner form, with the facts `ownerAdult` and `objectId` (a VIN, not personal data). Its start list is empty, and so is the start path's body.

## 4. Consistency

- **Order:** registry write, then engine step. A start writes no record. The owner's identity is written by the engine's own connector inside the start transaction, so a registry outage fails the start rather than leaving a case without identity.
- **Operation id:** the task id. The registry is idempotent by overwrite until the engine reads the submission: a repeated submit for the same open task stores the latest values under the same `operationId`. `facts_<name>` stamps `facts_operation_id` with the row's `operationId` as it reads it, and from then on `submit_<name>` refuses that operation id with 409 `consumed`, so the values the engine routed on are the values documents and mails read. A send-back opens a new task, so its submit carries a new operation id and is accepted.
- **Retried completion:** the task is gone after a completion whose answer was lost. The backend does not use engine history (security.md §6). It reads the backend's own `CaseHistoryStep` whose `stepId` is the task id (the engine's ingest stores the task id there).
  - If that step is completed, its assignee is the caller and `canAccessCase(caseId)` holds, the backend answers 200 `{"status":"already_submitted"}` and writes nothing. For a record-backed form, the record's `operationId` must also equal the task id.
  - If the step is not recorded yet (the outbox lags), it answers 409 `submission_pending`, and the client reloads the case.
  - Otherwise it answers 404.
  - The review form has no record fields, so its submit makes no registry write, and its retry gets the same `already_submitted`.
- **Two concurrent submits of one task:** both may pass the write precondition. Registry writes that land before the engine reads the facts overwrite each other, and the engine reads whichever row is last, so the engine and the record agree. A write that would land after `facts_` is refused (`consumed`), and the backend answers 409 `submission_closed` and completes nothing. The completion that loses the race gets an engine error and then the `already_submitted` answer. The submits may come from the assignee and a candidate (an assisted case).
- **Document stores are idempotent:** the store and mail steps run in the transaction of the PDF they read (its bytes are transient), so a failed mail retries from the generate step and stores again. The backend's `server-upload` answers the existing attachment for a repeat of the same case and system category (`unique (process_instance_id, system_category)`), so a case keeps one invoice and one B-card.
- **Registry succeeds, engine fails:** the backend answers 502 `engine_failed`. The record says `submitted` while the task is still open, and nothing reads submitted values before the facts connector, which only runs after a completion. A retry repeats both steps. A form reopened meanwhile shows what was sent.
- **Engine succeeds, registry fails:** cannot happen through the backend, because of the order.
- **Facts load fails after completion:** the facts connector is `asyncBefore`, so a registry outage there is a job retry, then an incident in Cockpit, with the record already stored.
- **Direct `/engine-rest` completion of a record-backed form:** it may carry only the engine fields. The facts come from whatever the applicant last submitted through the backend. If nothing was submitted, `facts_` answers 404 and the case gets an incident. That harms only the caller's own case. The backend's validation is never skipped for anything the engine routes on, because the engine routes only on facts derived from validated, submitted rows.

**Acceptance tests (tester):**

- **Retried completion:** two `POST`s for the same task. The second answers `already_submitted`, `submit_` is called once and the engine's `complete` once.
- **Registry committed, then the engine fails:** the engine stub answers 503. The record is `submitted` and the task stays open. A retry completes it, and `operationId` is unchanged.
- **Case outlives its history:** run a case to its end, delete its engine history, and `get_business_applications` still answers with `outcome=approved`.
- **No personal data and no document bytes in variables:** after a full Playwright case (SPA and MCP), `ACT_HI_VARINST` for the instance holds:
  - no variable named after a form-written or owner-written field of the data spec;
  - no value containing the case's company name, applicant email or a board member's personal code (checked by value, not only by name);
  - no `Bytes` variable, and no variable whose value is a PDF;
  - an `additionalFounders` with only party ids.
- **Seeing a task is not the right to work it:** a civil servant who can see an applicant's assigned task gets 404 on its draft and submit paths, and the record is unchanged.
- **The routing fact comes from the record:** a direct `/engine-rest` complete that carries `shareCapital` is refused with 403, and with `{}` the DMN sees the record's value.
- **Negative tests:** a foreign `taskId` gets 404 on every `/api/forms` path; a draft or submit while the review is open gets 404; an identity mismatch gets 400; a forged or anonymous registry token cannot call `submit_` or `facts_`; and `registry_backend` cannot call `update_` or `facts_`.

## 5. What reads the moved variables, and its new source

| Reader | Today | After |
|---|---|---|
| `business-auto-approval` DMN | `applicantAge`, `shareCapital`, `applicantResidency` set by the form | **Facts** from `Task_LoadApplicationFacts`. The input `applicantAge` (integer, compared with 18) becomes `applicantAdult` (boolean), and the decision spec, its examples and the DMN change with it. The residency default moves from the BPMN input mapping into the fact rule. |
| `Gateway_NeedsSignatures`, the multi-instance collection | `additionalFounders` `[{partyId,name,email}]` | The fact `additionalFounders` `[{partyId}]` |
| `Gateway_SendApprovalEmail` | `applicantEmail.contains("@")` | The fact `applicantHasEmail` |
| `ConsentPartiesListener` | Sanitizes the parties list and assigns ids on complete | A new field, `partiesFromRecord=true`: it leaves the parties list alone and still resets the confirmations, `consentRound` and the flags on complete. Without the field it behaves as today, so vehicle-registration is unaffected. |
| `ConsentFlow`, `founder.yaml` | Applicant name, party names and details from variables | `consent.md` gains `**Record:** business-applications`. Details, applicant name fields and party names (looked up by `partyId` in the record's parties list) are record fields, read with `get_<name>`. Party existence and confirmations still come from engine variables. The format version goes from `platform: 3` to `4`, and `ConsentCatalog` reads both. |
| Templates: `business-approval-email`, `business-sendback-email`, `founder-signing-email`, `founder-tracking-email`, `bcard-pdf`, `business-fee-invoice-pdf` (`.json.ftl`) | Variables | `records.get(execution)`. The signing email finds its founder by `founder.prop("partyId")`. |
| Documents `email/business-*.ftl`, `pdf/bcard-extract.ftlh`, `pdf/business-fee-invoice.ftlh`, with their `_es` variants | Variables | `record.<field>`. `DocumentRenderer` puts the case record into the model as `record`, loaded on first access, so documents that do not use it make no call. |
| Shared `applicant-tracking-email.json.ftl`, `approval-email.json.ftl`, `vehicle-*` | vehicle-registration | Unchanged in phase 2 |
| `IdentityFieldRegistry`, `IdentityPopulationListener`, `IdentityValidationListener` | Identity variables per the policy | business-registration's policy loses its `identity` section, so these do nothing for it. The `caseOwner` bean reuses `IdentityFieldRegistry.Source` and `SnapshotIdentity`. |
| `variable-policy.json`, schemas | 11 fields on the form, 4 on start | 2 on the form, none on start, plus the engine-scope schema (section 3.3) |
| `CaseDataAllowlist` → `case_history.data` | Every policy field | It derives from the policy, so it narrows by itself to `pendingAoaDocument`, `sendBackReason` and the system facts. Facts are system variables, are not in the allowlist and never reach the backend. No code change. |
| `ProcessHistoryView` (read-only form) | `case_history.data` | `GET /api/forms/cases/{id}?form=` |
| `CaseSearchController`, MCP `search_cases` | Matches company name in data | No longer matches it. A non-personal case title is decided in phase 3. |
| MCP `query_user_history`, `get_my_profile` | Found `companyName` and the applicant fields in old cases | Find nothing for them. The README's LLM guidance and `mcp-training.md` stop telling the agent to query them, because the form prefills identity. |
| MCP manifest | Start prefill of `companyName`, `boardMembers`, `shareCapital`, `applicantAge` | The start offers no variables; the task fields are unchanged (section 3.5) |
| Statistics | `StatisticsAggregator` reads steps, outcomes and incidents | Unaffected |
| Flow scenario in the README | Completes with variables | Completes with `{}` and a `"record"` block. `FlowScenariosTest` serves it as the `facts_` answer from a stub registry and runs the facts job explicitly. |

BPMN additions, all generated from the README's Flow table:

- `Task_RecordApplicant`: `update_` with the owner fields, synchronous, after the start event.
- `Task_LoadApplicationFacts`: `facts_`, `asyncBefore`, after `Task_SubmitBusinessDetails`.
- `Task_RecordFee`: `update_` with the fee, after `Task_QuoteFee`.
- `Task_RecordOutcome`: `update_` with `outcome=approved`, before the end event.

### 5.1 Document bytes

`feeInvoicePdfBytes` and `bcardPdfBytes` become transient values. The `pdf` bean gains `pdf.transientBytes(base64)`, which returns a transient typed value, and the generate connectors map their output through it. These run with no async boundary between them:

- `Task_GenerateFeeInvoicePdf`, `Task_StoreFeeInvoicePdf` and `Task_SendApprovalEmail`;
- `Task_GenerateBcardPdf` and `Task_StoreBcardPdf`.

The value therefore lives only in that transaction. The generator refuses an async boundary between a transient output and its last reader. A retry after a failure renders the PDF again, because nothing was kept.

This depends on CIB seven 3.0 keeping a transient value from a connector's output mapping across the following tasks in the same transaction. **B0 verified it holds** (`cib7/src/test/java/com/openregistry/engine/TransientPdfTest.java`): a PDF mapped through the helper is read by two later connectors' FreeMarker payloads in the same transaction and is absent from `ACT_RU_VARIABLE`, `ACT_HI_VARINST` and `ACT_HI_DETAIL` afterwards; the same test with `pdf.decode` fails. Phase 2 therefore takes the transient path. The helper is named `pdf.transientBytes(base64)`, not `pdf.transient`, because `transient` is a Java keyword and JUEL resolves bean methods by their Java name. The fallback below is not built:

- the store task returns the attachment id, as today, and only that id is a variable;
- the approval email gets the invoice from a new internal path, `GET /api/internal/documents/{attachmentId}/content`, through `documents.attachment(execution, id)` in its payload template. The backend answers only for an attachment of the calling case.

vehicle-registration's `approvalPdfBytes` and `certificatePdfBytes` follow the same pattern since phase 3.

## 6. Network and security

- **Network:** a new internal network, `registry-backend`, joins only the backend and `domain-registry` (D17 holds, because both have other, non-internal networks). The backend authenticates as the new role `registry_backend` with the token `REGISTRY_BACKEND_TOKEN`, signed with `REGISTRY_JWT_SECRET`.
- **Wiring the role and token:**
  - `deploy/postgres/init/01-databases.sh` creates the role and grants it to `registry_authenticator`.
  - `deploy/domain-registry-token.sh` takes `--role backend`.
  - The backend's `DefaultSecretsGuard` refuses the committed dev token.
  - Both compose files pass the token. On a server it lives in the host's `.env`, and `deploy.sh` refuses to start when it is empty (D14); the deploy workflow does not forward it.
- **Registry client:** the backend's new `RegistryClient` adds the Bearer only on the `registryBaseUrl` origin under `/rpc/`, removes it everywhere else and follows no redirect, as `PersonDirectory` does, with a test of the same shape.
- **What it reopens.** It reverses written rules, with the reason recorded in the same change:
  - security.md §9 says "the backend and Patchbay have no network to it"; Patchbay still has none.
  - `domain-registry/README.md` says "The backend does not reach it".
  - security.md §5 and `docs/architecture.md` § Networks/Domain registry show only `registry_engine`.
  - The CLAUDE.md architecture diagram does not show the backend's registry call.

  The backend still **serves** no registry: `theBackendServesNoRegistry` keeps passing, because the new paths are under `/api/forms`. The backend stays domain-agnostic: it reads descriptors and schemas, and its registry calls are named from the descriptor's `record` entity.
- **Rule 2 in the new path:** client values are checked four times: by the backend against the full schema; by the registry's SQL for types, lengths and unknown fields; by the engine's allowlist and engine-scope schema on the forwarded completion; and as derived facts that never take a client value directly. Identity fields cannot be written by a form at all. `caseOwner` and `records` join `ReservedBeansPlugin.RESERVED_NAMES`, with `BeanExposureTest` and `ReservedBeansPluginTest` updated. `records` only ever looks up the calling execution's own case: it takes `execution`, never a key.
- **Personal data still in engine variables after phase 2:**
  - `initiator` and `assistedBy` (usernames).
  - On an assisted case, `onBehalfOf`, `applicantCode` and `personSnapshot`, which holds the name, contacts and personal code. They hold personal data for every service, and they move in a separate issue after phase 3.
  - `completedBy` (the civil servant's name).
  - `sendBackReason`: free text the reviewer writes, or a co-founder's or owner's own rejection reason after a fixed prefix that names no one.
  - `pendingAoaDocument.filename`.

  Rendered names and emails pass through Patchbay in `mail-send` payloads, and its call log is a demo exemption. History written before the change goes with the fresh volume.

## 7. Work plan

Order: B0, then A1, then B1 and B2, then B3 and B4, which must land in the same commit as A2 to A4 because the pack checks read the new formats, then B5, B6 and C1, then D1. Until A4 has run, B3 and B4 are proven on the fixtures in `domain-registry/test/fixtures` and on test resources, not on business-registration.

**Readers of the changed formats**, each extended in B3 or B4:

- cib7: `DomainRegistrySpecsTest`, `PackIntegrationTest` (the new functions, `records`, `caseOwner`), `VariablePolicyFilesTest`, `FormSchemaRegistryTest` (`x-scope`), `FlowScenariosTest` (the `record` block, a stub registry), `SubmissionExamplesTest` (still against the full schema), `TemplateExamplesTest` (a stub record), `PackConformanceTest`, `CaseDataAllowlistTest` and `IdentityFieldRegistryTest`.
- backend: `ConsentCatalogTest` (`platform: 4`), `FeeCatalogTest` (`version`), `ServiceSpecsTest`, and a new `FormDescriptorsTest` that checks each descriptor against its schemas and data spec.

**Process-modeller** (spec and service-builder; the architect reviews A1)

- **A1.** The format changes, in the same change as their readers: `docs/service-files.md` gets the case-record kind, the `list` type, Written by, Facts, the six case-record functions, the descriptor, the `x-scope: engine` schema, the `**Record:**` line in `consent.md`, the payment `version`, the transient PDF output (or the fallback, per B0), and the `records` and `caseOwner` beans in "What templates and documents see". The service-builder skill's steps 9, 9a and 9b, the consent step and the payment step change to match, and a new step writes the descriptor. Verify by reviewing the skill against `test-books.sql` and the new fixture.
- **A2.** Write `data/business-applications.md` (section 2.1).
- **A3.** Spec edits:
  - The README: the Flow with the four new tasks, Process variables, the Variable write policy (start empty, form with 2 fields, no identity section), the State fee version, the flow scenario with a `record` block, and the LLM guidance.
  - `forms/business-details.md`: identity fields read-only from the record, the submission examples unchanged since they run against the full schema.
  - `forms/review-business-registration.md`.
  - `consent.md` with `**Record:**`.
  - The service tasks `send-founder-signing-email.md`, `send-founder-tracking-email.md`, `send-business-approval-email.md`, `send-business-sendback-email.md`, `generate-bcard-pdf.md` and `generate-business-fee-invoice-pdf.md`.
  - New service-task specs for the four record tasks.
  - `decisions/business-auto-approval.md`: the input `applicantAdult` (boolean), its rules and its examples.
  - The service tasks `store-bcard-pdf.md` and `store-business-fee-invoice-pdf.md`, and the two generate tasks, for the transient output (or the fallback).
- **A4.** Run `/service-builder business-registration`. It rewrites:
  - `domain-registry/db/migration/V1.2__business_applications.sql`
  - `business-registration.bpmn` and `.dmn`
  - `variable-policy.json` (no start entries), `schemas/business-details.json`, `schemas/business-details.engine.json` and `schemas/start.json` (removed)
  - `business-details.form` and `review-business-registration.form`
  - the six payload templates
  - `backend/src/main/resources/forms/business-registration.yaml`, `consent/founder.yaml` and `payment/business-registration.yaml`
  - `build/mcp-service.json`, `mcp-training.md` and `services.json`
  - the README's mermaid block

  The generator does not write the hand-designed documents under `cib7/src/main/resources/documents/` (`email/business-*.ftl`, `pdf/bcard-extract.ftlh` and `pdf/business-fee-invoice.ftlh`, each with `_es`). The process-modeller edits them by hand in the same change to read `record.<field>`. Verify with `mvn -f cib7/pom.xml test -Dgroups=pack`, `mvn -f backend/pom.xml test -Dgroups=pack`, `cd frontend && npm test -- --run src/pack`, and `sh domain-registry/test/run-tests.sh`.

**Programmer-backend** (cib7, backend, mcp, domain-registry, compose)

- **B0 (first).** Verify CIB seven 3.0's transient values with an engine test: an http-connector output mapped through a transient typed value is read by a second connector task and by a FreeMarker payload in the same transaction, and afterwards it is absent from `ACT_RU_VARIABLE` and `ACT_HI_VARINST`. Record the result in section 5.1. It decides whether A1, B3 and B4 carry `pdf.transientBytes` or the fallback. Verify with `mvn -f cib7/pom.xml test -Dtest=<the new test>`.
- **B1.** In `V1__baseline.sql`: the `list` type in `data.check_row` and the shared case-record helpers. Add the fixture `test/fixtures/test-cases.sql`, written as the generator writes a case record, and tests in `registry_test.sql` and `run-tests.sh` covering the list checks, the draft and submit cycle, party ids, facts of submitted values only, and each role's refusals. Verify with `sh domain-registry/test/run-tests.sh`.
- **B2.** The role, network and token (section 6): `deploy/postgres/init/01-databases.sh`, `docker-compose.yml`, `deploy/docker-compose.yml`, `deploy/domain-registry-token.sh`, `deploy.sh` and the deploy workflow. Verify with `docker compose config`, a fresh `docker compose down -v && up --build`, and a `curl` with the backend token calling `submit_` (200) and `facts_` (401 or 403).
- **B3.** Backend:
  - `forms/` package: the descriptor loader, schema validation, and `FormsController` with the five paths.
  - An engine client that forwards the caller's Bearer.
  - `RegistryClient`.
  - The `SecurityConfig` chain for `/api/forms/**`.
  - `ConsentCatalog` and `ConsentFlow` reading from the record.
  - `DraftCaseController` deleting the draft row (section 3.5).
  - With the B0 fallback only: `GET /api/internal/documents/{attachmentId}/content`, refused for another case's attachment.
  - The fee quote returning `version`.
  - The pom and Dockerfile changes for the schemas.
  - `paths.json`.

  Verify with `mvn -B -f backend/pom.xml verify`, with tests for every path's 404 on a foreign task, the two acceptance tests in section 4 against a stub registry and a stub engine, and `ApiEndpointClassesTest` covering `/api/forms`.
- **B4.** Engine:
  - The `records` bean (lookup by `execution.processInstanceId` with `REGISTRY_TOKEN`, through the same credential rules as `OutboundCredentialsInterceptor`).
  - The `caseOwner` bean.
  - `DocumentRenderer` providing `record`.
  - `ConsentPartiesListener` with `partiesFromRecord`.
  - `FormSchemaRegistry` and `VariablePolicyRegistry` handling `x-scope: engine`.
  - `RESERVED_NAMES`.
  - `pdf.transientBytes`, or the fallback's `documents.attachment` (per B0).

  Verify with `mvn -B -f cib7/pom.xml verify`, including `BeanExposureTest`, `ReservedBeansPluginTest`, `DocumentRendererTest`, `ConsentPartiesListenerTest` (both modes), `CaseDataAllowlistTest` and `SnapshotIdentityTest`.
- **B5.** MCP: point `start_process`, `complete_task` and `save_draft` at the backend paths, and update the tool descriptions. Verify with `cd mcp && npm run format:check && npm run lint && npm run typecheck && npm test -- --run`.
- **B6.** Docs:
  - `docs/security.md` §2 (identity), §5 (`/api/forms` and the domain registry roles) and §9.
  - `docs/architecture.md` (networks, request flow).
  - `domain-registry/README.md`, `docs/cib7.md`, `docs/frontend.md` and `docs/mcp.md`.
  - The CLAUDE.md architecture block.

**Programmer-frontend**

- **C1.** `formsApi.ts`, `TaskDetailView`, `SchemaForm` drafts, `ProcessHistoryView` and `ServicesPage` (section 3.4), with their tests. Verify with `cd frontend && npm run format:check && npm run lint && npm run typecheck && npm test -- --run && npm run build`.

**Tester**

- **D1.** The acceptance and negative tests in section 4, in the backend and registry suites, plus an extended Playwright business-registration journey (SPA, with co-founders and a send-back) that ends with the `ACT_HI_VARINST` check. Verify with `cd e2e && npm test` against a fresh local stack.
