# Service task: `store-fee-invoice-pdf`

**Task id:** `store-fee-invoice-pdf`
**BPMN task id:** `Task_StoreApprovalPdf`
**Display name:** `Store fee invoice`
**Connector:** `http-connector`
**Async-before:** `false` (reads the transient invoice of `Task_GeneratePdf` in the same transaction)

Stores the generated state fee invoice as a case document (category `generated-approval-pdf`).

## Request

| Field | Value |
|---|---|
| Method | `POST` |
| URL | `${backendBaseUrl}/api/internal/documents/server-upload` |
| Headers | `Content-Type: application/json` |

Downstream: backend documents module (the engine adds `X-Internal-Token` on `/api/internal/`).

## Payload (request body)

```
payload-template: server-upload-approval.json.ftl
```

```ftl
<#--
  /api/internal/documents/server-upload payload for Task_StoreApprovalPdf in
  vehicle-registration.bpmn.

  Sends the just-generated fee invoice PDF bytes (approvalPdfBytes, a
  transient output of Task_GeneratePdf in this same transaction) as a base64
  string inside the JSON envelope. Backend decodes once, PUTs to RustFS under
  process/{piId}/..., creates a Camunda Attachment with category=
  generated-approval-pdf.

  Task_SendApprovalEmail runs next in the same transaction and re-encodes the
  same transient bytes for the mail-send attachment.
-->
{
  "processInstanceId": "${execution.processInstanceId?json_string}",
  "filename": "${(approvalPdfFilename!"approval.pdf")?json_string}",
  "contentType": "application/pdf",
  "category": "generated-approval-pdf",
  "base64": "${pdf.encode(approvalPdfBytes)}"
}
```

## Example

Rendered with these case variables by the core's pack checks
(`TemplateExamplesTest`), also with a hostile suffix on every string.

```json
{
  "approvalPdfBytes": {
    "$bytes": "fake-approval-pdf"
  }
}
```

## Response mapping

| Output process variable | Type | Expression |
|---|---|---|
| `approvalPdfAttachmentId` | `String` | `${S(response).prop('attachmentId').stringValue()}` |

## Notes

- `approvalPdfBytes` is transient: `Task_SendApprovalEmail` attaches the same PDF in the same transaction, and nothing keeps it after that.
