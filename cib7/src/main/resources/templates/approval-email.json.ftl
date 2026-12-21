<#--
  mail-send payload (Patchbay integration, v1) for the "Send state fee invoice email"
  service task in vehicle-registration.bpmn. Sent when the owner has an email
  address (the fact applicantHasEmail); attaches the state fee invoice PDF.

  The owner's name and email come from the case record (records.get), never from
  variables. approvalPdfBytes and approvalPdfFilename are transient outputs of
  Task_GeneratePdf, readable only in this same transaction.

  The pay link carries a payment capability token minted by
  links.payment(execution) (docs/security.md rules 3 and 4), not the
  process instance id.

  The body is the pack document documents/email/vehicle-approval.ftl;
  the subject is documents/email/vehicle-approval-subject.ftl.
-->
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
