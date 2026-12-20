# Service task: `send-founder-signing-email`

**Task id:** `send-founder-signing-email`
**BPMN task id:** `Task_SendFounderSigningEmail`
**Display name:** `Send co-founder signing email`
**Connector:** `http-connector`
**Async-before:** `true`

Asks one co-founder to review the founding details and sign or reject the Articles of Association.

## Request

| Field | Value |
|---|---|
| Method | `POST` |
| URL | `${patchbayBaseUrl}/api/v1/integrations/mail-send` |
| Headers | `Content-Type: application/json` |

Downstream: Patchbay integration `mail-send` (v1), which hands the mail to the mail system (Mailpit here).

## Payload (request body)

```
payload-template: founder-signing-email.json.ftl
```

**Documents:** `documents/email/business-founder-signing.ftl` (body) and `documents/email/business-founder-signing-subject.ftl` (subject), hand-designed and owned by the pack, not generated. The template only wraps them.

```ftl
<#--
  mail-send payload (Patchbay integration, v1) for the "Send co-founder signing email"
  service task inside SubProcess_FounderSignatures in
  business-registration.bpmn.

  Scope: this template runs inside one multi-instance subprocess iteration.
  The per-iteration element variable `founder` is a SpinJsonNode holding only
  the partyId (the fact Task_LoadApplicationFacts read from the case record).
  The co-founder's name and email are the entry of the record's
  additionalFounders list with the same partyId. With no such entry, or one
  without an email, the template stops before sending, so the case gets an
  incident instead of a mail to an empty address.

  The signing token is minted by links.consent(execution, "founder", partyId) in
  the body document and never stored: an HMAC over case, party, consentRound
  and expiry (docs/security.md rule 3).

  The body is the pack document documents/email/business-founder-signing.ftl;
  the subject is documents/email/business-founder-signing-subject.ftl.
-->
<#assign record = records.get(execution)>
<#assign partyId = founder.prop("partyId").stringValue()>
<#assign party = {}>
<#list (record.additionalFounders)![] as p>
<#if (p.partyId!"") == partyId><#assign party = p></#if>
</#list>
<#if !(party.email?has_content)>
<#stop "No co-founder with partyId " + partyId + " and an email in the case record's additionalFounders">
</#if>
{
  "from": { "email": "process@openregistry.local", "name": "Äriregister" },
  "to": [ { "email": "${(party.email!"")?json_string}", "name": "${(party.name!"")?json_string}" } ],
  "subject": "${documents.text("business-founder-signing-subject", execution)?json_string}",
  "text": "${documents.text("business-founder-signing", execution)?json_string}"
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
  "founder": {
    "partyId": "p1"
  }
}
```

| Path | Expected |
|---|---|
| `/from/email` | `"process@openregistry.local"` |
| `/subject` | `"Please sign: Näidis OÜ (founder: Frida Asutaja)"` |
| `/to/0/email` | `"karl@example.com"` |
| `/to/0/name` | `"Karl Kaasasutaja"` |

## Response mapping

None: fire-and-forget. The case does not depend on the response body; a failed call becomes an incident after the engine's retries.

## Notes

- Runs inside the co-founder signatures subprocess, once per element of the fact `additionalFounders` (parallel multi-instance, element variable `founder`, which holds only `partyId`).
- The co-founder's name and email are the case record's `additionalFounders` entry with that `partyId`. When no entry has that `partyId`, or it has no email, the template stops (`<#stop>`, naming the `partyId`) and the case gets an incident rather than a mail to an empty address. The example format of `TemplateExamplesTest` cannot express a render that must fail, so that case has no example here.
- The link carries a capability token from `links.consent(execution, "founder", founder.partyId)` (docs/security.md rule 3).
