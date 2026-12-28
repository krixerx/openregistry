<#-- mail-send payload for "Send state fee invoice email" (vehicle-registration.bpmn). The PDF
     is transient, so it can be read only in the transaction that made it. -->
<#assign record = records.get(execution)>
<#assign fullName = (record.firstName!"") + " " + (record.lastName!"")>
{
  "from": { "email": "process@openregistry.local", "name": "Transpordiamet" },
  "to": [ { "email": "${(record.applicantEmail!"")?json_string}", "name": "${fullName?json_string}" } ],
  "subject": "${documents.text("vehicle-approval-subject", execution)?json_string}",
  "text": "${documents.text("vehicle-approval", execution)?json_string}",
  "attachments": [
    {
      "filename": "${(approvalPdfFilename!"state-fee-invoice.pdf")?json_string}",
      "contentType": "application/pdf",
      "base64": "${pdf.encode(approvalPdfBytes)}"
    }
  ]
}
