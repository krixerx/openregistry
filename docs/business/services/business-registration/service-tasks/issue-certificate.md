# Service task: `issue-certificate`

**Task id:** `issue-certificate`
**BPMN task id:** `Task_IssueCertificate`
**Display name:** `Issue the certificate`
**Connector:** `http-connector`
**Async-before:** `true`

Records the B-card extract, the company's registration certificate, in the certificate register once the state fee is paid, so that anyone holding the paper can check it. The register answers with the token of its public page, its number (the registration code) and its issue date.

## Request

| Field | Value |
|---|---|
| Method | `POST` |
| URL | `${registryBaseUrl}/rpc/issue_certificate` |
| Headers | `Content-Type: application/json`, `Accept: application/json` |

Downstream: the domain registry's certificate register (PostgREST; the engine adds its registry token on `/rpc/` itself).

## Payload (request body)

```
payload-template: issue-bcard-extract.json.ftl
```

```ftl
<#--
  issue_certificate payload (domain registry) for Task_IssueCertificate in
  business-registration.bpmn: the registration code and the company it is for.
  The subject is shown to anyone who holds the extract, so it is the company's
  name only, without its founders or board.
-->
<#assign record = records.get(execution)>
{
  "case_id": "${execution.processInstanceId?json_string}",
  "row": {
    "serviceKey": "businessRegistration",
    "number": "${("1" + execution.processInstanceId?replace("-", "")?substring(0, 7))?json_string}",
    "subject": "${record.companyName?json_string}",
    "rosetteSeed": "${execution.processInstanceId?json_string}"
  }
}
```

## Example

Rendered with these case variables by the core's pack checks
(`TemplateExamplesTest`), also with a hostile suffix on every string; a
`lacks` line holds in both.
`"$record"` is the case record `records.get(execution)` answers; none of its
people may appear in the payload.

```json
{
  "initiator": "frida",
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
    "applicantEmail": "frida@example.com"
  }
}
```

| Path | Expected |
|---|---|
| `/case_id` | `"a1b2c3d4-e5f6-7890-abcd-ef1234567890"` |
| `/row` | `{"serviceKey": "businessRegistration", "number": "1a1b2c3d", "subject": "Näidis OÜ", "rosetteSeed": "a1b2c3d4-e5f6-7890-abcd-ef1234567890"}` |
| `/row` | `lacks "Frida"` |
| `/row` | `lacks "frida"` |
| `/row` | `lacks "Asutaja"` |
| `/row` | `lacks "Karl"` |
| `/row` | `lacks "Kaasasutaja"` |
| `/row` | `lacks "karl@example.com"` |
| `/row` | `lacks "Mari"` |
| `/row` | `lacks "Maasikas"` |
| `/row` | `lacks "48001010000"` |

## Response mapping

| Output process variable | Type | Expression |
|---|---|---|
| `certificateToken` | transient `String` | `${pdf.transientName(S(response).prop('token').stringValue())}` |
| `certificateNumber` | `String` | `${S(response).prop('number').stringValue()}` |
| `certificateIssuedOn` | `String` | `${S(response).prop('issuedOn').stringValue()}` |

## Notes

- Asynchronous, and the last boundary before the certificate is stored: [`generate-bcard-pdf`](generate-bcard-pdf.md) and [`store-bcard-pdf`](store-bcard-pdf.md) run in this task's transaction. A failure in any of the three starts again here, and the register answers a case it already knows with the same token, number and date, so the certificate always matches its entry.
- `certificateToken` is transient: it opens the certificate's public page, so it lives only in this transaction and never reaches the engine's database or history.
- No value has a default: a case without one of them is an incident, not a certificate for nothing.
- The case has no case number, so the rosette is drawn from the process instance id, as in the portal.
- An entry can exist for a moment without a stored PDF, when rendering or storing fails after it. The retry stores the PDF.

