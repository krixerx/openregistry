# Service task: `store-certificate-pdf`

**Task id:** `store-certificate-pdf`
**BPMN task id:** `Task_StoreCertificatePdf`
**Display name:** `Store registration certificate`
**Connector:** `http-connector`
**Async-before:** `false` (reads the transient certificate of `Task_GenerateCertificatePdf` in the same transaction)

Stores the certificate as a case document (category `generated-certificate`), where the applicant downloads it.

## Request

| Field | Value |
|---|---|
| Method | `POST` |
| URL | `${backendBaseUrl}/api/internal/documents/server-upload` |
| Headers | `Content-Type: application/json` |

Downstream: backend documents module (the engine adds `X-Internal-Token` on `/api/internal/`).

## Payload (request body)

```
payload-template: server-upload-certificate.json.ftl
```

```ftl
<#--
  /api/internal/documents/server-upload payload for Task_StoreCertificatePdf in
  vehicle-registration.bpmn. Sends the certificate PDF bytes (certificatePdfBytes,
  a transient output of Task_GenerateCertificatePdf in this same transaction) as a
  base64 string; the backend stores it under category generated-certificate.
-->
{
  "processInstanceId": "${execution.processInstanceId?json_string}",
  "filename": "${(certificatePdfFilename!"certificate.pdf")?json_string}",
  "contentType": "application/pdf",
  "category": "generated-certificate",
  "base64": "${pdf.encode(certificatePdfBytes)}"
}
```

## Example

Rendered with these case variables by the core's pack checks
(`TemplateExamplesTest`), also with a hostile suffix on every string.

```json
{
  "certificatePdfBytes": {
    "$bytes": "fake-certificate-pdf"
  }
}
```

## Response mapping

| Output process variable | Type | Expression |
|---|---|---|
| `certificatePdfAttachmentId` | `String` | `${S(response).prop('attachmentId').stringValue()}` |

## Notes

- The third task of the transaction [`issue-certificate`](issue-certificate.md) starts: a failure here issues (the same entry), renders and stores again.
- The category is the one the mobile wallet and the approval-status signal look for.
