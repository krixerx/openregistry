<#-- server-upload payload for Task_StoreFeeInvoicePdf (business-registration.bpmn). The PDF
     is transient, so it can be read only in the transaction that made it. -->
{
  "processInstanceId": "${execution.processInstanceId?json_string}",
  "filename": "${(feeInvoicePdfFilename!"state-fee-invoice.pdf")?json_string}",
  "contentType": "application/pdf",
  "category": "generated-business-fee-invoice",
  "base64": "${pdf.encode(feeInvoicePdfBytes)}"
}
