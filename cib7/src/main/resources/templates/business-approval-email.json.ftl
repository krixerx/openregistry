<#--
  mail-send payload (Patchbay integration, v1) for the businessRegistration approval email.
  The applicant's name and email come from the case record (records.get), never from
  variables. feeInvoicePdfBytes and feeInvoicePdfFilename are transient outputs of
  Task_GenerateFeeInvoicePdf, readable only in this same transaction.

  Recipient is the applicant's own email: Gateway_SendApprovalEmail upstream
  takes this branch only when the record's fact applicantHasEmail is true.

  The pay link carries a payment capability token minted by
  links.payment(execution) (docs/security.md rules 3 and 4), not the
  process instance id.

  The body is the pack document documents/email/business-approval.ftl;
  the subject is documents/email/business-approval-subject.ftl.
-->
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
