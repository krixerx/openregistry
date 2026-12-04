---
name: service-builder
description: |
  Generate or modify a CIB seven business service from its markdown spec under
  docs/business/services/<service>/. Reads README.md, forms/*.md, service-tasks/*.md,
  and decisions/*.md; emits BPMN, DMN, FreeMarker payload templates, React form
  components, registry entries, MCP manifest + LLM training markdown for the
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
| Forms | [`owner-vehicle.json`](../../../frontend/public/content/forms/owner-vehicle.json), [`vehicle-review.json`](../../../frontend/public/content/forms/vehicle-review.json) | [`business-details.json`](../../../frontend/public/content/forms/business-details.json), [`review-business-registration.json`](../../../frontend/public/content/forms/review-business-registration.json) |
| Service tasks | [`service-tasks/`](../../../docs/business/services/vehicle-registration/service-tasks/) | [`service-tasks/`](../../../docs/business/services/business-registration/service-tasks/) |
| MCP manifest | [`build/mcp-service.json`](../../../docs/business/services/vehicle-registration/build/mcp-service.json) | [`build/mcp-service.json`](../../../docs/business/services/business-registration/build/mcp-service.json) |
| MCP training | [`build/mcp-training.md`](../../../docs/business/services/vehicle-registration/build/mcp-training.md) | [`build/mcp-training.md`](../../../docs/business/services/business-registration/build/mcp-training.md) |

Cross-service artifacts:

- Form registry: [`frontend/src/forms/registry.ts`](../../../frontend/src/forms/registry.ts) (full rewrite per run)
- Aggregated MCP index: [`docs/business/services/build/services.json`](../../../docs/business/services/build/services.json)
- Mermaid generator: [`scripts/bpmn-to-mermaid.mjs`](../../../scripts/bpmn-to-mermaid.mjs)

The top-level [`README.md` § "Add or modify a service"](../../../README.md#add-or-modify-a-service)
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
| `<service>/forms/<id>.md` with `Renderer: schema` (the default) | `frontend/public/content/forms/<id>.json` (form definition v1; § 8.0) and its texts `frontend/public/content/locales/<lang>/<namespace>.json` |
| Every `<service>/README.md` § Catalog, plus every form's namespace | `frontend/public/content/catalog.json` and `frontend/public/content/locales/<lang>/catalog.json` (catalog format v1; § 8.1) |
| Every `name=` in every generated BPMN | `frontend/public/content/locales/<lang>/names.json` (display names; § 8.1) |
| `<service>/forms/<id>.md` with `Renderer: tsx` (escape hatch only) | `frontend/src/forms/<id>/<PascalCase>Form.tsx` (§ 8) |
| Every `Renderer: tsx` form | `frontend/src/forms/registry.ts` (full rewrite, alphabetical by id) |
| `<service>.bpmn` after regeneration | mermaid block inside `<service>/README.md` |
| `<service>/README.md` (variables + forms) + `<service>/forms/*.md` | `<service>/build/mcp-service.json` (MCP manifest: texts and offered fields; § 11) |
| `<service>/README.md` + form audiences | `<service>/build/mcp-training.md` (LLM training markdown; § 11) |
| Every `<service>/build/mcp-service.json` across every service | `docs/business/services/build/services.json` (aggregated MCP index; § 11) |
| `<service>/forms/*.md` (Actions `complete-with`) + `<service>/README.md` (§ Variable write policy) | `cib7/src/main/resources/processes/<service>/variable-policy.json` (client-writable variables per start and per form; docs/security.md rule 2; plus `identity`: variable to `givenName`, `familyName`, `fullName` or `email` from the README's **Identity** line, and `completedBy` from its **Completed by** line) |
| `<service>/consent.md` | `backend/src/main/resources/consent/<purpose>.yaml` (co-signing descriptor; step 10c) and the error overrides `<purpose>.errors.<code>` in `frontend/public/content/locales/<lang>/consent.json` |
| Every `<service>/README.md` § Documents | `backend/src/main/resources/documents.json` (`platform: 3`, `categories: { <name>: { by: applicant \| system } }`, without the core's `generated-certificate`; read by the backend's `DocumentCategories`) and the labels as `documents.<category>` in `frontend/public/content/locales/<lang>/catalog.json` |
| `<service>/README.md` § State fee | `backend/src/main/resources/payment/<service>.yaml`: `platform: 3`, `process`, `service` (fee name), `recipient`, `currency`, and `amount: { flat: N }` or `amount: { tiers: { variable, below: [{limit, amount}, ...] ascending, otherwise } }`; read by the backend's `FeeCatalog` |
| `<service>/data/<entity>.md` | `backend/src/main/resources/registry/<entity>.yaml` (descriptor) and `backend/src/main/resources/db/registry/V<n>__<entity>.sql` (table + seed; step 10b) |
| `<service>/forms/<id>.md` (Fields `Validation`, Conditional rules) | `cib7/src/main/resources/processes/<service>/schemas/<id>.json` and `schemas/start.json` (value rules the engine enforces on every client; step 10a) |

The three `build/`-typed outputs above are the contract with the `mcp/` Node
sidecar: `mcp/Dockerfile` copies
`docs/business/services/` into the image and the loader walks every `<service>/build/mcp-service.json + mcp-training.md`
pair. See [`mcp/src/services/manifest.ts`](../../../mcp/src/services/manifest.ts)
for the consumer side.

**Deployment convention:** each service's BPMN + DMN files go into their own
`cib7/src/main/resources/processes/<service>/` folder (folder name = spec
folder name). `ServiceDeployments.java` turns every folder into ONE named
engine deployment at startup — that's what makes per-service versioning,
per-service rollback, and `decisionRefBinding="deployment"` work. Never emit
resources into the flat `processes/` root, and never put one service's DMN
into another service's folder.

Everything outside this list is hand-written platform code — don't touch it.
In particular: **do not edit** anything under `cib7/src/main/java/`,
`frontend/src/api/`, `frontend/src/pages/`, `keycloak/`, `pdf-renderer/`,
`mcp/src/`, `docker-compose.yml`, or `application.yaml` from this skill.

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
7. **Emit the forms.** A spec with `Renderer: schema` (the default) becomes a
   JSON definition at `frontend/public/content/forms/<id>.json` following
   [§ 8.0](#80-form-definition-v1); no React code is written for it. Only a
   spec that says `Renderer: tsx` gets a React component at
   `frontend/src/forms/<id>/<PascalCase>Form.tsx`, following
   [§ 8](#8-react-form-template). Always handle the `readOnly` prop, the
   `data` defaults, the typed `onComplete` variables, and (for forms on the
   send-back loop) the `sendBackReason` banner pattern.
8. **Rewrite the registry.** Scan every `forms/<id>.md` across every
   service. Rewrite `frontend/src/forms/registry.ts` end-to-end with one
   import per form id (alphabetical) and matching entries. Don't try to do
   line-level edits — a clean rewrite beats merge conflicts.
9. **Emit the MCP service manifest.** Write
   `<service>/build/mcp-service.json` following the schema in
   [§ 11.1](#111-mcp-servicejson): the texts and, per form, the offered
   fields with their descriptions (from the Fields table's meaning column).
   The value rules are not repeated; the sidecar takes them from the form
   schemas step 10 writes.
10. **Emit the variable write policy** at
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
    list of the MCP start `variables` schema (step 9). Then apply the
    README's "Variable write policy" section, which is the source of truth
    for the result and lists any SPA-only fields. Never list a config bean
    name (`ReservedBeansPlugin.RESERVED_NAMES`), `initiator`, a DMN output, a
    connector output, consent or payment state, or a decision on an
    applicant form or the start. Identity fields may appear on the applicant
    form only when `IdentityFieldRegistry` binds them for this process (the
    listener rejects a changed value). `VariableWritePolicyFilter` enforces
    the file; a service without one accepts no client variables at all.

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
10a. **Emit the value schemas** at
    `cib7/src/main/resources/processes/<service>/schemas/<form-id>.json`, one
    per form whose Fields table has a writable field, plus `schemas/start.json`
    when the policy's `start` list is non-empty. Each is a JSON Schema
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
    | `identity` | leave out: `IdentityValidationListener` checks it against Keycloak |
    | `completed by` | never a field: see "Completed by" above (step 10) |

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
10b. **Emit the registries** for every `<service>/data/<entity>.md`. The
    backend's registry module serves them; never write Java for a registry.
    Descriptor at `backend/src/main/resources/registry/<entity>.yaml`:
    ```yaml
    # Generated from docs/business/services/<service>/data/<entity>.md. Do not hand-edit.
    platform: 3
    entity: <entity>            # [a-z][a-z0-9-]*, the URL segment
    table: reg_<name>           # must start with reg_
    key: <field>
    sort: <field>               # optional, "List order"; default the key
    fields:
      <field>: { type: string|integer|number|boolean, maxLength: N }
    derived:                    # optional
      <field>: { yearsSince: <integer field> }
    operations:
      list: { access: public|internal }
      lookup: { access: public|internal }
      upsert: { access: internal }                     # writes
      increment: { access: internal, field: <integer field> }   # writes
    ```
    Field names are camelCase; the column is their snake_case
    (`fuelType` → `fuel_type`). `public` is only for harmless reference data
    (docs/security.md rule 5); anything about a person is `internal` at most.
    An access level, type, operation or derived rule outside this list is a
    spec gap: stop and ask. `RegistryCatalog` refuses to start on it anyway.

    **Writes.** An Operations row `upsert by <key> |
    internal` becomes `upsert: { access: internal }`, and `increment
    <field> | internal` becomes `increment: { access: internal, field:
    <field> }` (an integer field, not the key). Writes are never `public`;
    `RegistryCatalog` refuses that at startup. The service task calls:
    - upsert: `PUT ${backendBaseUrl}/api/internal/registry/<entity>/<key>`
      with `Content-Type: application/json` and a payload template whose
      body holds only declared fields, each of its type (`?json_string`,
      `?c`); the key comes from the path (a body key must equal it). The
      backend inserts the row or updates only the fields sent, in one
      transaction, and answers 400 on an unknown field, a wrong type, a
      string over `maxLength` or a missing required column (the field's
      `not null`). The http-connector raises nothing on a non-2xx answer,
      so map one output that reads the key back from the answered row,
      `${S(response).prop('<key>').stringValue()}`: an error answer has no
      such property, so a failed write becomes an incident (put the key in
      the body for that; inside a multi-instance subprocess the output is
      one of its `local=` variables).
    - increment: `POST ${backendBaseUrl}/api/internal/registry/<entity>/<key>/increment`
      with body `{"by": <1..1000>}`; the answer is the whole row after the
      increment, so read the new value (and the row's other fields, e.g.
      the book next to the number) from it. Use it for every counter a
      service hands out (sequence numbers): a lookup followed by an upsert is a race.
      A missing row is a 404 (an incident: seed the row).
    - The key is a URL path segment the engine builds by plain
      interpolation, with no encoding: key a registry the flow writes by an
      ASCII code (`[A-Za-z0-9-]`), and map a display name to its code with a
      decision table when needed. Never put a user-typed name in the path
      (docs/security.md rule 7).
    - Column `not null` for every field the spec marks required, nullable
      otherwise, so a missing required value is the backend's 400.

    Migration at `backend/src/main/resources/db/registry/V<n>__<entity>.sql`,
    the next free version across the folder. The first one creates the table
    and inserts the Seed rows; every later spec change is a new file that
    alters what is there, never an edit of an applied one. Quote every
    identifier as lowercase (`"year"`, `"reg_vehicles"`): field names such as
    `year` and `value` are reserved words in H2. Types: string →
    `varchar(maxLength or 255)`, integer → `integer`, number →
    `double precision`, boolean → `boolean`. Renaming, dropping or retyping a
    column needs an explicit instruction in the spec (data loss), otherwise
    stop and ask.

    **A removed registry.** The loop above never visits a deleted spec, so
    look for one: a `registry/<entity>.yaml` whose header names a
    `data/<entity>.md` of this service that no longer exists. Delete
    `registry/<entity>.yaml` and keep every existing `V<n>` file exactly as
    it is, byte for byte, the one that created the table included: Flyway
    validates applied migrations on every start, so a deleted or edited one
    stops the backend on any instance that applied it. Its header then names
    a spec file that no longer exists; that is expected. Drop the table only
    when the README's `## Registries` section has a removal line below its
    table, ``Removed: `<entity>` (table `reg_<name>`); <why>. Dropping
    the table and its data is accepted.``, which names the registry, its table
    and that the data loss is accepted. Then write
    `V<next>__drop-<entity>.sql` (the next free version across the folder)
    with the usual generated header, its "Generated from" naming the
    README (the data spec is gone), and
    `drop table if exists "reg_<name>";`, unqualified like every registry
    migration. Without that line, stop and ask, as for a dropped column.
    The line stays in the README, so a later run that finds the drop
    migration already there writes nothing more.
    Nothing else may still read the registry: a service task or a `select`
    source naming it is a spec gap.
10c. **Emit the co-signing descriptor** when the service has a `consent.md`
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
11. **Emit the MCP training markdown** at `<service>/build/mcp-training.md`
    following the template in [§ 11.2](#112-mcp-trainingmd). Draw the
    "What this service does" content from the README's overview section,
    the "What to ask for" from the first user task's form Fields, and the
    "Status interpretation" mapping from the BPMN's end states.
12. **Update the aggregated services index** at
    `docs/business/services/build/services.json` to include this service's
    `key`, `name`, `description`, `audience`, and a relative `manifestPath`
    to its `mcp-service.json`. List every service the skill knows about;
    the index is a full rewrite, alphabetical by `key`.
13. **Regenerate the mermaid diagram.** Run:
    ```sh
    node <tools>/bpmn-to-mermaid.mjs \
      cib7/src/main/resources/processes/<service>/<service>.bpmn \
      --out docs/business/services/<service>/README.md
    ```
    The script replaces the block between `<!-- bpmn-diagram:start -->` and
    `<!-- bpmn-diagram:end -->`. If the markers are missing, add them around
    the existing mermaid block before running the script.
14. **Report.** Summarise what changed in one short paragraph: service id,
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
| Unique kebab-case ids | Every form id, service-task id, decision id, gateway id, sequence-flow id is `^[a-z][a-z0-9-]*$` and globally unique within the service spec. |
| Variable consistency | Every process variable mentioned in any spec file matches a row in the README's variables table (same casing, same type). Misspellings between `firstName` and `firstname` are caught here. |
| Roles are slash-less | `candidateGroups` and group references use the engine view (`applicant`, not `/applicant`) — see [project memory: cibseven-keycloak strips group-path slash](../../../docs/cib7.md#bpmn-files). |
| Large variables are `byte[]` | Anything declared with type `byte[]` in the README must carry a comment "stored bytes to spill to ACT_GE_BYTEARRAY" in BPMN output; anything > 4 kB **must** be declared `byte[]`. |
| DMN TTL | Every emitted `.dmn` carries `camunda:historyTimeToLive` (engine refuses deployment without it). |
| BPMN TTL | The `<bpmn:process>` element carries `camunda:historyTimeToLive`. Match the value in the README; default `P30D` if unspecified. |
| Form id ↔ formKey | Each user task in the README flow has a matching `forms/<id>.md` and the BPMN emits `camunda:formKey="react:<id>"`. |
| Service task ↔ spec file | Each service task in the README flow has a matching `service-tasks/<id>.md`. |
| Decision ↔ spec file | Each business rule task in the README flow has a matching `decisions/<id>.md` and the BPMN emits `camunda:decisionRef="<id>"` with `camunda:decisionRefBinding="deployment"` (the DMN ships in the same per-service deployment). |
| Literal decision | A `decisions/<id>.md` with `` **Kind:** `literal` `` has a `## Expression` `feel` block equal to the DMN's `<literalExpression>` text, a scalar output type, and no `external`, Java name or other expression language (§ 6). |
| Service examples | Each `decisions/<id>.md` has an `## Examples` table (and `## Examples without \`<rule>\`` for a demo rule), each README with a State fee a `### Fee examples` table, each `data/<entity>.md` a `## Seed`, each form with a value schema `## Submission examples`, each form definition `## Behaviour examples`, each service task with a payload template an `## Example`, and a README may carry `## Flow scenarios`. They are the services' tests: `DecisionExamplesTest`, `FeeExamplesTest`, `RegistrySeedTest`, `SubmissionExamplesTest`, `TemplateExamplesTest`, `FlowScenariosTest` and the frontend's `src/pack/behaviour.test.ts` run them (tagged `pack`). A missing examples table fails those checks; never write examples by reading the generated output back, write what the policy says. |
| Initiator pattern | User tasks owned by the initiator carry `camunda:assignee="${initiator}"`, not `candidateGroups`. The start event carries `camunda:initiator="initiator"`. |
| FreeMarker JSON safety | Generated `.json.ftl` files escape string values with `?json_string`. |
| MCP manifest fields | Every name in `mcp-service.json`'s `start.fields` and each `userTasks[].fields` is a property of the matching engine form schema, and every required property is offered (`mcp/src/services/pack.test.ts`). A manifest that fails this is refused at load and its service disappears from the agent's view. |
| MCP manifest user-task coverage | Every user task with a `camunda:formKey="react:<id>"` in the emitted BPMN has a matching `userTasks[]` entry in `mcp-service.json` with the same `formKey` (`mcp/src/services/pack.test.ts`, for every form with a schema). |
| Security: escaping | Every user-supplied value in a `.json.ftl` uses `?json_string`; in HTML bodies (PDF, email) `?html` as well. User values never go into a connector URL path unvalidated (docs/security.md rule 7). |
| Security: no client-minted secrets | Forms never generate tokens, link ids, payment references or any other credential in the browser (`crypto.randomUUID()` for a link token is a violation). Capability links are minted server-side (docs/security.md rule 3). |
| Security: system-owned variables | A form's `onComplete` variables and its MCP `userTasks[].fields` contain only the fields the form spec declares. DMN outputs, connector outputs, payment/consent state and config bean names (`ReservedBeansPlugin.RESERVED_NAMES`: `patchbayBaseUrl`, `backendBaseUrl`, `frontendBaseUrl`, `pdf`, `links`, `documents`) are never form output; a decision (`decision`, `medicalResult`, ...) is output only of the reviewer form that owns it; identity fields only of an applicant form whose process binds them in `IdentityFieldRegistry` (docs/security.md rule 2). |
| Variable policy coverage | `variable-policy.json` exists, its `processDefinitionKey` is the BPMN process id, and its `forms` keys equal the set of `camunda:formKey` ids in the emitted BPMN, no more and no fewer. `VariablePolicyFilesTest` fails the cib7 build otherwise. |
| Variable policy matches form and MCP | Each `forms.<id>` list equals the names derived from that form's Actions table (step 10), and equals the matching MCP `userTasks[].fields` plus its `notOffered`; `start` equals the MCP `start.fields` plus `start.notOffered`. `VariablePolicyFilesTest` holds them equal. A field the MCP manifest offers but the policy lacks makes `complete_task` fail with 403; a field the policy has but neither the form nor the README names is an open write. |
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
              camunda:historyTimeToLive="P30D">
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
               camunda:formKey="react:<form-id>"
               camunda:assignee="${initiator}" />
```

Group-scoped user task — anyone in the group can pick it up:

```xml
<bpmn:userTask id="Task_<Name>" name="<Display name>"
               camunda:formKey="react:<form-id>"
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

Registry read whose "not found" is a flag, not an incident (a 404 is a
normal answer; every mapping reads the body only on a 200, and the case
routes on the flag):

```xml
<camunda:outputParameter name="<entity>Found">${statusCode == 200 ? 'yes' : 'no'}</camunda:outputParameter>
<camunda:outputParameter name="<field>">${statusCode == 200 &amp;&amp; S(response).hasProp('<field>') &amp;&amp; S(response).prop('<field>').isString() ? S(response).prop('<field>').stringValue() : ''}</camunda:outputParameter>
```

`statusCode` and `response` are the http-connector's own outputs. Every
answer other than 200 (a backend outage too) reads as "not found"; say so
in the README's trade-offs. Flow line: a normal `service-task`; the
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

Flow scenarios (README `## Flow scenarios`, `FlowScenariosTest`) pass the
asynchronous steps with `{"runJobs": true}` (runs every due job until none
is left; connectors call a loopback stub that answers `pdf-render`,
`mail-send` and `documents/server-upload`, echoes the body of a registry
`PUT` (an upsert) with a 200, and answers 404 to everything else
unless the scenario's `"http"` says otherwise, e.g. an `increment`'s row),
fire a timer with
`{"fireTimer": "<event id>"}`, count calls with `{"expectCalls":
{"POST /api/v1/integrations/pdf-render": 2}}` (a key ending in `*` counts
every call starting with the rest: `"PUT /api/internal/registry/vehicles/*": 2`,
for keys the case computes; an `http` or `expectCalls` key is
`<METHOD> <path>`; `expectVariables` on a finished case reads its
process-scope variables from history), and start or complete as a
user with `"as": {"id", "firstName", "lastName", "email"}` (for identity
and `completedBy` variables).

JUEL variables exposed by the engine (use these in URLs; don't hard-code):

| JUEL | Source | Pattern |
|---|---|---|
| `${patchbayBaseUrl}` | `OutboundConfiguration.java` | Patchbay, the integration service: every external system (mail, PDF and any other) |
| `${backendBaseUrl}` | `OutboundConfiguration.java` | the backend: registry, documents, payments, case index |
| `${frontendBaseUrl}` | `FrontendConfiguration.java` | browser links embedded in emails |
| `${pdf}` | `PdfHelper.java` bean | `${pdf.decode(...)}`, `${pdf.encode(...)}` |
| `${links}`, `${documents}` | `CapabilityLinks`, `DocumentRenderer` | capability links; service documents (§ 7) |

These six are `ReservedBeansPlugin.RESERVED_NAMES`, the only beans an
expression or template can name (docs/service-files.md).

**A connector URL has one of these shapes** (`PackIntegrationTest` refuses any
other, and any query, fragment, `..` or escape such as `%2f` or `%3f`):

| URL | Downstream | Use |
|---|---|---|
| `${patchbayBaseUrl}/api/v1/integrations/mail-send` | integration `mail-send` v1 (Mailpit here) | send email |
| `${patchbayBaseUrl}/api/v1/integrations/pdf-render` | integration `pdf-render` v1 (pdf-renderer) | render a PDF |
| `${patchbayBaseUrl}/api/v1/integrations/<slug>` | another integration declared by a package in `patchbay/packages/` | another external system |
| `${backendBaseUrl}/api/public/**` | backend | public reference data (vehicle catalog) |
| `${backendBaseUrl}/api/internal/**` | backend | documents (move-pending, server-upload), payments quote, registry lookups, case index |

The service-task spec's "Downstream:" line names the integration
(`Patchbay integration mail-send (v1)`) or the backend module.

Rules when generating service tasks:
- **Never** set an `X-Internal-Token` or `X-API-Key` header. The engine's
  `OutboundCredentialsInterceptor` adds `X-API-Key` on Patchbay's
  `/api/v1/integrations/` and `X-Internal-Token` on the backend's
  `/api/internal/`, and removes both everywhere else; the engine's checks refuse a
  connector that sets either.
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
  <decision id="<decision-id>" name="<Display>" camunda:historyTimeToLive="P30D">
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
<decision id="<decision-id>" name="<Display>" camunda:historyTimeToLive="P30D">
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

---

## 7. FreeMarker payload templates

Path: `cib7/src/main/resources/templates/<task-id>.json.ftl`: the JSON the
connector sends, nothing else.

Rules:

- **Always** escape strings that hit JSON with `?json_string`.
- Default every process variable that might be null with `!""` (string) or
  `!0` (number).
- For `byte[]` attachments, re-encode with `${pdf.encode(varName)}`.
- **A document is not generated.** An email body or a PDF is a
  hand-designed document in `cib7/src/main/resources/documents/`
  (`email/<name>.ftl`, plain text; `pdf/<name>.ftlh`, HTML on the shared
  `/_brand.ftlh` layout). The generated payload only wraps it:
  `"text": "${documents.text("<name>", execution)?json_string}"` or
  `"html": "${documents.html("<name>", execution)?json_string}"`. The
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
- `pdf-render` v1: `{html, filename}`, both required; answers
  `{filename, base64}`, read with `${pdf.decode(S(response).prop('base64').stringValue())}`.

```ftl
<#-- mail-send payload for <task>; the body is documents/email/<name>.ftl -->
<#assign fullName = (firstName!"") + " " + (lastName!"")>
{
  "from": { "email": "process@openregistry.local", "name": "<issuer> POC" },
  "to":   [ { "email": "${(applicantEmail!"")?json_string}", "name": "${fullName?json_string}" } ],
  "subject": "${documents.text("<name>-subject", execution)?json_string}",
  "text":    "${documents.text("<name>", execution)?json_string}",
  "attachments": [
    { "filename": "${(pdfFilename!"document.pdf")?json_string}", "contentType": "application/pdf", "base64": "${pdf.encode(pdfBytes)}" }
  ]
}
```

Leave `attachments` out when the mail carries none.

---

## 8.0 Form definition v1

The default output for a form. The core renderer
(`frontend/src/forms/schema/SchemaForm.tsx`, format in `definition.ts`)
fetches it as `/content/forms/<id>.json` and refuses a definition outside v1 as
a whole. Map the spec one to one:

| Spec | Definition |
|---|---|
| header `Form id`, `Texts` (i18n namespace), the process id | `form`, `i18n`, `process`; `"version": 1` |
| Intro table | `intro: {edit, readOnly}` (text keys) |
| Summary table | `summary: [{label, variable, format, show}]`; format `text` `number` `currency` `decision`; show `always` `readOnly` `editing` (a non-`always` row is hidden while its value is empty). Instead of a plain variable a row can be: a template, `{label, template: <key>, variables: [...]}` (one text interpolating several variables, missing ones as `—`); options, `{label, variable, options: {<value>: <key>}}` (a coded value shown as text); or a list, `{label, variable, item: <key>, itemOptions?}` (a JSON list, each entry through a key interpolating its own properties; `itemOptions: {<property>: {<code>: <key>}}` shows a coded property, such as a sex or a status, as its text in each language) |
| Fields table, input types `display` `text` `textarea` `number` `email` `select` `file` `contacts` `radio` `rows`, `date` `time` `checkbox` | `fields: [{name, label, type, format, hint, placeholder, rows, identity, min, max, decimal, step, default, suffix, revealedBy, requiredMessage, rangeMessage, emailMessage, requiredWhenListed, source, file, contacts, options, table}]`. `text` takes `suffix` (a word appended on submit when missing, e.g. `OÜ`) and `fixedLength` (a value of exactly N characters; the input shows an underscore per missing character), as do `rows` columns; `number` takes `decimal: true` for fractions and `step`; `default` is the starting value of a `text`, `number`, `radio` or `select` field; `radio` takes `options: [{value, label, hint}]` (`default: ""` starts it with no choice, and with a `requiredMessage` the user must pick one: for a choice that has no "none" option, sent as `""` while hidden or unanswered); `rows` takes `table: {legend, add, removeAria, minRows, columns: [{name, placeholder, format, maxLength, fixedLength}], requiredMessage, incompleteMessage, formatMessage}` (column format `personalCodeEE`; the format message interpolates the row's values by column name); `identity: true` for "identity (from account)" text or email fields; `number` takes `min`/`max`/`rangeMessage`; `email` takes `emailMessage` and, for a conditional rule "list X non-empty → email", `requiredWhenListed: {field, message}`; `select` takes `source: {registry, value, label, formats, error}` (and `parent`, see below); `file` takes `file: {category, accept, maxBytes, dropLabel, existingVariable, existingFilename}`; `contacts` takes `contacts: {legend, namePlaceholder, emailPlaceholder, add, removeAria, nameMessage, emailMessage, duplicateMessage, notField}`; `revealedBy` = the action id that reveals the field. `date` (sent as `YYYY-MM-DD`, the engine's `isoDate`; `max: "today"` for "not in the future", checked against the device's local date; `requiredMessage`, `rangeMessage` for a wrong or future date), `time` (`HH:MM`, the engine's `time24`; `rangeMessage`), `checkbox` (completes as `Boolean`; `requiredMessage` = must be ticked, for `one of true`; `default` `"true"`/`"false"`). A `rows` column takes `type: text\|number\|radio\|select\|date\|time` (default `text`), `label` (needed for a tab display; a column needs a label or a placeholder), `options: [{value, label}]` (radio, select), `min`/`max`/`decimal` (number; `max: "today"` on a date), `default` (a new row's value), `optional: true` (may stay empty; every other shown column is required) and `when: {column, in\|notIn\|empty}` on another column of the same row (hidden = sent `""`, a number `null`). Number columns are sent as numbers. `table.orderColumn: <name>` adds each sent row's 1-based position (e.g. `order`) |
| Layout line, "Tab `x`" / "Section `x`" headings | `layout: {type: tabs\|sections, sections: [{id, title, fields: [...], when?}]}`. Every field except those revealed by an action sits in exactly one section, in spec order. `tabs`: one tab at a time with Previous / Next; Next checks only the current tab, the action checks everything and jumps to the first tab with a refused field. `sections`: one page with headings. A section's `when` hides the whole tab and its fields (not checked, sent empty). A `rows` field takes `table.itemTitle` (`{{index}}`), `display: tabs` (one inner tab per row, labelled inputs; needs `itemTitle` and a `label` on every column) or `list` (default), `maxRows`, and `countFrom: <number field>` (rows follow that field's value between `minRows` and `maxRows`; no add or remove buttons; an empty row is refused, not dropped; needs `maxRows`) |
| Resubmission line (send-back loop target) | `resubmittedWhen: "sendBackReason"`, `banner: {title, variable}`, `intro.resubmission`, the actions' `resubmitLabel` |
| Notices table | `notices: [{label, variable, show}]`; a notice may instead show a static text, `{text, label?}`, and take `tone: info\|warning` (a coloured box) and `when` |
| Conditions: a field's Required `when …`, "shown when", a summary row or notice "when …", a label "{A \| B}" by another field | one shared predicate `when: {field\|variable, in\|notIn\|empty}` (or `{allOf: [...]}` / `{anyOf: [...]}`, one level); on `fields[]`, `summary[]`, `notices[]` and layout sections. `variable` reads a process variable (booleans as `true`/`false`), `field` the form's current input. `fields[].labelWhen: [{when, label}]` swaps the label (first match). A date field can be tested with `{field, withTime: <time field>, olderThanHours: N}` as a UX hint only (the device clock; the engine decides). A field whose `when` fails is hidden, not checked and completes as empty (`""`, null, `false`, `[]`) |
| Conditional rules with a message | top-level `rules: [{when, field, in\|notIn\|required\|maxItems, message}]`, checked by the form before completing, after the field's own checks. Every rule needs the matching engine `if`/`then` on the same field in the value schema (step 10a); the frontend test (`src/pack/pack.test.ts`) "backs every form rule with an engine if" fails otherwise |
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

Texts are keys in the form's locale namespace; write the spec's English
text into `frontend/public/content/locales/en/<namespace>.json` and its translation
into each other `<lang>/<namespace>.json` (see **Languages**), and list the namespace in `catalog.json` (§ 8.1). A
key with a namespace prefix (`common:actions.submit`) is a core text and
stays in the core. A spec that needs an input type, format or behaviour
outside this table is a spec gap: stop and ask. The answer is either a new
renderer feature in `frontend/src/forms/schema/` or, rarely,
`Renderer: tsx`.

## 8.1 Catalog and display names

The SPA holds nothing service-specific. At startup it reads
`/content/catalog.json` (`frontend/src/pack/catalog.ts`, catalog format v1,
strict like the form definitions) and the texts of every namespace it lists,
before the first render.

`frontend/public/content/catalog.json`, rewritten in full from every service:

```json
{
  "$comment": "Generated from the Catalog sections of docs/business/services/*/README.md. Do not hand-edit. Read by frontend/src/pack/catalog.ts (catalog format v1).",
  "version": 1,
  "languages": ["<openregistry.languages, same order>"],
  "namespaces": ["catalog", "names", "consent (when a service has consent.md)", "<every form namespace, alphabetical>"],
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
  `services.<processKey>.fee` (the fee name on the payment page) and
  `issuers.<issuer-id>.name` / `.sub`.
- **`locales/<lang>/names.json`** translates display names: every `name=`
  of a process, task or activity in the generated BPMN, the English name
  as the key (dots and colons are fine), e.g.
  `{"Vehicle Registration": "تسجيل المركبات"}`. Write the English name as
  the `en` value. A name without an entry shows in English.

The README's Catalog section gives category, summary, fee name and issuer
in every declared language, and the Documents section the labels. If a
language is missing, stop and ask. `frontend/src/pack/pack.test.ts`
checks that every namespace exists in every declared language with the same keys
and that every text a form definition uses exists.

## 8. React form template

One file per form id, under `frontend/src/forms/<form-id>/<PascalCase>Form.tsx`.
Must implement the `FormProps` contract from
[`frontend/src/forms/types.ts`](../../../frontend/src/forms/types.ts):

```tsx
import { useState, type FormEvent } from 'react';
import type { FormProps } from '../types';

export default function <PascalCase>Form({
  data,
  onComplete,
  submitting,
  readOnly,
}: FormProps) {
  // One useState per field defined in the spec.
  const [<field>, set<Field>] = useState((data.<field> as <T>) ?? <default>);

  // If the form is on the send-back loop, show the reason banner.
  const sendBackReason = (data.sendBackReason as string) ?? '';
  const isResubmission = Boolean(sendBackReason) && !readOnly;

  const [error, setError] = useState<string | null>(null);

  async function handleSubmit(e: FormEvent) {
    e.preventDefault();
    setError(null);
    // Client-side validation as declared in the spec.
    // …
    await onComplete({
      <var>: { value: <value>, type: '<CamundaType>' },
      // Forms on the send-back loop clear the reason on resubmit.
      sendBackReason: { value: '', type: 'String' },
    });
  }

  return (
    <form className="form" onSubmit={handleSubmit}>
      {isResubmission && (
        <div className="form-banner form-banner-warn">
          <strong>Sent back for corrections.</strong>
          <p className="form-banner-body">{sendBackReason}</p>
        </div>
      )}

      <p className="form-intro">{/* short intro from spec */}</p>

      <label className="field">
        <span className="field-label"><Label></span>
        <input
          className="field-input"
          value={<field>}
          onChange={(e) => set<Field>(e.target.value)}
          disabled={readOnly}
        />
      </label>

      {error && <p className="form-error">{error}</p>}

      {!readOnly && (
        <div className="form-actions">
          <button type="submit" className="btn btn-primary" disabled={submitting}>
            {submitting ? 'Submitting…' : 'Submit'}
          </button>
        </div>
      )}
    </form>
  );
}
```

Camunda variable types: `String`, `Integer`, `Long`, `Double`, `Boolean`,
`Date` (ISO-8601 string), `Json` (Spin-typed object). Match the type declared
in the README's variables table.

Review-style forms (a read-only summary plus an outcome button row) are
form definitions now, not TSX: see
[`vehicle-review.json`](../../../frontend/public/content/forms/vehicle-review.json),
whose actions **Approve** / **Send back** complete with different `decision`
values.

---

## 9. Registry rewrite

Rewrite `frontend/src/forms/registry.ts` end-to-end. Keep the comment block,
keep `parseFormId`. Sort imports and entries alphabetically by form id:

```ts
import type { ComponentType } from 'react';
import type { FormProps } from './types';
import <PascalCase>Form from './<form-id>/<PascalCase>Form';
// … (one import per form across every service)

/**
 * Maps a logical form id to a React component. The form id is the part of the
 * BPMN `camunda:formKey` after the `react:` prefix (spec §6.1, §8.3).
 *
 * Generated by .claude/skills/service-builder — do not edit by hand.
 */
export const formRegistry: Record<string, ComponentType<FormProps>> = {
  '<form-id>': <PascalCase>Form,
  // … alphabetical
};

export function parseFormId(formKey: string | null | undefined): string | null {
  if (!formKey) return null;
  const prefix = 'react:';
  return formKey.startsWith(prefix) ? formKey.slice(prefix.length) : formKey;
}
```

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
sidecar validates with the engine's own form schemas (step 10's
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
    "formKey": "<first user task's form id>",
    "audience": "<applicant>",
    "name": "<First user task display name>"
  },
  "start": {
    "description": "<one sentence, mention `initiator` and identity fields are engine-set>",
    "fields": { "<varName>": "<what it means, in words an agent can ask the user with>" }
  },
  "userTasks": [
    {
      "formKey": "<form-id from forms/<id>.md>",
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
the policy's `start` list (step 10), each a property of `schemas/start.json`.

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
  Process instance `completed` → either auto-approved or accepted by civil servant.>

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
- Renaming a form id deletes the old `frontend/src/forms/<old>/` folder
  before writing the new one (ask first — a `git mv` from outside may be
  preferred for history).
- Removing a form / service-task / decision from the spec deletes the
  generated artifact (ask first) — both the source-tree files (BPMN, React,
  FreeMarker) AND the corresponding `userTasks[]` entry in
  `mcp-service.json`.
- Removing a `data/<entity>.md` deletes `registry/<entity>.yaml`, never an
  applied `db/registry/V<n>__*.sql`, and adds `V<next>__drop-<entity>.sql`
  only when the README's `## Registries` has the removal line of step 10b
  (registry, table, data loss accepted); without it, stop and ask.
- Adding a new service registers its forms in `registry.ts` alongside
  existing ones; existing entries from other services stay. The new
  service's `mcp-service.json` is generated fresh; `services.json` is
  rewritten to include the new entry alphabetically.
- Removing a service deletes its `cib7/...` outputs, its `frontend/src/forms/`
  folders, AND removes its entry from `services.json`. The `<service>/build/`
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

---

## 13. Testing handoff

After a successful run, print:

```
✓ Generated <N> file(s) for service "<service-key>"

Next:
  docker compose up --build
  → PartA: http://localhost:3000 as bart / bart
  → PartB: http://localhost:3000 as homer / homer
  → Cockpit:    http://localhost:8080/camunda/app/cockpit/  (incidents)
  → Mailpit:    http://localhost:8025                       (notifications)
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
          frontend/src/forms/
  git commit -m "<service>: <one-line summary>"
```

Don't run `docker compose` or `git commit` from the skill — those stay with
the human.
