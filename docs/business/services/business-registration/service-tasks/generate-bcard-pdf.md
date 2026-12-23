# Service task: `generate-bcard-pdf`

**Task id:** `generate-bcard-pdf`
**BPMN task id:** `Task_GenerateBcardPdf`
**Display name:** `Generate B-card extract`
**Connector:** `http-connector`
**Async-before:** `false` (reads the transient token of `Task_IssueCertificate` in the same transaction)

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
  },
  "certificateToken": "Zk3-uQ_9bXv0LmT7rYpAeg",
  "certificateNumber": "1a1b2c3d",
  "certificateIssuedOn": "2026-12-23"
}
```

| Path | Expected |
|---|---|
| `/html` | `contains "1a1b2c3d"` |
| `/html` | `contains "23/12/2026"` |
| `/html` | `contains "<svg class=\"qr\""` |
| `/html` | `contains "<svg class=\"rosette\""` |
| `/html` | `contains "<strong>Check this extract"` |
| `/html` | `contains "<span class=\"also\" lang=\"es\">Verifique este extracto</span>"` |
| `/html` | `lacks "Zk3-uQ_9bXv0LmT7rYpAeg"` |

## Example: a case in Spanish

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
  },
  "certificateToken": "Zk3-uQ_9bXv0LmT7rYpAeg",
  "certificateNumber": "1a1b2c3d",
  "certificateIssuedOn": "2026-12-23",
  "caseLanguage": "es"
}
```

| Path | Expected |
|---|---|
| `/html` | `contains "1a1b2c3d"` |
| `/html` | `contains "23/12/2026"` |
| `/html` | `contains "<strong>Verifique este extracto"` |
| `/html` | `contains "<span class=\"also\" lang=\"en\">Check this extract</span>"` |
| `/html` | `lacks "Zk3-uQ_9bXv0LmT7rYpAeg"` |

## Response mapping

| Output process variable | Type | Expression |
|---|---|---|
| `bcardPdfBytes` | transient `byte[]` | `${pdf.transientBytes(S(response).prop('base64').stringValue())}` |
| `bcardPdfFilename` | transient `String` | `${pdf.transientName(S(response).prop('filename').stringValue())}` |

## Notes

- The document is in both languages: the case's language first, the other one smaller under each text. Values from the case are printed once, as they are.
- Both outputs are transient: the PDF and its file name carry the company's data, so they live only in this transaction, up to `Task_StoreBcardPdf`, and never reach the database.
- The document prints `certificateNumber` (the registration code) and `certificateIssuedOn` as the register answered them, and ends with the block for checking it: the QR code of `${frontendBaseUrl}/verify/<certificateToken>`, the portal's address, the code, the issue date (`dd/mm/yyyy`, the catalog's date format) and the case's rosette in the colour of the category `business`. The token is only in the QR code, never in readable text.
- A failed render rolls back to [`issue-certificate`](issue-certificate.md) and retries from there; the register returns the same token, so the PDF of the retry carries it too.
