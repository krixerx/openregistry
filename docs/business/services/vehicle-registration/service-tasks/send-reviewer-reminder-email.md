# Service task: `send-reviewer-reminder-email`

**Task id:** `send-reviewer-reminder-email`
**BPMN task id:** `Task_SendReminderEmail`
**Display name:** `Send reviewer reminder email`
**Connector:** `http-connector`
**Async-before:** `true`

Reminds the Transport Authority that a registration still waits for review.

## Request

| Field | Value |
|---|---|
| Method | `POST` |
| URL | `${patchbayBaseUrl}/api/v1/integrations/mail-send` |
| Headers | `Content-Type: application/json` |

Downstream: Patchbay integration `mail-send` (v1), which hands the mail to the mail system (Mailpit here).

## Payload (request body)

```
payload-template: reviewer-reminder-email.json.ftl
```

**Documents:** `documents/email/vehicle-reviewer-reminder.ftl` (body) and `documents/email/vehicle-reviewer-reminder-subject.ftl` (subject), hand-designed and owned by the pack, not generated. The template only wraps them.

```ftl
<#--
  mail-send payload (Patchbay integration, v1) for Task_SendReminderEmail in
  vehicle-registration.bpmn: the reminder to the Transport Authority while a
  case waits for review. The body is the pack document
  documents/email/vehicle-reviewer-reminder.ftl; the subject is
  documents/email/vehicle-reviewer-reminder-subject.ftl.
-->
{
  "from": { "email": "process@openregistry.local", "name": "Transpordiamet" },
  "to": [ { "email": "civil-servant@openregistry.local", "name": "Transport Authority officer" } ],
  "subject": "${documents.text("vehicle-reviewer-reminder-subject", execution)?json_string}",
  "text": "${documents.text("vehicle-reviewer-reminder", execution)?json_string}"
}
```

## Example

Rendered with these case variables by the core's pack checks
(`TemplateExamplesTest`), also with a hostile suffix on every string.
`"$record"` is the case record `records.get(execution)` answers.

```json
{
  "$record": {
    "firstName": "Ants",
    "lastName": "Avaldaja"
  }
}
```

| Path | Expected |
|---|---|
| `/from/email` | `"process@openregistry.local"` |
| `/subject` | `"Reminder: vehicle registration awaiting review"` |
| `/to/0/email` | `"civil-servant@openregistry.local"` |

## Example: hostile names

```json
{
  "$record": {
    "firstName": "An\"ts\\",
    "lastName": "Ava\nldaja\t<b>"
  }
}
```

| Path | Expected |
|---|---|
| `/text` | `contains "An\"ts\\ Ava\nldaja\t<b>"` |

## Response mapping

None: fire-and-forget. The case does not depend on the response body; a failed call becomes an incident after the engine's retries.

## Notes

- Started by the non-interrupting timer `BoundaryEvent_ReviewReminder` on `Task_Review` (`R/PT2M`, every two minutes in the demo) and ends in its own end event.
- The body names the owner from the case record; the payload escapes it with `?json_string`.
