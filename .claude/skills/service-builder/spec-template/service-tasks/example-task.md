<!--
  Service-task spec — one file per BPMN service task. Filename = task id
  (kebab-case, must match the id used in the README flow).

  The service-builder skill emits a <bpmn:serviceTask> with an inline
  <camunda:connector> (http-connector) and, if `payload-template` is set
  below, a FreeMarker file at cib7/src/main/resources/templates/<task-id>.json.ftl.

  Replace ALL `<…>` placeholders. Delete sections that don't apply.
-->

# Service task: `<task-id>`

**Task id:** `<task-id>` (kebab-case, globally unique)
**BPMN task id:** `Task_<PascalCase>` (the id used inside the BPMN file)
**Display name:** `<Name shown in Cockpit / mermaid>`
**Connector:** `http-connector`
**Async-before:** `true` | `false` (default `true` — lets the engine acknowledge
  the previous step before this one runs)

## Request

| Field | Value |
|---|---|
| Method | `GET` \| `POST` \| `PUT` \| `DELETE` |
| URL | `${patchbayBaseUrl}/api/v1/integrations/<slug>` \| `${documentsBaseUrl}/v1/documents` \| `${backendBaseUrl}/api/internal/<path>` |
| Headers | `Accept: application/json`, `Content-Type: application/json`, … |

Downstream: <Patchbay integration `mail-send` (v1) | document service (the engine adds its token on `/v1/`) | backend <module> (the engine adds `X-Internal-Token` on `/api/internal/`)>.

A URL has one of these shapes and no query, fragment or `..`. **Don't
hard-code** a system URL, and **don't** set an `X-Internal-Token`,
`X-API-Key` or `Authorization` header: the engine adds `X-API-Key` on Patchbay's integrations and
`X-Internal-Token` on the backend's `/api/internal/` itself.

| URL | Downstream | When |
|---|---|---|
| `${patchbayBaseUrl}/api/v1/integrations/mail-send` | integration `mail-send` v1 | sending mail |
| `${documentsBaseUrl}/v1/documents` | document service | creating a PDF from one of its templates |
| `${documentsBaseUrl}/v1/uploads/file` | document service | filing a staged upload under the case |
| `${patchbayBaseUrl}/api/v1/integrations/<slug>` | another integration declared by a package in `patchbay/packages/` | another external system |
| `${backendBaseUrl}/api/internal/**` | backend | business calls (engine-only) |
| `${backendBaseUrl}/api/public/**` | backend | public reference data without personal data |

A NEW external system is a Patchbay integration exported into a new package
`patchbay/packages/<nn>-<name>/`, not a literal URL or a new
`*Configuration.java` bean.

## Payload (request body)

Pick **one** of the two patterns:

### A. Inline payload (short, no FreeMarker)

```
payload-inline:
{
  "key": "${someVar}",
  "other": "literal"
}
```

The builder emits this verbatim inside `<camunda:inputParameter name="payload">`.
For anything longer than ~10 lines or anything that needs conditionals,
loops, or string escaping, use pattern B instead.

### B. FreeMarker template

```
payload-template: <task-id>.json.ftl
```

Then provide the template body below. The builder writes it to
`cib7/src/main/resources/templates/<task-id>.json.ftl` and references it from
the BPMN via `<camunda:script scriptFormat="freemarker" resource="…" />`.

Required template rules:

- Escape every string with `?json_string`.
- Default every process variable that might be null: `${(varName!"")}`
  (string) or `${(varName!0)}` (number).
- Follow the integration's neutral model, never a vendor's schema:
  `mail-send` v1 takes `from {email, name?}`, `to [{email, name?}]`,
  `subject`, `text` and optional `attachments [{filename, contentType, base64}]`;
- A request to `/v1/documents` is `{template, owner, language?, data}`, and its
  `data` follows the template's schema in the document service.
- An email's subject is the document `email/<name>-subject.ftl`:
  `"subject": "${documents.text("<name>-subject", execution)?json_string}"`.

```ftl
<#-- <integration> payload for <task> (<service>.bpmn). -->
{
  "field": "${(varName!"")?json_string}"
}
```

## Example

Required with a payload template. The checks of the service files render the
template with these case variables (`TemplateExamplesTest`); an object or a
list becomes a Spin JSON variable, `{"$bytes": "text"}` a `byte[]`. The core
adds `execution`, `pdf`, `links`, `documents` and `frontendBaseUrl`. It also
renders with a quote, a backslash, a line break and markup appended to every
string of text, which must still give valid JSON. Optional expectations: a
JSON pointer and a JSON literal it equals, `contains "text"`,
`matches "regex"` or `lacks "text"` (checked with the appended text too; use
it to prove that a payload names no person). Add `## Example: <case>` sections for further cases.

```json
{"<variable>": "<value>"}
```

| Path | Expected |
|---|---|
| `/<field>` | `contains "<text>"` |

## Response mapping

How the engine reads the response. The raw body comes back in the implicit
`response` variable; use Spin (`S(response)`) to navigate it.

| Output process variable | Type | Expression |
|---|---|---|
| `<varName>` | `String` | `${S(response).prop('data').prop('field').stringValue()}` |
| `<varName>` | `Double` | `${S(response).prop('data').prop('price').numberValue()}` |
| `<name>DocumentId` | String | `${S(response).prop('id').stringValue()}` (from `/v1/documents` and `/v1/uploads/file`) |

For tasks that fire-and-forget (notification emails), this section can be empty.

## Notes

<Why this task is asyncBefore, any retry / timeout / idempotency concerns,
links to the external API docs.>
