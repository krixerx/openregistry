# Service task: `issue-certificate`

**Task id:** `issue-certificate`
**BPMN task id:** `Task_IssueCertificate`
**Display name:** `Issue the certificate`
**Connector:** `http-connector`
**Async-before:** `true`

Records the vehicle registration certificate in the certificate register once the state fee is paid, so that anyone holding the paper can check it. The register answers with the token of its public page, its number and its issue date.

## Request

| Field | Value |
|---|---|
| Method | `POST` |
| URL | `${registryBaseUrl}/rpc/issue_certificate` |
| Headers | `Content-Type: application/json`, `Accept: application/json` |

Downstream: the domain registry's certificate register (PostgREST; the engine adds its registry token on `/rpc/` itself).

## Payload (request body)

```
payload-template: issue-vehicle-certificate.json.ftl
```

```ftl
<#--
  issue_certificate payload (domain registry) for Task_IssueCertificate in
  vehicle-registration.bpmn: the certificate's number and the vehicle it is
  for. The subject is shown to anyone who holds the certificate, so it is the
  vehicle only and names no owner.
-->
{
  "case_id": "${execution.processInstanceId?json_string}",
  "row": {
    "serviceKey": "vehicleRegistration",
    "number": "${("EE" + execution.processInstanceId?substring(0, 8)?upper_case)?json_string}",
    "subject": "${(vehicleMake + " " + vehicleModel + ", VIN " + objectId)?json_string}",
    "rosetteSeed": "${execution.processInstanceId?json_string}"
  }
}
```

## Example

Rendered with these case variables by the core's pack checks
(`TemplateExamplesTest`), also with a hostile suffix on every string; a
`lacks` line holds in both.
`"$record"` holds the owners, none of whom may appear in the payload.

```json
{
  "initiator": "lisa",
  "$record": {
    "age": 34,
    "objectId": "TMBJC23456789012X",
    "additionalOwners": [
      {
        "name": "Olga Omanik",
        "email": "olga@example.com",
        "partyId": "p1"
      },
      {
        "name": "Karl Kaasomanik",
        "email": "karl@example.com",
        "partyId": "p2"
      }
    ],
    "firstName": "Ants",
    "lastName": "Avaldaja",
    "applicantEmail": "ants@example.com"
  },
  "vehicleMake": "Škoda",
  "vehicleModel": "Octavia 1.5 TSI",
  "objectId": "TMBJC23456789012X"
}
```

| Path | Expected |
|---|---|
| `/case_id` | `"a1b2c3d4-e5f6-7890-abcd-ef1234567890"` |
| `/row` | `{"serviceKey": "vehicleRegistration", "number": "EEA1B2C3D4", "subject": "Škoda Octavia 1.5 TSI, VIN TMBJC23456789012X", "rosetteSeed": "a1b2c3d4-e5f6-7890-abcd-ef1234567890"}` |
| `/row` | `lacks "Ants"` |
| `/row` | `lacks "Avaldaja"` |
| `/row` | `lacks "ants@example.com"` |
| `/row` | `lacks "Olga"` |
| `/row` | `lacks "Omanik"` |
| `/row` | `lacks "olga@example.com"` |
| `/row` | `lacks "Karl"` |
| `/row` | `lacks "Kaasomanik"` |
| `/row` | `lacks "karl@example.com"` |
| `/row` | `lacks "lisa"` |

## Response mapping

| Output process variable | Type | Expression |
|---|---|---|
| `certificateToken` | transient `String` | `${pdf.transientName(S(response).prop('token').stringValue())}` |
| `certificateNumber` | `String` | `${S(response).prop('number').stringValue()}` |
| `certificateIssuedOn` | `String` | `${S(response).prop('issuedOn').stringValue()}` |

## Notes

- Asynchronous, and the last boundary before the certificate is stored: [`generate-certificate-pdf`](generate-certificate-pdf.md) and [`store-certificate-pdf`](store-certificate-pdf.md) run in this task's transaction. A failure in any of the three starts again here, and the register answers a case it already knows with the same token, number and date, so the certificate always matches its entry.
- `certificateToken` is transient: it opens the certificate's public page, so it lives only in this transaction and never reaches the engine's database or history.
- No value has a default: a case without one of them is an incident, not a certificate for nothing.
- The case has no case number, so the rosette is drawn from the process instance id, as in the portal.
- An entry can exist for a moment without a stored PDF, when rendering or storing fails after it. The retry stores the PDF.

