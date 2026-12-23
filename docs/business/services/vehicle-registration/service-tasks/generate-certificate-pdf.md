# Service task: `generate-certificate-pdf`

**Task id:** `generate-certificate-pdf`
**BPMN task id:** `Task_GenerateCertificatePdf`
**Display name:** `Generate vehicle registration certificate`
**Connector:** `http-connector`
**Async-before:** `false` (reads the transient token of `Task_IssueCertificate` in the same transaction)

Renders the vehicle registration certificate once the state fee is paid.

## Request

| Field | Value |
|---|---|
| Method | `POST` |
| URL | `${patchbayBaseUrl}/api/v1/integrations/pdf-render` |
| Headers | `Content-Type: application/json` |

Downstream: Patchbay integration `pdf-render` (v1), which hands the HTML to the pdf-renderer (Gotenberg).

## Payload (request body)

```
payload-template: certificate-pdf.json.ftl
```

**Document:** `documents/pdf/vehicle-certificate.ftlh`, hand-designed and owned by the pack, not generated. The template only wraps it.

```ftl
<#--
  pdf-render payload (Patchbay integration, v1) for Task_GenerateCertificatePdf in vehicle-registration.bpmn: the Vehicle Registration Certificate.

  The document itself (layout, values, fee rules) is the pack's
  documents/pdf/vehicle-certificate.ftlh, rendered by the engine's `documents` bean on
  the shared documents/_brand.ftlh layout with the case record as `record`; this
  template only wraps it in JSON (?json_string) with a file name.
-->
{
  "html": "${documents.html("vehicle-certificate", execution)?json_string}",
  "filename": "vehicle-registration-certificate-${execution.processInstanceId?json_string}.pdf"
}
```

## Example

Rendered with these case variables by the core's pack checks
(`TemplateExamplesTest`), also with a hostile suffix on every string.
`"$record"` is the case record `records.get(execution)` answers.

```json
{
  "initiator": "lisa",
  "$record": {
    "age": 34,
    "objectId": "VIN-1234567",
    "additionalOwners": [
      {
        "name": "Olga Omanik",
        "email": "olga@example.com",
        "partyId": "p1"
      }
    ],
    "firstName": "Ants",
    "lastName": "Avaldaja"
  },
  "vehicleMake": "Škoda",
  "vehicleModel": "Octavia",
  "objectId": "VIN-1234567",
  "price": 38000,
  "certificateToken": "Zk3-uQ_9bXv0LmT7rYpAeg",
  "certificateNumber": "EEA1B2C3D4",
  "certificateIssuedOn": "2026-12-23"
}
```

| Path | Expected |
|---|---|
| `/html` | `contains "EEA1B2C3D4"` |
| `/html` | `contains "23/12/2026"` |
| `/html` | `contains "<svg class=\"qr\""` |
| `/html` | `contains "<svg class=\"rosette\""` |
| `/html` | `contains "<strong>Check this certificate"` |
| `/html` | `contains "<span class=\"also\" lang=\"es\">Verifique este certificado</span>"` |
| `/html` | `lacks "Zk3-uQ_9bXv0LmT7rYpAeg"` |

## Example: a case in Spanish

```json
{
  "initiator": "lisa",
  "$record": {
    "age": 34,
    "objectId": "VIN-1234567",
    "additionalOwners": [
      {
        "name": "Olga Omanik",
        "email": "olga@example.com",
        "partyId": "p1"
      }
    ],
    "firstName": "Ants",
    "lastName": "Avaldaja"
  },
  "vehicleMake": "Škoda",
  "vehicleModel": "Octavia",
  "objectId": "VIN-1234567",
  "price": 38000,
  "certificateToken": "Zk3-uQ_9bXv0LmT7rYpAeg",
  "certificateNumber": "EEA1B2C3D4",
  "certificateIssuedOn": "2026-12-23",
  "caseLanguage": "es"
}
```

| Path | Expected |
|---|---|
| `/html` | `contains "EEA1B2C3D4"` |
| `/html` | `contains "23/12/2026"` |
| `/html` | `contains "<strong>Verifique este certificado"` |
| `/html` | `contains "<span class=\"also\" lang=\"en\">Check this certificate</span>"` |
| `/html` | `lacks "Zk3-uQ_9bXv0LmT7rYpAeg"` |

## Response mapping

| Output process variable | Type | Expression |
|---|---|---|
| `certificatePdfBytes` | transient `byte[]` | `${pdf.transientBytes(S(response).prop('base64').stringValue())}` |
| `certificatePdfFilename` | transient `String` | `${pdf.transientName(S(response).prop('filename').stringValue())}` |

## Notes

- The document is in both languages: the case's language first, the other one smaller under each text. Values from the case are printed once, as they are.
- Both outputs are transient: the certificate carries the owners' data, so it lives only in this transaction, up to `Task_StoreCertificatePdf`, and never reaches the database.
- The document prints `certificateNumber` and `certificateIssuedOn` as the register answered them, and ends with the block for checking it: the QR code of `${frontendBaseUrl}/verify/<certificateToken>`, the portal's address, the number, the issue date (`dd/mm/yyyy`, the catalog's date format) and the case's rosette in the colour of the category `travel`. The token is only in the QR code, never in readable text.
- A failed render rolls back to [`issue-certificate`](issue-certificate.md) and retries from there; the register returns the same token, so the PDF of the retry carries it too.
