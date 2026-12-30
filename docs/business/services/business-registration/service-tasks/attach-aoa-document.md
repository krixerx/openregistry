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
| URL | `${documentsBaseUrl}/v1/uploads/file` |
| Headers | `Content-Type: application/json` |

Downstream: the document service (the engine adds its own token on `/v1/`).

## Payload (request body)

```
payload-template: file-articles-of-association.json.ftl
```

```ftl
<#-- POST /v1/uploads/file for Task_AttachAoaDocument (business-registration.bpmn).
     Gateway_HasPendingAoa makes sure there is a document. -->
{
  "owner": { "type": "case", "id": "${execution.processInstanceId?json_string}" },
  "pendingKey": "${pendingAoaDocument.prop("pendingKey").stringValue()?json_string}",
  "category": "founder-articles-of-association",
  "filename": "${pendingAoaDocument.prop("filename").stringValue()?json_string}",
  "contentType": "${pendingAoaDocument.prop("contentType").stringValue()?json_string}"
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

| Path | Expected |
|---|---|
| `/owner/type` | `"case"` |
| `/owner/id` | `"a1b2c3d4-e5f6-7890-abcd-ef1234567890"` |

## Response mapping

| Output process variable | Type | Expression |
|---|---|---|
| `aoaDocumentAttachmentId` | `String` | `${S(response).prop('id').stringValue()}` |

## Notes

- Runs only when `Gateway_HasPendingAoa` sees a non-null `pendingAoaDocument`; keeping the earlier document writes `null` and skips it.
- The backend's form gateway accepts only a pending key under the caller's own `pending/<user>/` prefix (docs/security.md rule 5), and no other way leads to the engine. The filename is user input and escaped.
- A repeat with the same pending key returns the document already filed.
