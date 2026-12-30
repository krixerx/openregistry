# Service task: `generate-fee-invoice-pdf`

**Task id:** `generate-fee-invoice-pdf`
**BPMN task id:** `Task_GeneratePdf`
**Display name:** `Generate state fee invoice`
**Connector:** `http-connector`
**Async-before:** `true`

Creates the state fee invoice for an approved registration as a case document (category `generated-approval-pdf`).

## Request

| Field | Value |
|---|---|
| Method | `POST` |
| URL | `${documentsBaseUrl}/v1/documents` |
| Headers | `Content-Type: application/json` |

Downstream: the document service, which makes the PDF from its template `vehicle-fee-invoice` and files it as a case document (the engine adds its own token on `/v1/`).

## Payload (request body)

```
payload-template: create-vehicle-fee-invoice.json.ftl
```

**Template:** `vehicle-fee-invoice`, `document-renderer/templates/openregistry/vehicle-fee-invoice.typ` with its data schema `document-service/src/main/resources/documents/vehicle-fee-invoice.schema.json`. Hand-designed, not generated. `TemplateExamplesTest` checks the examples against the schema.

```ftl
<#-- POST /v1/documents for Task_GeneratePdf (vehicle-registration.bpmn). -->
<#assign record = records.get(execution)>
<#assign fullName = ((record.firstName!"") + " " + (record.lastName!""))?trim>
{
  "template": "vehicle-fee-invoice",
  "owner": { "type": "case", "id": "${execution.processInstanceId?json_string}" },
<#if caseLanguage?has_content>
  "language": "${caseLanguage?json_string}",
</#if>
  "data": {
    "owner": {
      "fullName": "${fullName?has_content?then(fullName, "-")?json_string}",
<#if (record.applicantEmail!"")?has_content>
      "email": "${record.applicantEmail?json_string}",
</#if>
      "age": ${record.age?c}
    },
    "vehicle": {
      "make": "${(vehicleMake!"")?json_string}",
      "model": "${(vehicleModel!"")?json_string}",
      "year": ${vehicleYear?c},
<#if vehicleFuelType?has_content>
      "fuelType": "${vehicleFuelType?json_string}",
</#if>
<#if (vehicleAgeYears!0) gt 0>
      "ageYears": ${vehicleAgeYears?c},
</#if>
      "vin": "${objectId?json_string}",
      "declaredValue": ${price?c}
    },
    "stateFee": ${stateFee?c}
  }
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
  "vehicleMake": "Škoda",
  "vehicleModel": "Octavia",
  "vehicleYear": 2021,
  "vehicleFuelType": "diesel",
  "vehicleAgeYears": 5,
  "objectId": "VIN-1234567",
  "price": 38000.0,
  "stateFee": 75.0
}
```

| Path | Expected |
|---|---|
| `/template` | `"vehicle-fee-invoice"` |
| `/owner/id` | `"a1b2c3d4-e5f6-7890-abcd-ef1234567890"` |
| `/data/owner/email` | `"ants@example.com"` |
| `/data/vehicle/ageYears` | `5` |
| `/data/stateFee` | `75` |

## Example: the quoted fee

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
  "vehicleMake": "Škoda",
  "vehicleModel": "Octavia",
  "vehicleYear": 2021,
  "vehicleFuelType": "diesel",
  "vehicleAgeYears": 5,
  "objectId": "VIN-1234567",
  "price": 38000.0,
  "stateFee": 123.5
}
```

| Path | Expected |
|---|---|
| `/data/stateFee` | `123.5` |

## Example: an account without a name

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
  "stateFee": 75.0
}
```

| Path | Expected |
|---|---|
| `/data/owner/fullName` | `"-"` |

## Response mapping

| Output process variable | Type | Expression |
|---|---|---|
| `invoiceDocumentId` | `String` | `${S(response).prop('id').stringValue()}` |

## Notes

- The amount is `stateFee`, quoted by [`quote-state-fee`](quote-state-fee.md) just before; the fee rule lives in `backend/src/main/resources/payment/vehicle-registration.yaml`, nowhere else.
- The engine holds only the document's id. The applicant gets the invoice through the link in [`send-fee-invoice-email`](send-fee-invoice-email.md) and in the portal.
- The document service keeps one document per case and category for the same template, so a retry gets the first one back.
- `language` is the case's language; without one the service uses its default.
- An account without a name gives `-`, because the template requires a name.
