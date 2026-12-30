# Service task: `generate-certificate-pdf`

**Task id:** `generate-certificate-pdf`
**BPMN task id:** `Task_GenerateCertificatePdf`
**Display name:** `Generate vehicle registration certificate`
**Connector:** `http-connector`
**Async-before:** `false` (reads the transient token of `Task_IssueCertificate` in the same transaction)

Creates the vehicle registration certificate once the state fee is paid, as the case document (category `generated-certificate`) the applicant downloads.

## Request

| Field | Value |
|---|---|
| Method | `POST` |
| URL | `${documentsBaseUrl}/v1/documents` |
| Headers | `Content-Type: application/json` |

Downstream: the document service, which makes the PDF from its template `vehicle-certificate` and files it as a case document (the engine adds its own token on `/v1/`).

## Payload (request body)

```
payload-template: create-vehicle-certificate.json.ftl
```

**Template:** `vehicle-certificate`, `document-renderer/templates/openregistry/vehicle-certificate.typ` with its data schema `document-service/src/main/resources/documents/vehicle-certificate.schema.json`. Hand-designed, not generated. `TemplateExamplesTest` checks the examples against the schema.

```ftl
<#-- POST /v1/documents for Task_GenerateCertificatePdf (vehicle-registration.bpmn). The token is
     transient, so it can be read only in the transaction that issued the certificate. -->
<#assign record = records.get(execution)>
<#assign fullName = ((record.firstName!"") + " " + (record.lastName!""))?trim>
{
  "template": "vehicle-certificate",
  "owner": { "type": "case", "id": "${execution.processInstanceId?json_string}" },
<#if caseLanguage?has_content>
  "language": "${caseLanguage?json_string}",
</#if>
  "data": {
    "certificate": {
      "number": "${certificateNumber?json_string}",
      "issuedOn": "${certificateIssuedOn?json_string}",
      "token": "${certificateToken?json_string}"
    },
    "vehicle": {
      "make": "${(vehicleMake!"")?json_string}",
      "model": "${(vehicleModel!"")?json_string}",
      "year": ${vehicleYear?c},
<#if vehicleFuelType?has_content>
      "fuelType": "${vehicleFuelType?json_string}",
</#if>
      "vin": "${objectId?json_string}",
      "declaredValue": ${price?c}
    },
    "owner": { "fullName": "${fullName?has_content?then(fullName, "-")?json_string}", "age": ${record.age?c} },
    "coOwners": [<#list (record.additionalOwners)![] as o>"${(o.name!"")?json_string}"<#sep>, </#sep></#list>],
    "initiator": "${initiator?json_string}"
  }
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
  "vehicleMake": "Škoda",
  "vehicleModel": "Octavia",
  "vehicleYear": 2021,
  "vehicleFuelType": "diesel",
  "vehicleAgeYears": 5,
  "objectId": "VIN-1234567",
  "price": 38000.0,
  "certificateToken": "Zk3-uQ_9bXv0LmT7rYpAeg",
  "certificateIssuedOn": "2026-12-23",
  "certificateNumber": "EEA1B2C3D4"
}
```

| Path | Expected |
|---|---|
| `/template` | `"vehicle-certificate"` |
| `/owner/id` | `"a1b2c3d4-e5f6-7890-abcd-ef1234567890"` |
| `/data/certificate/token` | `"Zk3-uQ_9bXv0LmT7rYpAeg"` |
| `/data/certificate/number` | `"EEA1B2C3D4"` |
| `/data/certificate/issuedOn` | `"2026-12-23"` |
| `/data/owner/fullName` | `"Ants Avaldaja"` |
| `/data/coOwners/0` | `"Olga Omanik"` |
| `/data/vehicle/declaredValue` | `38000` |

## Example: a case in Spanish, a vehicle without a fuel type

```json
{
  "initiator": "lisa",
  "$record": {
    "age": 34,
    "objectId": "VIN-1234567",
    "additionalOwners": [],
    "firstName": "Ants",
    "lastName": "Avaldaja",
    "applicantEmail": "ants@example.com"
  },
  "vehicleMake": "Škoda",
  "vehicleModel": "Octavia",
  "vehicleYear": 2021,
  "vehicleFuelType": "",
  "vehicleAgeYears": 5,
  "objectId": "VIN-1234567",
  "price": 38000.0,
  "certificateToken": "Zk3-uQ_9bXv0LmT7rYpAeg",
  "certificateIssuedOn": "2026-12-23",
  "certificateNumber": "EEA1B2C3D4",
  "caseLanguage": "es"
}
```

| Path | Expected |
|---|---|
| `/language` | `"es"` |

## Example: an account without a name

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
    "firstName": null,
    "lastName": null,
    "applicantEmail": "ants@example.com"
  },
  "vehicleMake": "Škoda",
  "vehicleModel": "Octavia",
  "vehicleYear": 2021,
  "vehicleFuelType": "diesel",
  "vehicleAgeYears": 5,
  "objectId": "VIN-1234567",
  "price": 38000.0,
  "certificateToken": "Zk3-uQ_9bXv0LmT7rYpAeg",
  "certificateIssuedOn": "2026-12-23",
  "certificateNumber": "EEA1B2C3D4"
}
```

| Path | Expected |
|---|---|
| `/data/owner/fullName` | `"-"` |

## Response mapping

| Output process variable | Type | Expression |
|---|---|---|
| `certificateDocumentId` | `String` | `${S(response).prop('id').stringValue()}` |

## Notes

- The document is in both languages: the case's language first, the other one smaller under each text.
- The document prints the number and date as the register answered them, and ends with the block for checking it: the QR code of the public page, the portal's address and the case's rosette. The service builds the address from the token and draws both marks. It neither stores nor logs the token, and the token is never readable text in the PDF.
- `certificateDocumentId` is a system-owned case fact: the backend tells the applicant about the certificate when it sees it in the case events (docs/security.md rule 5).
- A failure rolls back to [`issue-certificate`](issue-certificate.md) and retries from there. The register returns the same token.
- The document service keeps one document per case and category for the same template, so a retry gets the first one back.
- `language` is the case's language; without one the service uses its default.
- An account without a name gives `-`, because the template requires a name.
