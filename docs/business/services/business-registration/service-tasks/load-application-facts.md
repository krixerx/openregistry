# Service task: `load-application-facts`

**Task id:** `load-application-facts`
**BPMN task id:** `Task_LoadApplicationFacts`
**Display name:** `Load application facts`
**Connector:** `http-connector`
**Async-before:** `true`

Reads the routing facts of the submitted application from the case record, after every submission of `business-details`.

## Request

| Field | Value |
|---|---|
| Method | `POST` |
| URL | `${registryBaseUrl}/rpc/facts_business_applications` |
| Headers | `Content-Type: application/json`, `Accept: application/json` |

Downstream: the domain registry's case record [`business-applications`](../data/business-applications.md) (PostgREST; the engine adds its registry token on `/rpc/` itself).

## Payload (request body)

```
payload-template: load-application-facts.json.ftl
```

```ftl
<#--
  facts_business_applications payload (domain registry) for Task_LoadApplicationFacts in
  business-registration.bpmn: asks for the routing facts of the submitted application.
  The record's key is the process instance id; the engine adds its registry token.
-->
{
  "case_id": "${execution.processInstanceId?json_string}"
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

## Response mapping

| Output process variable | Type | Expression |
|---|---|---|
| `caseRecordId` | `String` | `${S(response).prop('caseId').stringValue()}` |
| `shareCapital` | `Double` | `${S(response).prop('shareCapital').numberValue()}` |
| `applicantAdult` | `Boolean` | `${S(response).prop('applicantAdult').boolValue()}` |
| `applicantResidency` | `String` | `${S(response).prop('applicantResidency').stringValue()}` |
| `applicantHasEmail` | `Boolean` | `${S(response).prop('applicantHasEmail').boolValue()}` |
| `additionalFounders` | `Json` | `${S(response).prop('additionalFounders')}` |

## Notes

- Asynchronous, so a registry outage is a job retry and then an incident in Cockpit, with the application already stored.
- The facts come only from values the backend validated and submitted; the task completion carries none, so a client cannot hand the decision a value the record does not hold.
- `facts_` answers 404 until the form has been submitted through the backend; such a case gets an incident.
- `facts_` marks the submission it answers as consumed: a later submit of the same task is refused (409 `consumed`), so documents and mails read the values the decision routed on.
- `additionalFounders` holds only the party ids (`[{"partyId": "p1"}, ...]`); names and emails stay in the record.
