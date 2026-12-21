# Service task: `generate-certificate-pdf`

**Task id:** `generate-certificate-pdf`
**BPMN task id:** `Task_GenerateCertificatePdf`
**Display name:** `Generate vehicle registration certificate`
**Connector:** `http-connector`
**Async-before:** `true`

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
  "price": 38000
}
```

## Response mapping

| Output process variable | Type | Expression |
|---|---|---|
| `certificatePdfBytes` | transient `byte[]` | `${pdf.transientBytes(S(response).prop('base64').stringValue())}` |
| `certificatePdfFilename` | transient `String` | `${pdf.transientName(S(response).prop('filename').stringValue())}` |

## Notes

- Both outputs are transient: the certificate carries the owners' data, so it lives only in this transaction, up to `Task_StoreCertificatePdf`, and never reaches the database. A retry renders the PDF again.
