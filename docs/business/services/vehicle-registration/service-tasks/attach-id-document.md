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
| URL | `${documentsBaseUrl}/v1/uploads/file` |
| Headers | `Content-Type: application/json` |

Downstream: the document service (the engine adds its own token on `/v1/`).

## Payload (request body)

```
payload-template: file-id-document.json.ftl
```

```ftl
<#-- POST /v1/uploads/file for Task_AttachIdDocument (vehicle-registration.bpmn).
     Gateway_HasPendingUpload makes sure there is a document. -->
{
  "owner": { "type": "case", "id": "${execution.processInstanceId?json_string}" },
  "pendingKey": "${pendingIdDocument.prop("pendingKey").stringValue()?json_string}",
  "category": "applicant-id-document",
  "filename": "${pendingIdDocument.prop("filename").stringValue()?json_string}",
  "contentType": "${pendingIdDocument.prop("contentType").stringValue()?json_string}"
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

| Path | Expected |
|---|---|
| `/owner/type` | `"case"` |
| `/owner/id` | `"a1b2c3d4-e5f6-7890-abcd-ef1234567890"` |

## Response mapping

| Output process variable | Type | Expression |
|---|---|---|
| `idDocumentAttachmentId` | `String` | `${S(response).prop('id').stringValue()}` |

## Notes

- Runs only when `Gateway_HasPendingUpload` sees a non-null `pendingIdDocument`; a resubmission that keeps the earlier document writes `null` and skips this task.
- The pending key is a variable the applicant wrote. The backend's form gateway accepts only a key under the caller's own `pending/<user>/` prefix (docs/security.md rule 5), and no other way leads to the engine.
- A repeat with the same pending key returns the document already filed.
- The filename is user input, so every value is `?json_string`-escaped.
