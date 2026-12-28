<#-- mail-send payload for Task_SendApprovalEmail (business-registration.bpmn). The PDF is
     transient, so it can be read only in the transaction that made it. -->
<#assign record = records.get(execution)>
<#assign fullName = (record.applicantFirstName!"") + " " + (record.applicantLastName!"")>
{
  "from":    { "email": "process@openregistry.local", "name": "Äriregister" },
  "to":      [ { "email": "${(record.applicantEmail!"")?json_string}", "name": "${fullName?json_string}" } ],
  "subject": "${documents.text("business-approval-subject", execution)?json_string}",
  "text":    "${documents.text("business-approval", execution)?json_string}",
  "attachments": [
    {
      "filename": "${(feeInvoicePdfFilename!"state-fee-invoice.pdf")?json_string}",
      "contentType": "application/pdf",
      "base64": "${pdf.encode(feeInvoicePdfBytes)}"
    }
  ]
}
