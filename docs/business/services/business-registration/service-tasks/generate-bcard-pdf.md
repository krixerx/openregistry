# Service task: `generate-bcard-pdf`

**Task id:** `generate-bcard-pdf`
**BPMN task id:** `Task_GenerateBcardPdf`
**Display name:** `Generate B-card extract`
**Connector:** `http-connector`
**Async-before:** `true`

Renders the B-card extract, the company's registration certificate, once the state fee is paid.

## Request

| Field | Value |
|---|---|
| Method | `POST` |
| URL | `${patchbayBaseUrl}/api/v1/integrations/pdf-render` |
| Headers | `Content-Type: application/json` |

Downstream: Patchbay integration `pdf-render` (v1), which hands the HTML to the pdf-renderer (Gotenberg).

## Payload (request body)

```
payload-template: bcard-pdf.json.ftl
```

**Document:** `documents/pdf/bcard-extract.ftlh`, hand-designed and owned by the pack, not generated. The template only wraps it.

```ftl
<#--
  pdf-render payload (Patchbay integration, v1) for the B-card extract task in business-registration.bpmn: the B-card extract.

  The document itself (layout, values, fee rules) is the pack's
  documents/pdf/bcard-extract.ftlh, rendered by the engine's `documents` bean on
  the shared documents/_brand.ftlh layout with the case record as `record`; this
  template only wraps it in JSON (?json_string) with a file name, whose company
  name it reads from the case record.
-->
<#assign record = records.get(execution)>
{
  "html": "${documents.html("bcard-extract", execution)?json_string}",
  "filename": "bcard-extract-${(record.companyName!"OU")?json_string}.pdf"
}
```

## Example

Rendered with these case variables by the core's pack checks
(`TemplateExamplesTest`), also with a hostile suffix on every string.
`"$record"` is the case record `records.get(execution)` answers.

```json
{
  "$record": {
    "companyName": "Näidis OÜ",
    "shareCapital": 2500,
    "applicantAge": 34,
    "applicantResidency": "e-resident",
    "boardMembers": [
      {
        "firstName": "Mari",
        "lastName": "Maasikas",
        "personalCode": "48001010000"
      }
    ],
    "additionalFounders": [
      {
        "name": "Karl Kaasasutaja",
        "email": "karl@example.com",
        "partyId": "p1"
      }
    ],
    "applicantFirstName": "Frida",
    "applicantLastName": "Asutaja",
    "applicantEmail": "ants@example.com"
  }
}
```

## Response mapping

| Output process variable | Type | Expression |
|---|---|---|
| `bcardPdfBytes` | transient `byte[]` | `${pdf.transientBytes(S(response).prop('base64').stringValue())}` |
| `bcardPdfFilename` | transient `String` | `${pdf.transientName(S(response).prop('filename').stringValue())}` |

## Notes

- Both outputs are transient: the PDF and its file name carry the company's data, so they live only in this transaction, up to `Task_StoreBcardPdf`, and never reach the database. A retry renders the PDF again.
