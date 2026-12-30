# Service task: `send-business-approval-email`

**Task id:** `send-business-approval-email`
**BPMN task id:** `Task_SendApprovalEmail`
**Display name:** `Send approval email`
**Connector:** `http-connector`
**Async-before:** `true`

Tells the applicant the OÜ is approved and gives the pay link and a link to the state fee invoice.

## Request

| Field | Value |
|---|---|
| Method | `POST` |
| URL | `${patchbayBaseUrl}/api/v1/integrations/mail-send` |
| Headers | `Content-Type: application/json` |

Downstream: Patchbay integration `mail-send` (v1), which hands the mail to the mail system (Mailpit here).

## Payload (request body)

```
payload-template: business-fee-invoice-email.json.ftl
```

**Documents:** `documents/email/business-invoice-ready.ftl` (body) and `documents/email/business-invoice-ready-subject.ftl` (subject), hand-designed, not generated. The template only wraps them.

```ftl
<#-- mail-send payload for Task_SendApprovalEmail (business-registration.bpmn). The email links to the invoice
     and carries no attachment. -->
<#assign record = records.get(execution)>
<#assign fullName = (record.applicantFirstName!"") + " " + (record.applicantLastName!"")>
{
  "from": { "email": "process@openregistry.local", "name": "Äriregister" },
  "to": [ { "email": "${(record.applicantEmail!"")?json_string}", "name": "${fullName?json_string}" } ],
  "subject": "${documents.text("business-invoice-ready-subject", execution)?json_string}",
  "text": "${documents.text("business-invoice-ready", execution)?json_string}"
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
  "decision": "approve"
}
```

| Path | Expected |
|---|---|
| `/from/email` | `"process@openregistry.local"` |
| `/subject` | `"Estonian OÜ registered: Näidis OÜ"` |
| `/to/0/email` | `"ants@example.com"` |
| `/to/0/name` | `"Frida Asutaja"` |
| `/text` | `matches "/pay/[A-Za-z0-9_-]+[.][A-Za-z0-9_-]+"` |
| `/text` | `matches "/invoice/[A-Za-z0-9_-]+[.][A-Za-z0-9_-]+"` |

## Response mapping

None: fire-and-forget. The case does not depend on the response body; a failed call becomes an incident after the engine's retries.

## Notes

- The pay link carries a payment capability token from `links.payment(execution)` (docs/security.md rules 3 and 4).
- The applicant's name and email come from the case record, where `Task_RecordApplicant` wrote them from the account; the form cannot change them.
- The invoice link carries a capability token from `links.invoice(execution)`: it opens a page with a download button, works after the payment too and expires after 30 days (docs/security.md rule 3). The invoice itself is not attached, because a mailbox is not a protected place.
- Asynchronous: the invoice already exists, so a failed mail retries only this step.
