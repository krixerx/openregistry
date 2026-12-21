# Service task: `send-owner-signing-email`

**Task id:** `send-owner-signing-email`
**BPMN task id:** `Task_SendOwnerConfirmEmail`
**Display name:** `Send co-owner signing email`
**Connector:** `http-connector`
**Async-before:** `true`

Asks one co-owner to review the registration and sign or reject it.

## Request

| Field | Value |
|---|---|
| Method | `POST` |
| URL | `${patchbayBaseUrl}/api/v1/integrations/mail-send` |
| Headers | `Content-Type: application/json` |

Downstream: Patchbay integration `mail-send` (v1), which hands the mail to the mail system (Mailpit here).

## Payload (request body)

```
payload-template: owner-confirmation-email.json.ftl
```

**Documents:** `documents/email/vehicle-owner-signing.ftl` (body) and `documents/email/vehicle-owner-signing-subject.ftl` (subject), hand-designed and owned by the pack, not generated. The template only wraps them.

```ftl
<#--
  mail-send payload (Patchbay integration, v1) for the "Send co-owner signing email"
  service task inside SubProcess_OwnerConfirmations in
  vehicle-registration.bpmn.

  Scope: this template runs inside one multi-instance subprocess iteration.
  The per-iteration element variable `owner` is a SpinJsonNode holding only
  the partyId (the fact Task_LoadApplicationFacts read from the case record).
  The co-owner's name and email are the entry of the record's
  additionalOwners list with the same partyId. With no such entry, or one
  without an email, the template stops before sending, so the case gets an
  incident instead of a mail to an empty address.

  The confirmation token is minted by links.consent(execution, "owner", partyId)
  in the body document and never stored: an HMAC over case, party,
  consentRound and expiry (docs/security.md rule 3).

  The body is the pack document documents/email/vehicle-owner-signing.ftl;
  the subject is documents/email/vehicle-owner-signing-subject.ftl.
-->
<#assign record = records.get(execution)>
<#assign partyId = owner.prop("partyId").stringValue()>
<#assign party = {}>
<#list (record.additionalOwners)![] as p>
<#if (p.partyId!"") == partyId><#assign party = p></#if>
</#list>
<#if !(party.email?has_content)>
<#stop "No co-owner with partyId " + partyId + " and an email in the case record's additionalOwners">
</#if>
{
  "from": { "email": "process@openregistry.local", "name": "Transpordiamet" },
  "to": [ { "email": "${(party.email!"")?json_string}", "name": "${(party.name!"")?json_string}" } ],
  "subject": "${documents.text("vehicle-owner-signing-subject", execution)?json_string}",
  "text": "${documents.text("vehicle-owner-signing", execution)?json_string}"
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
  "owner": {
    "partyId": "p1"
  }
}
```

| Path | Expected |
|---|---|
| `/from/email` | `"process@openregistry.local"` |
| `/subject` | `"Please sign: vehicle registration with Ants Avaldaja"` |
| `/to/0/email` | `"olga@example.com"` |
| `/text` | `matches "/consent/owner/[A-Za-z0-9_-]+[.][A-Za-z0-9_-]+"` |

## Example: a hostile co-owner name

```json
{
  "$record": {
    "additionalOwners": [
      {
        "name": "Ka\"rl \\ O'Kaasa\nsutaja",
        "email": "olga@example.com",
        "partyId": "p1"
      }
    ],
    "firstName": "Ants",
    "lastName": "Avaldaja"
  },
  "owner": {
    "partyId": "p1"
  }
}
```

| Path | Expected |
|---|---|
| `/to/0/name` | `"Ka\"rl \\ O'Kaasa\nsutaja"` |
| `/text` | `contains "Hello Ka\"rl \\ O'Kaasa\nsutaja"` |

## Response mapping

None: fire-and-forget. The case does not depend on the response body; a failed call becomes an incident after the engine's retries.

## Notes

- Runs inside the co-owner signatures subprocess, once per element of the fact `additionalOwners` (parallel multi-instance, element variable `owner`, which holds only `partyId`).
- The co-owner's name and email are the case record's `additionalOwners` entry with that `partyId`. When no entry has that `partyId`, or it has no email, the template stops (`<#stop>`, naming the `partyId`) and the case gets an incident rather than a mail to an empty address. The example format of `TemplateExamplesTest` cannot express a render that must fail, so that case has no example here.
- The link carries a capability token from `links.consent(execution, "owner", owner.partyId)`; the token, never a stored id, is the credential of the public consent page (`/consent/owner/<token>`) (docs/security.md rule 3).
- Co-owner names are user input; the document is plain text and the payload escapes it with `?json_string`.
