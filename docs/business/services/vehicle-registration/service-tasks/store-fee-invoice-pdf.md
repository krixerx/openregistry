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
<#-- server-upload payload for Task_StoreApprovalPdf (vehicle-registration.bpmn). The PDF is
     transient, so it can be read only in the transaction that made it. -->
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
