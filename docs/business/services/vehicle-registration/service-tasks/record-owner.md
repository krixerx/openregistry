# Service task: `record-owner`

**Task id:** `record-owner`
**BPMN task id:** `Task_RecordOwner`
**Display name:** `Record the owner`
**Connector:** `http-connector`
**Async-before:** `false`

Writes the case owner's given name, family name and email into the case record, right after the start.

## Request

| Field | Value |
|---|---|
| Method | `POST` |
| URL | `${registryBaseUrl}/rpc/update_vehicle_applications` |
| Headers | `Content-Type: application/json`, `Accept: application/json` |

Downstream: the domain registry's case record [`vehicle-applications`](../data/vehicle-applications.md) (PostgREST; the engine adds its registry token on `/rpc/` itself).

## Payload (request body)

```
payload-template: record-vehicle-owner.json.ftl
```

```ftl
<#--
  update_vehicle_applications payload (domain registry) for Task_RecordOwner in
  vehicle-registration.bpmn: writes the case owner's name and email into the case
  record right after the start. caseOwner.of(execution) answers them from Keycloak, or
  from personSnapshot in an assisted case; one it does not know is sent as JSON null.
  The record's key is the process instance id; the engine adds its registry token.
-->
<#assign o = caseOwner.of(execution)>
{
  "case_id": "${execution.processInstanceId?json_string}",
  "row": {
    "firstName": <#if o.givenName??>"${o.givenName?json_string}"<#else>null</#if>,
    "lastName": <#if o.familyName??>"${o.familyName?json_string}"<#else>null</#if>,
    "applicantEmail": <#if o.email??>"${o.email?json_string}"<#else>null</#if>
  }
}
```

## Example

Rendered with these case variables by the core's pack checks
(`TemplateExamplesTest`), also with a hostile suffix on every string.
`"$caseOwner"` is what `caseOwner.of(execution)` answers; the owner has no family name here.

```json
{
  "$caseOwner": {
    "givenName": "Ants",
    "email": "ants@example.com"
  }
}
```

| Path | Expected |
|---|---|
| `/case_id` | `"a1b2c3d4-e5f6-7890-abcd-ef1234567890"` |
| `/row/firstName` | `"Ants"` |
| `/row/lastName` | `null` |
| `/row/applicantEmail` | `"ants@example.com"` |

## Response mapping

| Output process variable | Type | Expression |
|---|---|---|
| `caseRecordId` | `String` | `${S(response).prop('caseId').stringValue()}` |

## Notes

- Synchronous, in the start's own transaction: a registry outage fails the start, so no case exists without its owner.
- `caseOwner.of(execution)` reads the owner's Keycloak account, or `personSnapshot` when a civil servant started the case for a person. The names and the email never become process variables.
- The output only proves the call succeeded: the registry's error answers have no `caseId`, so a failed call is an incident.
