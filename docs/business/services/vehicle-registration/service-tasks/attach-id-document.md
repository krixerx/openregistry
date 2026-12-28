# Service task: `attach-id-document`

**Task id:** `attach-id-document`
**BPMN task id:** `Task_AttachIdDocument`
**Display name:** `Attach owner ID document`
**Connector:** `http-connector`
**Async-before:** `true`

Moves the applicant's freshly uploaded ID document from the pending upload area into the case and records it as a case document (category `applicant-id-document`).

## Request

| Field | Value |
|---|---|
| Method | `POST` |
| URL | `${backendBaseUrl}/api/internal/documents/move-pending` |
| Headers | `Content-Type: application/json` |

Downstream: backend documents module (the engine adds `X-Internal-Token` on `/api/internal/`).

## Payload (request body)

```
payload-template: move-pending.json.ftl
```

```ftl
<#-- move-pending payload for Task_AttachIdDocument (vehicle-registration.bpmn).
     Gateway_HasPendingUpload makes sure there is a document. -->
{
  "pendingKey": "${pendingIdDocument.prop("pendingKey").stringValue()?json_string}",
  "processInstanceId": "${execution.processInstanceId?json_string}",
  "filename": "${pendingIdDocument.prop("filename").stringValue()?json_string}",
  "contentType": "${pendingIdDocument.prop("contentType").stringValue()?json_string}",
  "category": "applicant-id-document"
}
```

## Example

Rendered with these case variables by the core's pack checks
(`TemplateExamplesTest`), also with a hostile suffix on every string.

```json
{
  "pendingIdDocument": {
    "pendingKey": "pending/lisa/u1/id.png",
    "filename": "id.png",
    "contentType": "image/png"
  }
}
```

## Response mapping

| Output process variable | Type | Expression |
|---|---|---|
| `idDocumentAttachmentId` | `String` | `${S(response).prop('attachmentId').stringValue()}` |

## Notes

- Runs only when `Gateway_HasPendingUpload` sees a non-null `pendingIdDocument`; a resubmission that keeps the earlier document writes `null` and skips this task.
- The pending key is a variable the applicant wrote, so the backend moves it only when it lies under the case initiator's own `pending/<user>/` prefix (`InternalDocumentsController`, docs/security.md rule 5).
- The filename is user input, so every value is `?json_string`-escaped.
