# Service task: `generate-business-fee-invoice-pdf`

**Task id:** `generate-business-fee-invoice-pdf`
**BPMN task id:** `Task_GenerateFeeInvoicePdf`
**Display name:** `Generate state fee invoice`
**Connector:** `http-connector`
**Async-before:** `true`

Creates the state fee invoice for an approved registration as a case document (category `generated-business-fee-invoice`).

## Request

| Field | Value |
|---|---|
| Method | `POST` |
| URL | `${documentsBaseUrl}/v1/documents` |
| Headers | `Content-Type: application/json` |

Downstream: the document service, which makes the PDF from its template `business-fee-invoice` and files it as a case document (the engine adds its own token on `/v1/`).

## Payload (request body)

```
payload-template: create-business-fee-invoice.json.ftl
```

**Template:** `business-fee-invoice`, `document-renderer/templates/openregistry/business-fee-invoice.typ` with its data schema `document-service/src/main/resources/documents/business-fee-invoice.schema.json`. Hand-designed, not generated. `TemplateExamplesTest` checks the examples against the schema.

```ftl
<#-- POST /v1/documents for Task_GenerateFeeInvoicePdf (business-registration.bpmn). -->
<#assign record = records.get(execution)>
<#assign fullName = ((record.applicantFirstName!"") + " " + (record.applicantLastName!""))?trim>
{
  "template": "business-fee-invoice",
  "owner": { "type": "case", "id": "${execution.processInstanceId?json_string}" },
<#if caseLanguage?has_content>
  "language": "${caseLanguage?json_string}",
</#if>
  "data": {
    "founder": {
<#if (record.applicantEmail!"")?has_content>
      "email": "${record.applicantEmail?json_string}",
</#if>
      "fullName": "${fullName?has_content?then(fullName, "-")?json_string}"
    },
    "company": {
      "name": "${(record.companyName!"")?json_string}",
      "shareCapital": ${record.shareCapital?c}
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
  "stateFee": 75.0
}
```

| Path | Expected |
|---|---|
| `/template` | `"business-fee-invoice"` |
| `/owner/id` | `"a1b2c3d4-e5f6-7890-abcd-ef1234567890"` |
| `/data/founder/email` | `"ants@example.com"` |
| `/data/stateFee` | `75` |

## Example: the quoted fee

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
  "stateFee": 123.5
}
```

| Path | Expected |
|---|---|
| `/data/stateFee` | `123.5` |

## Example: share capital with decimals

```json
{
  "$record": {
    "companyName": "Näidis OÜ",
    "shareCapital": 2500.5,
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
  "stateFee": 75.0
}
```

| Path | Expected |
|---|---|
| `/data/company/shareCapital` | `2500.5` |

## Example: an account without a name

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
    "applicantFirstName": null,
    "applicantLastName": null,
    "applicantEmail": "ants@example.com"
  },
  "stateFee": 75.0
}
```

| Path | Expected |
|---|---|
| `/data/founder/fullName` | `"-"` |

## Response mapping

| Output process variable | Type | Expression |
|---|---|---|
| `invoiceDocumentId` | `String` | `${S(response).prop('id').stringValue()}` |

## Notes

- The amount is `stateFee`, quoted by [`quote-business-state-fee`](quote-business-state-fee.md) just before.
- The engine holds only the document's id. The applicant gets the invoice through the link in [`send-business-approval-email`](send-business-approval-email.md) and in the portal.
- The document service keeps one document per case and category for the same template, so a retry gets the first one back.
- `language` is the case's language; without one the service uses its default.
- An account without a name gives `-`, because the template requires a name.
