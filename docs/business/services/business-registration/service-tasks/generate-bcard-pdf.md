# Service task: `generate-bcard-pdf`

**Task id:** `generate-bcard-pdf`
**BPMN task id:** `Task_GenerateBcardPdf`
**Display name:** `Generate B-card extract`
**Connector:** `http-connector`
**Async-before:** `false` (reads the transient token of `Task_IssueCertificate` in the same transaction)

Creates the B-card extract, the company's registration certificate, once the state fee is paid. Its category is `generated-certificate`, so the mobile wallet and the notification treat it like any other certificate.

## Request

| Field | Value |
|---|---|
| Method | `POST` |
| URL | `${documentsBaseUrl}/v1/documents` |
| Headers | `Content-Type: application/json` |

Downstream: the document service, which makes the PDF from its template `bcard-extract` and files it as a case document (the engine adds its own token on `/v1/`).

## Payload (request body)

```
payload-template: create-bcard-extract.json.ftl
```

**Template:** `bcard-extract`, `document-renderer/templates/openregistry/bcard-extract.typ` with its data schema `document-service/src/main/resources/documents/bcard-extract.schema.json`. Hand-designed, not generated. `TemplateExamplesTest` checks the examples against the schema.

```ftl
<#-- POST /v1/documents for Task_GenerateBcardPdf (business-registration.bpmn). The token is
     transient, so it can be read only in the transaction that issued the certificate. -->
<#assign record = records.get(execution)>
<#assign fullName = ((record.applicantFirstName!"") + " " + (record.applicantLastName!""))?trim>
<#assign residency = record.applicantResidency!"">
{
  "template": "bcard-extract",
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
    "company": {
      "name": "${(record.companyName!"")?json_string}",
      "shareCapital": ${record.shareCapital?c}
    },
    "boardMembers": [
<#list (record.boardMembers)![] as m>
<#assign memberName = (m.firstName!"") + " " + (m.lastName!"")>
      { "fullName": "${memberName?json_string}", "personalCode": "${(m.personalCode!"")?json_string}" }<#sep>,</#sep>
</#list>
    ],
    "founder": {
      "fullName": "${fullName?has_content?then(fullName, "-")?json_string}",
      "residency": "${residency?has_content?then(residency, "citizen")?json_string}"
    },
    "additionalFounders": [<#list (record.additionalFounders)![] as f>"${(f.name!"")?json_string}"<#sep>, </#sep></#list>]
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
  "certificateToken": "Zk3-uQ_9bXv0LmT7rYpAeg",
  "certificateIssuedOn": "2026-12-23",
  "certificateNumber": "1a1b2c3d"
}
```

| Path | Expected |
|---|---|
| `/template` | `"bcard-extract"` |
| `/owner/id` | `"a1b2c3d4-e5f6-7890-abcd-ef1234567890"` |
| `/data/certificate/token` | `"Zk3-uQ_9bXv0LmT7rYpAeg"` |
| `/data/certificate/number` | `"1a1b2c3d"` |
| `/data/certificate/issuedOn` | `"2026-12-23"` |
| `/data/boardMembers/0/fullName` | `"Mari Maasikas"` |
| `/data/boardMembers/0/personalCode` | `"48001010000"` |
| `/data/founder/residency` | `"e-resident"` |
| `/data/additionalFounders/0` | `"Karl Kaasasutaja"` |

## Example: a case in Spanish, a founder without a residency

```json
{
  "$record": {
    "companyName": "Näidis OÜ",
    "shareCapital": 2500,
    "applicantAge": 34,
    "boardMembers": [
      {
        "firstName": "Mari",
        "lastName": "Maasikas",
        "personalCode": "48001010000"
      }
    ],
    "additionalFounders": [],
    "applicantFirstName": "Frida",
    "applicantLastName": "Asutaja",
    "applicantEmail": "ants@example.com"
  },
  "certificateToken": "Zk3-uQ_9bXv0LmT7rYpAeg",
  "certificateIssuedOn": "2026-12-23",
  "certificateNumber": "1a1b2c3d",
  "caseLanguage": "es"
}
```

| Path | Expected |
|---|---|
| `/language` | `"es"` |
| `/data/founder/residency` | `"citizen"` |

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
  "certificateToken": "Zk3-uQ_9bXv0LmT7rYpAeg",
  "certificateIssuedOn": "2026-12-23",
  "certificateNumber": "1a1b2c3d"
}
```

| Path | Expected |
|---|---|
| `/data/founder/fullName` | `"-"` |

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
