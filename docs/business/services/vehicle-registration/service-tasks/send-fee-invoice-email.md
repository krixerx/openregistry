# Service task: `send-fee-invoice-email`

**Task id:** `send-fee-invoice-email`
**BPMN task id:** `Task_SendApprovalEmail`
**Display name:** `Send state fee invoice email`
**Connector:** `http-connector`
**Async-before:** `false`

Tells the applicant the registration is approved, attaches the state fee invoice and gives the pay link.

## Request

| Field | Value |
|---|---|
| Method | `POST` |
| URL | `${patchbayBaseUrl}/api/v1/integrations/mail-send` |
| Headers | `Content-Type: application/json` |

Downstream: Patchbay integration `mail-send` (v1), which hands the mail to the mail system (Mailpit here).

## Payload (request body)

```
payload-template: approval-email.json.ftl
```

**Documents:** `documents/email/vehicle-approval.ftl` (body) and `documents/email/vehicle-approval-subject.ftl` (subject), hand-designed and owned by the pack, not generated. The template only wraps them.

```ftl
<#--
  mail-send payload (Patchbay integration, v1) for the "Send state fee invoice email"
  service task in vehicle-registration.bpmn. Sent when the owner has an email
  address (the fact applicantHasEmail); attaches the state fee invoice PDF.

  The owner's name and email come from the case record (records.get), never from
  variables. approvalPdfBytes and approvalPdfFilename are transient outputs of
  Task_GeneratePdf, readable only in this same transaction.

  The pay link carries a payment capability token minted by
  links.payment(execution) (docs/security.md rules 3 and 4), not the
  process instance id.

  The body is the pack document documents/email/vehicle-approval.ftl;
  the subject is documents/email/vehicle-approval-subject.ftl.
-->
<#assign record = records.get(execution)>
<#assign fullName = (record.firstName!"") + " " + (record.lastName!"")>
{
  "from": { "email": "process@openregistry.local", "name": "Transpordiamet" },
  "to": [ { "email": "${(record.applicantEmail!"")?json_string}", "name": "${fullName?json_string}" } ],
  "subject": "${documents.text("vehicle-approval-subject", execution)?json_string}",
  "text": "${documents.text("vehicle-approval", execution)?json_string}",
  "attachments": [
    {
      "filename": "${(approvalPdfFilename!"state-fee-invoice.pdf")?json_string}",
      "contentType": "application/pdf",
      "base64": "${pdf.encode(approvalPdfBytes)}"
    }
  ]
}
```

## Example

Rendered with these case variables by the core's pack checks
(`TemplateExamplesTest`), also with a hostile suffix on every string.
`"$record"` is the case record `records.get(execution)` answers.

```json
{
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
    "lastName": "Avaldaja",
    "applicantEmail": "ants@example.com"
  },
  "objectId": "VIN-1234567",
  "price": 38000,
  "approvalPdfBytes": {
    "$bytes": "fake-approval-pdf"
  }
}
```

| Path | Expected |
|---|---|
| `/from/email` | `"process@openregistry.local"` |
| `/subject` | `"Your vehicle registration is approved — state fee invoice attached"` |
| `/to/0/email` | `"ants@example.com"` |
| `/to/0/name` | `"Ants Avaldaja"` |
| `/attachments/0/contentType` | `"application/pdf"` |
| `/attachments/0/base64` | `"ZmFrZS1hcHByb3ZhbC1wZGY="` |
| `/text` | `matches "/pay/[A-Za-z0-9_-]+[.][A-Za-z0-9_-]+"` |

## Response mapping

None: fire-and-forget. The case does not depend on the response body; a failed call becomes an incident after the engine's retries.

## Notes

- The pay link carries a payment capability token from `links.payment(execution)`, never the process instance id (docs/security.md rules 3 and 4).
- The owner's name and email come from the case record, where `Task_RecordOwner` wrote them from the account; the form cannot change them.
- No `asyncBefore`: `approvalPdfBytes` is transient and lives only in the transaction that generated it, from `Task_GeneratePdf` through `Task_StoreApprovalPdf` to this task. A failed mail retries from `Task_GeneratePdf`; the backend stores one invoice per case.
- The fee counts as paid only on the payment provider's signed callback, which correlates `Task_WaitForPayment`; this email only invites the payment.
