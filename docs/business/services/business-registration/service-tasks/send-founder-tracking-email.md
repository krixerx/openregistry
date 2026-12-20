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
<#--
  mail-send payload (Patchbay integration, v1) for the "Send applicant tracking email"
  service task in business-registration.bpmn.

  Sent once at the start of the co-founder signing phase. The applicant is
  pre-confirmed by the form submission, so the link mainly
  exists so the applicant sees the same page as every other co-founder
  and can click "Submit to register" once the round of signatures
  completes.

  The applicant's name and email come from the case record (records.get);
  reserved beans frontendBaseUrl and links are in scope. The token is minted by
  links.consent(execution, "founder", "applicant") and never stored (docs/security.md
  rule 3).

  The body is the pack document documents/email/business-founder-tracking.ftl;
  the subject is documents/email/business-founder-tracking-subject.ftl.
-->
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
