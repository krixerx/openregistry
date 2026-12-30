---
name: service-builder
description: |
  Generate or modify a CIB seven business service from its markdown spec under
  docs/business/services/<service>/. Reads README.md, forms/*.md, service-tasks/*.md,
  and decisions/*.md; emits BPMN, DMN, FreeMarker payload templates, Camunda
  forms (.form) with their texts, registry entries, MCP manifest + LLM training markdown for the
  /mcp microservice, and a regenerated mermaid diagram. Use when asked to "build
  the service", "generate from the spec", "scaffold a new service", "regenerate
  the BPMN", "regenerate the MCP manifest", or after editing any file under
  docs/business/services/.
allowed-tools:
  - Read
  - Write
  - Edit
  - Glob
  - Grep
  - Bash
  - AskUserQuestion
---

# /service-builder — spec-first CIB seven service generator

This skill turns a service's markdown spec into running code. The analyst owns
the markdown under `docs/business/services/<service>/`; everything else is
generated. The goal is that **regenerating the same spec produces the same
output**, so modifications work by editing the spec and re-running.

## Where you run

The skill writes into the modules that read each file (the paths in § 2;
`docs/service-files.md` lists them all). `<tools>` is `scripts/` (run
`npm ci` there once). Check the result with the checks of the service files,
`mvn -f cib7/pom.xml test -Dgroups=pack && mvn -f backend/pom.xml test
-Dgroups=pack` and `cd frontend && npm test -- --run src/pack`, or with the
full module suites.

**Languages.** Read `openregistry.languages` from
`cib7/src/main/resources/application.yaml` before writing any text: `en` is
always in it and the first entry is the default. The backend's
`application.yaml` and `languages` in `frontend/public/content/catalog.json`
hold the same list in the same order (`LanguagesAgreeTest` fails when they
differ), so a new language is added in all three places. `<lang>` below is
each of these languages. Write every service text in every one of them, the `es` texts with the
`spanish-ui-text` skill and the `ar` texts with `arabic-ui-text`. Keep the
same keys as `en`, except that Spanish needs a `_many` form wherever `en`
has `_one` and `_other`. Translations other than `en` are drafts for a
native reviewer; say so in the report.

Two reference services, both complete specs (README, `forms/`,
`service-tasks/`, `decisions/`, `data/` or `consent.md`, `build/`); read
both before generating a new service:

- **`vehicle-registration`** — a registry lookup, a DMN, co-owner
  signatures (multi-instance subprocess), a reminder timer, a state fee
  with payment, two PDFs.
- **`business-registration`** — the same shape with a file upload,
  co-founder signatures and a different issuing authority.

| | vehicle-registration | business-registration |
|---|---|---|
| Spec | [`README.md`](../../../docs/business/services/vehicle-registration/README.md) | [`README.md`](../../../docs/business/services/business-registration/README.md) |
| BPMN | [`vehicle-registration.bpmn`](../../../cib7/src/main/resources/processes/vehicle-registration/vehicle-registration.bpmn) | [`business-registration.bpmn`](../../../cib7/src/main/resources/processes/business-registration/business-registration.bpmn) |
| DMN | [`vehicle-auto-approval.dmn`](../../../cib7/src/main/resources/processes/vehicle-registration/vehicle-auto-approval.dmn) | [`business-auto-approval.dmn`](../../../cib7/src/main/resources/processes/business-registration/business-auto-approval.dmn) |
| Forms | [`owner-vehicle.form`](../../../cib7/src/main/resources/processes/vehicle-registration/owner-vehicle.form), [`vehicle-review.form`](../../../cib7/src/main/resources/processes/vehicle-registration/vehicle-review.form) | [`business-details.form`](../../../cib7/src/main/resources/processes/business-registration/business-details.form), [`review-business-registration.form`](../../../cib7/src/main/resources/processes/business-registration/review-business-registration.form) |
| Service tasks | [`service-tasks/`](../../../docs/business/services/vehicle-registration/service-tasks/) | [`service-tasks/`](../../../docs/business/services/business-registration/service-tasks/) |
| MCP manifest | [`build/mcp-service.json`](../../../docs/business/services/vehicle-registration/build/mcp-service.json) | [`build/mcp-service.json`](../../../docs/business/services/business-registration/build/mcp-service.json) |
| MCP training | [`build/mcp-training.md`](../../../docs/business/services/vehicle-registration/build/mcp-training.md) | [`build/mcp-training.md`](../../../docs/business/services/business-registration/build/mcp-training.md) |

Cross-service artifacts:

- Aggregated MCP index: [`docs/business/services/build/services.json`](../../../docs/business/services/build/services.json)
- Mermaid generator: [`scripts/bpmn-to-mermaid.mjs`](../../../scripts/bpmn-to-mermaid.mjs)

[`docs/adding-a-service.md`](../../../docs/adding-a-service.md)
explains the human workflow around this skill.

---

## 1. Inputs — the spec contract

A service folder looks like:

```
docs/business/services/<service>/
├── README.md                  required — flow, roles, variables, trade-offs
├── forms/
│   └── <form-id>.md           one per user task
├── service-tasks/
│   └── <task-id>.md           one per integration / service task
└── decisions/
    └── <decision-id>.md       one per DMN (optional)
```

Templates for each file live under [`spec-template/`](spec-template/) — copy
them to seed a new service. The required fields each file must define are
documented inside the templates. If a spec is missing a required field, **stop
and ask** rather than guessing.

---

## 2. Outputs — files the skill writes

| Source file | Generated file(s) |
|---|---|
| `<service>/README.md` (flow section) | `cib7/src/main/resources/processes/<service>/<service>.bpmn` |
| `<service>/decisions/<id>.md` | `cib7/src/main/resources/processes/<service>/<id>.dmn` |
| `<service>/service-tasks/<id>.md` with payload-template body | `cib7/src/main/resources/templates/<id>.json.ftl` |
| `<service>/forms/<id>.md` | `cib7/src/main/resources/processes/<service>/<id>.form` (a Camunda form holding the form model v1 and its texts in every language; § 8.0) |
| Every `<service>/README.md` § Catalog | `frontend/public/content/catalog.json` and `frontend/public/content/locales/<lang>/catalog.json` (catalog format v1; § 8.1) |
| Every `name=` in every generated BPMN | `frontend/public/content/locales/<lang>/names.json` (display names; § 8.1) |
| `<service>.bpmn` after regeneration | mermaid block inside `<service>/README.md` |
| `<service>/README.md` (variables + forms) + `<service>/forms/*.md` | `<service>/build/mcp-service.json` (MCP manifest: texts and offered fields; § 11) |
| `<service>/README.md` + form audiences | `<service>/build/mcp-training.md` (LLM training markdown; § 11) |
| Every `<service>/build/mcp-service.json` across every service | `docs/business/services/build/services.json` (aggregated MCP index; § 11) |
| `<service>/forms/*.md` (Actions `complete-with`) + `<service>/README.md` (§ Variable write policy) | `cib7/src/main/resources/processes/<service>/variable-policy.json` (client-writable variables per start and per form; docs/security.md rule 2; plus `identity`: variable to `givenName`, `familyName`, `fullName` or `email` from the README's **Identity** line, and `completedBy` from its **Completed by** line; with a case record `record: <entity>`, only engine fields and no `identity`) |
| `<service>/forms/*.md` + the case record `<service>/data/<entity>.md` | `backend/src/main/resources/forms/<service>.yaml` (form descriptor: which field goes to the record, which to the engine; step 9d) |
| `<service>/consent.md` | `backend/src/main/resources/consent/<purpose>.yaml` (co-signing descriptor, `platform: 3`, or `4` with a `**Record:**` line; step 9c) and the error overrides `<purpose>.errors.<code>` in `frontend/public/content/locales/<lang>/consent.json` |
| Every `<service>/README.md` § Documents | `document-service/src/main/resources/documents.json` (`platform: 3`, `categories: { <name>: { by: applicant \| system } }`, without the core's `generated-certificate`; read by `DocumentCategories` in the document service) and the labels as `documents.<category>` in `frontend/public/content/locales/<lang>/catalog.json`; the `generated-certificate` row's label is the certificate's name and becomes `certificates.<processKey>` there instead |
| `<service>/README.md` § State fee | `backend/src/main/resources/payment/<service>.yaml`: `platform: 4`, `process`, `service` (fee name), `recipient`, `currency`, `invoice` (the Invoice row: the category of the PDF the invoice link opens), `version` (the table's Version row, quoted text; left out without one), and `amount: { flat: N }` or `amount: { tiers: { variable, below: [{limit, amount}, ...] ascending, otherwise } }`; read by the backend's `FeeCatalog` |
| `<service>/data/<entity>.md` | `domain-registry/db/migration/V1.<n>__<entity>.sql` (table, seed, API functions and grants, part of the domain registry's V1 baseline; for a case record the six case-record functions instead; step 9b) |
| `<service>/forms/<id>.md` (Fields `Validation`, Conditional rules) | `cib7/src/main/resources/processes/<service>/schemas/<id>.json`, `schemas/<id>.engine.json` for a record-backed form, and `schemas/start.json` (value rules the engine and the backend enforce on every client; step 9a) |

The three `build/`-typed outputs above are the contract with the `mcp/` Node
sidecar: `mcp/Dockerfile` copies
`docs/business/services/` into the image and the loader walks every `<service>/build/mcp-service.json + mcp-training.md`
pair. See [`mcp/src/services/manifest.ts`](../../../mcp/src/services/manifest.ts)
for the consumer side.

**Deployment convention:** each service's BPMN, DMN and `.form` files go into their own
`cib7/src/main/resources/processes/<service>/` folder (folder name = spec
folder name). `ServiceDeployments.java` turns every folder into ONE named
engine deployment at startup — that's what makes per-service versioning,
per-service rollback, `decisionRefBinding="deployment"` and `formRefBinding="deployment"` work. Never emit
resources into the flat `processes/` root, and never put one service's DMN
into another service's folder.

Everything outside this list is hand-written platform code — don't touch it.
In particular: **do not edit** anything under `cib7/src/main/java/`,
`frontend/src/api/`, `frontend/src/pages/`, `deploy/`, `pdf-renderer/`,
`mcp/src/`, `docker-compose*.yml`, or `application.yaml` from this skill.

---

## 3. Workflow

Run these in order. For modifications, the algorithm is the same — the
generated files get rewritten in place; idempotent runs are a no-op.

1. **Locate the service.** If invoked with a service name, use it. Otherwise
   ask: "Which service?" with one option per folder under
   `docs/business/services/`.
2. **Read every spec file** in the service folder. Build an in-memory model:
   process id (camelCase = folder name in kebab transformed; usually written
   explicitly in the README), start event, nodes (user tasks, service tasks,
   business rule tasks, gateways, boundary events, end events), sequence
   flows with conditions and defaults, process variables, FreeMarker payload
   templates.
3. **Validate** against [§ 4](#4-validation-rules). On failure, list every
   violation in one message and stop — don't generate partial output.
4. **Emit BPMN** at `cib7/src/main/resources/processes/<service>/<service>.bpmn` using
   the patterns in [§ 5](#5-bpmn-authoring-patterns). Include BPMNDI layout
   bounds so Cockpit can render the diagram; pack them on a horizontal
   waterline (y=160, x advances by 140 per task) and let the modeller adjust
   later if needed. Don't try to be clever — readable lanes beat dense lanes.
5. **Emit DMN** for each `decisions/<id>.md` at
   `cib7/src/main/resources/processes/<service>/<id>.dmn` using the pattern in
   [§ 6](#6-dmn-authoring-patterns): a decision table, or for
   `` **Kind:** `literal` `` one literal expression. Every DMN **must** carry
   `camunda:historyTimeToLive` matching the BPMN's TTL.
6. **Emit FreeMarker payloads** for each `service-tasks/<id>.md` that
   declares a `payload-template:` body — write
   `cib7/src/main/resources/templates/<id>.json.ftl`. Inline payloads
   (short, no template marker) go inside the BPMN as `<camunda:inputParameter
   name="payload">…</camunda:inputParameter>` instead.
7. **Emit the forms.** Each `forms/<id>.md` becomes
   `cib7/src/main/resources/processes/<service>/<id>.form`: map the spec to
   the form model v1 as [§ 8.0](#80-form-files) says, then write that model
   into a Camunda form as `docs/service-files.md` § Form files lays out
   (built-in form-js component types only, every other key in `openregistry`,
   the editor defaults written out), with the form's texts in every declared
   language under `openregistry.texts`. The user task names it with
   `camunda:formRef="<id>" camunda:formRefBinding="deployment"`. No React
   code and no file under `frontend/` is written for a form.
8. **Emit the MCP service manifest.** Write
   `<service>/build/mcp-service.json` following the schema in
   [§ 11.1](#111-mcp-servicejson): the texts and, per form, the offered
   fields with their descriptions (from the Fields table's meaning column).
   The value rules are not repeated; the sidecar takes them from the form
   schemas step 9 writes.
9. **Emit the variable write policy** at
    `cib7/src/main/resources/processes/<service>/variable-policy.json`:
    ```json
    {
      "$comment": "Generated from docs/business/services/<service>. Do not hand-edit.",
      "processDefinitionKey": "<process id>",
      "start": ["<names>"],
      "forms": { "<form-id>": ["<names>"] }
    }
    ```
    Derivation rule: a form's list is the union of the variable names in
    every `complete-with` cell of its `forms/<id>.md` Actions table, plus the
    `writeTo` variable of each required document; `start` is the property
    list of the MCP start `variables` schema (step 8). Then apply the
    README's "Variable write policy" section, which is the source of truth
    for the result and lists any SPA-only fields. Never list a config bean
    name (`ReservedBeansPlugin.RESERVED_NAMES`), `initiator`, a DMN output, a
    connector output, consent or payment state, or a decision on an
    applicant form or the start. Identity fields may appear on the applicant
    form only when `IdentityFieldRegistry` binds them for this process (the
    listener rejects a changed value). `VariableWritePolicyFilter` enforces
    the file; a service without one accepts no client variables at all.

    **With a case record** (a `data/<entity>.md` of kind case record, step
    9b), the policy gains `"record": "<entity>"` after
    `processDefinitionKey`, and the lists shrink to what reaches the engine:
    - `start` is `[]`: the case starts with no data. A start variable that
      is a record field is a spec gap; stop and ask.
    - A **record-backed form** (one whose fields the data spec marks
      `Written by` form `<form-id>`) lists only its **engine fields**: its
      `complete-with` names minus its record fields and minus its identity
      fields (the owner-written fields it shows). Those two go to the
      record through the backend (step 9d), never to a variable.
    - There is no `identity` section: the engine writes the owner's name and
      email into the record (`Task_Record<…>` with the `caseOwner` bean), so
      `IdentityFieldRegistry` binds nothing for the service. The README's
      **Identity** line is then left out, and the Fields table's `identity`
      validation means "read-only, from the record".
    - A form that writes no record field is unchanged (the review form).

    **Identity and "completed by"** (README, under the Variable write
    policy table):
    - `**Identity** ...: <variable> = given name | family name | full name | email`
      becomes `"identity": {"<variable>": "givenName" | "familyName" | "fullName" | "email"}`.
      `full name` is the account's given and family name joined by one
      space; prefer one `fullName` variable over a given/family pair when
      the service only shows or prints the name.
    - `**Completed by** ...: <variable> on <form-id> = full name | email | user id`
      becomes `"completedBy": {"<form-id>": {"<variable>": "fullName" | "email" | "userId"}}`
      The engine (`CompletedByListener`) sets the
      variable from the signed-in user who completes that form's task,
      e.g. the registrar who approves. Such a variable is in **no** list of
      the policy, no form's Actions table, no MCP `fields` or `notOffered`
      and no value schema: `VariablePolicyRegistry` refuses a policy that
      lists it as writable anywhere, so a client that sends it gets 403.
      A form shows it, when needed, as a read-only summary row of a later
      task, and documents read it like any case variable.
    - `**Case number**: <PREFIX>, <width> digits` (README, same place)
      becomes `"caseNumber": {"prefix": "<PREFIX>", "width": <width>}`
      (prefix `[A-Z][A-Z0-9-]{0,9}`, width 1-12). At
      start the engine takes the next value of the process's counter and
      sets it as the business key and as the variable `caseNumber`
      (`ER000042`). `caseNumber` is never writable (reserved), a client may
      send no `businessKey` at start (403), and the number is unique and
      increasing, not gapless (a failed start leaves a gap). BPMN,
      templates and documents read `${caseNumber}` like any variable; the
      SPA and back office lists show the business key. A service without
      the line keeps a null business key.
9a. **Emit the value schemas** at
    `cib7/src/main/resources/processes/<service>/schemas/<form-id>.json`, one
    per form whose Fields table has a writable field, plus `schemas/start.json`
    when the policy's `start` list is non-empty (delete a `start.json` left
    over from an earlier run when it is empty). The `<form-id>.json` schema
    is always the form's **full** value schema, record fields included: the
    backend checks a submission against it, and the MCP sidecar and
    `SubmissionExamplesTest` read it. A record-backed form also gets
    `schemas/<form-id>.engine.json`: the same object with `"x-scope":
    "engine"` after `x-form`, only the policy's fields for the form in
    `properties`, `required` and the `allOf` rules whose `if` and `then`
    name only engine fields (the others are left out), and `$comment`
    `Generated from docs/business/services/<service>/forms/<id>.md (engine
    fields). Do not hand-edit.` `FormSchemaRegistry` checks completions
    against it, so a completion with only engine fields passes `required`. Each is a JSON Schema
    2020-12 object over the submitted variable values (a `Json` variable as
    its parsed value):
    ```json
    {
      "$schema": "https://json-schema.org/draft/2020-12/schema",
      "$comment": "Generated from docs/business/services/<service>/forms/<id>.md. Do not hand-edit.",
      "x-process": "<process id>",
      "x-form": "<form-id>",
      "type": "object",
      "properties": { "<name>": { } },
      "required": ["<name>"]
    }
    ```
    Map each writable field's `Validation` cell with this vocabulary and
    nothing else (an unmapped phrase is a spec gap: stop and ask):

    | Validation phrase | Schema |
    |---|---|
    | `non-empty` | `{"$ref": "<core>#/$defs/nonBlank"}` |
    | `non-empty, max N chars` | `nonBlank` plus `"maxLength": N` in an `allOf` |
    | `integer A..B` | `{"type": "integer", "minimum": A, "maximum": B}` |
    | `number >= N` | `{"type": "number", "minimum": N}` |
    | `number A..B` | `{"type": "number", "minimum": A, "maximum": B}` (a decimal; the form field takes `decimal: true`) |
    | `boolean` | `{"type": "boolean"}` (the variable type is `Boolean`) |
    | `one of a, b, c` | `{"enum": ["a", "b", "c"]}` |
    | `one of a, b or empty` | `{"enum": ["a", "b", ""]}` (no answer yet is `""`, not a value of its own) |
    | `date` | `{"$ref": "<core>#/$defs/isoDate"}` (`YYYY-MM-DD`, a real month and day) |
    | `date or empty` | `{"$ref": "<core>#/$defs/isoDateOrEmpty"}` |
    | `time HH:MM` | `{"$ref": "<core>#/$defs/time24"}` (00:00 to 23:59) |
    | `time HH:MM or empty` | `{"$ref": "<core>#/$defs/time24OrEmpty"}` |
    | `email` | `{"$ref": "<core>#/$defs/email"}` |
    | `email or empty` | `{"$ref": "<core>#/$defs/emailOrEmpty"}` |
    | `personal code (EE)` | `{"$ref": "<core>#/$defs/personalCodeEE"}` |
    | `vehicle VIN` | `{"$ref": "<core>#/$defs/vin"}` |
    | `list of contacts` | `{"type": "array", "items": {"$ref": "<core>#/$defs/contact"}}` |
    | `list of {f1, f2}, min N` | array of objects with exactly those properties (all required, `additionalProperties: false`), `minItems: N`, each property per its own phrase |
    | `..., max N items` (after a list phrase, e.g. `list of {f1, f2}, min 1, max 5 items`) | adds `"maxItems": N` to the array |
    | `number A..B or null` (an `optional` number column) | `{"anyOf": [{"type": "null"}, {"type": "number", "minimum": A, "maximum": B}]}` |
    | `...; <col> = row position` (after a list phrase; the form's `table.orderColumn`) | the array gets `"prefixItems": [{"allOf": [<item schema>, {"properties": {"<col>": {"const": 1}}}]}, …]` (the item schema repeated inline: only core `$ref`s are allowed) up to its `maxItems` and `"items": false` (in 2020-12 `items` does not apply to the prefix) |
    | `...; at least one row with <col> = v` (after a list phrase) | `"contains": {"properties": {"<col>": {"const": "v"}}, "required": ["<col>"]}` on the array |
    | a list column shown only `when` another column of the row holds | the column's base rule without the non-empty part in `properties` (e.g. `{"type": "string", "maxLength": 100}`), and in the item an `allOf` `if` (that column) / `then` (its full rule, required) / `else` (`{"const": ""}`) |
    | `pending upload or null` | `{"$ref": "<core>#/$defs/pendingUploadOrNull"}` |
    | `cleared to ""` | `{"const": ""}` |
    | `identity` | leave out: `IdentityValidationListener` checks it against Keycloak, or with a case record the backend checks it against the record |
    | `completed by` | never a field: see "Completed by" above (step 9) |

    The form has `date` and `time` inputs (and `date`/`time` row columns)
    that send exactly the formats of the date and time phrases. "not in the future" becomes `max: "today"` on the form field
    (a UX check on the device's date) and, where it must hold, a FEEL
    decision after submit (the schema cannot read the clock). A row column of a `list of {...}` phrase
    takes the same phrases (`startTime` as `time HH:MM`).
    `<core>` is `https://companylab.ai/schemas/core/v1.json`, the shared
    definitions in `cib7/src/main/resources/schemas/core-v1.json` (platform
    code, never emitted by this skill). Fields with Required `yes` go into
    `required`; `no (form: yes)` means the form insists but another client
    (the MCP agent) does not send it yet, so it stays out of `required`. Each row of the form's "Conditional rules" section becomes an
    `if`/`then` (collect several in an `allOf`). A field shown
    only `when` a condition on other fields holds gets one `if` (that
    condition) / `then` (its own rule, required) / `else` (`{"const": ""}`,
    or the type's empty value: `false`, `[]`, `null`), so the engine both
    insists while shown and refuses a stale value while hidden; a
    condition on a process variable or on the device clock
    (`olderThanHours`) has no engine `if` and the field stays optional in
    the engine. A form `rules[]` entry with a message mirrors a
    Conditional-rules row; its `field` must be constrained by that row's
    `then`/`else`. `start.json` uses
    `"x-form": "start"`, the same property rules as the applicant form for
    the start variables, and no `required` (the SPA starts with no
    variables). `VariableWritePolicyFilter` enforces the files through
    `FormSchemaRegistry` and answers 400 with the failed rules.
9b. **Emit the registries** for every `<service>/data/<entity>.md`. The
    domain registry (`domain-registry/`, PostgREST over its own database)
    serves them; never write Java or a backend file for a registry. Each
    entity is one generated SQL file in the domain registry's V1 baseline,
    `domain-registry/db/migration/V1.<n>__<entity>.sql`, beside the
    hand-written `V1__baseline.sql` (schemas `data` and `api`, the shared
    checks `data.check_row` and `data.check_increment`). `<n>` is the next
    free number the first time an entity is generated and stays the
    entity's number after that. A later spec change **rewrites the file in
    place**: the registry has no upgrade migrations, so a changed file
    needs a fresh database (`docker compose down -v`); say so in the
    summary. `domain-registry/test/fixtures/test-books.sql` is a complete
    example of the output with every operation.

    **Names.** The entity id is `[a-z][a-z0-9-]*`; its SQL name is the id
    with `-` turned into `_` (`test-books` → `test_books`), used for the
    table `data.<name>` and the functions `api.<op>_<name>`. Field names
    are camelCase in the spec and in every JSON answer; the column is
    their snake_case (`fuelType` → `fuel_type`). The spec has no **Table:**
    line any more; one found is a leftover to delete.

    **The file**, in this order, with the header
    `-- Generated from docs/business/services/<service>/data/<entity>.md by
    the service-builder skill (step 9b). Do not hand-edit: ...`:
    1. `CREATE TABLE data.<name>`: one column per field, string →
       `varchar(maxLength or 255)`, integer → `integer`, number →
       `double precision`, boolean → `boolean`; `NOT NULL` for every field
       the spec marks required or key, nullable otherwise;
       `PRIMARY KEY (<key column>)`.
    2. `data.<name>_json(v data.<name>) RETURNS jsonb` (`LANGUAGE sql
       STABLE SET search_path = ''`): `jsonb_build_object` of every field
       under its camelCase name, then every derived field. The one derived
       rule, "years since `<integer field>`", is
       `CASE WHEN v.<col> IS NULL THEN NULL ELSE greatest(0,
       extract(year FROM current_date)::integer - v.<col>) END`.
    3. One `api` function per Operations row, each `SECURITY DEFINER SET
       search_path = ''`, qualifying every name (parameters by function
       name, `lookup_<name>.<key>`, so a parameter never shadows a column;
       never name a plpgsql variable `found`):
       - **list** → `api.list_<name>() RETURNS jsonb`, `LANGUAGE sql
         STABLE`: `COALESCE(jsonb_agg(data.<name>_json(v) ORDER BY <list
         order>, <key>), '[]'::jsonb)` over the first 1000 rows in that
         order.
       - **lookup by `<key>`** → `api.lookup_<name>(<key column> <text |
         integer | double precision | boolean>) RETURNS jsonb`, plpgsql
         `STABLE`: the row's JSON, or `RAISE SQLSTATE 'PT404' USING
         MESSAGE = 'not_found'` (PostgREST answers 404 with that body).
       - **upsert by `<key>`** → `api.upsert_<name>(<key column> <type>,
         "row" jsonb) RETURNS jsonb`: `data.check_row(row, '<fields as
         {"<field>": {"type": ..., "maxLength": N}}>')` (unknown field,
         wrong type, too long → 400 `invalid_row`); a key out of its
         `maxLength` → 400 `invalid_key`; a `row` key field that differs
         from the key → 400 `invalid_row`. Then the loop of the fixture:
         `UPDATE` setting each field to `CASE WHEN row ? '<field>' THEN
         <typed value> ELSE <column> END`, else `INSERT`, retrying on
         `unique_violation`; a `not_null_violation` or `check_violation`
         → 400 `invalid_row`. Answers the stored row's JSON.
       - **increment `<field>`** → `api.increment_<name>(<key column>
         <type>, "by" integer) RETURNS jsonb`: `data.check_increment(by)`
         (1 to 1000, else 400 `invalid_increment`), then one `UPDATE ...
         SET <col> = COALESCE(<col>, 0) + step ... RETURNING *`: the row
         lock queues parallel increments, so two cases never get the same
         number. No row → 404 `not_found`. Answers the row's JSON.
    4. `COMMENT ON FUNCTION` per API function: a title line, then what it
       returns and its refusals.
    5. Grants, every time in full, because PostgreSQL gives `PUBLIC`
       `EXECUTE` on every new function and the baseline's revoke does not
       reach later files: `REVOKE EXECUTE ON FUNCTION <the _json helper and
       every api function> FROM PUBLIC;`, then `GRANT EXECUTE` on every
       api function `TO registry_engine`, and on a `public` list also `TO
       registry_anon`. Nothing else goes to `registry_anon`.
    6. `INSERT INTO data.<name> (<columns>) VALUES` the Seed rows, in
       order, as SQL literals.

    **Access.** `list` may be `public` (harmless reference data only,
    docs/security.md rule 5; anything about a person is `internal`) or
    `internal`; `lookup`, `upsert` and `increment` are `internal` only,
    because the ingress routes nothing but `GET /registry/<name>` →
    `/rpc/list_<name>`. An access level, type, operation or derived rule
    outside this list, a `public` lookup or a public write is a spec gap:
    stop and ask. `domain-registry/test/run-tests.sh` and
    `DomainRegistrySpecsTest` (cib7, tagged `pack`) refuse it anyway.

    **Calling it from a service task.** The engine calls the registry
    directly, never through Patchbay (the domain registry is the platform's
    own data, not an external system): `POST
    ${registryBaseUrl}/rpc/<op>_<name>` with `Content-Type:
    application/json`, `Accept: application/json` and a payload template
    whose body names the parameters, each `?json_string` or `?c`:
    `{"<key column>": "..."}` for a lookup, `{"<key column>": "...", "row":
    {<camelCase fields>}}` for an upsert, `{"<key column>": "...", "by":
    1}` for an increment. The key travels in the body, never in the URL (a
    connector URL holds no query). The engine adds its registry token
    itself (`Authorization: Bearer`, only on `${registryBaseUrl}/rpc/`);
    never set the header. The engine fails a call answered with 300 or
    above (a lookup whose 404 is a flag opts out with the connector input
    `acceptNotFound=true`), and at least one output mapping still reads a
    field with no default, e.g. `${S(response).prop('<key>').stringValue()}`,
    so an answer without it becomes an incident too (inside a
    multi-instance subprocess the output is one of its `local=`
    variables). For an increment, read the new value and the row's other
    fields from the answer; a lookup followed by an upsert is a race. A
    lookup whose "not found" is a flag uses the pattern under "Registry
    read whose 'not found' is a flag" (§ 5).

    **A case record** (``**Kind:** case record of `<process>` (key
    `caseId`, the process instance id)``; template
    [`spec-template/data/example-case-record.md`](spec-template/data/example-case-record.md))
    is generated differently. `domain-registry/test/fixtures/test-cases.sql`
    is a complete example of the output, every field kind and fact rule
    included; follow it to the character, except where the rules below
    say otherwise (they win). Check the spec first, and stop and
    ask on any of these: more than one form writes record fields, the start
    writes one, a `## Seed`, `## Operations` or `public` access is present, a
    type, writer or fact rule outside the lists below, or a fact that answers
    a name, an email, a code or an age.

    - **Types:** string (`varchar(max)`), integer, number (`double
      precision`), boolean, and `list, max N, of <name> <type> [<max>], ...`
      (`jsonb`). A list whose cell ends in `; parties` is a parties list.
      The check spec of a field is that of `data.check_row`:
      `{"type": "string", "maxLength": N}`, `{"type": "integer"}`,
      `{"type": "number"}`, `{"type": "boolean"}`, `{"type": "list",
      "maxItems": N, "items": {<item fields>}}`; a parties list's items also
      allow `"partyId": {"type": "string", "maxLength": 10}`, which
      `data.with_party_ids` replaces.
    - **Writers:** `form <form-id>` (the **form fields**), `owner given
      name`, `owner family name`, `owner email` and `engine` (together the
      **update fields**).
    - **Table** `data.<name>`: the fixed columns in this order, `case_id
      varchar(64) NOT NULL`, `status varchar(10) NOT NULL DEFAULT 'draft'
      CHECK (status IN ('draft', 'submitted'))`, `operation_id varchar(64)`,
      `facts_operation_id varchar(64)`, `process_definition_key varchar(255)`, `process_definition_version
      integer`, `form_id varchar(255)`, `submitted_by varchar(255)`,
      `submitted_at timestamptz`, `draft jsonb`, `created_at timestamptz NOT
      NULL DEFAULT now()`, `updated_at timestamptz NOT NULL DEFAULT now()`,
      then one nullable column per declared field in spec order, then
      `PRIMARY KEY (case_id)`. `Required` is not a column constraint.
    - **`data.<name>_json(v)`**: every column under its camelCase name, in
      table order (`facts_operation_id` included, as `factsOperationId`).
    - **`api.get_<name>(case_id text)`**, plpgsql `STABLE`: the row's JSON,
      or 404 `not_found`.
    - **`api.save_draft_<name>(case_id text, "row" jsonb)`**:
      `data.check_case_id`, `data.check_row` over the form fields, then
      `INSERT ... (case_id, draft) ... ON CONFLICT ON CONSTRAINT
      <name>_pkey DO UPDATE SET draft = excluded.draft, updated_at = now()`.
      Always name the constraint: a bare `(case_id)` is ambiguous with the
      parameter in plpgsql.
    - **`api.submit_<name>(case_id text, operation_id text, meta jsonb,
      "row" jsonb)`**: `data.check_case_id`, `data.check_submit_meta`,
      `data.check_row` over the form fields, `data.check_required` with the
      form fields marked `yes`, then for each parties list
      `r := jsonb_set(r, '{<field>}', COALESCE(data.with_party_ids(r ->
      '<field>'), 'null'::jsonb))`. The insert writes `status 'submitted'`,
      the metadata (`m ->> 'processDefinitionKey'`,
      `(m ->> 'processDefinitionVersion')::integer`, `m ->> 'formId'`,
      `m ->> 'submittedBy'`, `now()`), `draft NULL` and every form field
      (string `r ->> 'f'`, integer `(r ->> 'f')::integer`, number
      `(r ->> 'f')::double precision`, boolean `(r ->> 'f')::boolean`, list
      `r -> 'f'`, parties list `NULLIF(r -> 'f', 'null'::jsonb)`); on
      conflict it sets all of them from `excluded`, so a field left out of
      a submit becomes null. Update fields and `facts_operation_id` are
      never touched. The conflict branch carries `WHERE
      t.facts_operation_id IS DISTINCT FROM excluded.operation_id`, and
      after `RETURNING * INTO stored` comes `IF NOT FOUND THEN RAISE
      SQLSTATE 'PT409' USING MESSAGE = 'consumed'; END IF;`: a submit with
      the operation id (the task id) the engine has already read the facts
      of is refused. Two submits of one task can both pass the backend's
      check, and the loser must not replace the row after `facts_` has
      routed on the winner, or the decision routes on one application and
      the documents read another. A send-back round is a new task, so a new
      id, and submits again. The condition sits in the upsert itself
      because the conflict branch locks the row and re-reads it, so it
      holds against a concurrent `facts_`; a pre-check `SELECT` would race,
      and a `FOR UPDATE` locks nothing while the row does not exist. Use
      `IS DISTINCT FROM`: the column is null until the first read.
    - **`api.delete_draft_<name>(case_id text)`**: deletes the row while
      `status = 'draft'` and answers `{"caseId", "deleted": true}`; 409
      `submitted` (`PT409`) when the row exists, else 404 `not_found`.
    - **`api.facts_<name>(case_id text)`**, plpgsql and volatile (no
      `STABLE`, since it writes): it marks the submission consumed and reads
      the row in one statement, `UPDATE data.<name> t SET
      facts_operation_id = t.operation_id WHERE t.case_id =
      facts_<name>.case_id AND t.status = 'submitted' RETURNING * INTO v;`,
      then 404 `not_found` when no row came back (`updated_at` stays), answering
      `jsonb_build_object('caseId', v.case_id, <one pair per fact in the
      Facts table's order>)`. The rules, exactly:

      | Fact rule | SQL |
      |---|---|
      | `= <field>` | `v.<col>` |
      | `= <field>, default <literal>` (a string field) | `COALESCE(NULLIF(v.<col>, ''), '<literal>')` |
      | `count of <list>` | `COALESCE(jsonb_array_length(v.<col>), 0)` |
      | `<field> is an email` | `data.is_email(v.<col>)` |
      | `party ids of <list>` | `data.party_ids(v.<col>)` |
      | `<integer field> at least <n>` | `CASE WHEN v.<col> IS NULL THEN NULL ELSE v.<col> >= <n> END` |
    - **`api.update_<name>(case_id text, "row" jsonb)`**:
      `data.check_case_id`, `data.check_row` over the update fields only,
      then an insert of the update fields (absent ones null) `ON CONFLICT
      ON CONSTRAINT <name>_pkey DO UPDATE SET <col> = CASE WHEN r ?
      '<field>' THEN <typed value> ELSE t.<col> END` for each, and
      `updated_at = now()`. Only the fields sent change. With no update
      field in the spec, leave the function out.
    - **Comments** per function as in the fixture (title line with the
      entity's singular in words, then what it does and its refusals);
      `submit_` adds `409 consumed` to its refusals, and `facts_` says it
      marks the submission consumed.
    - **Grants**, in full: revoke `EXECUTE` from `PUBLIC` on the `_json`
      helper and the six functions; `get_` to `registry_backend,
      registry_engine`; `save_draft_`, `submit_` and `delete_draft_` to
      `registry_backend`; `facts_` and `update_` to `registry_engine`.
      Nothing to `registry_anon`.

    The engine side of a case record, generated into the BPMN from the
    README's Flow (each a service task with its own `service-tasks/*.md`
    spec, URL `${registryBaseUrl}/rpc/<fn>_<name>`, `POST`, headers
    `Content-Type` and `Accept: application/json`, payload from a template
    whose body starts `{"case_id": "${execution.processInstanceId?json_string}"`,
    and at least one output with no default,
    `caseRecordId = ${S(response).prop('caseId').stringValue()}`, so a
    failed call is an incident):
    - **Record the owner** (`update_`), right after the start event and
      synchronous, so a registry outage fails the start: the owner fields
      from `<#assign o = caseOwner.of(execution)>`, each `"<field>": <#if
      o.<key>??>"${o.<key>?json_string}"<#else>null</#if>`.
    - **Load the facts** (`facts_`), right after the record-backed user
      task, `asyncBefore`, so an outage is a job retry and then an
      incident: one output per fact, `numberValue()` for a number,
      `boolValue()` for a boolean, `stringValue()` for a string, and the
      Spin node itself (`${S(response).prop('<fact>')}`) for a list.
    - **Record engine fields** (`update_`), `asyncBefore`, after the task
      whose output they store (the fee after the quote, the outcome before
      the end event), each value from a variable through `?c` or
      `?json_string`.

    **A removed registry.** The loop above never visits a deleted spec, so
    look for one: a `V1.<n>__<entity>.sql` whose header names a
    `data/<entity>.md` of this service that no longer exists. Delete the
    file (the baseline is rebuilt on a fresh database, so no drop migration
    is written) only when the README's `## Registries` section has a
    removal line below its table, ``Removed: `<entity>`; <why>. Dropping
    its data is accepted.``; without it, stop and ask. Nothing else may
    still read the registry: a service task or a `select` source naming it
    is a spec gap.
9c. **Emit the co-signing descriptor** when the service has a `consent.md`
    (other parties confirm or sign through emailed capability links), at
    `backend/src/main/resources/consent/<purpose>.yaml`. Copy the spec's tables
    into: `platform: 3`, `purpose`, `process`, `applicant: {firstName,
    lastName}`, `variables: {parties, confirmations, rejected, sent}`,
    `messages: {signature, send}`, `wording` (all ten keys: `party`,
    `rejection`, `unknownLink`, `alreadyRejected`, `alreadySent`,
    `alreadySigned`, `notWaiting`, `rejectedBack`, `notReady`,
    `notWaitingForSend`), optional `details: {<name>: {variable, type:
    string|number|names}}` and `documents: {<name>: {variable, category}}`.
    Show a co-signer only what they sign: a list of people is `names`, never
    `string`. The BPMN side stays as it is (`ConsentPartiesListener` field
    injection with the same variable names, the two messages, links minted
    for the same purpose); `ConsentController` serves the purpose, and
    `ConsentCatalog` refuses to start on anything outside this set.
    **With a case record**, `consent.md` has a line ``**Record:**
    `<entity>` `` and the descriptor becomes `platform: 4` with a top-level
    `record: <entity>` after `process` (same keys otherwise, in the same
    order). Then `applicant.firstName` / `lastName` and every
    `details.<name>.variable` name **record fields** (the spec's
    "Applicant name fields" line and Detail table's "Field" column), and
    the co-signer's page takes party names from the record list named like
    `variables.parties`, looked up by `partyId`. Party existence and the
    confirmations stay engine variables. Each named field must be a field of
    the data spec; a name it lacks is a spec gap. A rejection's
    `sendBackReason` is `<party> <rejection>: <reason>` (the wording and
    the co-signer's own text), never with the party's name, so nothing from
    the record reaches an engine variable. On the BPMN side the
    `ConsentPartiesListener` on the task that submits the record form gets
    `<camunda:field name="partiesFromRecord" stringValue="true" />`: the
    listener then leaves the parties to the record (the registry assigns
    their ids) and only resets the confirmations, flags and round. Without
    `**Record:**` the descriptor stays `platform: 3`.
    Then write the optional error overrides into
    `frontend/public/content/locales/<lang>/consent.json` under `<purpose>.errors`,
    shown as `consent:<purpose>.errors.<code>`. The core has a party-neutral
    text for every code, so write an override only where the wording names
    the party: `unknown_token` from `unknownLink`, `already_rejected` from
    `alreadyRejected` and `rejectedBack`, `already_sent` from `alreadySent`,
    `already_signed` from `alreadySigned`, `not_waiting` from `notWaiting`
    and `notWaitingForSend`, `not_ready` from `notReady`. None for
    `applicant_auto_confirmed`, `bad_request` or `not_found`. One text per
    code covers both the signing and the sending refusal, so word
    `already_rejected` and `not_waiting` to fit both ("Another owner has
    rejected this application."). The page puts it after a colon ("Could
    not record your answer: <text>"), so write a full sentence with no
    "Error" in front. Change only `errors`; this skill does not write the
    rest of `consent.json`, whose page texts `ConsentTextsTest` checks. An
    override written in one language is written in every `<lang>`, because
    the namespace is held to the same keys.
9d. **Emit the form descriptor** when the service has a case record, at
    `backend/src/main/resources/forms/<service>.yaml` (no file without one):
    ```yaml
    # Generated from docs/business/services/<service>. Do not hand-edit.
    platform: 1
    process: <process id>
    record: <entity>
    start: { engine: [] }
    forms:
      <form-id>:
        record:   [<names>]
        identity: [<names>]
        engine:   [<names>]
        reads:    [<names>]
    ```
    One entry per form of the service, in the README's Forms order.
    `record`, `identity` and `reads` list their names in the data spec's
    Fields order, `engine` in the policy's order; an empty list's key is
    left out. Derivation:
    - **`record`:** the form's fields whose Default reads `data.<f>` and
      that the data spec marks `Written by` form `<this form>`.
    - **`identity`:** the owner-written fields of the data spec the form
      shows (Fields with validation `identity`).
    - **`engine`:** every other name in the form's Actions `complete-with`;
      equal to the policy's list for the form (step 9).
    - **`reads`:** the form's record and identity fields, plus every record
      field its Summary shows (a row's `variable`, a template's
      `variables`).
    `start.engine` is the policy's `start` list. The backend refuses to
    start on a name in two lists, a record name the data spec lacks, or an
    engine name the policy lacks (`FormDescriptorsTest`).

10. **Emit the MCP training markdown** at `<service>/build/mcp-training.md`
    following the template in [§ 11.2](#112-mcp-trainingmd). Draw the
    "What this service does" content from the README's overview section,
    the "What to ask for" from the first user task's form Fields, and the
    "Status interpretation" mapping from the BPMN's end states.
11. **Update the aggregated services index** at
    `docs/business/services/build/services.json` to include this service's
    `key`, `name`, `description`, `audience`, and a relative `manifestPath`
    to its `mcp-service.json`. List every service the skill knows about;
    the index is a full rewrite, alphabetical by `key`.
12. **Regenerate the mermaid diagram.** Run:
    ```sh
    node <tools>/bpmn-to-mermaid.mjs \
      cib7/src/main/resources/processes/<service>/<service>.bpmn \
      --out docs/business/services/<service>/README.md
    ```
    The script replaces the block between `<!-- bpmn-diagram:start -->` and
    `<!-- bpmn-diagram:end -->`. If the markers are missing, add them around
    the existing mermaid block before running the script.
13. **Report.** Summarise what changed in one short paragraph: service id,
    counts of forms / service tasks / decisions, list of generated files
    (including the three `build/` MCP artifacts), and the next manual step
    ("run `docker compose up --build` to test; every image, the `mcp` one
    included, copies the new files in").

Never commit anything from this skill — that's a human step. The skill stops
at "files written, please test".

---

## 4. Validation rules

`cib7/src/test/java/com/openregistry/engine/ServiceSpecsTest.java` enforces the
spec-first contract on every build: each BPMN service task has exactly one
`service-tasks/*.md` naming it in `**BPMN task id:**`; a spec's
`payload-template:` is the template the task uses and its ```` ```ftl ````
block equals the template file; each DMN has a `decisions/<id>.md`; and no
payload is inline JSON with `${...}` (JUEL cannot escape for JSON, so use a
template with `?json_string`). Emit specs and output together so it stays
green.

Reject the run if **any** of these fail. List every violation, don't
short-circuit on the first one.

| Rule | Check |
|---|---|
| Unique kebab-case ids | Every form id, service-task id, decision id, gateway id, sequence-flow id is `^[a-z][a-z0-9-]*$` and globally unique within the service spec. An `id=<BpmnId>` key on a Flow line overrides only the emitted BPMN id, and those must be unique too. |
| Variable consistency | Every process variable mentioned in any spec file matches a row in the README's variables table (same casing, same type). Misspellings between `firstName` and `firstname` are caught here. |
| Roles are slash-less | `candidateGroups` and group references use the engine view (`applicant`, not `/applicant`) — see [project memory: cibseven-keycloak strips group-path slash](../../../docs/cib7.md#bpmn-files). |
| Large variables are `byte[]` | Anything over about 4 kB **must** be declared `byte[]` in the README, so the engine stores it as bytes. |
| DMN TTL | Every emitted `.dmn` carries `camunda:historyTimeToLive` (engine refuses deployment without it). |
| BPMN TTL | The `<bpmn:process>` element carries `camunda:historyTimeToLive="P1D"`, and every DMN decision the same value. The engine keeps an ended case's history one day; the case history lives in the backend. The pack checks refuse any other value. |
| Form id ↔ form ref | Each user task in the README flow has a matching `forms/<id>.md`, the BPMN emits `camunda:formRef="<id>" camunda:formRefBinding="deployment"` (never `camunda:formKey`), and `<id>.form` sits in the same service folder. |
| Service task ↔ spec file | Each service task in the README flow has a matching `service-tasks/<id>.md`. |
| Decision ↔ spec file | Each business rule task in the README flow has a matching `decisions/<id>.md` and the BPMN emits `camunda:decisionRef="<id>"` with `camunda:decisionRefBinding="deployment"` (the DMN ships in the same per-service deployment). |
| Literal decision | A `decisions/<id>.md` with `` **Kind:** `literal` `` has a `## Expression` `feel` block equal to the DMN's `<literalExpression>` text, a scalar output type, and no `external`, Java name or other expression language (§ 6). |
| Service examples | Each `decisions/<id>.md` has an `## Examples` table (and `## Examples without \`<rule>\`` for a demo rule), each README with a State fee a `### Fee examples` table, each `data/<entity>.md` a `## Seed`, each form with a value schema `## Submission examples`, each form definition `## Behaviour examples`, each service task with a payload template an `## Example`, and a README may carry `## Flow scenarios`. They are the services' tests: `DecisionExamplesTest`, `FeeExamplesTest`, `DomainRegistrySpecsTest`, `SubmissionExamplesTest`, `TemplateExamplesTest`, `FlowScenariosTest` and the frontend's `src/pack/behaviour.test.ts` run them (tagged `pack`). A missing examples table fails those checks; never write examples by reading the generated output back, write what the policy says. |
| Payment step | A service with a State fee section waits for the payment in the receive task `Task_WaitForPayment`; no other service has a step with that id (`PaymentStepTest`). |
| Initiator pattern | User tasks owned by the initiator carry `camunda:assignee="${initiator}"`, not `candidateGroups`. The start event carries `camunda:initiator="initiator"`. |
| FreeMarker JSON safety | Generated `.json.ftl` files escape string values with `?json_string`. |
| MCP manifest fields | Every name in `mcp-service.json`'s `start.fields` and each `userTasks[].fields` is a property of the matching engine form schema, and every required property is offered (`mcp/src/services/pack.test.ts`). A manifest that fails this is refused at load and its service disappears from the agent's view. |
| MCP manifest user-task coverage | Every user task with a `camunda:formRef="<id>"` in the emitted BPMN has a matching `userTasks[]` entry in `mcp-service.json` with the same `formId` (`mcp/src/services/pack.test.ts`, for every form with a schema). |
| Security: escaping | Every user-supplied value in a `.json.ftl` uses `?json_string`; in HTML bodies (PDF, email) `?html` as well. User values never go into a connector URL path unvalidated (docs/security.md rule 7). |
| Security: no client-minted secrets | Forms never generate tokens, link ids, payment references or any other credential in the browser (`crypto.randomUUID()` for a link token is a violation). Capability links are minted server-side (docs/security.md rule 3). |
| Security: system-owned variables | A form's `onComplete` variables and its MCP `userTasks[].fields` contain only the fields the form spec declares. DMN outputs, connector outputs, payment/consent state and config bean names (`ReservedBeansPlugin.RESERVED_NAMES`: `patchbayBaseUrl`, `backendBaseUrl`, `registryBaseUrl`, `documentsBaseUrl`, `frontendBaseUrl`, `pdf`, `links`, `documents`, `records`, `caseOwner`) are never form output; a decision (`decision`, `medicalResult`, ...) is output only of the reviewer form that owns it; identity fields only of an applicant form whose process binds them in `IdentityFieldRegistry` (docs/security.md rule 2). |
| Variable policy coverage | `variable-policy.json` exists, its `processDefinitionKey` is the BPMN process id, and its `forms` keys equal the set of `camunda:formRef` ids in the emitted BPMN, no more and no fewer. `VariablePolicyFilesTest` fails the cib7 build otherwise. |
| Variable policy matches form and MCP | Each `forms.<id>` list equals the names derived from that form's Actions table (step 9), and equals the matching MCP `userTasks[].fields` plus its `notOffered`; `start` equals the MCP `start.fields` plus `start.notOffered`. For a record-backed form, `fields` plus `notOffered` equals the descriptor's `record`, `identity` and `engine` lists together (step 9d), and the policy equals `engine`. `VariablePolicyFilesTest` holds them equal. A field the MCP manifest offers but neither the policy nor the descriptor has makes `complete_task` fail; a field the policy has but neither the form nor the README names is an open write. |
| Case record | At most one form writes record fields, the start writes none, a record-backed form's record and identity fields are not in the policy, every fact rule is one of step 9b's, and every field the descriptor, a consent descriptor or a document names is a field of the data spec (`DomainRegistrySpecsTest`, `FormDescriptorsTest`, `VariablePolicyFilesTest`). |
| Transient outputs | An output mapped through `pdf.transientName` (the certificate token) has no asynchronous boundary (`asyncBefore`, `asyncAfter`, a receive task, a timer, a user task) between its connector and the last task that reads it; the readers of a transient output have no `asyncBefore`. |
| Certificates | A service that files `generated-certificate` has the task `issue-certificate` (`async`) right before the task that creates it, the certificate's name in every declared language in its `generated-certificate` row, and `certificateToken`, `certificateNumber` and `certificateIssuedOn` among the system-owned variables; the issue example has a `lacks` expectation for every person in it. |
| Security: no wildcard grants | The spec never asks for engine grants; access comes from `camunda:assignee="${initiator}"` and `candidateGroups`. If a spec needs a new role, stop and ask (docs/security.md rule 1). |
| Security: endpoint class | Connector calls to the backend use `/api/internal/**` for anything that writes data or returns personal data (docs/security.md rule 5). |
| services.json completeness | `docs/business/services/build/services.json` lists every service whose folder has a `build/mcp-service.json`. No orphan entries; no missing entries. |

---

## 5. BPMN authoring patterns

Namespaces always:

```xml
xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL"
xmlns:bpmndi="http://www.omg.org/spec/BPMN/20100524/DI"
xmlns:dc="http://www.omg.org/spec/DD/20100524/DC"
xmlns:di="http://www.omg.org/spec/DD/20100524/DI"
xmlns:camunda="http://camunda.org/schema/1.0/bpmn"
xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
```

Process element with TTL:

```xml
<bpmn:process id="<processKey>" name="<Display Name>" isExecutable="true"
              camunda:historyTimeToLive="P1D">
```

Start with initiator:

```xml
<bpmn:startEvent id="StartEvent_1" name="<Start label>"
                 camunda:initiator="initiator" />
```

Case progress does not show the start event (it completes when the applicant
presses Start, before anything is submitted); its name is for the modeller and
Cockpit only. The first user task is the case's first step.

Applicant (initiator) user task — owned by the starting user:

```xml
<bpmn:userTask id="Task_<Name>" name="<Display name>"
               camunda:formRef="<form-id>" camunda:formRefBinding="deployment"
               camunda:assignee="${initiator}" />
```

Group-scoped user task — anyone in the group can pick it up:

```xml
<bpmn:userTask id="Task_<Name>" name="<Display name>"
               camunda:formRef="<form-id>" camunda:formRefBinding="deployment"
               camunda:candidateGroups="<group>" />
```

HTTP service task (inline payload):

```xml
<bpmn:serviceTask id="Task_<Name>" name="<Display name>" camunda:asyncBefore="true">
  <bpmn:extensionElements>
    <camunda:connector>
      <camunda:connectorId>http-connector</camunda:connectorId>
      <camunda:inputOutput>
        <camunda:inputParameter name="url">${backendBaseUrl}/api/internal/path/${someVar}</camunda:inputParameter>
        <camunda:inputParameter name="method">GET</camunda:inputParameter>
        <camunda:inputParameter name="headers">
          <camunda:map>
            <camunda:entry key="Accept">application/json</camunda:entry>
          </camunda:map>
        </camunda:inputParameter>
        <camunda:outputParameter name="<outVar>">${S(response).prop('data').prop('field').stringValue()}</camunda:outputParameter>
      </camunda:inputOutput>
    </camunda:connector>
  </bpmn:extensionElements>
</bpmn:serviceTask>
```

HTTP service task with FreeMarker payload:

```xml
<camunda:inputParameter name="payload">
  <camunda:script scriptFormat="freemarker" resource="templates/<task-id>.json.ftl" />
</camunda:inputParameter>
```

DMN business rule task:

```xml
<bpmn:businessRuleTask id="Task_<Name>" name="<Display name>"
                       camunda:decisionRef="<decision-id>"
                       camunda:decisionRefBinding="deployment"
                       camunda:mapDecisionResult="singleEntry"
                       camunda:resultVariable="<outputVar>" />
```

Exclusive gateway with `default`:

```xml
<bpmn:exclusiveGateway id="Gateway_<Name>" name="<Question?>"
                       default="Flow_<Default>" />
<bpmn:sequenceFlow id="Flow_<Branch>" name="<label>"
                   sourceRef="Gateway_<Name>" targetRef="<Target>">
  <bpmn:conditionExpression xsi:type="bpmn:tFormalExpression">${<expr>}</bpmn:conditionExpression>
</bpmn:sequenceFlow>
```

Non-interrupting timer boundary event (repeating reminder):

```xml
<bpmn:boundaryEvent id="BoundaryEvent_<Name>" name="<label>"
                    attachedToRef="Task_<Owner>" cancelActivity="false">
  <bpmn:timerEventDefinition>
    <bpmn:timeCycle xsi:type="bpmn:tFormalExpression">R/PT2M</bpmn:timeCycle>
  </bpmn:timerEventDefinition>
</bpmn:boundaryEvent>
```

Registry read whose "not found" is a flag, not an incident (the input
`acceptNotFound` lets a 404 through as a normal answer; every mapping reads
the body only on a 200, and the case routes on the flag):

```xml
<camunda:inputParameter name="acceptNotFound">true</camunda:inputParameter>
<camunda:outputParameter name="<entity>Found">${statusCode == 200 ? 'yes' : 'no'}</camunda:outputParameter>
<camunda:outputParameter name="<field>">${statusCode == 200 &amp;&amp; S(response).hasProp('<field>') &amp;&amp; S(response).prop('<field>').isString() ? S(response).prop('<field>').stringValue() : ''}</camunda:outputParameter>
```

`statusCode` and `response` are the http-connector's own outputs. The engine
fails every other answer of 300 or above (`OutboundCredentialsInterceptor`), so
a registry outage or a refused token is a retry and then an incident, never
"not found"; without `acceptNotFound` a 404 is one too. Flow line: a normal `service-task`; the
service-task spec's Response mapping lists the flag.

Intermediate timer, e.g. "wait one day, then read
again". Flow line `timer-catch <event-id> "<label>" duration=<ISO 8601 | ${<variable>}>`:

```xml
<bpmn:intermediateCatchEvent id="Timer_<Name>" name="<label>">
  <bpmn:timerEventDefinition>
    <bpmn:timeDuration xsi:type="bpmn:tFormalExpression">P1D</bpmn:timeDuration>
  </bpmn:timerEventDefinition>
</bpmn:intermediateCatchEvent>
```

The duration may come from a variable (`${waitFor}`, a String such as
`PT24H` that the engine or a decision sets, never a client); it is read
when the case reaches the event. A loop back to a read before the timer
(read → gateway → timer → read) is how a "wait for an answer" is
modelled; bound it with a counter or a deadline decision.

Multi-instance subprocess: one pass per item of a
`Json` list, e.g. one confirmation per co-owner. Flow lines:

```
subprocess-multi   <subprocess-id> "<name>"  over=<listVar> as=<itemVar> sequential=true local=<v1>,<v2>
  service-task     <task-id> "<name>"        (see service-tasks/<task-id>.md)
  service-task     <task-id> "<name>"        (see service-tasks/<task-id>.md)
end-subprocess     <subprocess-id>
```

```xml
<bpmn:subProcess id="SubProcess_<Name>" name="<name>">
  <bpmn:extensionElements>
    <camunda:inputOutput>
      <!-- one empty inputParameter per connector output inside: local to each instance -->
      <camunda:inputParameter name="<v1>" />
      <camunda:inputParameter name="<v2>" />
    </camunda:inputOutput>
  </bpmn:extensionElements>
  <bpmn:multiInstanceLoopCharacteristics isSequential="true"
                                         camunda:collection="${<listVar>.elements()}"
                                         camunda:elementVariable="<itemVar>" />
  <bpmn:startEvent id="StartEvent_<Name>" /> ... inner tasks and flows ... <bpmn:endEvent id="EndEvent_<Name>" />
</bpmn:subProcess>
```

- Every connector output inside the subprocess is listed in `local=` and
  becomes an empty `camunda:inputParameter` of the subprocess: the output
  then lands in that instance's scope, so one item's bytes or ids never
  overwrite another's, and nothing leaks to the process scope after the
  loop. `BpmnPatterns` refuses an output that is not local.
- **Never a multi-instance service, send or business rule task**: their
  outputs would collide at process scope. The engine's checks refuse them;
  wrap the task in a subprocess.
- Inside, `${<itemVar>}` is the item (Spin JSON: a template reads
  `<itemVar>.prop("firstName").stringValue()`), and `loopCounter` (0, 1,
  …) numbers it, e.g. in a file name. Use `isSequential="true"` unless the
  items must wait in parallel (co-signers do); sequential instances never
  race on a variable.
- To handle only some items (active owners, say), loop over the whole
  list and start the subprocess with an exclusive gateway on the item
  (`${<itemVar>.prop('status').stringValue() == 'active'}`, default to the
  end event): a list a literal decision filters cannot be stored as a
  process variable (§ 6). A literal decision can still count them.

Receive task, waiting for a message the backend correlates. Flow line
`receive-task <task-id> "<name>" message=<MessageName>`; inside a
multi-instance subprocess, `correlate=<local var> from=<expr>` adds the
input mapping the correlation keys on:

```xml
<bpmn:message id="Message_<MessageName>" name="<MessageName>" />
<bpmn:receiveTask id="Task_<Name>" name="<name>" messageRef="Message_<MessageName>">
  <bpmn:extensionElements>
    <camunda:inputOutput>
      <camunda:inputParameter name="partyId">${founder.prop('partyId').stringValue()}</camunda:inputParameter>
    </camunda:inputOutput>
  </bpmn:extensionElements>
</bpmn:receiveTask>
```

The wait for the state fee is always `Task_WaitForPayment`
(message `PaymentReceived`), in every service with a State fee section and in
no other: the payment notification and the portal go by that id
(`PaymentStepTest`).

A parallel multi-instance subprocess that stops early (co-signers, where
one rejection ends the round) is `subprocess-multi <id> "<name>"
over=<listVar> as=<itemVar> sequential=false until=${<expr>}`:
`isSequential="false"` and a `<bpmn:completionCondition
xsi:type="bpmn:tFormalExpression">` with the expression.

**`async` on a service-task line** emits `camunda:asyncBefore="true"`; a
line without it runs in the transaction of the step before. Every
connector that calls out is `async` unless a transient output (below)
passes through it.

**Creating a PDF.** One `async` task posts to `${documentsBaseUrl}/v1/documents`.
The document service renders and stores the PDF, and the case keeps only its
id: `${S(response).prop('id').stringValue()}`, as `invoiceDocumentId` for the
fee invoice and `certificateDocumentId` for the certificate (the backend tells
the applicant about the certificate when that variable is set). The payload is
`templates/create-<template>.json.ftl`, where `<template>` is the document
service's template:

```ftl
{
  "template": "<template>",
  "owner": { "type": "case", "id": "${execution.processInstanceId?json_string}" },
  <#if (caseLanguage!"")?has_content>"language": "${caseLanguage?json_string}",</#if>
  "data": { <facts, in the shape of the template's schema> }
}
```

`data` holds facts, never text made for the page: numbers as numbers (`?c`),
dates as `YYYY-MM-DD`; a value the case lacks is left out, not sent empty.
`TemplateExamplesTest` checks each example against the template's schema. A
repeated request answers with the same document, so a retry makes no second
one. A PDF the document service has no template for is a new template there
(docs/service-files.md, "PDF documents"), never HTML from the engine.

**Transient outputs.** A value mapped through `pdf.transientName` lives only
in its transaction and never reaches `ACT_RU_VARIABLE` or history. Every task
that reads it has no `async` and no wait state before it. Refuse a spec that
puts an asynchronous boundary between a transient output and a reader.

**Issuing a certificate.** A service that files `generated-certificate`
issues it first. Flow lines, the second without `async`:

```
service-task   issue-certificate "Issue the certificate"  async   (see service-tasks/issue-certificate.md)
service-task   generate-<document>-pdf "…"                        (see service-tasks/generate-<document>-pdf.md)
```

`Task_IssueCertificate` posts to `${registryBaseUrl}/rpc/issue_certificate`
with a payload template of its own name (`templates/` is shared, so
`issue-<document>.json.ftl`):

```ftl
{
  "case_id": "${execution.processInstanceId?json_string}",
  "row": {
    "serviceKey": "<processKey>",
    "number": "${<the spec's number formula>?json_string}",
    "subject": "${<the spec's subject>?json_string}",
    "rosetteSeed": "${<caseNumber, or execution.processInstanceId without one>?json_string}"
  }
}
```

and exactly these outputs:

```xml
<camunda:outputParameter name="certificateToken">${pdf.transientName(S(response).prop('token').stringValue())}</camunda:outputParameter>
<camunda:outputParameter name="certificateNumber">${S(response).prop('number').stringValue()}</camunda:outputParameter>
<camunda:outputParameter name="certificateIssuedOn">${S(response).prop('issuedOn').stringValue()}</camunda:outputParameter>
```

The token is transient, so the two tasks share one transaction and a retry
of either starts at issuing, which answers with the same token
(`TransientOutputsTest` refuses another mapping and an async create task;
`CertificateRetryTest` runs the retry). `subject` is public, so it names no
person: the spec proves it with `lacks "…"` expectations, one per name, email
and code in its example's `$record`; refuse a spec without them. No default on
a value the certificate cannot do without. The create task sends
`"certificate": {"number", "issuedOn", "token"}` in its data; the document
service makes the QR code and the rosette, whose `marks.colour` in the
template's descriptor is the `--cat-<category>` of
`frontend/src/styles/tokens.css` (`CertificateColourTest`).

Flow scenarios (README `## Flow scenarios`, `FlowScenariosTest`) pass the
asynchronous steps with `{"runJobs": true}` (runs every due job until none
is left; connectors call a loopback stub that answers `/v1/documents`,
`/v1/uploads/file` and `mail-send`, echoes the body of a registry
upsert (`POST /rpc/upsert_<name>`) with a 200, answers `issue_certificate`
with a fixed token and date and the number sent, and answers 404 to everything else
unless the scenario's `"http"` says otherwise, e.g. an `increment`'s row),
correlate a message to the case with `{"message": "PaymentReceived",
"variables": {...}}`, fire a timer with
`{"fireTimer": "<event id>"}`, count calls with `{"expectCalls":
{"POST /v1/documents": 2}}` (a key ending in `*` counts
every call starting with the rest: `"POST /rpc/upsert_*": 2`; registry calls
carry the key in the body, so one path counts every key; an `http` or `expectCalls` key is
`<METHOD> <path>`, and an `http` key ending in `*` answers every call that
starts with the rest and has no key of its own:
`"GET /api/internal/payments/quote/*"`; `expectVariables` on a finished case reads its
process-scope variables from history), and start or complete as a
user with `"as": {"id", "firstName", "lastName", "email"}` (for identity
and `completedBy` variables). A step that completes a record-backed form
sends only its engine fields and gives the facts the registry answers:
`{"complete": "<task>", "variables": {}, "record": {"<fact>": <value>, ...}}`;
the test serves `record` as the `facts_<name>` answer from its stub
registry and runs the facts job itself, and answers `update_<name>` with a
200.

JUEL variables exposed by the engine (use these in URLs; don't hard-code):

| JUEL | Source | Pattern |
|---|---|---|
| `${patchbayBaseUrl}` | `OutboundConfiguration.java` | Patchbay, the integration service: every external system (mail and any other) |
| `${backendBaseUrl}` | `OutboundConfiguration.java` | the backend: payments, case index |
| `${documentsBaseUrl}` | `OutboundConfiguration.java` | the document service: files uploads and makes PDFs |
| `${registryBaseUrl}` | `OutboundConfiguration.java` | the domain registry (PostgREST): the registries of `data/<entity>.md` (step 9b) |
| `${frontendBaseUrl}` | `FrontendConfiguration.java` | browser links embedded in emails |
| `${pdf}` | `PdfHelper.java` bean | `${pdf.transientName(...)}` for a certificate token; the rest is for cases on earlier process versions |
| `${links}`, `${documents}` | `CapabilityLinks`, `DocumentRenderer` | capability links; email texts (§ 7) |
| `records`, `caseOwner` | engine beans, templates only | `records.get(execution)`: the case record; `caseOwner.of(execution)`: the owner's `givenName`, `familyName`, `email` (§ 7) |

These ten are `ReservedBeansPlugin.RESERVED_NAMES`, the only beans an
expression or template can name (docs/service-files.md).

**A connector URL has one of these shapes** (`PackIntegrationTest` refuses any
other, and any query, fragment, `..` or escape such as `%2f` or `%3f`):

| URL | Downstream | Use |
|---|---|---|
| `${patchbayBaseUrl}/api/v1/integrations/mail-send` | integration `mail-send` v1 (Mailpit here) | send email |
| `${patchbayBaseUrl}/api/v1/integrations/<slug>` | another integration declared by a package in `patchbay/packages/` | another external system |
| `${documentsBaseUrl}/v1/documents` | document service | create a PDF from a template ("Creating a PDF" above) |
| `${documentsBaseUrl}/v1/uploads/file` | document service | file a staged upload under the case (`templates/file-<document>.json.ftl`) |
| `${backendBaseUrl}/api/internal/payments/quote/${execution.processInstanceId}` | backend | the fee quote |
| `${registryBaseUrl}/rpc/<op>_<name>` | domain registry | a function step 9b generated for a declared registry: `list_`, `lookup_`, `upsert_`, `increment_`; for a case record only `facts_` and `update_` |
| `${registryBaseUrl}/rpc/issue_certificate` | domain registry | record the certificate in the core's register ("Issuing a certificate" above); no other function of the register |

The service-task spec's "Downstream:" line names the integration
(`Patchbay integration mail-send (v1)`), the document service, the backend
module or the domain registry.

Rules when generating service tasks:
- **Never** set an `X-Internal-Token`, `X-API-Key` or `Authorization` header.
  The engine's `OutboundCredentialsInterceptor` adds `X-API-Key` on
  Patchbay's `/api/v1/integrations/`, `X-Internal-Token` on the backend's
  `/api/internal/` and `Authorization: Bearer` with the registry token on
  the domain registry's `/rpc/` and with the documents token on the document
  service's `/v1/`, and removes all three everywhere else; the
  engine's checks refuse a connector that sets any of them.
- A backend endpoint the engine calls that writes data or returns personal data
  goes under `/api/internal/**`, never `/api/public/**` (docs/security.md rule 5).
- If the spec needs a NEW external system, it is a Patchbay integration in a
  new package `patchbay/packages/<nn>-<name>/` (no `connections/`,
  `secrets/` or literal base URL), built in a Patchbay console and
  exported, never hand-written and never a `*Configuration.java` bean. The
  engine calls `${patchbayBaseUrl}/api/v1/integrations/<slug>`. A package is not
  generated from the spec: if the spec names a system no package covers, stop
  and ask.

---

## 6. DMN authoring patterns

```xml
<?xml version="1.0" encoding="UTF-8"?>
<definitions xmlns="https://www.omg.org/spec/DMN/20191111/MODEL/"
             xmlns:camunda="http://camunda.org/schema/1.0/dmn"
             id="Definitions_<Name>" name="<Display>" namespace="http://camunda.org/schema/1.0/dmn">
  <decision id="<decision-id>" name="<Display>" camunda:historyTimeToLive="P1D">
    <decisionTable id="DecisionTable_<Name>" hitPolicy="FIRST">
      <input id="Input_<X>" label="<X>" camunda:inputVariable="<varName>">
        <inputExpression id="InputExpression_<X>" typeRef="integer"><text><varName></text></inputExpression>
      </input>
      <output id="Output_<Y>" label="<Y>" name="<outputVar>" typeRef="string" />
      <rule id="Rule_<Name>">
        <inputEntry id="..."><text>< 18</text></inputEntry>
        <outputEntry id="..."><text>"review"</text></outputEntry>
      </rule>
    </decisionTable>
  </decision>
</definitions>
```

Hit policies the analyst can ask for: `FIRST` (most common), `UNIQUE`,
`COLLECT`. Anything else, stop and ask.

### Literal decisions: computed values

A spec with `` **Kind:** `literal` `` (template
[`spec-template/decisions/example-literal-decision.md`](spec-template/decisions/example-literal-decision.md))
is one FEEL expression: a deadline, a count over a `rows` list, a joined
text. Emit one decision with a `<variable>` and a `<literalExpression>`
whose text is the spec's `## Expression` block, verbatim, in CDATA:

```xml
<decision id="<decision-id>" name="<Display>" camunda:historyTimeToLive="P1D">
  <variable id="Variable_<Name>" name="<outputVar>" typeRef="<output type>" />
  <literalExpression id="LiteralExpression_<Name>">
    <text><![CDATA[<FEEL expression>]]></text>
  </literalExpression>
</decision>
```

The BPMN runs it like a table, as a `businessRuleTask` with
`camunda:decisionRef="<decision-id>"`, `camunda:decisionRefBinding="deployment"`,
`camunda:mapDecisionResult="singleEntry"` and `camunda:resultVariable="<outputVar>"`.

Rules (`DecisionExamplesTest`, `PackConformanceTest` / `DmnSafety`):

- **FEEL only.** No `expressionLanguage` other than FEEL anywhere in a
  DMN, no FEEL `external` function (the engine refuses them too), no Java
  class names, no `${`/`#{`. The word `external` is refused even inside a
  string literal.
- **Inputs are case variables.** A `Json` variable (a form's `rows` value)
  is a FEEL list of contexts: `count(owners)`, `owners[share > 50]`,
  `owners[1].firstName`.
- **Outputs are scalar**: string, number or boolean. A list or context
  would need Java serialization as a process variable; compute a count or a
  joined text instead. Dates are text: `string(date and time(d + "T" + t +
  ":00@<Zone>") + duration("PT72H"))`; a zone id after `@` pins wall-clock
  input to a place, so a comparison with `now()` holds whatever the
  server's zone.
- **The engine's clock, not the client's.** `now()` is evaluated in the
  engine when the task runs. Put such a task directly after the user task
  whose completion it times (before any asynchronous step), so a retry
  cannot move it.
- **Examples are deterministic.** The spec's `## Expression` block must
  equal the DMN text; each example row is evaluated with the DMN engine.
  An expression with `now()` gets inputs far in the past or future.
- **Comments only for a reason the rule cannot show**, in one or two lines
  (`.claude/rules/code-comments.md`). The policy, its inputs and its output are
  in the spec, so the file does not repeat them.

---

## 7. FreeMarker payload templates

Path: `cib7/src/main/resources/templates/<task-id>.json.ftl`: the JSON the
connector sends, nothing else.

Rules:

- **Always** escape strings that hit JSON with `?json_string`.
- Default every process variable that might be null with `!""` (string) or
  `!0` (number).
- **Case-record fields are not variables.** A template reads them with
  `<#assign record = records.get(execution)>` and then
  `${(record.companyName!"")?json_string}`: a map, so a list is
  `<#list (record.boardMembers)![] as m>${(m.firstName!"")?json_string}</#list>`,
  never Spin's `.elements()` or `.prop()`. Owner fields come from the record
  as well (`record.applicantEmail`); only the record-the-owner task reads
  `caseOwner.of(execution)`. A loop over a parties fact (`[{partyId}]`, Spin)
  finds the party's name and email in the record list by `partyId`:
  `<#list (record.<list>)![] as p><#if (p.partyId!"") == founder.prop("partyId").stringValue()>...</#if></#list>`.
  Documents get the same map as `record` (no `records` call there).
- **A document is not generated.** An email body is a hand-designed document
  `cib7/src/main/resources/documents/email/<name>.ftl` (plain text), and a PDF
  a template of the document service (§ 5, "Creating a PDF"). The generated
  payload only wraps the email:
  `"text": "${documents.text("<name>", execution)?json_string}"`. The
  service-task spec names the document; if the document does not exist yet,
  write a first version from the spec's description and say so, since a
  designer owns it from then on. Never `<#include>` in a payload template:
  the engine's FreeMarker has no template loader.
- **The subject is a document too:** `email/<name>-subject.ftl`, one line
  of plain text that may use variables (`${companyName}`), called as
  `"subject": "${documents.text("<name>-subject", execution)?json_string}"`.
  The renderer trims it. The sender's display name (`from.name`) stays in
  the payload template, because it is a proper name, not a sentence.
- **Variants per language.** Every document needs `<name>_<lang>` (same extension; `email/<name>-subject_<lang>.ftl`)
  of every document that is not a `_` partial, for each declared language
  other than `en`; a missing one is an incident. No document's own name may
  end in `_en`, `_ar` or `_es` (`process-artifacts` P8). Documents and
  their variants are hand-designed; the builder writes a first version only
  of a document the spec names and `cib7/src/main/resources/documents/`
  lacks (the base file and its variants), and never rewrites one
  that exists.

A payload follows the neutral model of its integration (docs/service-files.md,
"Integrations a service may call"), never a vendor's schema:

- `mail-send` v1: `from {email, name?}`, `to [{email, name?}]` (one or more),
  `subject`, `text`, optional `attachments [{filename, contentType, base64}]`;
  answers `{messageId}`, which a mail task does not map.

An invoice or a certificate is never attached to an email. The invoice email
links to `${frontendBaseUrl}/invoice/${links.invoice(execution)}`, and the
certificate email names the portal.

**Files of earlier process versions.** `cib7/src/test/resources/legacy-cases/files.txt`
lists templates and documents that only running cases still use. Never change,
delete or reuse one; a changed payload or text gets a new file name
(`LegacyFilesTest`).

The template starts with one comment of one to three lines, the same in the spec
and in the file: which payload it is, for which task of which BPMN file, and
only what the template cannot show, such as why there is no attachment
(`.claude/rules/code-comments.md`).

```ftl
<#-- mail-send payload for <task> (<service>.bpmn). -->
<#assign fullName = (firstName!"") + " " + (lastName!"")>
{
  "from": { "email": "process@openregistry.local", "name": "<issuer> POC" },
  "to":   [ { "email": "${(applicantEmail!"")?json_string}", "name": "${fullName?json_string}" } ],
  "subject": "${documents.text("<name>-subject", execution)?json_string}",
  "text":    "${documents.text("<name>", execution)?json_string}"
}
```

---

## 8.0 Form files

Every form is a `<id>.form` next to the service's BPMN. The core renderer
(`frontend/src/form-renderer/schema/SchemaForm.tsx`) gets it from the engine, turns it
back into the form model v1 (`camundaForm.ts`, model in `definition.ts`) and
refuses a form outside the model as a whole. Map the spec one to one to the
model below, then lay the model out as a Camunda form
(`docs/service-files.md` § Form files):

| Spec | Model |
|---|---|
| header `Form id`, the process id | the form's `id`, and `openregistry.process`; `openregistry.version: 1`. The text namespace is always the form id |
| Intro table | `intro: {edit, readOnly}` (text keys) |
| Summary table | `summary: [{label, variable, format, show}]`; format `text` `number` `currency` `decision`; show `always` `readOnly` `editing` (a non-`always` row is hidden while its value is empty). Instead of a plain variable a row can be: a template, `{label, template: <key>, variables: [...]}` (one text interpolating several variables, missing ones as `—`); options, `{label, variable, options: {<value>: <key>}}` (a coded value shown as text); or a list, `{label, variable, item: <key>, itemOptions?}` (a JSON list, each entry through a key interpolating its own properties; `itemOptions: {<property>: {<code>: <key>}}` shows a coded property, such as a sex or a status, as its text in each language) |
| Fields table, input types `display` `text` `textarea` `number` `email` `select` `file` `contacts` `radio` `rows`, `date` `time` `checkbox` | `fields: [{name, label, type, format, hint, placeholder, rows, identity, min, max, decimal, step, default, suffix, revealedBy, requiredMessage, rangeMessage, emailMessage, requiredWhenListed, source, file, contacts, options, table}]`. `text` takes `suffix` (a word appended on submit when missing, e.g. `OÜ`) and `fixedLength` (a value of exactly N characters; the input shows an underscore per missing character), as do `rows` columns; `number` takes `decimal: true` for fractions and `step`; `default` is the starting value of a `text`, `number`, `radio` or `select` field; `radio` takes `options: [{value, label, hint}]` (`default: ""` starts it with no choice, and with a `requiredMessage` the user must pick one: for a choice that has no "none" option, sent as `""` while hidden or unanswered); `rows` takes `table: {legend, add, removeAria, minRows, columns: [{name, placeholder, format, maxLength, fixedLength}], requiredMessage, incompleteMessage, formatMessage}` (column format `personalCodeEE`; the format message interpolates the row's values by column name); `identity: true` for "identity (from account)" text or email fields; `number` takes `min`/`max`/`rangeMessage`; `email` takes `emailMessage` and, for a conditional rule "list X non-empty → email", `requiredWhenListed: {field, message}`; `select` takes `source: {registry, value, label, formats, error}` (and `parent`, see below); `file` takes `file: {category, accept, maxBytes, dropLabel, existingVariable, existingFilename}`; `contacts` takes `contacts: {legend, namePlaceholder, emailPlaceholder, add, removeAria, nameMessage, emailMessage, duplicateMessage, notField}`; `revealedBy` = the action id that reveals the field. `date` (sent as `YYYY-MM-DD`, the engine's `isoDate`; `max: "today"` for "not in the future", checked against the device's local date; `requiredMessage`, `rangeMessage` for a wrong or future date), `time` (`HH:MM`, the engine's `time24`; `rangeMessage`), `checkbox` (completes as `Boolean`; `requiredMessage` = must be ticked, for `one of true`; `default` `"true"`/`"false"`). A `rows` column takes `type: text\|number\|radio\|select\|date\|time` (default `text`), `label` (needed for a tab display; a column needs a label or a placeholder), `options: [{value, label}]` (radio, select), `min`/`max`/`decimal` (number; `max: "today"` on a date), `default` (a new row's value), `optional: true` (may stay empty; every other shown column is required) and `when: {column, in\|notIn\|empty}` on another column of the same row (hidden = sent `""`, a number `null`). Number columns are sent as numbers. `table.orderColumn: <name>` adds each sent row's 1-based position (e.g. `order`) |
| Layout line, "Tab `x`" / "Section `x`" headings | `layout: {type: tabs\|sections, sections: [{id, title, fields: [...], when?}]}`. Every field except those revealed by an action sits in exactly one section, in spec order. `tabs`: one tab at a time with Previous / Next; Next checks only the current tab, the action checks everything and jumps to the first tab with a refused field. `sections`: one page with headings. A section's `when` hides the whole tab and its fields (not checked, sent empty). A `rows` field takes `table.itemTitle` (`{{index}}`), `display: tabs` (one inner tab per row, labelled inputs; needs `itemTitle` and a `label` on every column) or `list` (default), `maxRows`, and `countFrom: <number field>` (rows follow that field's value between `minRows` and `maxRows`; no add or remove buttons; an empty row is refused, not dropped; needs `maxRows`) |
| Resubmission line (send-back loop target) | `resubmittedWhen: "sendBackReason"`, `banner: {title, variable}`, `intro.resubmission`, the actions' `resubmitLabel` |
| Notices table | `notices: [{label, variable, show}]`; a notice may instead show a static text, `{text, label?}`, and take `tone: info\|warning` (a coloured box) and `when` |
| Conditions: a field's Required `when …`, "shown when", a summary row or notice "when …", a label "{A \| B}" by another field | one shared predicate `when: {field\|variable, in\|notIn\|empty}` (or `{allOf: [...]}` / `{anyOf: [...]}`, one level); on `fields[]`, `summary[]`, `notices[]` and layout sections. `variable` reads a process variable (booleans as `true`/`false`), `field` the form's current input. `fields[].labelWhen: [{when, label}]` swaps the label (first match). A date field can be tested with `{field, withTime: <time field>, olderThanHours: N}` as a UX hint only (the device clock; the engine decides). A field whose `when` fails is hidden, not checked and completes as empty (`""`, null, `false`, `[]`) |
| Conditional rules with a message | top-level `rules: [{when, field, in\|notIn\|required\|maxItems, message}]`, checked by the form before completing, after the field's own checks. Every rule needs the matching engine `if`/`then` on the same field in the value schema (step 9a); the frontend test (`src/pack/pack.test.ts`) "backs every form rule with an engine if" fails otherwise |
| Actions table | `actions: [{id, label, resubmitLabel, style, workingLabel, confirmLabel, complete}]`; `complete` maps each `complete-with` variable to `{value, type}` or `{field, type}`; `contacts`, `file` and `rows` fields complete as `Json`. An action whose complete-with is "none — prints …" is `{id, label, style, kind: "print"}` (no `complete`, `workingLabel`, `confirmLabel` or `resubmitLabel`): it opens the browser's print view of the summary and every field (all tabs open) in the current language, completes nothing, and stays on the read-only view; a form needs at least one completing action. No server, no PDF: a PDF stays a document generated after submit |

A form's "Print document" section (a block table: header, numbered sections,
footer) maps to top-level `printDocument` (see `docs/service-files.md`): each
value cell names a field or variable, a choice cell a radio (or its own
`options`), a table cell a `rows` field with its columns; every text is a key
in the form's namespace in each language. The print action then prints it
instead of the form. In the Header block, "logo left `<file>`" maps to
`header.logoLeft`, "emblem centre `<file>`" to `header.logoCenter` (bare
image file names under `frontend/public/content/images/`, lowercase, `.png`,
`.jpg` or `.svg`) and "mark top right `<key>`" to `header.mark` (a text key).

A header line **Actions:** when complete maps to top-level
`actionsWhenComplete: true` (the closing actions appear once the form passes
the checks a completing action runs, with the form's status texts as
`completeness: {incomplete, complete}`). A tab titled "X, or Y while …" maps to
the section's `titleWhen: [{when, title}]`.

Texts added by the keys above (section titles, `itemTitle`, column labels and options, rule
messages, notice texts, `labelWhen` labels) are text keys like every other.

More form-definition keys, mapped from the spec like this:
a header line **Required marks:** asterisk → top-level `markRequired: true`;
a notice "below the actions" → `placement: "afterActions"`; a summary list
"without bullets" → `listStyle: "plain"`; for a `rows` field: "no visible
legend" → `table.legendHidden: true`, "with one row no item title and no
hint" → `table.singleRowPlain: true`, a "Row notices" table (text, tone, row
condition) → `table.rowNotices: [{text, tone, when: {column, …}}]`, a
"Lines" list → `table.lines: [[col, …], …]` (every column once, in column
order, one to four per line, drawn side by side; row tabs only), a swap
button between two adjacent columns → `table.swap: {columns: [a, b],
label}`; per column: its own out-of-range message → `rangeMessage` (number),
"first row from field X (when …), else Y" → `fillFrom: [{field, when?}, …]`
(follows the source while the user has not typed over it), "read-only on the
first row" → `lockFirst: true`, "later rows copy the first row" →
`followFirst: true` (while they still hold its previous value; the swap
reaches them the same way), "not before the previous row" →
`notBeforePrevious: {message, sameAs?}` (date or time; `sameAs` compares only
while that column is equal, e.g. a time on the same date; `{{index}}` and
`{{previous}}` interpolate; a form check only, the engine does not compare
rows).

A `select` "cascading: only the entries whose `<property>` is the chosen
`<parent field>`'s `<match>`" maps to `source.parent: {field, property,
match?}` (`match` defaults to the parent's `value` property; the parent is an
earlier select; no parent choice shows no options and a new one clears the
field and its children). The combination is checked by the engine too: one
value-schema `if` / `then` per entry of the child registry (`if` child is X
`then` parent is one of X's parents), generated from the registry seed (step
10a). A computed default "X while `<field>` is A, Y while it is B (editable)"
maps to `defaultWhen: [{when, value}, …]` on a `text`, `textarea`, `number`,
`email`, `date` or `time` field (fixed texts only, no formulas; a form
convenience, the engine's checks are unchanged). A header line **Hints:**
below the input maps to top-level `hints: "below"`. A date or time column's
own message maps to its `rangeMessage` (as on number columns). A tab's or
section's "Lines" list maps to the section's `lines: [[field, …], …]` (one to
three per line, every field once, in section order). A Catalog "Date format"
row maps to the catalog's `dateFormat`; the service's documents format their
dates the same way (FreeMarker `?date("yyyy-MM-dd")?string(…)`). Notice tones
`danger` (strong warning) and `success` (positive); a header line **Notice
style:** text maps to top-level `noticeStyle: "text"`.

Texts are keys in the form's own namespace; write the spec's English text
into `openregistry.texts.en` and its translation into
`openregistry.texts.<lang>` for every other declared language (see
**Languages**), with the same keys in each. A key with a namespace prefix
(`common:actions.submit`) is a core text and stays in the core. A spec that
needs an input type, format or behaviour outside this table is a spec gap:
stop and ask. The answer is a new renderer feature in
`frontend/src/form-renderer/schema/` and a new key of the model.

## 8.1 Catalog and display names

The SPA holds nothing service-specific. At startup it reads
`/content/catalog.json` (`frontend/src/pack/catalog.ts`, catalog format v1,
strict like the forms) and the texts of every namespace it lists,
before the first render.

`frontend/public/content/catalog.json`, rewritten in full from every service:

```json
{
  "$comment": "Generated from the Catalog sections of docs/business/services/*/README.md. Do not hand-edit. Read by frontend/src/pack/catalog.ts (catalog format v1).",
  "version": 1,
  "languages": ["<openregistry.languages, same order>"],
  "namespaces": ["catalog", "names", "consent (when a service has consent.md)"],
  "services": { "<processKey>": { "category": "<category>", "issuer": "<issuer-id>" } },
  "issuers": { "<issuer-id>": { "tone": "primary | ok" } }
}
```

- **Category** is one of `business` `family` `property` `travel` `social`
  `other` (the core's life-event tiles). A service the catalog does not
  list falls under `other`.
- **Issuer** is the authority that bills the state fee; the `tone` colours
  its payment header. Several services can share one issuer.
- **`locales/<lang>/catalog.json`** holds the texts:
  `services.<processKey>.summary` (the line under the service name),
  `services.<processKey>.fee` (the fee name on the payment page),
  `issuers.<issuer-id>.name` / `.sub`, `documents.<category>` and, for a
  service that issues a certificate, `certificates.<processKey>`: the
  certificate's name from the `generated-certificate` row of its Documents
  section, which the public page `/verify/<token>` shows. `src/pack` fails
  when a service whose BPMN calls `issue_certificate` lacks it in a declared
  language.
- **`locales/<lang>/names.json`** translates display names: every `name=`
  of a process, task or activity in the generated BPMN, the English name
  as the key (dots and colons are fine), e.g.
  `{"Vehicle Registration": "تسجيل المركبات"}`. Write the English name as
  the `en` value. A name without an entry shows in English.

The README's Catalog section gives category, summary, fee name and issuer
in every declared language, and the Documents section the labels. If a
language is missing, stop and ask. `frontend/src/pack/pack.test.ts`
checks that every namespace exists in every declared language with the same keys,
and that every form holds its texts in every declared language with the same keys
and every text key it uses.

## 9. Variable types and review forms

Camunda variable types: `String`, `Integer`, `Long`, `Double`, `Boolean`,
`Date` (ISO-8601 string), `Json` (Spin-typed object). Match the type declared
in the README's variables table.

Review-style forms (a read-only summary plus an outcome button row): see
[`vehicle-review.form`](../../../cib7/src/main/resources/processes/vehicle-registration/vehicle-review.form),
whose actions **Approve** / **Send back** complete with different `decision`
values.

---

## 10. Mermaid diagram

After writing the BPMN, regenerate the diagram block in the service README:

```sh
node <tools>/bpmn-to-mermaid.mjs \
  cib7/src/main/resources/processes/<service>/<service>.bpmn \
  --out docs/business/services/<service>/README.md
```

If the README is brand new, **first** add the marker block under the
`## Flow diagram` heading:

```markdown
<!-- bpmn-diagram:start -->
<!-- bpmn-diagram:end -->
```

Then run the script — it fills it in.

---

## 11. MCP manifest authoring

The `mcp/` sidecar (its consumer code is at
[`mcp/src/services/manifest.ts`](../../../mcp/src/services/manifest.ts))
serves the LLM-callable tools. To make a service MCP-callable, the skill
generates three artifacts: a per-service manifest (data), per-service
training markdown (prose), and an aggregated index.

The reference output for `vehicleRegistration` lives at
[`docs/business/services/vehicle-registration/build/mcp-service.json`](../../../docs/business/services/vehicle-registration/build/mcp-service.json)
and
[`docs/business/services/vehicle-registration/build/mcp-training.md`](../../../docs/business/services/vehicle-registration/build/mcp-training.md).
Read them before generating a new service — same shape, same field order.

### 11.1 `mcp-service.json`

Path: `docs/business/services/<service>/build/mcp-service.json`.
Format 2 (docs/service-files.md). The manifest holds no value rules: the
sidecar validates with the engine's own form schemas (step 9's
`schemas/<form-id>.json` and `schemas/start.json`, core definitions
inlined), so the manifest only says which fields an agent is offered and
what each one means. Schema:

```json
{
  "version": 2,
  "key": "<processKey>",
  "name": "<Human-readable name>",
  "description": "<One paragraph — what the service does, when an applicant would use it. Drawn from the README's 'What this service does' section, condensed.>",
  "audience": "<applicant | civil-servant | …>",
  "candidateGroups": ["<group1>", "..."],
  "initialTask": {
    "formId": "<first user task's form id>",
    "audience": "<applicant>",
    "name": "<First user task display name>"
  },
  "start": {
    "description": "<one sentence, mention `initiator` and identity fields are engine-set>",
    "fields": { "<varName>": "<what it means, in words an agent can ask the user with>" }
  },
  "userTasks": [
    {
      "formId": "<form-id from forms/<id>.md>",
      "name": "<task display name>",
      "audience": "<applicant | civil-servant | ...>",
      "description": "<one sentence about what the audience is doing on this task>",
      "requiredDocuments": [ { "category": "<applicant category>", "writeTo": "<field>", "accept": ["application/pdf"], "maxBytes": 10485760, "description": "<...>" } ],
      "fields": { "<varName>": "<description>" },
      "notOffered": ["<varName>", "..."]
    }
  ]
}
```

**`start.fields`** are the variables `start_process` may pre-fill: exactly
the policy's `start` list (step 9), each a property of `schemas/start.json`;
`{}` for a service with a case record, whose description then says the case
starts empty and the first task collects the data.

**`userTasks[].fields`**, one entry per user task in the flow, are the
variables `complete_task` may send: the form's policy list minus the
fields the README's "Variable write policy" section names as SPA-only
(identity fields the engine fills from the account, form-internal state
the agent surface deliberately leaves out). Those SPA-only fields are the
task's **`notOffered`** list (omit it when empty), so policy = `fields` +
`notOffered`, exactly; the same holds for `start`. Rules the loader enforces, and
`mcp/src/services/pack.test.ts` checks:

- every field is a property of the form's schema, or one its `allOf`
  conditions add (e.g. `sendBackReason` on a review form);
- every field the schema `required`s is offered;
- every `requiredDocuments[].writeTo` is an offered field;
- every form with a schema has a `userTasks` entry.

For a **record-backed form** the agent still sends every field
(`complete_task` goes through the backend's form gateway, which splits them),
so `fields` + `notOffered` are the descriptor's `record`, `identity` and
`engine` lists together (step 9d), checked against the full schema. Identity
fields stay in `notOffered`: they come from the record.

A description says what the value means and where it comes from, never a
rule the schema already states (type, pattern, range): those reach the agent
from the schema.

NEVER offer variables that are written by service tasks, DMNs, or
correlated message events — those are engine-internal and the agent has no
business setting them through `complete_task`.

### 11.2 `mcp-training.md`

Path: `docs/business/services/<service>/build/mcp-training.md`. Template
(fill from the README and form specs):

```markdown
# <service> — guidance for the LLM

<One short paragraph from the README's "What this service does" overview,
restated for an audience that's an LLM-driven assistant, not a developer.>

## What to ask the user for

To start a <service>, you need these pieces of information:

- **<field>** — <one-line meaning + any constraints worth knowing>
- ...

Do NOT include `initiator` in your start_process call. The engine sets it
from the authenticated Keycloak user automatically.

## Auto-approval rule (omit if the service has no DMN)

<Summarise the DMN: which input ranges auto-approve vs route to human review.>

## After start_process

The engine creates the "<first user task name>" user task assigned to the
applicant. The variables you passed at start time are pre-filled.

Once `complete_task` is wired (eng-review T9, already shipped at this point
of the project), you can finish the task directly via MCP. Otherwise the
applicant confirms through the React portal at http://localhost:3000.

If the case is sent back with a reason, the applicant returns to the same
task to correct and resubmit. The send-back reason surfaces via
`query_user_history('sendBackReason')`.

## Status interpretation

<Map process states to user-facing language:
  Process instance `running`, "<first task>" open → applicant hasn't confirmed yet.
  Process instance `running`, no tasks open → in transit through a service task.
  Process instance `running`, "<review task>" open → with civil servant.
  Process instance `completed` → either auto-approved or accepted by civil servant.
  Name only tools that exist (`mcp/src/server.ts`): `list_my_processes` for
  the state, `query_user_history('decision')` for a reviewer's outcome (a
  value whose `sourceProcessInstanceId` is this case means a civil servant
  accepted it; none means the DMN approved it). Never send the agent to
  engine history or to a variable the case history does not carry, such as
  a DMN's result variable: the case history holds only the variable-policy
  fields plus `decision`, `sendBackReason`, `caseNumber`, `paymentReceived`
  and `caseLanguage`.>

## Common applicant questions

<2–4 questions that come up — drawn from the README's "Known trade-offs"
and the analyst's domain context. If you don't have material, omit this
section rather than fabricating.>
```

The skill ALWAYS regenerates this file from the README on every run. If the
analyst wants nuanced LLM-facing prose that doesn't fit in the README's
overview, they should add a `## LLM guidance` section to the README; the
skill copies that block verbatim into the training markdown's overview
paragraph.

### 11.3 `services.json` (aggregated index)

Path: `docs/business/services/build/services.json`. The MCP sidecar reads
this as the top-level discovery surface (also served at
`/.well-known/mcp/services.json` via nginx — see
[`frontend/nginx.conf`](../../../frontend/nginx.conf)). Schema:

```json
{
  "version": 1,
  "services": [
    {
      "key": "<processKey>",
      "name": "<Human-readable name>",
      "description": "<one-line summary>",
      "audience": "<applicant | civil-servant | ...>",
      "manifestPath": "<service>/build/mcp-service.json"
    }
  ]
}
```

Order: alphabetical by `key`. Full rewrite every run; don't try to merge.
List EVERY service whose folder has a `build/mcp-service.json`, not just
the one being regenerated this run — that's how new services appear in the
index, but it's also how removed services drop out.

---

## 12. Modifications

When the analyst edits a spec, this skill is run again. Idempotency rules:

- A re-run on an unchanged spec writes no diffs.
- Renaming a form id deletes the old `<old>.form` before writing the new
  one (ask first — a `git mv` from outside may be preferred for history).
- Removing a form / service-task / decision from the spec deletes the
  generated artifact (ask first) — both the source-tree files (BPMN, `.form`,
  FreeMarker) AND the corresponding `userTasks[]` entry in
  `mcp-service.json`.
- Removing a `data/<entity>.md` deletes its
  `domain-registry/db/migration/V1.<n>__<entity>.sql` only when the
  README's `## Registries` has the removal line of step 9b (registry, data
  loss accepted); without it, stop and ask. A changed or removed registry
  needs a fresh registry database; the summary says so.
- Adding a new service touches no other service's files. The new
  service's `mcp-service.json` is generated fresh; `services.json` is
  rewritten to include the new entry alphabetically.
- Removing a service deletes its `cib7/...` outputs (its `.form` files with
  them) AND removes its entry from `services.json`. The `<service>/build/`
  folder is also deleted so the MCP container doesn't surface a stale
  manifest on its next image build (ask first).
- `mcp-training.md` is regenerated from the README on every run. If the
  analyst hand-tuned it, the changes are LOST — they should move the prose
  to the README's `## LLM guidance` section instead (which the skill copies
  verbatim).

The generated files carry no "do not edit" header beyond the registry
comment, because round-tripping through a BPMN modeller is allowed for the
BPMN's BPMNDI layout block. Treat BPMNDI as best-effort; the modeller will
overwrite it on re-save and that's fine.

A BPMN file does not describe its own flow in comments: the README and its
diagram do. An element gets a comment of one or two lines only for a reason the
XML cannot show, such as why a step is or must not be asynchronous
(`.claude/rules/code-comments.md`).

---

## 13. Testing handoff

After a successful run, print:

```
✓ Generated <N> file(s) for service "<service-key>"

Next:
  docker compose up --build
  → PartA: http://localhost:3000 as bart / bart
  → PartB: http://localhost:3000 as homer / homer
  → Cockpit:    http://localhost:8100/camunda/app/cockpit/  (incidents)
  → Mailpit:    http://localhost:9901                       (notifications)
  → MCP via Claude Desktop: configured per /mcp/README.md   (LLM round trip)

The mcp container COPYs docs/business/services/ at image build time, so the
new manifest + training markdown ship into the image automatically. Verify
with:
  docker exec openregistry-mcp ls /app/services-spec/<service>/build/
  curl http://localhost:3000/.well-known/mcp/services.json

When the flow works end-to-end, commit the spec and generated files together:
  git add docs/business/services/<service>/ \
          docs/business/services/build/services.json \
          cib7/src/main/resources/processes/ \
          cib7/src/main/resources/templates/ \
          frontend/public/content/
  git commit -m "<service>: <one-line summary>"
```

Don't run `docker compose` or `git commit` from the skill — those stay with
the human.
