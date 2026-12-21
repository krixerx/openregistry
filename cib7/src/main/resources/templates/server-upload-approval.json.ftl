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
