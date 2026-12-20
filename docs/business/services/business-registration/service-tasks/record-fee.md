# Service task: `record-fee`

**Task id:** `record-fee`
**BPMN task id:** `Task_RecordFee`
**Display name:** `Record the fee`
**Connector:** `http-connector`
**Async-before:** `true`

Stores the quoted state fee, its currency and the fee rule's version in the case record.

## Request

| Field | Value |
|---|---|
| Method | `POST` |
| URL | `${registryBaseUrl}/rpc/update_business_applications` |
| Headers | `Content-Type: application/json`, `Accept: application/json` |

Downstream: the domain registry's case record [`business-applications`](../data/business-applications.md) (PostgREST; the engine adds its registry token on `/rpc/` itself).

## Payload (request body)

```
payload-template: record-fee.json.ftl
```

```ftl
<#--
  update_business_applications payload (domain registry) for Task_RecordFee in
  business-registration.bpmn: stores the fee Task_QuoteFee quoted, with the fee
  rule's version, so a later change to the fee does not rewrite this case.
-->
{
  "case_id": "${execution.processInstanceId?json_string}",
  "row": {
    "feeAmount": ${stateFee?c},
    "feeCurrency": "${stateFeeCurrency?json_string}",
    "feeVersion": "${stateFeeVersion?json_string}"
  }
}
```

## Example

Rendered with these case variables by the core's pack checks
(`TemplateExamplesTest`), also with a hostile suffix on every string.

```json
{
  "stateFee": 265.0,
  "stateFeeCurrency": "EUR",
  "stateFeeVersion": "2026-01"
}
```

| Path | Expected |
|---|---|
| `/case_id` | `"a1b2c3d4-e5f6-7890-abcd-ef1234567890"` |
| `/row/feeAmount` | `265` |
| `/row/feeCurrency` | `"EUR"` |
| `/row/feeVersion` | `"2026-01"` |

## Response mapping

| Output process variable | Type | Expression |
|---|---|---|
| `caseRecordId` | `String` | `${S(response).prop('caseId').stringValue()}` |

## Notes

- Runs after [`quote-business-state-fee`](quote-business-state-fee.md), whose outputs it stores; a later change to the fee rule does not rewrite this case.
- Asynchronous, so a registry outage retries this step alone and the invoice is generated once.
