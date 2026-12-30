# Service task: `send-fee-invoice-email`

**Task id:** `send-fee-invoice-email`
**BPMN task id:** `Task_SendApprovalEmail`
**Display name:** `Send state fee invoice email`
**Connector:** `http-connector`
**Async-before:** `true`

Tells the applicant the registration is approved and gives the pay link and a link to the state fee invoice.

## Request

| Field | Value |
|---|---|
| Method | `POST` |
| URL | `${patchbayBaseUrl}/api/v1/integrations/mail-send` |
| Headers | `Content-Type: application/json` |

Downstream: Patchbay integration `mail-send` (v1), which hands the mail to the mail system (Mailpit here).

## Payload (request body)

```
payload-template: vehicle-fee-invoice-email.json.ftl
```

**Documents:** `documents/email/vehicle-invoice-ready.ftl` (body) and `documents/email/vehicle-invoice-ready-subject.ftl` (subject), hand-designed, not generated. The template only wraps them.

```ftl
<#-- mail-send payload for Task_SendApprovalEmail (vehicle-registration.bpmn). The email links to the invoice
     and carries no attachment. -->
<#assign record = records.get(execution)>
<#assign fullName = (record.firstName!"") + " " + (record.lastName!"")>
{
  "from": { "email": "process@openregistry.local", "name": "Transpordiamet" },
  "to": [ { "email": "${(record.applicantEmail!"")?json_string}", "name": "${fullName?json_string}" } ],
  "subject": "${documents.text("vehicle-invoice-ready-subject", execution)?json_string}",
  "text": "${documents.text("vehicle-invoice-ready", execution)?json_string}"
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
  "price": 38000.0
}
```

| Path | Expected |
|---|---|
| `/from/email` | `"process@openregistry.local"` |
| `/subject` | `"Your vehicle registration is approved: pay the state fee"` |
| `/to/0/email` | `"ants@example.com"` |
| `/to/0/name` | `"Ants Avaldaja"` |
| `/text` | `matches "/pay/[A-Za-z0-9_-]+[.][A-Za-z0-9_-]+"` |
| `/text` | `matches "/invoice/[A-Za-z0-9_-]+[.][A-Za-z0-9_-]+"` |

## Response mapping

None: fire-and-forget. The case does not depend on the response body; a failed call becomes an incident after the engine's retries.

## Notes

- The pay link carries a payment capability token from `links.payment(execution)`, never the process instance id (docs/security.md rules 3 and 4).
- The owner's name and email come from the case record, where `Task_RecordOwner` wrote them from the account; the form cannot change them.
- The invoice link carries a capability token from `links.invoice(execution)`: it opens a page with a download button, works after the payment too and expires after 30 days (docs/security.md rule 3). The invoice itself is not attached, because a mailbox is not a protected place.
- Asynchronous: the invoice already exists, so a failed mail retries only this step.
- The fee counts as paid only on the payment provider's signed callback, which correlates `Task_WaitForPayment`; this email only invites the payment.
