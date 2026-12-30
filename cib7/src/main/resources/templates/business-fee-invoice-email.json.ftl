<#-- mail-send payload for Task_SendApprovalEmail (business-registration.bpmn). The email links to the invoice
     and carries no attachment. -->
<#assign record = records.get(execution)>
<#assign fullName = (record.applicantFirstName!"") + " " + (record.applicantLastName!"")>
{
  "from": { "email": "process@openregistry.local", "name": "Äriregister" },
  "to": [ { "email": "${(record.applicantEmail!"")?json_string}", "name": "${fullName?json_string}" } ],
  "subject": "${documents.text("business-invoice-ready-subject", execution)?json_string}",
  "text": "${documents.text("business-invoice-ready", execution)?json_string}"
}
