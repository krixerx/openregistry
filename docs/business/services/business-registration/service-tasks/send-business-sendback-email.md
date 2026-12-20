# Service task: `send-business-sendback-email`

**Task id:** `send-business-sendback-email`
**BPMN task id:** `Task_SendBackEmail`
**Display name:** `Send sent-back email`
**Connector:** `http-connector`
**Async-before:** `true`

Tells the applicant the registration came back from the Business Register or a co-founder, with the reason.

## Request

| Field | Value |
|---|---|
| Method | `POST` |
| URL | `${patchbayBaseUrl}/api/v1/integrations/mail-send` |
| Headers | `Content-Type: application/json` |

Downstream: Patchbay integration `mail-send` (v1), which hands the mail to the mail system (Mailpit here).

## Payload (request body)

```
payload-template: business-sendback-email.json.ftl
```

**Documents:** `documents/email/business-sendback.ftl` (body) and `documents/email/business-sendback-subject.ftl` (subject), hand-designed and owned by the pack, not generated. The template only wraps them.

```ftl
<#--
  mail-send payload (Patchbay integration, v1) for the businessRegistration send-back email.
  The applicant's email comes from the case record (records.get); initiator,
  sendBackReason and frontendBaseUrl are in scope as well.

  Recipient: the applicant's own email when the record has one, otherwise the
  initiator-derived demo address — same rule the vehicle process uses. A
  fixed address here would silently swallow every other user's send-backs.

  The body is the pack document documents/email/business-sendback.ftl;
  the subject is documents/email/business-sendback-subject.ftl.
-->
<#assign record = records.get(execution)>
<#assign applicantEmail = record.applicantEmail!"">
<#assign toEmail = applicantEmail?contains("@")?then(applicantEmail, (initiator!"applicant") + "@openregistry.local")>
{
  "from":    { "email": "process@openregistry.local", "name": "Äriregister" },
  "to":      [ { "email": "${toEmail?json_string}" } ],
  "subject": "${documents.text("business-sendback-subject", execution)?json_string}",
  "text":    "${documents.text("business-sendback", execution)?json_string}"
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
  "initiator": "lisa",
  "sendBackReason": "Please fix the share capital."
}
```

| Path | Expected |
|---|---|
| `/from/email` | `"process@openregistry.local"` |
| `/subject` | `"OÜ registration sent back for corrections: Näidis OÜ"` |
| `/to/0/email` | `"ants@example.com"` |

## Response mapping

None: fire-and-forget. The case does not depend on the response body; a failed call becomes an incident after the engine's retries.

## Notes

- Goes to the record's applicant email when it has one, else to the initiator's demo address.
