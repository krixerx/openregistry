# Service task: `send-founder-tracking-email`

**Task id:** `send-founder-tracking-email`
**BPMN task id:** `Task_SendApplicantTrackingEmail`
**Display name:** `Send applicant tracking email`
**Connector:** `http-connector`
**Async-before:** `true`

Tells the applicant that the registration waits for co-founder signatures and gives them their own tracking link.

## Request

| Field | Value |
|---|---|
| Method | `POST` |
| URL | `${patchbayBaseUrl}/api/v1/integrations/mail-send` |
| Headers | `Content-Type: application/json` |

Downstream: Patchbay integration `mail-send` (v1), which hands the mail to the mail system (Mailpit here).

## Payload (request body)

```
payload-template: founder-tracking-email.json.ftl
```

**Documents:** `documents/email/business-founder-tracking.ftl` (body) and `documents/email/business-founder-tracking-subject.ftl` (subject), hand-designed and owned by the pack, not generated. The template only wraps them.

```ftl
<#-- mail-send payload for "Send applicant tracking email" (business-registration.bpmn). The
     applicant has signed with the form already, and gets the link to see who else has, and to
     send the case on. -->
<#assign record = records.get(execution)>
<#assign fullName = (record.applicantFirstName!"") + " " + (record.applicantLastName!"")>
{
  "from": { "email": "process@openregistry.local", "name": "Äriregister" },
  "to": [ { "email": "${(record.applicantEmail!"")?json_string}", "name": "${fullName?json_string}" } ],
  "subject": "${documents.text("business-founder-tracking-subject", execution)?json_string}",
  "text": "${documents.text("business-founder-tracking", execution)?json_string}"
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
  "additionalFounders": [
    {
      "partyId": "p1"
    }
  ]
}
```

| Path | Expected |
|---|---|
| `/from/email` | `"process@openregistry.local"` |
| `/subject` | `"Your OÜ registration is awaiting co-founder signatures: Näidis OÜ"` |
| `/to/0/email` | `"ants@example.com"` |

## Response mapping

None: fire-and-forget. The case does not depend on the response body; a failed call becomes an incident after the engine's retries.

## Notes

- Sent once, when the case has co-founders, before the signing subprocess starts.
- The link carries a capability token from `links.consent(execution, "founder", "applicant")` (docs/security.md rule 3).
