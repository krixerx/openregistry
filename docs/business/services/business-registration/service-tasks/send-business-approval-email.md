# Service task: `send-business-approval-email`

**Task id:** `send-business-approval-email`
**BPMN task id:** `Task_SendApprovalEmail`
**Display name:** `Send approval email`
**Connector:** `http-connector`
**Async-before:** `false` (reads the transient invoice of `Task_GenerateFeeInvoicePdf` in the same transaction)

Tells the applicant the OÜ is approved, attaches the state fee invoice and gives the pay link.

## Request

| Field | Value |
|---|---|
| Method | `POST` |
| URL | `${patchbayBaseUrl}/api/v1/integrations/mail-send` |
| Headers | `Content-Type: application/json` |

Downstream: Patchbay integration `mail-send` (v1), which hands the mail to the mail system (Mailpit here).

## Payload (request body)

```
payload-template: business-approval-email.json.ftl
```

**Documents:** `documents/email/business-approval.ftl` (body) and `documents/email/business-approval-subject.ftl` (subject), hand-designed and owned by the pack, not generated. The template only wraps them.

```ftl
<#--
  mail-send payload (Patchbay integration, v1) for the businessRegistration approval email.
  The applicant's name and email come from the case record (records.get), never from
  variables. feeInvoicePdfBytes and feeInvoicePdfFilename are transient outputs of
  Task_GenerateFeeInvoicePdf, readable only in this same transaction.

  Recipient is the applicant's own email: Gateway_SendApprovalEmail upstream
  takes this branch only when the record's fact applicantHasEmail is true.

  The pay link carries a payment capability token minted by
  links.payment(execution) (docs/security.md rules 3 and 4), not the
  process instance id.

  The body is the pack document documents/email/business-approval.ftl;
  the subject is documents/email/business-approval-subject.ftl.
-->
<#assign record = records.get(execution)>
<#assign fullName = (record.applicantFirstName!"") + " " + (record.applicantLastName!"")>
{
  "from":    { "email": "process@openregistry.local", "name": "Äriregister" },
  "to":      [ { "email": "${(record.applicantEmail!"")?json_string}", "name": "${fullName?json_string}" } ],
  "subject": "${documents.text("business-approval-subject", execution)?json_string}",
  "text":    "${documents.text("business-approval", execution)?json_string}",
  "attachments": [
    {
      "filename": "${(feeInvoicePdfFilename!"state-fee-invoice.pdf")?json_string}",
      "contentType": "application/pdf",
      "base64": "${pdf.encode(feeInvoicePdfBytes)}"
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
  "autoDecision": "approve",
  "decision": "approve",
  "feeInvoicePdfBytes": {
    "$bytes": "fake-invoice-pdf"
  },
  "feeInvoicePdfFilename": "state-fee-invoice-Näidis OÜ.pdf"
}
```

| Path | Expected |
|---|---|
| `/from/email` | `"process@openregistry.local"` |
| `/subject` | `"Estonian OÜ registered: Näidis OÜ"` |
| `/to/0/email` | `"ants@example.com"` |
| `/to/0/name` | `"Frida Asutaja"` |
| `/attachments/0/contentType` | `"application/pdf"` |
| `/attachments/0/base64` | `"ZmFrZS1pbnZvaWNlLXBkZg=="` |
| `/text` | `matches "/pay/[A-Za-z0-9_-]+[.][A-Za-z0-9_-]+"` |

## Response mapping

None: fire-and-forget. The case does not depend on the response body; a failed call becomes an incident after the engine's retries.

## Notes

- The pay link carries a payment capability token from `links.payment(execution)` (docs/security.md rules 3 and 4).
- The applicant's name and email come from the case record, where `Task_RecordApplicant` wrote them from the account; the form cannot change them.
- No `asyncBefore`: `feeInvoicePdfBytes` is transient and lives only in the transaction that generated it.
