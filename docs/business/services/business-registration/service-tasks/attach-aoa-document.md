# Service task: `attach-aoa-document`

**Task id:** `attach-aoa-document`
**BPMN task id:** `Task_AttachAoaDocument`
**Display name:** `Attach Articles of Association`
**Connector:** `http-connector`
**Async-before:** `true`

Moves the uploaded Articles of Association from the pending upload area into the case (category `founder-articles-of-association`).

## Request

| Field | Value |
|---|---|
| Method | `POST` |
| URL | `${backendBaseUrl}/api/internal/documents/move-pending` |
| Headers | `Content-Type: application/json` |

Downstream: backend documents module (the engine adds `X-Internal-Token` on `/api/internal/`).

## Payload (request body)

```
payload-template: move-pending-aoa.json.ftl
```

```ftl
<#-- move-pending payload for Task_AttachAoaDocument (business-registration.bpmn).
     Gateway_HasPendingAoa makes sure there is a document. -->
{
  "pendingKey": "${pendingAoaDocument.prop("pendingKey").stringValue()?json_string}",
  "processInstanceId": "${execution.processInstanceId?json_string}",
  "filename": "${pendingAoaDocument.prop("filename").stringValue()?json_string}",
  "contentType": "${pendingAoaDocument.prop("contentType").stringValue()?json_string}",
  "category": "founder-articles-of-association"
}
```

## Example

Rendered with these case variables by the core's pack checks
(`TemplateExamplesTest`), also with a hostile suffix on every string.

```json
{
  "founder": {
    "name": "Karl Kaasasutaja",
    "email": "karl@example.com",
    "partyId": "p1"
  },
  "pendingAoaDocument": {
    "pendingKey": "pending/lisa/u2/aoa.pdf",
    "filename": "aoa.pdf",
    "contentType": "application/pdf"
  }
}
```

## Response mapping

| Output process variable | Type | Expression |
|---|---|---|
| `aoaDocumentAttachmentId` | `String` | `${S(response).prop('attachmentId').stringValue()}` |

## Notes

- Runs only when `Gateway_HasPendingAoa` sees a non-null `pendingAoaDocument`; keeping the earlier document writes `null` and skips it.
- The backend moves the pending key only when it lies under the case initiator's own `pending/<user>/` prefix (docs/security.md rule 5). The filename is user input and escaped.
