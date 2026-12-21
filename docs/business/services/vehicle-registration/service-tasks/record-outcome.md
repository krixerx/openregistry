# Service task: `record-outcome`

**Task id:** `record-outcome`
**BPMN task id:** `Task_RecordOutcome`
**Display name:** `Record the outcome`
**Connector:** `http-connector`
**Async-before:** `true`

Marks the application approved in the case record before the case ends, so the outcome outlives the engine's history.

## Request

| Field | Value |
|---|---|
| Method | `POST` |
| URL | `${registryBaseUrl}/rpc/update_vehicle_applications` |
| Headers | `Content-Type: application/json`, `Accept: application/json` |

Downstream: the domain registry's case record [`vehicle-applications`](../data/vehicle-applications.md) (PostgREST; the engine adds its registry token on `/rpc/` itself).

## Payload (request body)

```
payload-template: record-vehicle-outcome.json.ftl
```

```ftl
<#--
  update_vehicle_applications payload (domain registry) for Task_RecordOutcome in
  vehicle-registration.bpmn: marks the application approved before the end event,
  so the outcome outlives the engine's history.
-->
{
  "case_id": "${execution.processInstanceId?json_string}",
  "row": {
    "outcome": "approved"
  }
}
```

## Example

Rendered with these case variables by the core's pack checks
(`TemplateExamplesTest`), also with a hostile suffix on every string.

```json
{}
```

| Path | Expected |
|---|---|
| `/case_id` | `"a1b2c3d4-e5f6-7890-abcd-ef1234567890"` |
| `/row/outcome` | `"approved"` |

## Response mapping

| Output process variable | Type | Expression |
|---|---|---|
| `caseRecordId` | `String` | `${S(response).prop('caseId').stringValue()}` |

## Notes

- Asynchronous, after `Task_StoreCertificatePdf`: a registry outage retries this step alone, and the certificate is not stored twice.
