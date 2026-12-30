# Service files

**When to read this:** before writing or changing a service's files, and
before changing code that reads them. Every service (vehicle and business
registration today) is a set of files in the modules that read them;
the specs under `docs/business/services/` are their source, and the
`/service-builder` skill writes the rest. This page says where each file
lives, its format and which code reads and checks it.

Contents: [Where each file lives](#where-each-file-lives) · [Formats](#formats) ·
[What templates and documents see](#what-templates-and-documents-see) ·
[PDF documents](#pdf-documents) · [Integrations a service may call](#integrations-a-service-may-call) · [Case records](#case-records) · [Brand tokens](#brand-tokens) ·
[Shared value rules](#shared-value-rules) · [What a service cannot do](#what-a-service-cannot-do) ·
[Checking the service files](#checking-the-service-files) · [Not supported yet](#not-supported-yet)

## Where each file lives

```
docs/business/services/<service>/        the specs (source of truth) and build/ (MCP manifests)
docs/business/services/build/services.json
cib7/src/main/resources/                 on the engine's classpath
├── processes/<service>/                 one engine deployment per folder
│   ├── <service>.bpmn, *.dmn
│   ├── <form-id>.form                   one Camunda form per user task, texts included
│   ├── variable-policy.json
│   └── schemas/<form-id>.json, <form-id>.engine.json, start.json
├── templates/*.json.ftl                 connector payloads
└── documents/                           email/*.ftl; _brand.ftlh, pdf/*.ftlh for old cases
domain-registry/db/migration/            the domain registry's Flyway baseline
└── V1.<n>__<entity>.sql                 one per registry (V1__baseline.sql is core)
backend/src/main/resources/              on the backend's classpath
├── consent/<purpose>.yaml
├── forms/<service>.yaml                 which form field goes to the case record, which to the engine
└── payment/<service>.yaml
document-service/src/main/resources/
├── documents.json                       the document categories
└── documents/<name>.yaml, .schema.json  who may create a PDF, from which data
document-renderer/templates/openregistry/
└── <name>.typ, <name>_<lang>.typ        the PDF itself, in Typst
frontend/public/content/                 served at /content/
├── catalog.json
└── locales/<lang>/<namespace>.json       catalog, names, consent
frontend/public/branding/                served at /branding/; on the engine's classpath as branding/,
├── brand.json, tokens.json, images      copied into the mobile image, mounted into Keycloak's
└── locales/<lang>/brand.json            login theme
deploy/keycloak/openregistry-users-0.json the realm's users
patchbay/packages/<nn>-<name>/           the Patchbay integrations, imported at every start
```

Every service in the repository is offered unless a deployment hides it:
`HIDDEN_SERVICES` names service folders the engine does not deploy and whose
cases it deletes, and the MCP sidecar leaves them out of its catalog. The
files stay; see [Hidden services](cib7.md#hidden-services-hidden_services).

The languages are `openregistry.languages` in the cib7 and backend
`application.yaml` and `languages` in `frontend/public/content/catalog.json`:
the same list in the same order (first entry the default), from `en`, `ar`,
`es`. A test fails when the three disagree.

Formats read by the SPA carry `"version": 1` (a form's `openregistry` object, the catalog,
`brand.json`, `tokens.json`) and backend descriptors a `platform` number
(`platform: 3`, consent descriptors with a case record and payment files `platform: 4`, form
descriptors and those of [PDF documents](#pdf-documents) `platform: 1`); a file
with another value is refused whole. Every format is **strict**: an unknown
key or a value outside its pattern refuses the file (or the start), never half
of it.

## Formats

| Path | Format | Read by | Checked by |
|---|---|---|---|
| `cib7/src/main/resources/processes/<service>/*.bpmn` | BPMN 2.0, `camunda:` namespace; user tasks `camunda:formRef="<form-id>" camunda:formRefBinding="deployment"` and never `camunda:formKey`; `candidateGroups` without a leading slash; connectors only to the [destinations a service may call](#integrations-a-service-may-call), with no `X-API-Key` or `X-Internal-Token` header; business rule tasks `decisionRefBinding="deployment"` | `ServiceDeployments` | `PackConformanceTest`, `PackIntegrationTest`, `ServiceSpecsTest` |
| `cib7/src/main/resources/processes/<service>/*.dmn` | DMN 1.3 with `camunda:historyTimeToLive="P1D"` (BPMN processes too); decision tables or (3.2) literal expressions; FEEL only: no other `expressionLanguage`, no FEEL `external` function, no Java names | the engine, in the service's deployment | `PackConformanceTest` (`DmnSafety`), `DecisionExamplesTest` |
| `cib7/src/main/resources/processes/<service>/variable-policy.json` | `processDefinitionKey`, `start` and `forms.<form-id>`: the variables a client may write; `identity`: variable to `givenName`, `familyName`, `fullName` (3.2) or `email`, set from the account and re-checked on completion; `completedBy` (3.2, optional): form id to (variable to `fullName`, `email` or `userId`), set from the user who completes that form's task and never client-writable; `caseNumber` (3.2, optional): `{prefix, width}`, the engine mints `<prefix><zero-padded counter>` per process at start as business key and variable `caseNumber` (unique and increasing, not gapless), and a client may then send no `businessKey`; `record` (optional): the entity of the service's [case record](#case-records), whose `get_<name>` the `records` bean and the `documents` bean read. A record-backed form lists only its engine fields, and a service with a case record has no `identity` section | `VariablePolicyRegistry`, `VariableWritePolicyFilter`, `IdentityFieldRegistry`, `CompletedByListener`, `CaseNumberProcessEnginePlugin` | `VariablePolicyFilesTest`, `IdentityFieldRegistryTest`, `CaseNumberPolicyTest`, `VariableWritePolicyFilterTest` |
| `cib7/src/main/resources/processes/<service>/schemas/*.json` | JSON Schema 2020-12 with `x-process` and `x-form`; may `$ref` the [shared value rules](#shared-value-rules). `<form-id>.json` is the form's full value schema; a [record-backed form](#case-records) also has `<form-id>.engine.json`, marked `"x-scope": "engine"`, the same shape over its engine fields only | `FormSchemaRegistry` (the engine-scope schema where there is one), the backend's form gateway, the MCP sidecar and `SubmissionExamplesTest` (the full schema) | `FormSchemaRegistryTest`, `FormDescriptorsTest` |
| `cib7/src/main/resources/templates/*.json.ftl` | FreeMarker producing JSON; every string `?json_string`; no `<#include>` | the engine's FreeMarker script engine (BPMN `resource=`) | `PackConformanceTest`, `ServiceSpecsTest` |
| `cib7/src/main/resources/documents/` | `email/<name>.ftl` (text), `pdf/<name>.ftlh` (HTML, only for [cases on earlier process versions](#files-of-earlier-process-versions)), subject documents `email/<name>-subject.ftl`, partials named `_*` (shared `_brand.ftlh`). The base file is English. Each language other than `en` has `<name>_<lang>` with the same extension; a partial may stay one shared file, but once it has a variant it needs all of them; no variant for an undeclared language or without its base file | `DocumentRenderer` (`documents` bean), with `LanguageLookupStrategy` | `PackConformanceTest`; `PackDocumentsTest` (the variants, per file and language) |
| `domain-registry/db/migration/V1.<n>__<entity>.sql` | PostgreSQL, part of the V1 baseline and rewritten in place: table `data.<name>` (`<name>` is the entity id with `-` as `_`), its seed, and `SECURITY DEFINER` functions `api.list_<name>()`, `api.lookup_<name>(<key>)`, and the writes `api.upsert_<name>(<key>, row jsonb)` and `api.increment_<name>(<key>, by integer)`; each function's PUBLIC execute revoked, `registry_anon` granted only a public list, `registry_engine` every function. A [case record](#case-records) has no seed and the six functions `get_`, `save_draft_`, `submit_`, `delete_draft_`, `facts_` and `update_<name>` instead, split between `registry_backend` and `registry_engine` | PostgREST (`domain-registry` container), Flyway one-shot `domain-registry-migrate` | `DomainRegistrySpecsTest` (functions, grants and seed against the spec); `domain-registry/test/run-tests.sh` (SQL and live HTTP, the anonymous refusals included) |
| `backend/src/main/resources/consent/<purpose>.yaml` | co-signing descriptor, `platform: 3`: process, variables, messages, wording; `platform: 4` adds `record: <entity>`, and then the applicant name fields, each detail's `variable` and the party names (looked up by `partyId` in the record list named like `variables.parties`) are case-record fields | `ConsentCatalog`, `ConsentController` | `ConsentCatalogTest`; `ConsentTextsTest` (the page texts in `frontend/public/content/locales/<lang>/consent.json` for every purpose, detail and document) |
| `backend/src/main/resources/payment/<service>.yaml` | state fee (its process waits in [`Task_WaitForPayment`](#the-payment-step)), `platform: 4`: process, fee name, recipient, currency, `invoice` (the category of the PDF the [invoice link](#the-payment-step) opens), `version` (optional, the fee rule's version as text, returned by the quote), `amount` flat or tiered by one engine-set variable | `FeeCatalog`, `FeeSchedule` (checkout, callback, `/api/internal/payments/quote/<id>`) | `FeeCatalogTest`; `PackConformanceTest` (tier variable not client-writable, `invoice` a document the process creates) |
| `backend/src/main/resources/forms/<service>.yaml` | form descriptor, `platform: 1`: `process`, `record` (the case record's entity; omitted without one), `start: {engine: [...]}`, and per form `record`, `identity`, `engine` and `reads` (field lists; an empty list is left out). See [Case records](#case-records) | the backend's form gateway (`/api/forms/**`) | `FormDescriptorsTest` (each list against the schemas, the policy and the data spec) |
| `document-service/src/main/resources/documents.json` | document categories, `platform: 3`: `by: applicant` (a signed-in user may upload) or `by: system` (only the engine files it; name starts `generated-`); the core adds `generated-certificate` | `DocumentCategories` in the document service (uploads accept only applicant categories, `server-upload` only system ones) | `DocumentCategoriesTest`; `PackConformanceTest` and `src/pack/pack.test.ts` (every category used is declared and labelled) |
| `document-service/src/main/resources/documents/<name>.yaml`, `<name>.schema.json`, `document-renderer/templates/openregistry/<name>[_<lang>].typ` | a [PDF document](#pdf-documents) | the document service, `document-renderer` | `DocumentTemplatesTest`, `document-renderer/test/run-tests.sh` |
| `deploy/keycloak/<realm>-users-0.json` | Keycloak users file (`realm`, `users`), imported after the core realm `deploy/keycloak/openregistry-realm.json` from the same directory, only when the realm is created on an empty `keycloak` database; users join core groups only (`/applicant`, `/civil-servant`, `/openregistry-admin`) and get their roles from them | Keycloak (`--import-realm`) | `RealmFilesTest` |
| `frontend/public/content/catalog.json` | catalog v1: namespaces, services (category, issuer), issuers (tone), `languages` (the same list as `openregistry.languages`), optional `dateFormat` (`dd/mm/yyyy`, `mm/dd/yyyy` or `yyyy-mm-dd`: every date shown and typed in it, values stay ISO `YYYY-MM-DD`). Without a readable catalog the SPA offers `en` only | `src/pack/catalog.ts` (`parseCatalog`, `loadPack`), then `src/i18n/languages.ts` restricts the portal to the list | `src/pack/pack.test.ts` (parses the catalog); `src/pack/catalog.test.ts` (the `languages` rules); the engine's language agreement test |
| `cib7/src/main/resources/processes/<service>/<form-id>.form` | Camunda Forms (form-js) schema carrying the form model v1 in `openregistry` properties, with the form's texts in every declared language; see [Form files](#form-files) | the engine (deployed with the BPMN, served by `GET /engine-rest/task/{id}/deployed-form`, which browsers reach as `GET /api/tasks/{id}/form`), the backend (`GET /api/cases/{id}/last-form`), `frontend/src/form-renderer/schema/camundaForm.ts` | `src/pack/pack.test.ts` (frontend), `PackConformanceTest` (engine) |
| `frontend/public/content/locales/<lang>/<ns>.json` | i18next JSON; `catalog`, `names` and `consent` (form texts live in the `.form` file); one file per language, all with the same keys, none for an undeclared language | `loadPack()`, for each catalog language; the mobile app reads `en` `catalog` (document labels) | `src/pack/pack.test.ts`: reads the languages from `catalog.json`, fails per key with `<lang>/<ns>.json lacks <key>` (plural forms compared by base key), names a missing file, and refuses a folder for an undeclared language (also: every BPMN `name=` translated, and `certificates.<process key>` in `catalog` for every service that issues a certificate) |
| `frontend/public/branding/brand.json` | brand v1: `logo.light`, `logo.dark`, `favicon` (bare image file names) | `src/pack/brand.ts`, `DocumentBrand`, the login theme (`deploy/keycloak/themes/openregistry/login/template.ftl`) | `src/pack/brand.test.ts` |
| `frontend/public/branding/tokens.json` | brand v1: [brand tokens](#brand-tokens) per scheme (hex), `fonts.display` / `fonts.body` (family names) | `src/pack/brand.ts`, `DocumentBrand`, the login theme, the mobile app (`mobile/lib/pack.dart`) | `src/pack/brand.test.ts` (with WCAG AA contrast) |
| `frontend/public/branding/locales/<lang>/brand.json` | `name`, `sub`, `portal`; one per declared language | `loadBrand()`, `DocumentBrand` (per declared language, English as fallback), the login theme, the mobile app (`mobile/lib/pack.dart`) | `src/pack/brand.test.ts`: `brand.json` for exactly the declared languages (the login theme reads them), a folder for an undeclared language refused, the core keys in each (`<lang>/brand.json lacks <key>`) |
| `patchbay/packages/<nn>-<name>/` | the unpacked content of a Patchbay export: `manifest.json` (`format: "patchbay-package"`, `formatVersion: 1`), `entities/` (payload definitions), `services/<slug>.json` with `services/<slug>.versions/<version>.json`, `contracts/`; no `connections/` or `secrets/`. Changed only by publishing in a Patchbay console and exporting over the folder, never by editing a version file | Patchbay (`MAPPER_IMPORT_DIR`, in folder-name order) | Patchbay's import at start (an integration that does not load is listed as broken in the console) |
| `docs/business/services/<service>/build/mcp-service.json` | MCP manifest, `version: 2`: `key` (the process), texts, `start.fields` and per user task `fields` (offered field to its description for the agent), `notOffered` (the form's other fields, written only by the portal form), `requiredDocuments`; no value rules: those are the engine's full `schemas/<form-id>.json` | `mcp/src/services/manifest.ts` | `mcp/src/services/pack.test.ts` (every field in the form schema, every required field offered, every form covered); `VariablePolicyFilesTest` (`fields` + `notOffered` = the policy's list, or for a record-backed form the descriptor's `record`, `identity` and `engine` lists together) |
| `docs/business/services/<service>/build/mcp-training.md`, `docs/business/services/build/services.json` | Markdown guidance for the agent; the services index | `mcp/src/server.ts` | none (generated by the service-builder, served as is) |

The details of each format sit with its reader: the Javadoc or JSDoc of the
class named above, and for generated files the service-builder skill
(`.claude/skills/service-builder/SKILL.md`).

## Form files

A user task's form is `processes/<service>/<form-id>.form`, deployed in the
same engine deployment as the BPMN, so a running case keeps the form of the
version it started on. The task names it with `camunda:formRef` and
`camunda:formRefBinding="deployment"`. A client gets an open task's form from
`GET /api/tasks/{id}/form` (the backend asks the engine's
`/engine-rest/task/{id}/deployed-form` with the caller's Bearer), under the
grant it has on the task, and a case's last completed form from `GET /api/cases/{id}/last-form`.

The file is a Camunda Forms (form-js) schema: `id` (the form id, which the
engine reads), `type: "default"`, `schemaVersion: 19`, `exporter`,
`executionPlatform: "Camunda Platform"`, `executionPlatformVersion`,
`components` and the top-level `openregistry` object. Components use only
built-in form-js types, because form-js refuses to import a file with any
other; everything form-js lacks sits in an `openregistry` object on the
component. The generator writes the defaults the form-js editor would add, so
opening and saving a form in Camunda Modeler changes nothing; still, the spec
is the source and a form is never edited in Modeler.

| Form model v1 | In the `.form` file |
|---|---|
| field `name`, `label`, `hint`, `default` | component `key` (`path` on a `dynamiclist`), `label` (`dateLabel` / `timeLabel` on `datetime`, `text` on a `display`), `description`, `defaultValue` (a number on `number`) |
| `text`, `email`, `textarea`, `number`, `select`, `radio`, `checkbox` | `textfield`, `textfield` with `validate.validationType: "email"`, `textarea`, `number`, `select` (with `valuesKey: "<key>Options"`), `radio`, `checkbox` |
| `date`, `time` | `datetime` with `subtype` |
| `file` | `filepicker` with `accept`; the rest of `file` in `openregistry.file` |
| `contacts` | `dynamiclist` (`defaultRepetitions: 0`) holding a `name` and an `email` textfield for viewing; `openregistry.contacts` |
| `rows` | `dynamiclist` (`defaultRepetitions` = `minRows`) with one component per column; `openregistry.table` without `columns`; a column's own keys in its component's `openregistry` (`type` when not `text`, `labelFromPlaceholder` when it has no label) |
| `display` | `text`; `openregistry.name` is the variable |
| `requiredMessage` | `validate.required: true` and `openregistry.requiredMessage` |
| `number` `min`, `max` | `validate.min`, `validate.max` |
| radio `options` | `values` (`{value, label, hint?}`) |
| layout | one `group` per section (`id` `Group_<section>`, `label` its title, its fields as components, `openregistry` with `section` and the section's other keys); fields outside every section follow the groups; top-level `openregistry.layout` is `tabs` or `sections` |
| every other field key | the component's `openregistry` |
| `process`, `intro`, `resubmittedWhen`, `banner`, `summary`, `notices`, `actions`, `rules`, `markRequired`, `hints`, `noticeStyle`, `printDocument`, `actionsWhenComplete`, `completeness` | the same keys in the top-level `openregistry`, with `version: 1` |
| the form's texts | `openregistry.texts.<lang>`, the i18next namespace named after the form id, for exactly the declared languages |

The form model v1 the `openregistry` keys describe: 3.3 adds conditions, rules, `date`/`time`/`checkbox`, typed row columns, layout and print; see the 3.3 entry above; 3.5 adds `markRequired`, notice `placement`, summary `listStyle`, the rows keys `legendHidden`, `singleRowPlain`, `rowNotices`, `lines`, `swap` and the column keys `rangeMessage`, `fillFrom`, `lockFirst`, `followFirst`, `notBeforePrevious`; see the 3.5 entry above; also a `select`'s `source.parent: {field, property, match?}` (cascading; a new parent choice clears the field and its children, the engine checks the combination in the value schema; a cascading select whose parent is empty drops its value) and `source.pickSingle: true` (picks the entry by itself while exactly one is offered and the field is empty; the user may still choose another), a field-level `sourceWhen: [{when, registry}]` on a `select` (reads another registry, keeping the rest of `source`, while its condition holds; a registry change clears the field and its cascading children), a `number` field's `disabledWhen: When` (drawn disabled, keeping its value, while it holds), `defaultWhen: [{when, value}]` on `text`, `textarea`, `number`, `email`, `date`, `time` (a computed default, fixed texts only), whose entries may instead be `{when, from: <field>}` (the field follows that other input field while the user has not typed over it, e.g. `{when: {field: ownerName, empty: false}, from: ownerName}`), top-level `hints: "below"`, `rangeMessage` on `date` and `time` columns, a layout section's `lines: [[field, …], …]` (one to three fields side by side, one column on a phone), notice tones `danger` and `success` with top-level `noticeStyle: "text"`; and `printDocument`: `{header: {lines, title, subtitle?, legal?, note?, logoLeft?, logoCenter?, mark?}, sections: [{title, hint?, rows: [{label?, cells}]}], footer}` (`logoLeft` and `logoCenter` are bare image file names under `content/images/`, lowercase `.png`, `.jpg` or `.svg`, drawn top left and top centre; `mark` is a text key drawn top right) with cells `{value}`, `{choice, lead?, options?}` (only the chosen option as text; every option as a ☐ while none is chosen), `{text}`, `{signature}`, `{stamp}`, `{today}` and `{table, columns, numbered}` (one row per entry), `value` and `choice` take an optional `caption`, `signature`, `stamp` and `today` hold their caption as the value, a `stamp` may take `rows: 2` to span two grid rows of its row's cells (the cells after it wrap beside it), and every cell but `table` takes an optional `span` 1–4 (`table` is always full width); an empty `rows`, `cells` or `columns` is refused: the print action prints it instead of the form, filled with the current values; a summary `item` list may take `itemOptions: {<property>: {<code>: <key>}}` to show coded entry properties as text; and top-level `actionsWhenComplete: true`: the closing actions appear only once the first completing action would accept the form, with a status line (`completeness: {incomplete, complete}`, else core texts) and a Show missing fields button meanwhile; a layout section's `titleWhen: [{when, title}]`; a `rows` field in tabs shows a › button to the next row's tab.

## What templates and documents see

| Name | In | What it is |
|---|---|---|
| case variables | templates, documents | the process variables in scope, loop variables included |
| `execution` | templates, documents | the current execution (`processInstanceId`, …) |
| `patchbayBaseUrl` | BPMN, templates | Patchbay, the address of every [integration](#integrations-a-service-may-call) |
| `backendBaseUrl` | BPMN, templates | the backend, for the [backend paths](#backend-paths) a service may call |
| `documentsBaseUrl` | BPMN, templates | the document service, for its two [paths](#integrations-a-service-may-call) |
| `frontendBaseUrl` | BPMN, templates, documents | the portal's public URL, for links in emails |
| `links` | templates, documents | mints capability tokens: `consent(execution, purpose, partyId)` for a purpose in `backend/consent/`, `payment(execution)`, `invoice(execution)` |
| `pdf` | BPMN, templates | `decode(base64)` to `byte[]`, `encode(byte[])` to base64; `transientBytes(base64)` and `transientName(text)` give the same as a transient value (below) |
| `records` | templates | `get(execution)`: the calling case's [case record](#case-records) as a map (camelCase fields, a list as a list of maps), from `get_<name>` of the policy's `record`; it takes no key, so a template reads only its own case |
| `caseOwner` | templates | `of(execution)`: the case owner's `givenName`, `familyName` and `email` as a map, a key absent when unknown; from Keycloak, or from `personSnapshot` in an assisted case |
| `record` | documents | the case record, the same map as `records.get(execution)`, loaded on first access, so a document that does not use it makes no call |
| `documents` | templates | `text("<name>", execution)`; `html(...)` only for [earlier process versions](#files-of-earlier-process-versions); `text("<name>-subject", execution)` comes back collapsed to one line |
| `brand` | documents | `name` (in the document's language), `primary`, `logo` (data URI or null) |
| `marks` | documents | only for [earlier process versions](#files-of-earlier-process-versions): `qr(url)` and `rosette(seed, colour)`, each an `<svg>` element: the QR code of an address with its quiet zone, and the sealed rosette of a case in the `#rrggbb` colour given. A certificate uses them through the macro `verification` of `_brand.ftlh`, which lists its parameters |
| `caseLanguage` | BPMN, templates, documents | the case language (below) |
| `S(…)` | BPMN, templates | Spin JSON |

The beans `patchbayBaseUrl`, `backendBaseUrl`, `registryBaseUrl`, `documentsBaseUrl`,
`frontendBaseUrl`, `links`, `pdf`, `documents`, `records` and `caseOwner` win
over case variables of the same name
(`ReservedBeansPlugin.RESERVED_NAMES`), so a client cannot redirect a
connector or a link by writing a variable. No other
Spring bean resolves by name in an expression or a template
(`BeanExposureTest`). `brand`, `marks` and `record` exist only in a document,
where they win over case variables too.

**The case language.** `caseLanguage` is a case variable the engine sets
when a process starts (`CaseLanguageListener`): the first language of the
start request's `Accept-Language` that `languages()` holds, matched on the
primary subtag (`es-CO` is `es`), else the default language; a start
without a request (message, timer, job) gets the default. A value already
present that is offered is kept, so a called process can receive its parent's
language. In BPMN and payload templates it is that stored value; a case
started before languages existed has none. In documents it is the language
the document is rendered in: the stored value or, when it is missing or not
offered, the default. A document writes `<html lang>` and
`dir` from it; FreeMarker's `.lang` stays `en`.

**Reserved.** `caseLanguage` is in `VariablePolicyRegistry.NEVER_WRITABLE`,
like `initiator` and the payment facts: no policy may list it (the engine
refuses to start: "'caseLanguage' is reserved and can never be written by a
client"; `VariablePolicyFilesTest`), and the policy filter refuses it in a
start or completion from anyone outside the administrator group
(`openregistry-admin`); the backend's account may not write it either (`BusinessAccountFilter`).

**Transient outputs.** A certificate's token is never kept: its connector
maps it with
`${pdf.transientName(S(response).prop('token').stringValue())}`. A
transient value is readable by the following tasks and templates of the same
transaction and never reaches `ACT_RU_VARIABLE` or history, so there is no
asynchronous boundary (`asyncBefore`, `asyncAfter`, a wait state) between the
connector that produces it and its last reader; the generator refuses one. A
retry after a failure starts again at the connector that produces it.

**Subject documents.** An email's subject is a document of its own,
`email/<name>-subject.ftl` with its language variants, and the payload
template writes
`"subject": "${documents.text("<name>-subject", execution)?json_string}"`.
The bean collapses the result to one line (every run of whitespace, line
separators and control characters becomes one space, and the ends are
stripped), so the file may end in a newline and an interpolated name cannot
add a mail header. The sender's
display name stays in the payload template.

## PDF documents

The document service makes a PDF from an approved template and data. One service task posts
`{template, owner, language?, data}` to `${documentsBaseUrl}/v1/documents` and keeps the `id` of the
answer; a repeated request answers with the same document.

To add a document:

1. Write the descriptor `document-service/src/main/resources/documents/<name>.yaml`:

   ```yaml
   platform: 1
   category: generated-approval-pdf   # a `by: system` category of documents.json
   callers: [engine]                  # engine, backend
   owners: [case]                     # case, person, company
   marks:                             # only for a certificate: QR code and rosette
     colour: "#1f6b45"
   filename:                          # its languages are the template's languages
     en: "certificate-{certificate.number}.pdf"
     es: "certificado-{certificate.number}.pdf"
   ```

2. Describe the data in `<name>.schema.json` (JSON Schema 2020-12), every field listed and
   `additionalProperties: false`. The caller sends facts: numbers as numbers, dates as `YYYY-MM-DD`.
   A certificate has `certificate {number, issuedOn, token}`; `marks` and the token go together, or
   the service does not start.
3. Write `document-renderer/templates/openregistry/<name>.typ` in English and `<name>_<lang>.typ` for
   every other language of the portal. Import `_layout.typ` and read the data from
   `/data/openregistry/<file name>.json`. The template gets `data`, `reference` (the owner's id),
   `portal`, `brand {name, logo}` and `marks {qr, rosette}`. The rules, and why a value is printed with
   `entered(..)`, are in the `document-renderer-conventions` skill.
4. Add examples to `document-service/src/test/resources/examples/`: `<name>.short.json` and
   `<name>.long.json`, the second with long and non-Latin text in every field. `texts` lists what the
   PDF must show, `pages` its number of pages.
5. Run `mvn -f document-service/pom.xml test` and `sh document-renderer/test/run-tests.sh`, and look at
   the PDFs in `document-service/target/rendered/`.

A wrong descriptor, an unknown key or a missing schema stops the service's start.

### Files of earlier process versions

A case keeps the process version it started on. Cases started before the document service made the
PDFs still use the templates, email texts and `documents/pdf/` files listed in
`cib7/src/test/resources/legacy-cases/files.txt`. Such a file is never changed, deleted or used by a
new step; a changed text gets a new file name (`LegacyFilesTest`, `LegacyCaseTest`).

## Integrations a service may call

A connector's `url` is one of these destinations, a plain value with no
query, fragment, `..` or escape (`%2e`, `%2f`, `%3f`, `\`) (`PackIntegrationTest`):

- `${patchbayBaseUrl}/api/v1/integrations/<slug>`, where `<slug>` is an
  integration a package under `patchbay/packages/` declares (`mail-send`
  today), except `pdf-render`, which only
  [earlier process versions](#files-of-earlier-process-versions) call, and the [person integrations](#person-integrations-backend-only),
  which are reserved for the backend;
- `${backendBaseUrl}<path>` for one of the [backend paths](#backend-paths);
- `${documentsBaseUrl}/v1/documents` ([PDF documents](#pdf-documents)) and
  `${documentsBaseUrl}/v1/uploads/file`, which files a staged upload under the
  case (`{owner, pendingKey, category, filename, contentType}`); both answer
  `{"id": "…"}`;
- `${registryBaseUrl}/rpc/<function>` for a [registry function](#registry-functions).

A connector sets no credential. The engine adds `X-API-Key` only to calls
under Patchbay's `/api/v1/integrations/`, `X-Internal-Token` only to calls
under the backend's `/api/internal/`, and `Authorization` only to the domain
registry's `/rpc/` and the document service's `/v1/`, each with its own token.
It removes all three from every other request, a header the BPMN set included (`OutboundCredentialsInterceptor`,
`OutboundCredentialsInterceptorTest`). The engine's checks refuse a connector
that sets one.

### `mail-send` v1

Sends one email. Patchbay maps it to the deployment's mail system (Mailpit
here).

| Field | Type | Required |
|---|---|---|
| `from` | object | yes |
| `from.email` | text | yes |
| `from.name` | text | no |
| `to` | list of objects, one per recipient | yes |
| `to[].email` | text | yes |
| `to[].name` | text | no |
| `subject` | text | yes |
| `text` | text, the plain-text body | yes |
| `attachments` | list of objects | no |
| `attachments[].filename` | text | yes |
| `attachments[].contentType` | text, a media type | yes |
| `attachments[].base64` | text, the file's bytes in base64 | yes |

The answer is `{ "messageId": "…" }` (optional; the mail system's id for the
message). `to` is a list even for one recipient. `from` is in the model
because the sender name is the brand. There is no `html` body in v1.
Text passes through unchanged, so any language works; every value in the
template still goes through `?json_string`.

Where a call is refused: Patchbay refuses a call without `to` with 400 and
the field named (`"problems": ["to: required"]`), before the mail system is
called; that it checks the required fields inside list items is not verified.
It checks that a field is present, not that a list has items: `"to": []` passes Patchbay, and the mail system refuses it with 400
(Mailpit: `no recipients`), which comes back to the engine as the
connector's answer; no mail is sent either way. A service task whose
recipient can be missing is guarded in the BPMN, before the call.

### `pdf-render` v1

Only for [earlier process versions](#files-of-earlier-process-versions). Renders one HTML document to PDF. Patchbay maps it to the core PDF renderer.

| Field | Type | Required |
|---|---|---|
| `html` | text, a whole HTML document (`documents.html(...)`) | yes |
| `filename` | text | yes |

The answer is `{ "filename": "…", "base64": "…" }` (both optional in the
model), the rendered file's bytes in base64; a response mapping reads it as
`${pdf.decode(S(response).prop('base64').stringValue())}`.

### Changing a model

Adding an optional field is safe; adding a required field, renaming or
removing a field, changing its type, or renaming a slug needs every BPMN and
template that calls it changed in the same commit. A change to how Patchbay
maps a model onto the external system, with the model unchanged, is a new
version of its package (`patchbay/packages/`) only.

### Adding an integration

A new external system is a new Patchbay package in
`patchbay/packages/<nn>-<name>/` ([format](#formats)), one integration per
package (the person integrations, replaced together, share one), built and tested in a local Patchbay console of the release
`patchbay/Dockerfile` pins, published there, exported, and unpacked over the
folder. Every package there is imported at start, and a service may call any
integration they declare. A package
holds no address and no secret: those come from the deployment's
environment, `MAPPER_URL_*` on the `patchbay` service, named after the
contract (`pdf-renderer` reads `MAPPER_URL_PDF_RENDERER`). A contract whose
id starts with `pack-` is configured per instance: its
`MAPPER_URL_PACK_*`, `MAPPER_HEADER_PACK_*` and `MAPPER_SECRET_PACK_*`
variables are not in the deploy kit but in each host's `patchbay-pack.env`,
which the deploy refuses when an address names a compose service. The
prefix is only that; all packages are in this repository
(`patchbay/README.md`).

### Person integrations (backend only)

`person-find`, `person-create` and `person-update` (package
`patchbay/packages/30-person-registry/`) reach the deployment's person
registry. They are reserved for the backend's back-office; a process reads
the person from the variables the backend sets when it starts a case for them
(below), and the
engine's checks refuse a connector that calls a `person-*` slug. The model is
neutral, so a national population registry replaces the registry by
replacing this package.

| Integration | Input | Answer |
|---|---|---|
| `person-find` | `personalCode` | the person |
| `person-create` | `personalCode`, `givenName`, `familyName`, `contacts`, `actingUser` | the person |
| `person-update` | `id`, `givenName`, `familyName`, `contacts`, `actingUser` | the person |

The person is `id`, `personalCode`, `givenName`, `familyName` and
`contacts`, a list of objects with `kind` (`mobile`, `phone`, `email`),
`value`, `relation` (`self`, `relative`, `representative`, `other`), `name`
(the other person's name; `null` for `self`) and `primary` (at most one per
kind). Every input field is required except a contact's `name` and `primary`;
`contacts` on `person-update` is the whole new list. `actingUser` is the civil
servant's username, which the registry records with every change. A refused
call keeps the registry's status and a body whose `message` is a fixed code:
`person_not_found` (404), `person_exists` (409), `invalid_personal_code`,
`invalid_name`, `invalid_contacts`, `invalid_contact`, `two_primary_contacts`,
`acting_user_required` (400). A missing input field is refused by Patchbay
before the registry is called, with 400 and `"problems"`. A personal code is
11 letters or digits, trimmed and upper-cased by the registry.

Replacing the registry: a package that maps the same three integrations,
same slugs and models, to the other registry's API. A registry that accepts
no writes gets a package with `person-find` only, and the deployment sets
the backend's `PERSONS_WRITES=false`, so a create or an edit is refused as
`not_supported` without a call. Patchbay passes the other
registry's refusals through unchanged, so the back-office shows one whose
code is not above as a failed call.

### Assisted start variables

A case a civil servant starts for a person carries four platform variables,
set only by the backend's service account and never writable from a form
(`VariablePolicyRegistry.NEVER_WRITABLE`), so a spec must not declare them:

| Variable | Value |
|---|---|
| `onBehalfOf` | the owner: an account, or `person:<registry id>` until the person has one; `initiator` is set from it |
| `assistedBy` | the civil servant who started the case |
| `applicantCode` | the person's personal code |
| `personSnapshot` | Json: the person as the registry gave it at the start (`personId`, `givenName`, `familyName`, `contacts`) |

A service needs nothing extra for this. Its identity fields (the spec's
`identity` bindings) are filled from `personSnapshot` instead of the owner's
account and checked against it on completion, its applicant tasks are open to
`civil-servant` while the owner stays the assignee, and the case history shows
the owner. A process may read the variables, for instance to address mail to
the snapshot's primary email.

### Backend paths

`/api/internal/payments/quote/<processInstanceId>` (the case's state fee, as
`amount`, `currency` and, when the payment descriptor has one, `version`).
`/api/internal/documents/move-pending` and `/api/internal/documents/server-upload`
remain for [earlier process versions](#files-of-earlier-process-versions).

### The payment step

A service with a state fee (`payment/<service>.yaml`) waits for the payment in a
receive task whose id is exactly `Task_WaitForPayment`, and a service without a
fee has no step with that id. The backend tells the applicant that a payment is
due when this step opens and takes the notification as read when it ends, and
the portal offers the payment link while it is open; a step with another name
would do neither. Before it, one step creates the invoice and the next emails
`${frontendBaseUrl}/invoice/${links.invoice(execution)}`: the page `/invoice/<token>`
offers the case's document of the payment file's `invoice` category for 30 days, also
after the fee is paid. `PaymentStepTest` (backend, tagged `pack`) checks it.

Two more notifications need nothing from a service but its usual files: a user
task assigned to `${initiator}` that opens while `sendBackReason` is not blank
tells the applicant that the application was sent back (so the form that answers
clears the variable), and the variable `certificateDocumentId`, which the step that creates the certificate
sets, that it is ready.

### Registry functions

`${registryBaseUrl}/rpc/<function>`, always `POST` with a JSON body, for a
function generated from a declared registry: `list_<name>` (`{}`),
`lookup_<name>` (`{"<key>": ...}`, 404 `not_found` when missing),
`upsert_<name>` (`{"<key>": ..., "row": {...}}`, a strict typed
insert-or-update of the fields sent, answering the row) and
`increment_<name>` (`{"<key>": ..., "by": n}`, 1 to 1000, answering the row
after one atomic update). A bad body answers 400 `invalid_row`,
`invalid_key` or `invalid_increment`. The engine fails a call answered
with 300 or above (a 404 passes only with the connector input
`acceptNotFound=true`), so an error status becomes an incident.
`PackIntegrationTest` refuses a function no generated file creates, except
the one core function below.

**Issuing a certificate.** `issue_certificate`
(`{"case_id": ..., "row": {"serviceKey", "number", "subject", "rosetteSeed"}}`)
records the case's certificate in the core's certificate register and answers
`{"token", "number", "issuedOn"}`; a case that already has an entry gets it
back unchanged, so a retry prints the same certificate. The four fields are
required text of at most 255, 64, 500 and 64 characters. `subject` is what the
certificate was issued for, in one line, and is shown to anyone who holds the
paper: it names no person. The task is asynchronous and the task that
creates the PDF runs in its transaction, because the token is transient:

| Output | Mapped as |
|---|---|
| `certificateToken` | `${pdf.transientName(S(response).prop('token').stringValue())}`, never otherwise (`TransientOutputsTest`) |
| `certificateNumber`, `certificateIssuedOn` | `${S(response).prop('number').stringValue()}`, `${S(response).prop('issuedOn').stringValue()}`; ordinary variables the engine sets, which the document prints |

The task sends them as `certificate {number, issuedOn, token}` in the data of
`/v1/documents`. The template's descriptor gives the rosette's `marks.colour`,
which is the `--cat-<category>` of `frontend/src/styles/tokens.css` for the
service's category (`CertificateColourTest`). The register's other
functions (`verify_`, `get_` and `withdraw_certificate`) are the backend's, and
a connector may not call them. Once the PDF is made, an asynchronous
`send-certificate-email` tells the applicant that it is ready, if the case has
an email address.

A document may be printed in two languages, the second smaller under the first
(`_layout.typ`). Each `_<lang>` variant puts its own language first. Both
example certificates do this.

For a [case record](#case-records) the engine calls only `facts_<name>`
and `update_<name>`, both with `{"case_id": "<the process instance id>", ...}`.
`facts_<name>` writes as well as reads: it marks the submission it answers as
consumed, after which `submit_<name>` refuses that task's id with 409
`consumed` ([One submission per read](#case-records));
`get_<name>` is called by the `records` and `documents` beans, never by a
connector.

## Case records

A service whose application must not live in engine variables declares it as
a **case record**: a `data/<entity>.md` with
``**Kind:** case record of `<process>` (key `caseId`, the process instance id)``.
The record lives in the domain registry under the case's process instance id,
so no variable binds case and record and no client can point a case at
another record. The engine keeps only the facts it routes on, and reads those
from the record itself. Opening the service starts the case with no data; the
first user task is the form that writes the record.

**Fields** have a **Written by** column:

- `form <form-id>`: the backend writes it when that form is submitted. At
  most one form per service writes record fields, and never the start.
- `owner given name`, `owner family name`, `owner email`: the engine writes it
  from the `caseOwner` bean in a generated task right after the start event.
- `engine`: a service task writes it with `update_<name>`.

Types are a registry's (string with max, integer, number, boolean) plus
`list, max N, of <name> <type> [<max>], ...`, a list of objects stored as
`jsonb` whose items are checked by the same rules. A list ending in
`; parties` gets `partyId` `p1`, `p2`, ... by position on every submit,
replacing any the client sent. Every field is a nullable column; `Required`
`yes` is enforced on submit, not on a draft.

**Fixed columns**, added by the generator and declared by no spec: `caseId`
(at most 64 characters), `status` (`draft` or `submitted`), `operationId`
(the task id of the last submit), `factsOperationId` (the `operationId` whose
facts the engine last read), `processDefinitionKey`,
`processDefinitionVersion`, `formId`, `submittedBy`, `submittedAt`, `draft`
(jsonb), `createdAt`, `updatedAt`.

**Facts** are what `facts_<name>` answers, derived from the submitted values
only, and never a name, an email, a code or an age. The rules are a closed
set:

| Rule | Answers |
|---|---|
| `= <field>` | the field |
| `= <field>, default <literal>` | the field, or the literal when it is null or empty |
| `count of <list>` | the number of items, 0 when null |
| `<field> is an email` | a boolean |
| `party ids of <list>` | `[{"partyId": "p1"}, ...]` |
| `<field> at least <n>` | a boolean, null when the field is |

**Functions.** `domain-registry/test/fixtures/test-cases.sql` is the complete
generated example.

| Function | Does | Granted to |
|---|---|---|
| `get_<name>(case_id)` | the fields, the fixed columns and `draft`; 404 `not_found` | `registry_backend`, `registry_engine` |
| `save_draft_<name>(case_id, row)` | checks the form-written fields sent (types and lengths only) and stores them as `draft` | `registry_backend` |
| `submit_<name>(case_id, operation_id, meta, row)` | checks the form-written fields with the required ones, assigns party ids, replaces every form-written field (absent is null), marks the row `submitted` and clears `draft`; 409 `consumed` when the engine has already read the facts of this `operation_id` | `registry_backend` |
| `delete_draft_<name>(case_id)` | deletes a row never submitted; 409 `submitted`, 404 `not_found` | `registry_backend` |
| `facts_<name>(case_id)` | marks the submission consumed (`factsOperationId` becomes `operationId`) and answers `caseId` and the facts of the submitted values, in one statement; 404 before the first submit | `registry_engine` |
| `update_<name>(case_id, row)` | inserts or updates the owner- and engine-written fields sent | `registry_engine` |

`registry_anon` gets nothing, and a case record has no seed, no operations
and no public access.

**One submission per read.** The operation id is the task id. Two submits of
one task can both pass the backend's check before either completes it, and a
late one could replace the record after the engine has read the facts of the
other: the decision would route on one application and the documents read
another. So `facts_` stamps the operation id it read, and `submit_` refuses
that id with 409 `consumed`, inside its upsert (the conflict branch locks
and re-reads the row, so the check holds against a concurrent `facts_`). A
send-back round is a new task, so a new id, and submits again.

**Record-backed forms.** A form that writes record fields is record-backed.
Its client sends every field to the backend (`POST /api/forms/tasks/{taskId}`),
which checks the body against the full `schemas/<form-id>.json`, refuses an
identity field that differs from the record, submits the record fields with
`submit_<name>` and then completes the task with the caller's own token and
only the engine fields. The engine checks those against
`schemas/<form-id>.engine.json` and the policy, which lists only them. The
generated `backend/src/main/resources/forms/<service>.yaml` says which field
is which:

```yaml
# Generated from docs/business/services/<service>. Do not hand-edit.
platform: 1
process: <process>
record: <entity>
start: { engine: [] }
forms:
  <form-id>:
    record:   [<fields the form writes to the record>]
    identity: [<owner-written fields the form shows>]
    engine:   [<every other complete-with field>]
    reads:    [<the record and identity fields the form shows, its Summary's included>]
```

A form no descriptor lists passes the gateway unchanged: all its fields are
engine fields.

**After the form.** A generated service task right after the record-backed
user task (`asyncBefore`) calls `facts_<name>` and maps each fact to a
variable; decisions and gateways route on those. Payload templates read the
record with `records.get(execution)`, documents with `record`, and the owner
with `caseOwner.of(execution)`; none of it is copied into a variable.

## Brand tokens

`tokens.json` may set, per colour scheme: `primary`, `primary-hover`,
`primary-ink`, `primary-soft`, `primary-soft-border`, `mesh-1` to `mesh-4`,
`banner-bg`, `banner-fg`, `banner-strong`; and the fonts `display` and
`body`. Every other token in `frontend/src/styles/tokens.css` is core. The
list lives in `BRAND_COLOR_TOKENS` / `BRAND_FONT_TOKENS`
(`frontend/src/pack/brand.ts`); adding a name is safe, removing one
a major.

## Service examples

A service's tests are data in its spec, and the module suites run them, so a
service's expected behaviour holds on every change:

| In the spec | Run by | Against |
|---|---|---|
| `decisions/<id>.md` `## Examples` (and `## Examples without \`<rule id>\``) | `DecisionExamplesTest` (engine) | the DMN, each row matching exactly one rule; a literal decision (3.2, `` **Kind:** `literal` ``) evaluated as one expression, its `## Expression` block equal to the DMN |
| README `### Fee examples` under `## State fee` | `FeeExamplesTest` (backend) | the backend's `FeeSchedule` on `payment/<service>.yaml`, plus the section's recipient, currency and invoice |
| `data/<entity>.md` `## Seed` (a registry, not a case record) | `DomainRegistrySpecsTest` (engine) | the seed rows of the generated SQL |
| `forms/<id>.md` `## Submission examples` | `SubmissionExamplesTest` (engine) | the form's value schema, the one the engine checks completions with |
| `forms/<id>.md` `## Behaviour examples` | `src/pack/behaviour.test.ts` (frontend) | the portal's form renderer on `processes/<service>/<id>.form`: what an action sends, or the errors it shows; `(initial)` the starting inputs |
| README `## Flow scenarios`, one `### Scenario: <name>` each | `FlowScenariosTest` (engine) | the deployed process with the job executor off: start, complete tasks, expected tasks, variables and the step the case waits at; since 3.2 also `runJobs` (run due jobs, connectors answered by a loopback stub or the scenario's `http`), `fireTimer`, `expectCalls` and `as` (start or complete as a user); `http` and `expectCalls` keys are `<METHOD> <path>`, since 3.6 `<METHOD> <path>?<raw query>` for a call with a query (matched exactly), and an `expectCalls` key ending in `*` counts every call whose `<METHOD> <path>` starts with the rest; an `http` key ending in `*` answers every call that starts with the rest and has no key of its own (`"GET /api/internal/payments/quote/*"`, whose path ends in the case id). A step `{"message": "PaymentReceived", "variables": {...}}` correlates that message to the case with those variables, as the backend does for a payment. A step completing a [record-backed form](#case-records) is `{"complete": "<task>", "variables": {<engine fields only, may be {}>}, "record": {<the facts_ answer>}}`: the test serves `record` as the answer of `facts_<name>` from a stub registry and runs the facts job itself |
| `service-tasks/<task>.md` `## Example` (and `## Example: <case>`) | `TemplateExamplesTest` (engine) | the payload template with the engine's beans, expectations by JSON pointer (a JSON literal, `contains "…"`, `matches "…"` or `lacks "…"`); again with a hostile suffix on every string of text, which must still give a JSON object and keep every `lacks`. A request for a PDF is also checked against the document service's template: its caller, owner, language and data schema. Two top-level keys of an example are not case variables: `"$record"` is what `records.get(execution)` (and a document's `record`) answers, and `"$caseOwner"` what `caseOwner.of(execution)` answers |

Cells are JSON literals in backticks. Examples are required wherever the
section exists; flow scenarios are recommended, not required.

In a flow scenario, `{"expectEnded": "<end event id>"}` checks where the case
ended, and `runJobs` leaves a timer that is not due (`fireTimer` fires it).
Without an `http` answer of the scenario's own, the stub answers `/v1/documents`,
`/v1/uploads/file` and `mail-send` with an id,
`upsert_<entity>` with the body it was sent, `issue_certificate` with a fixed
token and date, and every other call with 404, so a registry lookup finds
nothing.

## Shared value rules

`cib7/src/main/resources/schemas/core-v1.json`
(`https://companylab.ai/schemas/core/v1.json`) defines `nonBlank`, `email`,
`emailOrEmpty`, `vin`, `personalCodeEE`, `contact`, `pendingUpload`,
`pendingUploadOrNull` and, since 3.2, `isoDate` (`YYYY-MM-DD`, a real month
and day), `time24` (`HH:MM`, 00:00 to 23:59) and their `isoDateOrEmpty` /
`time24OrEmpty` variants for the value schemas to `$ref`.

## What a service cannot do

- Loop over a list with a multi-instance task: a loop is a multi-instance
  subprocess whose connector outputs are local to each instance (3.2,
  `PackConformanceTest` / `BpmnPatterns`).
- Run code: a service is data. BPMN may call connectors, the beans above, Spin,
  and the classes released for service BPMN (today
  `com.openregistry.engine.consent.ConsentPartiesListener`, the task listener that
  builds the co-signing parties). No Java delegate or expression of its own,
  no script task, no inline script, no form of its own code: every form is a
  `.form` file drawn by the portal's renderer. `PackConformanceTest` checks
  the BPMN for this.
- Name an engine bean: expressions and templates resolve only the names in
  [What templates and documents see](#what-templates-and-documents-see)
  (`BeanExposureTest`). This is not a sandbox yet: through `execution` and
  Java method calls, a BPMN expression or a payload template can still reach
  the engine's configuration and the process environment. Payload templates
  refuse `?new` and `?api`, and the engine's checks refuse reflection-like
  expressions (`getClass`, `forName`, `execution.processEngine…`;
  `PackIntegrationTest`), but an image built without those checks is not
  protected: service files are reviewed code with the engine's power.
- Send a credential, or call anything but the
  [offered destinations](#integrations-a-service-may-call): a connector sets no
  `X-API-Key`, `X-Internal-Token` or `Authorization`, and the engine adds each only for its
  own destination (`PackIntegrationTest`, `OutboundCredentialsInterceptorTest`).
- Reach the platform's own services through an integration: packages carry
  no address or secret, the deploy refuses a `patchbay-pack.env` address
  naming a core host, and Patchbay shares no network with Keycloak,
  Postgres, RustFS, Graylog or the backend (docs/security.md rule 9).
- Add an HTTP endpoint: registries and co-signing choose an access class
  from a closed set; everything else is core (docs/security.md rule 5).
- Touch a core table: registry migrations run in their own schema.
- Grant access: authorization is core (docs/security.md rule 1); a service's
  BPMN names candidate groups, it creates no grants.
- Inject markup or CSS: values are escaped by format (`?json_string`,
  `.ftlh`), colours are hex, fonts are names, images are bare file names.

## Checking the service files

The checks named in the tables above run in the modules' normal suites
(`mvn verify` in cib7 and backend, `npm test` in frontend and mcp), on every
pull request and before every image is published (`quality.yml`). The JUnit
ones are tagged `pack`, so `mvn -f cib7/pom.xml test -Dgroups=pack` runs
only them.

## Not supported yet

- Groups and roles of a service's own: users join the core groups,
  because only those get engine grants (`AuthorizationBootstrap`).
- App icons (PNG) from the branding: the mobile app's icons are the core mark.
- Font files in the branding: a brand font must be one the page already loads.
