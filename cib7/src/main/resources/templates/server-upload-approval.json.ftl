<#-- server-upload payload for Task_StoreApprovalPdf (vehicle-registration.bpmn). The PDF is
     transient, so it can be read only in the transaction that made it. -->
{
  "processInstanceId": "${execution.processInstanceId?json_string}",
  "filename": "${(approvalPdfFilename!"approval.pdf")?json_string}",
  "contentType": "application/pdf",
  "category": "generated-approval-pdf",
  "base64": "${pdf.encode(approvalPdfBytes)}"
}
