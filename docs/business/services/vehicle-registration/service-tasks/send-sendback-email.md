# Service task: `send-sendback-email`

**Task id:** `send-sendback-email`
**BPMN task id:** `Task_SendBackEmail`
**Display name:** `Send "sent back" email`
**Connector:** `http-connector`
**Async-before:** `true`

Tells the applicant the registration came back, with the reason, so they can correct and resubmit.

## Request

| Field | Value |
|---|---|
| Method | `POST` |
| URL | `${patchbayBaseUrl}/api/v1/integrations/mail-send` |
| Headers | `Content-Type: application/json` |

Downstream: Patchbay integration `mail-send` (v1), which hands the mail to the mail system (Mailpit here).

## Payload (request body)

```
payload-template: vehicle-sendback-email.json.ftl
```

**Documents:** `documents/email/vehicle-sendback.ftl` (body) and `documents/email/vehicle-sendback-subject.ftl` (subject), hand-designed and owned by the pack, not generated. The template only wraps them.

```ftl
<#--
  mail-send payload (Patchbay integration, v1) for Task_SendBackEmail in
  vehicle-registration.bpmn: tells the applicant the case came back, after a
  reviewer's send-back or a co-owner's rejection (both write sendBackReason).
  The body is the pack document documents/email/vehicle-sendback.ftl;
  the subject is documents/email/vehicle-sendback-subject.ftl.

  Same recipient rule as the business send-back email: the owner's email
  from the case record, else the initiator's demo address.
-->
<#assign record = records.get(execution)>
<#assign applicantEmail = record.applicantEmail!"">
<#assign fullName = (record.firstName!"") + " " + (record.lastName!"")>
<#assign toEmail = applicantEmail?contains("@")?then(applicantEmail, (initiator!"applicant") + "@openregistry.local")>
{
  "from": { "email": "process@openregistry.local", "name": "Transpordiamet" },
  "to": [ { "email": "${toEmail?json_string}", "name": "${fullName?json_string}" } ],
  "subject": "${documents.text("vehicle-sendback-subject", execution)?json_string}",
  "text": "${documents.text("vehicle-sendback", execution)?json_string}"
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
    "lastName": "Avaldaja",
    "applicantEmail": "ants@example.com"
  },
  "sendBackReason": "Please fix the share capital."
}
```

| Path | Expected |
|---|---|
| `/from/email` | `"process@openregistry.local"` |
| `/subject` | `"Your vehicle registration needs corrections"` |
| `/to/0/email` | `"ants@example.com"` |

## Example: a hostile reason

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
    "lastName": "Avaldaja",
    "applicantEmail": "ants@example.com"
  },
  "sendBackReason": "Line one,\nthen \"line two\" with a \\ backslash."
}
```

| Path | Expected |
|---|---|
| `/text` | `contains "Reason: Line one,\nthen \"line two\" with a \\ backslash."` |

## Response mapping

None: fire-and-forget. The case does not depend on the response body; a failed call becomes an incident after the engine's retries.

## Notes

- Reached from a reviewer's send-back (`Gateway_Decision`) and from a co-owner's rejection (`Gateway_AllConfirmed`); both write `sendBackReason`.
- The reviewer's free-text reason is escaped with `?json_string`, so a quote or a line break cannot break the payload.
