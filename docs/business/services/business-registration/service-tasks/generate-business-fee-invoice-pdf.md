# Service task: `generate-business-fee-invoice-pdf`

**Task id:** `generate-business-fee-invoice-pdf`
**BPMN task id:** `Task_GenerateFeeInvoicePdf`
**Display name:** `Generate state fee invoice`
**Connector:** `http-connector`
**Async-before:** `true`

Renders the state fee invoice for an approved registration.

## Request

| Field | Value |
|---|---|
| Method | `POST` |
| URL | `${patchbayBaseUrl}/api/v1/integrations/pdf-render` |
| Headers | `Content-Type: application/json` |

Downstream: Patchbay integration `pdf-render` (v1), which hands the HTML to the pdf-renderer (Gotenberg).

## Payload (request body)

```
payload-template: business-fee-invoice-pdf.json.ftl
```

**Document:** `documents/pdf/business-fee-invoice.ftlh`, hand-designed and owned by the pack, not generated. The template only wraps it.

```ftl
<#--
  pdf-render payload (Patchbay integration, v1) for the state fee invoice task in business-registration.bpmn: the OÜ state fee invoice.

  The document itself (layout, values, fee rules) is the pack's
  documents/pdf/business-fee-invoice.ftlh, rendered by the engine's `documents` bean on
  the shared documents/_brand.ftlh layout with the case record as `record`; this
  template only wraps it in JSON (?json_string) with a file name, whose company
  name it reads from the case record.
-->
<#assign record = records.get(execution)>
{
  "html": "${documents.html("business-fee-invoice", execution)?json_string}",
  "filename": "state-fee-invoice-${(record.companyName!"OU")?json_string}.pdf"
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
  "stateFee": 75.0
}
```

## Example: the quoted fee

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
  "stateFee": 123.5
}
```

| Path | Expected |
|---|---|
| `/html` | `contains "&euro;123.50"` |

## Example: share capital with decimals

```json
{
  "$record": {
    "companyName": "Näidis OÜ",
    "shareCapital": 2500.0,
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
  "stateFee": 75.0
}
```

| Path | Expected |
|---|---|
| `/html` | `contains "2500.00"` |

## Response mapping

| Output process variable | Type | Expression |
|---|---|---|
| `feeInvoicePdfBytes` | transient `byte[]` | `${pdf.transientBytes(S(response).prop('base64').stringValue())}` |
| `feeInvoicePdfFilename` | transient `String` | `${pdf.transientName(S(response).prop('filename').stringValue())}` |

## Notes

- The amount is `stateFee`, quoted by [`quote-business-state-fee`](quote-business-state-fee.md) just before.
- Both outputs are transient: they live only in this transaction, through `Task_StoreFeeInvoicePdf` and `Task_SendApprovalEmail`, and never reach the database. A retry renders the PDF again.
